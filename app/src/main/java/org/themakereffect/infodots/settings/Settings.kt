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

/** What the panel shows apart from live music. */
enum class ShowMode {
    NOW_PLAYING, // only the live YouTube Music cover; nothing when music isn't playing
    ONE,         // one saved cover, chosen by tapping it
    SLIDESHOW,   // cycle through the saved covers
}

/** Everything the user can change on the settings screen. */
data class Settings(
    val enabled: Boolean = true,         // main switch: false = send nothing at all
    val host: String = "",               // WLED IP address or hostname
    val width: Int = 64,                 // panel width in pixels
    val height: Int = 64,                // panel height in pixels
    val resendMs: Int = 500,             // how often the current frame is resent (WLED drops out if packets stop)
    val boost: Boolean = true,           // apply the color boost to album art
    val saturation: Float = 1.25f,       // boost strength (1.0 = unchanged colors)
    val keepWhilePaused: Boolean = false,// keep showing art when playback is paused
    val showMode: ShowMode = ShowMode.NOW_PLAYING,
    val pinnedId: String = "",           // the saved cover shown in ShowMode.ONE
    val slideSeconds: Int = 10,          // slideshow: seconds per cover
    val shuffle: Boolean = false,        // slideshow: random order instead of newest-to-oldest
    val slideArtist: String = "",        // slideshow: only this artist's covers ("" = all artists)
    val musicTakesOver: Boolean = true,  // live music replaces the saved cover / slideshow while it plays
    val groupByArtist: Boolean = false,  // saved covers listed (and slideshow played) by artist instead of newest first
) {
    /** The saturation to pass to ArtFrame: null when the boost is switched off. */
    val saturationOrNull: Float? get() = if (boost) saturation else null

    companion object {
        const val MAX_DIMENSION = 1024
        val RESEND_RANGE = 250..2000
        val SLIDE_RANGE = 3..120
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
        val RESEND_MS = intPreferencesKey("resend_ms")
        val BOOST = booleanPreferencesKey("boost")
        val SATURATION = floatPreferencesKey("saturation")
        val KEEP_WHILE_PAUSED = booleanPreferencesKey("keep_while_paused")
        val SHOW_MODE = stringPreferencesKey("show_mode")
        val PINNED_ID = stringPreferencesKey("pinned_id")
        val SLIDE_SECONDS = intPreferencesKey("slide_seconds")
        val SHUFFLE = booleanPreferencesKey("shuffle")
        val SLIDE_ARTIST = stringPreferencesKey("slide_artist")
        val MUSIC_TAKES_OVER = booleanPreferencesKey("music_takes_over")
        val GROUP_BY_ARTIST = booleanPreferencesKey("group_by_artist")
    }

    /** Emits the current settings, then again every time they are saved. */
    val flow: Flow<Settings> = context.dataStore.data.map { p ->
        val d = Settings() // defaults
        Settings(
            enabled = p[Keys.ENABLED] ?: d.enabled,
            host = p[Keys.HOST] ?: d.host,
            width = (p[Keys.WIDTH] ?: d.width).coerceIn(1, Settings.MAX_DIMENSION),
            height = (p[Keys.HEIGHT] ?: d.height).coerceIn(1, Settings.MAX_DIMENSION),
            resendMs = (p[Keys.RESEND_MS] ?: d.resendMs).coerceIn(Settings.RESEND_RANGE),
            boost = p[Keys.BOOST] ?: d.boost,
            saturation = p[Keys.SATURATION] ?: d.saturation,
            keepWhilePaused = p[Keys.KEEP_WHILE_PAUSED] ?: d.keepWhilePaused,
            showMode = p[Keys.SHOW_MODE]?.let { runCatching { ShowMode.valueOf(it) }.getOrNull() } ?: d.showMode,
            pinnedId = p[Keys.PINNED_ID] ?: d.pinnedId,
            slideSeconds = (p[Keys.SLIDE_SECONDS] ?: d.slideSeconds).coerceIn(Settings.SLIDE_RANGE),
            shuffle = p[Keys.SHUFFLE] ?: d.shuffle,
            slideArtist = p[Keys.SLIDE_ARTIST] ?: d.slideArtist,
            musicTakesOver = p[Keys.MUSIC_TAKES_OVER] ?: d.musicTakesOver,
            groupByArtist = p[Keys.GROUP_BY_ARTIST] ?: d.groupByArtist,
        )
    }

    suspend fun save(s: Settings) {
        context.dataStore.edit { p ->
            p[Keys.ENABLED] = s.enabled
            p[Keys.HOST] = s.host.trim()
            p[Keys.WIDTH] = s.width
            p[Keys.HEIGHT] = s.height
            p[Keys.RESEND_MS] = s.resendMs
            p[Keys.BOOST] = s.boost
            p[Keys.SATURATION] = s.saturation
            p[Keys.KEEP_WHILE_PAUSED] = s.keepWhilePaused
            p[Keys.SHOW_MODE] = s.showMode.name
            p[Keys.PINNED_ID] = s.pinnedId
            p[Keys.SLIDE_SECONDS] = s.slideSeconds
            p[Keys.SHUFFLE] = s.shuffle
            p[Keys.SLIDE_ARTIST] = s.slideArtist
            p[Keys.MUSIC_TAKES_OVER] = s.musicTakesOver
            p[Keys.GROUP_BY_ARTIST] = s.groupByArtist
        }
    }
}
