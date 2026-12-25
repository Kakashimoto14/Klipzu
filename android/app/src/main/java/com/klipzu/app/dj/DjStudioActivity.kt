package com.klipzu.app.dj

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.audio.AudioFocusRequestCompat
import androidx.media3.common.audio.AudioManagerCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import com.klipzu.app.R
import com.klipzu.app.data.ThemeMode
import com.klipzu.app.library.LocalMedia
import com.klipzu.app.library.MediaRepo
import com.klipzu.app.music.MusicPlayer
import com.klipzu.app.playback.ScreenPlaybackService
import com.klipzu.app.ui.theme.KlipzuTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Klipzu DJ Party Studio. The console itself is [DjMixer] (sound) and [DjConsole] (screen); this ties them to
 * the phone: sound focus, calls, the notification, permissions and picking files.
 */
@OptIn(UnstableApi::class)
class DjStudioActivity : ComponentActivity() {
    private lateinit var mixer: DjMixer
    private lateinit var online: DjOnline
    private var session: MediaSession? = null

    private val audioManager by lazy { getSystemService(AudioManager::class.java) }
    private var hasFocus = false
    /** Decks a phone call (or another short interruption) paused, to start again after it. */
    private val interrupted = mutableListOf<Deck>()
    private val focusRequest by lazy {
        AudioFocusRequestCompat.Builder(AudioManagerCompat.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build())
            .setOnAudioFocusChangeListener(::onFocusChange)
            .build()
    }

    private var stage by mutableStateOf(false)
    private var leaving by mutableStateOf(false)
    private var library by mutableStateOf<List<LocalMedia>>(emptyList())

    /** The open song picker: for a deck, or for Up next when [deck] is null. */
    private class Picking(val deck: Deck?)
    private var picking by mutableStateOf<Picking?>(null)

    private val askMic = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted[Manifest.permission.RECORD_AUDIO] == true || has(Manifest.permission.RECORD_AUDIO)) startMic() else say(R.string.dj_mic_permission)
    }
    private val askMusic = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { scanLibrary() }
    private val browse = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val target = picking ?: return@registerForActivityResult
        if (uri == null) return@registerForActivityResult
        runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        val track = DjTrack(uri, nameOf(uri), null, contentResolver.getType(uri)?.startsWith("video/", true) == true)
        if (target.deck != null) { mixer.load(target.deck, track); picking = null } else mixer.queue += track
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Dark behind both system bars whatever the theme, so their icons must be light.
        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT).let { enableEdgeToEdge(it, it) }

        runCatching { if (MusicPlayer.state.value.isPlaying) MusicPlayer.toggle() }

        mixer = DjMixer(this, lifecycleScope, ::requestFocus) { Toast.makeText(this, getString(R.string.dj_cant_play, it.title), Toast.LENGTH_LONG).show() }
        online = DjOnline(this, mixer, lifecycleScope)
        com.klipzu.app.engine.Engine.warmUpSongs()
        session = MediaSession.Builder(this, mixer.a.player).setId("dj-studio")
            .setSessionActivity(
                PendingIntent.getActivity(
                    this, 8, Intent(this, DjStudioActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            )
            .build().also { ScreenPlaybackService.attach(this, it) }
        mixer.pads.warmup(lifecycleScope)
        mixer.mic.startMonitoringDevices()

        intent.data?.let { uri ->
            val mime = intent.getStringExtra(EXTRA_MIME) ?: contentResolver.getType(uri) ?: "audio/*"
            mixer.load(mixer.a, DjTrack(uri, intent.getStringExtra(EXTRA_TITLE) ?: nameOf(uri), null, mime.startsWith("video/", true)))
        }
        scanLibrary()

        lifecycleScope.launch {
            while (true) {
                mixer.tick()
                // The notification controls the deck you hear.
                session?.let { s -> mixer.leading().player.let { if (s.player !== it) s.player = it } }
                delay(50)
            }
        }

        setContent { KlipzuTheme(ThemeMode.DARK, dynamic = false) { Screen() } }
    }

    @Composable
    private fun Screen() {
        val playing = mixer.a.isPlaying || mixer.b.isPlaying
        BackHandler(stage || playing || mixer.recording) { if (stage) stage = false else leaving = true }
        if (stage) PartyStage(mixer) { stage = false }
        else DjConsole(
            mixer, online,
            DjActions(
                back = { if (playing || mixer.recording) leaving = true else finish() },
                pick = { picking = Picking(it) },
                addToQueue = { picking = Picking(null) },
                toggleMic = ::toggleMic,
                toggleRecord = ::toggleRecord,
                say = ::say,
            ),
        ) { stage = true }

        picking?.let { p ->
            DjSongPicker(
                deck = p.deck, queued = mixer.queue, library = library,
                canSeeAll = { MediaRepo.canReadAll(this, kind(it)) },
                onAllow = { askMusic.launch(MediaRepo.permissionsFor(setOf(kind(it)))) },
                onBrowse = { browse.launch(arrayOf("audio/*", "video/*")) },
                onPick = { m ->
                    val track = DjTrack(m)
                    if (p.deck != null) { mixer.load(p.deck, track); picking = null }
                    else if (!mixer.queue.removeAll { it.uri == m.uri }) mixer.queue += track
                },
                online = online,
                onPickOnline = { song, video ->
                    val failed = { why: String -> Toast.makeText(this, "${song.title}: $why", Toast.LENGTH_LONG).show() }
                    if (p.deck != null) { online.load(p.deck, song, video, failed); picking = null } else online.toggleNext(song, video, failed)
                },
                onDismiss = { picking = null },
            )
        }
        if (leaving) AlertDialog(
            onDismissRequest = { leaving = false },
            title = { Text(stringResource(R.string.dj_leave_title)) },
            text = { Text(stringResource(if (mixer.recording) R.string.dj_leave_text_rec else R.string.dj_leave_text)) },
            confirmButton = { TextButton({ mixer.stopRecording(); finish() }) { Text(stringResource(R.string.dj_leave_stop)) } },
            dismissButton = { TextButton({ leaving = false }) { Text(stringResource(R.string.dj_leave_stay)) } },
        )
    }

    private fun kind(video: Boolean) = if (video) LocalMedia.Kind.VIDEO else LocalMedia.Kind.AUDIO

    private fun say(text: Int) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    private fun has(permission: String) = ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun nameOf(uri: Uri): String = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull()?.substringBeforeLast('.')?.ifBlank { null } ?: getString(R.string.dj_local_track)

    private fun scanLibrary() {
        lifecycleScope.launch {
            val kinds = setOf(LocalMedia.Kind.AUDIO, LocalMedia.Kind.VIDEO)
            val klipzu = runCatching { MediaRepo.scan(applicationContext, kinds, klipzuOnly = true) }.getOrDefault(emptyList())
            val all = runCatching { MediaRepo.scan(applicationContext, kinds, klipzuOnly = false) }.getOrDefault(emptyList())
            library = (klipzu + all).distinctBy { it.uri }
            mixer.library = library
        }
    }

    private fun toggleMic() {
        if (mixer.mic.active.value) { mixer.mic.stopMic(); return }
        val needed = buildList {
            if (!has(Manifest.permission.RECORD_AUDIO)) add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 31 && !has(Manifest.permission.BLUETOOTH_CONNECT)) add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        // Only the microphone is needed; without Bluetooth permission the phone's own mic still works.
        if (Manifest.permission.RECORD_AUDIO in needed) askMic.launch(needed.toTypedArray()) else startMic()
    }

    private fun startMic() {
        mixer.mic.refreshDevices()
        if (!requestFocus() || !mixer.mic.startMic()) say(R.string.dj_mic_failed)
    }

    private fun toggleRecord() {
        if (mixer.recording) { mixer.stopRecording(); return }
        val app = applicationContext
        mixer.startRecording { saved -> Toast.makeText(app, if (saved != null) R.string.dj_record_saved else R.string.dj_record_failed, Toast.LENGTH_LONG).show() }
    }

    /** Asks other apps to stop their sound. False if they can't now (a call is going on). */
    private fun requestFocus(): Boolean {
        if (!hasFocus) {
            hasFocus = AudioManagerCompat.requestAudioFocus(audioManager, focusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
        return hasFocus
    }

    private fun onFocusChange(change: Int) {
        when (change) {
            AudioManager.AUDIOFOCUS_GAIN -> {
                hasFocus = true
                interrupted.toList().also { interrupted.clear() }.forEach { it.player.play() }
            }
            AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                hasFocus = false
                interrupted.clear()
                if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) interrupted += mixer.decks.filter { it.player.playWhenReady }
                mixer.decks.forEach { it.player.pause() }
                mixer.mic.stopMic()
            }
            // For a short beep (AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) Android turns us down by itself.
        }
    }

    /** The decks may go on playing, but never leave a live microphone behind. */
    override fun onStop() {
        super.onStop()
        mixer.mic.stopMic()
    }

    override fun onDestroy() {
        AudioManagerCompat.abandonAudioFocusRequest(audioManager, focusRequest)
        session?.let { ScreenPlaybackService.detach(it); it.release() }
        session = null
        mixer.release()
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_MIME = "mime"
        private const val EXTRA_TITLE = "title"

        fun start(context: Context, uri: Uri? = null, mime: String? = null, title: String? = null) {
            val intent = Intent(context, DjStudioActivity::class.java).apply {
                if (uri != null) {
                    data = uri
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                if (!mime.isNullOrBlank()) putExtra(EXTRA_MIME, mime)
                if (!title.isNullOrBlank()) putExtra(EXTRA_TITLE, title)
                if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }
}
