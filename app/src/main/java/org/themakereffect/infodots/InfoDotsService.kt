package org.themakereffect.infodots

import android.content.ComponentName
import android.service.notification.NotificationListenerService
import org.themakereffect.infodots.engine.Status
import org.themakereffect.infodots.sources.NowPlayingSource

/**
 * The service Android connects to once the user grants Notification Access.
 *
 * It matters for two reasons:
 *  1. Holding Notification Access is what allows the app to read other apps'
 *     media sessions (see NowPlayingSource).
 *  2. Android keeps a connected listener service alive in the background, which
 *     keeps the whole app (and its keepalive timer) running while the screen is off.
 *
 * In v1 it does not look at notifications themselves. A future notifications
 * source would override onNotificationPosted() here and register itself with
 * the engine the same way NowPlayingSource does.
 */
class InfoDotsService : NotificationListenerService() {
    private var nowPlaying: NowPlayingSource? = null

    override fun onListenerConnected() {
        val app = application as InfoDotsApp
        val source = NowPlayingSource(
            applicationContext,
            ComponentName(this, InfoDotsService::class.java),
            app.history,
        )
        nowPlaying = source
        app.engine.register(source)
        Status.listenerConnected.value = true
    }

    override fun onListenerDisconnected() {
        val app = application as InfoDotsApp
        nowPlaying?.let { app.engine.unregister(it.id) }
        nowPlaying = null
        Status.listenerConnected.value = false
    }
}
