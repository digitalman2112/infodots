package org.themakereffect.infodots.engine

import android.content.Context
import android.graphics.Bitmap
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import org.themakereffect.infodots.output.DdpSender
import org.themakereffect.infodots.output.FrameCodec
import org.themakereffect.infodots.settings.Settings

/**
 * The middle of the app: decides what is on the panel and keeps it there.
 *
 *   sources --offer(bitmap)--> PanelEngine --RGB bytes--> DdpSender --UDP--> WLED
 *
 * - Each source can have one current "offer" (a frame it wants shown).
 * - The engine shows the offer with the highest priority.
 * - WLED drops back to its own preset a few seconds after packets stop, so the
 *   engine resends the current frame every few hundred ms (the keepalive, see the resend setting).
 * - When no source has an offer, the engine sends nothing, and WLED returns to
 *   its preset by itself. That is the intended "off" behavior.
 *
 * Threading: everything in here runs on ONE background thread (a HandlerThread,
 * which is a thread with a job queue). Public functions can be called from any
 * thread; they queue the work onto that thread. Because only one thread ever
 * touches the fields below, no locks are needed.
 */
class PanelEngine(context: Context) {
    private val thread = HandlerThread("infodots-panel").apply { start() }

    // With the screen off, Android lets the CPU and Wi-Fi doze, which delays the
    // resends long enough for WLED to time out and the panel to go dark. These
    // locks keep both awake, but only while something is actually on the panel.
    private val wakeLock = context.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "InfoDots:panel")
        .apply { setReferenceCounted(false) }

    @Suppress("DEPRECATION") // still the only Wi-Fi lock that works with the screen off
    private val wifiLock = context.applicationContext.getSystemService(WifiManager::class.java)
        .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "InfoDots:panel")
        .apply { setReferenceCounted(false) }

    /** Sources use this to receive their own callbacks on the engine thread. */
    val handler = Handler(thread.looper)

    // `frame` is kept alongside its bytes so the settings screen can preview it.
    private class Offer(val frame: Bitmap, val rgb: ByteArray, val priority: Int, val expiresAt: Long?)

    private val sources = LinkedHashMap<String, PanelSource>()
    private val offers = HashMap<String, Offer>()
    private var settings = Settings()
    private var sender: DdpSender? = null
    private var lastSentRgb: ByteArray? = null // only used to log when the picture changes

    // The once-a-second resend. Declared before `init` below, because Kotlin sets up
    // a class's fields from top to bottom and `init` needs this one to exist already.
    private val keepAliveRunnable = object : Runnable {
        override fun run() {
            sendCurrent()
            handler.postDelayed(this, settings.resendMs.toLong())
        }
    }

    init {
        handler.post(keepAliveRunnable)
    }

    // ---- Public API (callable from any thread) ----

    fun register(source: PanelSource) = runOnEngine {
        sources.remove(source.id)?.stop() // replace an older source with the same id
        offers.remove(source.id)
        sources[source.id] = source
        source.start(this, settings)
    }

    fun unregister(id: String) = runOnEngine {
        sources.remove(id)?.stop()
        offers.remove(id)
        refresh()
    }

    /**
     * A source asks for [frame] to be shown. The frame must be exactly the
     * configured panel size.
     *
     * @param ttlMs if set, the offer removes itself after this many milliseconds
     */
    fun offer(id: String, frame: Bitmap, ttlMs: Long? = null) = runOnEngine {
        val source = sources[id] ?: return@runOnEngine
        if (frame.width != settings.width || frame.height != settings.height) {
            // Happens if a frame was drawn just before a size change. Safe to ignore.
            Log.w(TAG, "Dropped ${frame.width}x${frame.height} frame from $id; panel is ${settings.width}x${settings.height}")
            return@runOnEngine
        }
        val expiresAt = ttlMs?.let { SystemClock.uptimeMillis() + it }
        offers[id] = Offer(frame, FrameCodec.toRgb(frame), source.priority, expiresAt)
        refresh()
    }

    /** A source has nothing to show any more. */
    fun clear(id: String) = runOnEngine {
        if (offers.remove(id) != null) refresh()
    }

    fun updateSettings(new: Settings) = runOnEngine {
        if (new == settings) return@runOnEngine
        if (new.host != settings.host || sender == null) {
            sender?.close()
            sender = if (new.host.isBlank()) null else DdpSender(new.host)
        }
        settings = new
        // Every existing offer was drawn with the old settings, so start over.
        offers.clear()
        for (source in sources.values.toList()) source.onSettingsChanged(new)
        refresh()
    }

    // ---- Internals (engine thread only) ----

    private fun runOnEngine(block: () -> Unit) {
        if (Looper.myLooper() == thread.looper) block() else handler.post(block)
    }

    /** Send right now, and restart the resend timer from this moment. */
    private fun refresh() {
        handler.removeCallbacks(keepAliveRunnable)
        keepAliveRunnable.run()
    }

    private fun sendCurrent() {
        // Drop offers that have timed out (e.g. the test pattern after 5 seconds).
        val now = SystemClock.uptimeMillis()
        offers.entries.removeAll { it.value.expiresAt?.let { t -> t <= now } ?: false }

        // When switched off, act as if nothing had an offer. Sources keep running,
        // so switching back on shows the current art straight away.
        val winner = if (settings.enabled) offers.maxByOrNull { it.value.priority } else null
        stayAwake(winner != null)
        if (winner == null) {
            // Nothing to show: send nothing, and WLED times out to its preset.
            lastSentRgb = null
            Status.panelFrame.value = null
            if (Status.engine.value.activeSource != null) {
                Status.engine.value = Status.engine.value.copy(activeSource = null)
            }
            return
        }

        // Update the on-screen preview (a no-op if it's the same frame as last second).
        Status.panelFrame.value = winner.value.frame

        val ddp = sender
        if (ddp == null) {
            Status.engine.value = Status.engine.value.copy(
                activeSource = winner.key, lastError = "No WLED address set"
            )
            return
        }

        val rgb = winner.value.rgb
        try {
            val packets = ddp.send(rgb)
            if (rgb !== lastSentRgb) {
                Log.d(TAG, "New frame from ${winner.key}: ${rgb.size} bytes in $packets packets")
                lastSentRgb = rgb
            }
            Status.engine.value = EngineStatus(
                activeSource = winner.key,
                lastSendAt = System.currentTimeMillis(),
                frameBytes = rgb.size,
                packets = packets,
                lastError = null,
            )
        } catch (e: Exception) {
            // Typical causes: wrong hostname, Wi-Fi off. The next keepalive tries again.
            Log.w(TAG, "Send failed: $e")
            Status.engine.value = Status.engine.value.copy(
                activeSource = winner.key, lastError = e.message ?: e.javaClass.simpleName
            )
        }
    }

    private fun stayAwake(awake: Boolean) {
        if (awake == wakeLock.isHeld) return
        if (awake) {
            wakeLock.acquire()
            wifiLock.acquire()
            Log.d(TAG, "Holding wake + Wi-Fi locks while the panel shows something")
        } else {
            wakeLock.release()
            wifiLock.release()
            Log.d(TAG, "Released wake + Wi-Fi locks")
        }
    }

    companion object {
        const val TAG = "InfoDots"
    }
}
