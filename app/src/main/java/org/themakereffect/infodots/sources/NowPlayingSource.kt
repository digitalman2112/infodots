package org.themakereffect.infodots.sources

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.util.Log
import org.themakereffect.infodots.engine.PanelEngine
import org.themakereffect.infodots.engine.PanelSource
import org.themakereffect.infodots.engine.Priority
import org.themakereffect.infodots.engine.Status
import org.themakereffect.infodots.history.ArtHistory
import org.themakereffect.infodots.render.ArtFrame
import org.themakereffect.infodots.settings.Settings

/**
 * Shows the album art of whatever YouTube Music is playing.
 *
 * How it reads YT Music: every media app publishes a "media session" with the
 * current track's details and playback state. An app that holds Notification
 * Access may list those sessions and subscribe to changes. The cover is the
 * actual bitmap YT Music shows; nothing is looked up on the web.
 *
 * @param listenerComponent our notification listener service. Android checks
 *        that it has Notification Access before handing over any sessions.
 */
class NowPlayingSource(
    private val context: Context,
    private val listenerComponent: ComponentName,
    private val history: ArtHistory, // every new cover is saved here
) : PanelSource {
    override val id = "now-playing"
    override val priority = Priority.NOW_PLAYING

    private lateinit var engine: PanelEngine
    private var settings = Settings()
    private val sessionManager = context.getSystemService(MediaSessionManager::class.java)

    private var controller: MediaController? = null // the attached YT Music session
    private var playing = false
    private var cover: Bitmap? = null               // the current track's art, full size
    private var coverFingerprint = 0

    // ---- PanelSource ----

    override fun start(engine: PanelEngine, settings: Settings) {
        this.engine = engine
        this.settings = settings
        try {
            // Tell us when media sessions appear or disappear, on the engine thread.
            sessionManager.addOnActiveSessionsChangedListener(sessionsListener, listenerComponent, engine.handler)
            attach(sessionManager.getActiveSessions(listenerComponent))
        } catch (e: SecurityException) {
            // Notification Access is not granted (or was just revoked).
            Log.w(TAG, "No access to media sessions: $e")
        }
    }

    override fun onSettingsChanged(settings: Settings) {
        this.settings = settings
        update() // redraw with the new size / boost / keep-while-paused setting
    }

    override fun stop() {
        sessionManager.removeOnActiveSessionsChangedListener(sessionsListener)
        engine.handler.removeCallbacks(dropStaleCover)
        detach()
    }

    // ---- Finding the YT Music session ----

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { attach(it) }

    private fun attach(sessions: List<MediaController>?) {
        val found = sessions?.firstOrNull { it.packageName == YT_MUSIC } ?: return
        if (found.sessionToken == controller?.sessionToken) return // already attached to it

        controller?.unregisterCallback(callback)
        controller = found
        Status.sessionFound.value = true
        Log.d(TAG, "Attached to YouTube Music session")

        found.registerCallback(callback, engine.handler)
        // Callbacks only fire on changes, so read the current values once now.
        callback.onMetadataChanged(found.metadata)
        callback.onPlaybackStateChanged(found.playbackState)
    }

    private fun detach() {
        controller?.unregisterCallback(callback)
        controller = null
        playing = false
        cover = null
        coverFingerprint = 0
        Status.sessionFound.value = false
        engine.clear(id)
    }

    // ---- Reacting to track and playback changes ----

    private val callback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) {
            val art = metadata?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: metadata?.getBitmap(MediaMetadata.METADATA_KEY_ART)

            if (art == null) {
                // A track change often arrives first without its picture, and the
                // picture follows a moment later. Keep the old cover briefly so the
                // panel doesn't flicker, but drop it if nothing arrives, so the
                // previous track's art never lingers on the wrong song.
                if (cover != null) {
                    engine.handler.removeCallbacks(dropStaleCover)
                    engine.handler.postDelayed(dropStaleCover, STALE_COVER_MS)
                }
                return
            }
            engine.handler.removeCallbacks(dropStaleCover)

            // The same update can arrive several times. Skip the work if the picture is the same.
            val usable = toSoftware(art)
            val fp = fingerprint(usable)
            if (cover != null && fp == coverFingerprint) return

            Log.d(TAG, "New cover: ${usable.width}x${usable.height}")
            Status.artInfo.value = "${usable.width}x${usable.height}"
            cover = usable
            coverFingerprint = fp
            update()

            // Save it at panel size for the saved-covers list and the slideshow.
            history.add(
                ArtFrame.downscale(usable, minOf(settings.width, settings.height)),
                title = metadata?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: "",
                artist = artistOf(metadata),
            )
        }

        override fun onPlaybackStateChanged(state: PlaybackState?) {
            // Buffering counts as playing, so the art doesn't drop out between tracks.
            val nowPlaying = state?.state == PlaybackState.STATE_PLAYING ||
                state?.state == PlaybackState.STATE_BUFFERING
            if (nowPlaying == playing) return // position updates etc.; nothing changed for us
            playing = nowPlaying
            update() // on resume this sends the frame immediately
        }

        override fun onSessionDestroyed() {
            Log.d(TAG, "YouTube Music session ended")
            detach()
        }
    }

    private val dropStaleCover = Runnable {
        cover = null
        coverFingerprint = 0
        update()
    }

    /** Offers the current cover to the engine, or withdraws it. */
    private fun update() {
        val c = cover
        if (c != null && (playing || settings.keepWhilePaused)) {
            val frame = ArtFrame.build(c, settings.width, settings.height, settings.saturationOrNull)
            engine.offer(id, frame)
        } else {
            engine.clear(id)
        }
    }

    /**
     * The track's artist, falling back to the album artist. YouTube's auto-generated
     * artist channels are named "Artist - Topic"; the " - Topic" part is dropped so
     * those group with the same artist's other covers.
     */
    private fun artistOf(metadata: MediaMetadata?): String {
        val raw = metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST)?.takeIf { it.isNotBlank() }
            ?: metadata?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: ""
        return raw.removeSuffix(" - Topic").trim()
    }

    // ---- Bitmap helpers ----

    /**
     * "Hardware" bitmaps live in graphics memory and can't be read pixel by pixel
     * or drawn onto a normal canvas, so copy those into ordinary memory first.
     */
    private fun toSoftware(b: Bitmap): Bitmap =
        if (b.config == Bitmap.Config.HARDWARE) b.copy(Bitmap.Config.ARGB_8888, false) else b

    /** A cheap "is this the same picture?" value: the size plus a 16x16 grid of sampled pixels. */
    private fun fingerprint(b: Bitmap): Int {
        var hash = 31 * b.width + b.height
        for (gy in 0 until 16) {
            for (gx in 0 until 16) {
                hash = 31 * hash + b.getPixel(gx * b.width / 16, gy * b.height / 16)
            }
        }
        return hash
    }

    companion object {
        private const val TAG = PanelEngine.TAG
        const val YT_MUSIC = "com.google.android.apps.youtube.music"
        const val STALE_COVER_MS = 2000L
    }
}
