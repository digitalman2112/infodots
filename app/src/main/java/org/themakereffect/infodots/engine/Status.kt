package org.themakereffect.infodots.engine

import android.graphics.Bitmap
import kotlinx.coroutines.flow.MutableStateFlow

/** What the engine last did. Shown on the settings screen. */
data class EngineStatus(
    val activeSource: String? = null, // id of the source currently on the panel, or null
    val lastSendAt: Long? = null,     // wall-clock time of the last successful send (ms)
    val frameBytes: Int = 0,          // size of the last frame sent
    val packets: Int = 0,             // number of DDP packets in the last frame
    val lastError: String? = null,    // why the last send failed, or null if it worked
)

/**
 * Live status values, written by the background parts of the app and read by the
 * settings screen. A StateFlow holds one current value and notifies observers
 * when it changes, and is safe to write from any thread.
 */
object Status {
    val engine = MutableStateFlow(EngineStatus())

    /** True while Android has our notification listener service connected. */
    val listenerConnected = MutableStateFlow(false)

    /** True while a YouTube Music media session is attached. */
    val sessionFound = MutableStateFlow(false)

    /** Size of the last cover received, e.g. "544x544", for checking art quality. */
    val artInfo = MutableStateFlow<String?>(null)

    /**
     * The frame currently on the panel, at the panel's exact resolution, or null
     * when nothing is showing. The settings screen draws it as a preview.
     * Never modified after it is published, so any thread may read it.
     */
    val panelFrame = MutableStateFlow<Bitmap?>(null)
}
