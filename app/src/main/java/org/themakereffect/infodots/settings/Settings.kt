package org.themakereffect.infodots.settings

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Everything the user can change on the settings screen. */
data class Settings(
    val enabled: Boolean = true,         // main switch: false = send nothing at all
    val host: String = "",               // WLED IP address or hostname
    val width: Int = 64,                 // panel width in pixels
    val height: Int = 64,                // panel height in pixels
    val boost: Boolean = true,           // apply the color boost to album art
    val saturation: Float = 1.25f,       // boost strength (1.0 = unchanged colors)
    val keepWhilePaused: Boolean = false // keep showing art when playback is paused
) {
    /** The saturation to pass to ArtFrame: null when the boost is switched off. */
    val saturationOrNull: Float? get() = if (boost) saturation else null

    companion object {
        const val MAX_DIMENSION = 1024
    }
}

// DataStore is Android's small key-value store, saved to a file in the app's private storage.
private val Context.dataStore by preferencesDataStore(name = "settings")

class SettingsStore(private val context: Context) {
    private object Keys {
        val ENABLED = booleanPreferencesKey("enabled")
        val HOST = stringPreferencesKey("host")
        val WIDTH = intPreferencesKey("width")
        val HEIGHT = intPreferencesKey("height")
        val BOOST = booleanPreferencesKey("boost")
        val SATURATION = floatPreferencesKey("saturation")
        val KEEP_WHILE_PAUSED = booleanPreferencesKey("keep_while_paused")
    }

    /** Emits the current settings, then again every time they are saved. */
    val flow: Flow<Settings> = context.dataStore.data.map { p ->
        val d = Settings() // defaults
        Settings(
            enabled = p[Keys.ENABLED] ?: d.enabled,
            host = p[Keys.HOST] ?: d.host,
            width = (p[Keys.WIDTH] ?: d.width).coerceIn(1, Settings.MAX_DIMENSION),
            height = (p[Keys.HEIGHT] ?: d.height).coerceIn(1, Settings.MAX_DIMENSION),
            boost = p[Keys.BOOST] ?: d.boost,
            saturation = p[Keys.SATURATION] ?: d.saturation,
            keepWhilePaused = p[Keys.KEEP_WHILE_PAUSED] ?: d.keepWhilePaused,
        )
    }

    suspend fun save(s: Settings) {
        context.dataStore.edit { p ->
            p[Keys.ENABLED] = s.enabled
            p[Keys.HOST] = s.host.trim()
            p[Keys.WIDTH] = s.width
            p[Keys.HEIGHT] = s.height
            p[Keys.BOOST] = s.boost
            p[Keys.SATURATION] = s.saturation
            p[Keys.KEEP_WHILE_PAUSED] = s.keepWhilePaused
        }
    }
}
