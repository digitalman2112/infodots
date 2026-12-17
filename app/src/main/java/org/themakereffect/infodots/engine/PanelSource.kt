package org.themakereffect.infodots.engine

import org.themakereffect.infodots.settings.Settings

/**
 * Something that can put a picture on the panel: now-playing art, the test
 * pattern, and later notifications, phone status, an idle clock and so on.
 *
 * A source never talks to WLED itself. It draws a panel-sized bitmap and hands
 * it to the engine with [PanelEngine.offer], or withdraws it with
 * [PanelEngine.clear]. When several sources have something to show, the engine
 * shows the one with the highest [priority].
 *
 * To add a new source: implement this interface and call engine.register(...).
 *
 * All three functions are called on the engine's background thread.
 */
interface PanelSource {
    /** Unique name, also shown on the status line. */
    val id: String

    /** Higher wins. See [Priority] for the values in use. */
    val priority: Int

    /** Called once when the source is registered. Start listening for content here. */
    fun start(engine: PanelEngine, settings: Settings)

    /**
     * Called when the user changes a setting. The engine has already thrown away
     * this source's previous offer, so re-offer here if there is still something to show.
     */
    fun onSettingsChanged(settings: Settings)

    /** Called when the source is removed. Stop listening and release everything. */
    fun stop()
}

/** Priorities, spaced out so future sources can slot in between. */
object Priority {
    const val IDLE = 0            // reserved: a clock or similar when nothing else is showing
    const val SAVED_COVERS = 50   // saved cover / slideshow, when live music takes over
    const val NOW_PLAYING = 100
    const val SAVED_COVERS_OVER_MUSIC = 150 // saved cover / slideshow, when it stays up over music
    const val NOTIFICATION = 200  // reserved: brief interruptions
    const val TEST_PATTERN = 1000
}
