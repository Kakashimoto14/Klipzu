package com.klipzu.app.dj

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.SystemClock
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.audio.AudioFocusRequestCompat
import androidx.media3.common.audio.AudioManagerCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import com.klipzu.app.R
import com.klipzu.app.playback.ScreenPlaybackService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The DJ at work. It belongs to the app and not to its screen, so the party goes on while you use the rest of
 * Klipzu. Main thread only.
 */
@OptIn(UnstableApi::class)
class DjSession private constructor(context: Context) {
    private val app = context.applicationContext
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    val mixer = DjMixer(app, scope, ::requestFocus) { Toast.makeText(app, app.getString(R.string.dj_cant_play, it.title), Toast.LENGTH_LONG).show() }
    val online = DjOnline(app, mixer, scope)
    private val session = MediaSession.Builder(app, mixer.a.player).setId("dj-studio").setSessionActivity(
        PendingIntent.getActivity(
            app, 8, Intent(app, DjStudioActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    ).build()

    /** Whether DJ Studio itself is on the screen, or under something that is. */
    internal var screens = 0
    private var idleSince = 0L
    /** Sounds that are being brought in for the pads. */
    internal var bringing by mutableStateOf(0)

    private val audioManager = app.getSystemService(AudioManager::class.java)
    private var hasFocus = false
    /** Decks a phone call (or another short interruption) paused, to start again after it. */
    private val interrupted = mutableListOf<Deck>()
    private val focusRequest by lazy {
        AudioFocusRequestCompat.Builder(AudioManagerCompat.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build())
            .setOnAudioFocusChangeListener(::onFocusChange)
            .build()
    }
    /** Bluetooth earbuds / wired headset disconnected: pause decks, pads, and mic cleanly so phone speaker never blasts. */
    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                mixer.pads.stopAll()
                mixer.decks.forEach { it.player.pause() }
                mixer.mic.stopMic()
            }
        }
    }
    private var noisyRegistered = false

    val playing get() = mixer.a.isPlaying || mixer.b.isPlaying
    /** Something would be lost by stopping now. */
    val busy get() = playing || online.starting || online.waiting || mixer.recording || mixer.pads.anyOn

    init {
        ScreenPlaybackService.attach(app, session)
        runCatching {
            ContextCompat.registerReceiver(app, noisyReceiver, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED)
            noisyRegistered = true
        }
        mixer.pads.warmup(scope)
        mixer.mic.startMonitoringDevices()
        online.prepare(Moods.map { it.words })
        scope.launch {
            while (true) {
                mixer.tick()
                // The notification controls the deck you hear.
                mixer.leading().player.let { if (session.player !== it) session.player = it }
                val now = SystemClock.elapsedRealtime()
                if (busy || screens > 0) idleSince = now else if (now - idleSince > IDLE_MS) { close(); break }
                delay(50)
            }
        }
    }

    /** Asks other apps to stop their sound. False if they can't now (a call is going on). */
    fun requestFocus(): Boolean {
        if (!hasFocus) hasFocus = AudioManagerCompat.requestAudioFocus(audioManager, focusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        return hasFocus
    }

    private fun onFocusChange(change: Int) {
        when (change) {
            AudioManager.AUDIOFOCUS_GAIN -> {
                hasFocus = true
                mixer.focusDuck = 1f
                interrupted.toList().also { interrupted.clear() }.forEach { it.player.play() }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                mixer.focusDuck = 0.25f
            }
            AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                mixer.pads.stopAll()
                hasFocus = false
                mixer.focusDuck = 1f
                interrupted.clear()
                if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) interrupted += mixer.decks.filter { it.player.playWhenReady }
                mixer.decks.forEach { it.player.pause() }
                mixer.mic.stopMic()
            }
        }
    }

    /** Stops the music. A recording is still saved. */
    fun close() {
        if (current !== this) return
        current = null
        if (noisyRegistered) {
            runCatching { app.unregisterReceiver(noisyReceiver) }
            noisyRegistered = false
        }
        AudioManagerCompat.abandonAudioFocusRequest(audioManager, focusRequest)
        ScreenPlaybackService.detach(session)
        session.release()
        mixer.release()
        scope.cancel()
    }

    companion object {
        private const val IDLE_MS = 10 * 60_000L

        /** The DJ that is at work, if any. */
        var current by mutableStateOf<DjSession?>(null)
            private set

        fun open(context: Context): DjSession = current ?: DjSession(context).also { current = it }
    }
}
