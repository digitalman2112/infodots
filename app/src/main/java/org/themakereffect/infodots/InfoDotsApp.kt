package org.themakereffect.infodots

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.themakereffect.infodots.engine.PanelEngine
import org.themakereffect.infodots.history.ArtHistory
import org.themakereffect.infodots.settings.SettingsStore
import org.themakereffect.infodots.sources.HistorySource
import org.themakereffect.infodots.sources.TestPatternSource

/**
 * Created once when the app's process starts, before any screen or service.
 * Holds the pieces that must exist exactly once and outlive the settings screen.
 */
class InfoDotsApp : Application() {
    lateinit var settingsStore: SettingsStore
        private set
    lateinit var engine: PanelEngine
        private set
    lateinit var testPattern: TestPatternSource
        private set
    lateinit var history: ArtHistory
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        settingsStore = SettingsStore(this)
        history = ArtHistory(this)
        engine = PanelEngine(this)
        testPattern = TestPatternSource().also { engine.register(it) }
        // Registered here, not by the listener service, so saved covers work without Notification Access.
        engine.register(HistorySource(history))

        // Pass the saved settings to the engine now, and again whenever they change.
        scope.launch {
            settingsStore.flow.collect { engine.updateSettings(it) }
        }
    }
}
