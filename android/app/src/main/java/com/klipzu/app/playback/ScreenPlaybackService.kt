package com.klipzu.app.playback

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.klipzu.app.R

/**
 * Keeps sound from a screen (Watch in audio-only, DJ Studio) alive when you leave it or lock the
 * phone, with the usual notification and lock screen controls. The screen owns the player and its
 * session; this service only holds on to the session while the screen exists.
 */
@OptIn(UnstableApi::class)
class ScreenPlaybackService : MediaSessionService() {
    companion object {
        private const val NOTIFICATION_ID = 1002 // MusicService uses Media3's own 1001
        private val attached = LinkedHashSet<MediaSession>()
        private var running: ScreenPlaybackService? = null

        /** Call on the main thread while the screen is visible. */
        fun attach(context: Context, session: MediaSession) {
            attached += session
            val service = running
            if (service != null) service.addSession(session)
            else runCatching { context.startService(Intent(context, ScreenPlaybackService::class.java)) }
                .onFailure { Log.w("KlipzuPlayback", "background playback isn't available", it) }
        }

        /** Call before releasing [session]. */
        fun detach(session: MediaSession) {
            attached -= session
            running?.run {
                if (isSessionAdded(session)) removeSession(session)
                if (attached.isEmpty()) stopSelf()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this).setNotificationId(NOTIFICATION_ID).build()
                .apply { setSmallIcon(R.drawable.ic_stat_klipzu) }
        )
        running = this
        attached.forEach(::addSession)
        // The screen closed before the service got to start.
        if (attached.isEmpty()) stopSelf()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = attached.lastOrNull()

    override fun onDestroy() {
        running = null
        super.onDestroy()
    }
}
