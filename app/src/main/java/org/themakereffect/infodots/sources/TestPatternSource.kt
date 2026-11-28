package org.themakereffect.infodots.sources

import org.themakereffect.infodots.engine.PanelEngine
import org.themakereffect.infodots.engine.PanelSource
import org.themakereffect.infodots.engine.Priority
import org.themakereffect.infodots.render.TestPattern
import org.themakereffect.infodots.settings.Settings

/**
 * Shows the test pattern for a few seconds when the button is pressed.
 *
 * It has the highest priority, so it covers album art while it is up, and it is
 * registered when the app starts (not by the notification listener), so it works
 * even before Notification Access is granted.
 */
class TestPatternSource : PanelSource {
    override val id = "test-pattern"
    override val priority = Priority.TEST_PATTERN

    private var engine: PanelEngine? = null
    private var settings = Settings()

    override fun start(engine: PanelEngine, settings: Settings) {
        this.engine = engine
        this.settings = settings
    }

    override fun onSettingsChanged(settings: Settings) {
        this.settings = settings
    }

    override fun stop() {
        engine = null
    }

    /** Called from the settings screen (main thread), so hop to the engine thread first. */
    fun fire() {
        val e = engine ?: return
        e.handler.post {
            e.offer(id, TestPattern.render(settings.width, settings.height), ttlMs = SHOW_MS)
        }
    }

    companion object {
        const val SHOW_MS = 5000L
    }
}
