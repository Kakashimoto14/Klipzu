package com.klipzu.app.dj

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BluetoothAudio
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Loop
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Speaker
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.audio.AudioFocusRequestCompat
import androidx.media3.common.audio.AudioManagerCompat
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.DefaultAudioTrackBufferSizeProvider
import androidx.media3.session.MediaSession
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.klipzu.app.R
import com.klipzu.app.library.LocalMedia
import com.klipzu.app.library.MediaRepo
import com.klipzu.app.music.MusicPlayer
import com.klipzu.app.playback.ScreenPlaybackService
import com.klipzu.app.ui.Format
import com.klipzu.app.ui.theme.KlipzuTheme
import com.klipzu.app.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.cos
import kotlin.math.sin

/**
 * Klipzu DJ Party Studio (Pro Low-Latency Edition):
 * - Dual independent decks (Deck A & Deck B) supporting BOTH Audio AND Video tracks!
 * - Zero-latency in-process PCM [DjAudioProcessor] (3-Band Isolator EQ + Instant Kills, Resonant LPF/HPF
 *   Filter Sweep, Sub-Bass Boost, 3D Stereo Widener, Tempo-Synced Club Echo, Jet Flanger, Schroeder Reverb).
 * - Pre-warmed [SoundPool] [PartySfxBoard] (<15ms instant polyphonic party SFX pads!).
 * - Low-latency Live Party Mic with Bluetooth/EarPods/Wired/USB input selector + Echo + Auto-Ducking.
 * - Full responsive 2-pane Landscape Pro Controller layout + Portrait vertical layout + Fullscreen Party TV.
 */
@OptIn(UnstableApi::class)
class DjStudioActivity : ComponentActivity() {

    private class DeckState(val id: String, val accent: Color) {
        var uri by mutableStateOf<Uri?>(null)
        var title by mutableStateOf<String?>(null)
        var isVideo by mutableStateOf(false)
        var isPlaying by mutableStateOf(false)
        var posMs by mutableLongStateOf(0L)
        var durMs by mutableLongStateOf(0L)
        var volume by mutableFloatStateOf(1f)
        var speed by mutableFloatStateOf(1f)
        var loopSec by mutableIntStateOf(0) // 0 = off, 2/4/8s
        var loopAnchorMs by mutableLongStateOf(0L)
        var bpm by mutableIntStateOf(124)
        var jogAngle by mutableFloatStateOf(0f)
        val hotCues = mutableStateListOf<Long?>(null, null, null, null)
        val tapHistory = mutableListOf<Long>()
    }

    private enum class ConsoleTab(@StringRes val label: Int) {
        FX(R.string.dj_tab_fx),
        SFX(R.string.dj_tab_pads),
        MIC(R.string.dj_tab_mic),
    }

    private lateinit var playerA: ExoPlayer
    private lateinit var playerB: ExoPlayer
    private lateinit var sfxBoard: PartySfxBoard
    private lateinit var micRouter: PartyMicRouter
    private var session: MediaSession? = null

    private val audioManager by lazy { getSystemService(AudioManager::class.java) }
    private var hasFocus = false
    /** Decks a phone call (or another short interruption) paused, to start again after it. */
    private val interrupted = mutableListOf<ExoPlayer>()
    private val focusRequest by lazy {
        AudioFocusRequestCompat.Builder(AudioManagerCompat.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build())
            .setOnAudioFocusChangeListener(::onFocusChange)
            .build()
    }

    private val liveFxParams = AtomicReference(DjFxParams())

    private val deckA = DeckState("A", Color(0xFF00E5FF))
    private val deckB = DeckState("B", Color(0xFFB2FF59))

    private var crossfader by mutableFloatStateOf(0f) // 0f = A, 1f = B
    private var autoMixJob: Job? = null
    private var autoMixing by mutableStateOf(false)
    private var fullscreenStage by mutableStateOf(false)
    private var activeTab by mutableStateOf(ConsoleTab.FX)

    // Master real-time DSP state
    private var fxPreset by mutableStateOf("Club")
    private var bassStrength by mutableFloatStateOf(0.35f)
    private var virtualizerStrength by mutableFloatStateOf(0.25f)
    private var filterSweep by mutableFloatStateOf(0f) // -1 = LPF, 0 = off, +1 = HPF
    private var echoWet by mutableFloatStateOf(0f)
    private var flangerWet by mutableFloatStateOf(0f)
    private var reverbWet by mutableFloatStateOf(0.12f)
    private var eqLow by mutableFloatStateOf(0.2f)
    private var eqMid by mutableFloatStateOf(0f)
    private var eqHigh by mutableFloatStateOf(0.15f)
    private var killLow by mutableStateOf(false)
    private var killMid by mutableStateOf(false)
    private var killHigh by mutableStateOf(false)

    // Party pads & mic mixer state
    private var sfxVolume by mutableFloatStateOf(0.92f)
    private var lastTriggeredPad by mutableStateOf<PartySfxBoard.Pad?>(null)
    private var micGain by mutableFloatStateOf(1.4f)
    private var micEcho by mutableFloatStateOf(0.25f)
    private var autoDuck by mutableStateOf(true)

    // Track picker sheet state
    private var pickerForDeck by mutableStateOf<DeckState?>(null)
    private var libraryItems by mutableStateOf<List<LocalMedia>>(emptyList())

    @OptIn(UnstableApi::class)
    private fun buildLowLatencyDeckPlayer(): ExoPlayer {
        val attrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        // Tight 40–80ms PCM AudioTrack buffer + in-process DjAudioProcessor = instant FX response!
        val renderersFactory = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): AudioSink {
                val bufProvider = DefaultAudioTrackBufferSizeProvider.Builder()
                    .setMinPcmBufferDurationUs(40_000)
                    .setMaxPcmBufferDurationUs(80_000)
                    .setPcmBufferMultiplicationFactor(1)
                    .build()
                return DefaultAudioSink.Builder(context)
                    .setAudioProcessors(arrayOf<AudioProcessor>(DjAudioProcessor { liveFxParams.get() }))
                    .setAudioTrackBufferSizeProvider(bufProvider)
                    .build()
            }
        }
        return ExoPlayer.Builder(this, renderersFactory)
            // Two players asking for audio focus would pause each other, so the screen asks for both (see requestFocus).
            .setAudioAttributes(attrs, false)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
    }

    @OptIn(UnstableApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Dark behind both system bars whatever the theme, so their icons must be light.
        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT).let { enableEdgeToEdge(it, it) }

        // Pause background music service ONLY if it is currently playing!
        runCatching {
            if (MusicPlayer.state.value.isPlaying) MusicPlayer.toggle()
        }

        pushFxParams()
        playerA = buildLowLatencyDeckPlayer()
        playerB = buildLowLatencyDeckPlayer()
        wirePlayerListener(playerA, deckA)
        wirePlayerListener(playerB, deckB)
        session = MediaSession.Builder(this, playerA).setId("dj-studio")
            .setSessionActivity(
                PendingIntent.getActivity(
                    this, 8, Intent(this, DjStudioActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            )
            .build().also { ScreenPlaybackService.attach(this, it) }

        // Pre-warm SoundPool SFX pads immediately so every pad tap is <15ms!
        sfxBoard = PartySfxBoard(this)
        sfxBoard.warmup(lifecycleScope)

        micRouter = PartyMicRouter(this, lifecycleScope)
        micRouter.startMonitoringDevices()

        intent.data?.let { initialUri ->
            val mime = intent.getStringExtra(EXTRA_MIME) ?: contentResolver.getType(initialUri) ?: "audio/*"
            val title = intent.getStringExtra(EXTRA_TITLE) ?: "Track A"
            loadDeck(deckA, initialUri, title, mime.startsWith("video/", ignoreCase = true))
        }

        lifecycleScope.launch {
            libraryItems = withContext(Dispatchers.IO) {
                val kinds = setOf(LocalMedia.Kind.AUDIO, LocalMedia.Kind.VIDEO)
                val klipzu = runCatching { MediaRepo.scan(applicationContext, kinds, klipzuOnly = true) }.getOrDefault(emptyList())
                val all = runCatching { MediaRepo.scan(applicationContext, kinds, klipzuOnly = false) }.getOrDefault(emptyList())
                (klipzu + all).distinctBy { it.uri }
            }
        }

        // Smooth 50ms position, loop, jog-wheel, and auto-ducking ticker
        lifecycleScope.launch {
            while (true) {
                tickDeck(playerA, deckA)
                tickDeck(playerB, deckB)
                applyMixVolumes()
                updateSessionPlayer()
                delay(50)
            }
        }

        setContent {
            KlipzuTheme(com.klipzu.app.data.ThemeMode.DARK, dynamic = false) {
                DjConsoleScreen()
            }
        }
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
                interrupted.toList().also { interrupted.clear() }.forEach { it.play() }
            }
            AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                hasFocus = false
                interrupted.clear()
                if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                    interrupted += listOf(playerA, playerB).filter { it.playWhenReady }
                }
                playerA.pause()
                playerB.pause()
                micRouter.stopMic()
            }
            // For a short beep (AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) Android turns us down by itself.
        }
    }

    private fun startMic(): Boolean = requestFocus() && micRouter.startMic()

    /** The notification controls the deck you hear: the playing one, or the one the crossfader favours. */
    private fun updateSessionPlayer() {
        val s = session ?: return
        val favoured = if (crossfader <= 0.5f) playerA else playerB
        val other = if (favoured === playerA) playerB else playerA
        val shown = if (!favoured.isPlaying && other.isPlaying) other else favoured
        if (s.player !== shown) s.player = shown
    }

    private fun wirePlayerListener(player: ExoPlayer, deck: DeckState) {
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                deck.isPlaying = isPlaying
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (playWhenReady && !requestFocus()) player.pause()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                val d = player.duration
                if (d > 0L) deck.durMs = d
            }
        })
    }

    private fun playerFor(deck: DeckState): ExoPlayer = if (deck === deckA) playerA else playerB

    private fun loadDeck(deck: DeckState, uri: Uri, title: String, isVideo: Boolean) {
        deck.uri = uri
        deck.title = title
        deck.isVideo = isVideo
        deck.loopSec = 0
        for (i in deck.hotCues.indices) deck.hotCues[i] = null
        val p = playerFor(deck)
        p.setMediaItem(
            MediaItem.Builder().setUri(uri)
                .setMediaMetadata(MediaMetadata.Builder().setTitle(title).setArtist("DJ Studio · Deck ${deck.id}").build())
                .build()
        )
        p.setPlaybackSpeed(deck.speed)
        p.prepare()
        applyMixVolumes()
    }

    private fun tickDeck(player: ExoPlayer, deck: DeckState) {
        val pos = player.currentPosition.coerceAtLeast(0L)
        deck.posMs = pos
        val dur = player.duration.coerceAtLeast(0L)
        if (dur > 0L) deck.durMs = dur
        if (deck.isPlaying) {
            deck.jogAngle = (deck.jogAngle + 5.5f * deck.speed) % 360f
            if (deck.loopSec > 0) {
                val loopLenMs = deck.loopSec * 1000L
                if (pos >= deck.loopAnchorMs + loopLenMs || pos < deck.loopAnchorMs) {
                    player.seekTo(deck.loopAnchorMs)
                }
            }
        }
    }

    private fun applyMixVolumes() {
        val (gainA, gainB) = DjMath.equalPowerGains(crossfader)
        val duckFactor = if (autoDuck && micRouter.active.value && micRouter.speaking.value) 0.30f else 1f
        playerA.volume = (deckA.volume * gainA * duckFactor).coerceIn(0f, 1f)
        playerB.volume = (deckB.volume * gainB * duckFactor).coerceIn(0f, 1f)
    }

    /** Atomically publishes new DSP parameters; picked up on the very next audio render frame! */
    private fun pushFxParams() {
        val activeBpm = if (crossfader <= 0.5f) deckA.bpm else deckB.bpm
        liveFxParams.set(
            DjFxParams(
                low = eqLow,
                mid = eqMid,
                high = eqHigh,
                killLow = killLow,
                killMid = killMid,
                killHigh = killHigh,
                bassBoost = bassStrength,
                spatialWidth = virtualizerStrength,
                filterSweep = filterSweep,
                echoWet = echoWet,
                flangerWet = flangerWet,
                reverbWet = reverbWet,
                bpm = activeBpm,
            )
        )
    }

    private fun applyPreset(name: String) {
        fxPreset = name
        killLow = false; killMid = false; killHigh = false; filterSweep = 0f
        when (name) {
            "Flat" -> { bassStrength = 0f; virtualizerStrength = 0f; eqLow = 0f; eqMid = 0f; eqHigh = 0f; echoWet = 0f; flangerWet = 0f; reverbWet = 0f }
            "Club" -> { bassStrength = 0.45f; virtualizerStrength = 0.30f; eqLow = 0.30f; eqMid = 0.05f; eqHigh = 0.25f; echoWet = 0f; flangerWet = 0f; reverbWet = 0.14f }
            "Bass Drop" -> { bassStrength = 0.90f; virtualizerStrength = 0.25f; eqLow = 0.70f; eqMid = -0.10f; eqHigh = 0.15f; echoWet = 0f; flangerWet = 0f; reverbWet = 0.08f }
            "Echo Dub" -> { bassStrength = 0.40f; virtualizerStrength = 0.45f; eqLow = 0.25f; eqMid = 0.10f; eqHigh = 0.20f; echoWet = 0.42f; flangerWet = 0f; reverbWet = 0.28f }
            "Party 3D" -> { bassStrength = 0.60f; virtualizerStrength = 0.85f; eqLow = 0.35f; eqMid = 0.15f; eqHigh = 0.35f; echoWet = 0.15f; flangerWet = 0f; reverbWet = 0.34f }
            "Vocal" -> { bassStrength = 0.15f; virtualizerStrength = 0.20f; eqLow = -0.20f; eqMid = 0.65f; eqHigh = 0.35f; echoWet = 0.10f; flangerWet = 0f; reverbWet = 0.18f }
        }
        pushFxParams()
    }

    private fun triggerAutoMix() {
        autoMixJob?.cancel()
        val target = if (crossfader < 0.5f) 1f else 0f
        val start = crossfader
        val destDeck = if (target > 0.5f) deckB else deckA
        val destPlayer = playerFor(destDeck)
        if (destDeck.uri != null && !destPlayer.isPlaying) destPlayer.play()

        autoMixing = true
        autoMixJob = lifecycleScope.launch {
            val steps = 60
            for (i in 1..steps) {
                val frac = i.toFloat() / steps
                crossfader = start + (target - start) * frac
                applyMixVolumes()
                delay(65)
            }
            crossfader = target
            autoMixing = false
        }
    }

    /** The decks may go on playing, but never leave a live microphone behind. */
    override fun onStop() {
        super.onStop()
        micRouter.stopMic()
    }

    override fun onDestroy() {
        autoMixJob?.cancel()
        micRouter.stopMonitoringDevices()
        AudioManagerCompat.abandonAudioFocusRequest(audioManager, focusRequest)
        session?.let { ScreenPlaybackService.detach(it); it.release() }
        session = null
        sfxBoard.release()
        playerA.release()
        playerB.release()
        super.onDestroy()
    }

    @OptIn(UnstableApi::class)
    @kotlin.OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun DjConsoleScreen() {
        val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
        val inputs by micRouter.inputs.collectAsState()
        val outputs by micRouter.outputs.collectAsState()
        val selectedInputId by micRouter.selectedInputId.collectAsState()
        val micActive by micRouter.active.collectAsState()
        val micLevel by micRouter.micLevel.collectAsState()
        val speaking by micRouter.speaking.collectAsState()

        val micPermLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions()
        ) { granted ->
            if (granted[Manifest.permission.RECORD_AUDIO] == true) {
                micRouter.refreshDevices()
                if (!startMic()) {
                    Toast.makeText(this, getString(R.string.dj_mic_failed), Toast.LENGTH_SHORT).show()
                }
            } else {
                Toast.makeText(this, getString(R.string.dj_mic_permission), Toast.LENGTH_SHORT).show()
            }
        }

        val docPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            val targetDeck = pickerForDeck
            pickerForDeck = null
            if (uri != null && targetDeck != null) {
                runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                val mime = contentResolver.getType(uri) ?: "audio/*"
                val name = uri.lastPathSegment?.substringAfterLast('/') ?: getString(R.string.dj_local_track)
                loadDeck(targetDeck, uri, name, mime.startsWith("video/", ignoreCase = true))
            }
        }

        fun toggleMic() {
            if (micActive) {
                micRouter.stopMic()
                return
            }
            val needed = buildList {
                if (ContextCompat.checkSelfPermission(this@DjStudioActivity, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    add(Manifest.permission.RECORD_AUDIO)
                }
                if (Build.VERSION.SDK_INT >= 31 &&
                    ContextCompat.checkSelfPermission(this@DjStudioActivity, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
                ) {
                    add(Manifest.permission.BLUETOOTH_CONNECT)
                }
            }
            if (needed.isNotEmpty()) {
                micPermLauncher.launch(needed.toTypedArray())
            } else {
                micRouter.refreshDevices()
                if (!startMic()) {
                    Toast.makeText(this, getString(R.string.dj_mic_failed), Toast.LENGTH_SHORT).show()
                }
            }
        }

        val hasAnyVideo = deckA.isVideo || deckB.isVideo

        if (fullscreenStage) {
            FullscreenPartyStage()
            return
        }

        Surface(Modifier.fillMaxSize(), color = Color(0xFF0A0D11)) {
            Column(
                Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding(),
            ) {
                // 1. Compact Top Club Console Header
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = if (isLandscape) 2.dp else 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    IconButton(onClick = { finish() }, modifier = Modifier.size(if (isLandscape) 36.dp else 44.dp)) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, getString(R.string.back), tint = Color.White)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            getString(R.string.dj_title),
                            style = if (isLandscape) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                        )
                        val activeOut = outputs.firstOrNull()?.name ?: getString(R.string.dj_phone_speaker)
                        Text(
                            getString(R.string.dj_output, activeOut),
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF9AA7B4),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (hasAnyVideo) {
                        IconButton(onClick = { fullscreenStage = true }, modifier = Modifier.size(if (isLandscape) 36.dp else 44.dp)) {
                            Icon(Icons.Rounded.Fullscreen, getString(R.string.dj_stage_fullscreen), tint = Color(0xFF00E5FF))
                        }
                    }
                    Surface(
                        shape = CircleShape,
                        color = if (micActive) Color(0xFFE53935) else Color(0xFF1A222C),
                        modifier = Modifier.clip(CircleShape).clickable { toggleMic() },
                    ) {
                        Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Icon(if (micActive) Icons.Rounded.Mic else Icons.Rounded.MicOff, "Mic", Modifier.size(16.dp), tint = Color.White)
                            Text(if (micActive) "LIVE" else "MIC", style = MaterialTheme.typography.labelSmall, color = Color.White, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                if (isLandscape) {
                    // PRO 2-PANE LANDSCAPE DJ CONTROLLER: Decks + Crossfader on Left, FX/Pads/Mic on Right!
                    Row(
                        Modifier
                            .fillMaxSize()
                            .padding(horizontal = Space.m, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(Space.m),
                    ) {
                        // Left Pane: Video Stage (if loaded) + Dual Decks + Crossfader (independently scrollable)
                        Column(
                            Modifier
                                .weight(1.22f)
                                .fillMaxHeight()
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (hasAnyVideo) {
                                VideoStageBanner(heightDp = 108)
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                DeckCard(deckA, playerA, Modifier.weight(1f), compact = true)
                                DeckCard(deckB, playerB, Modifier.weight(1f), compact = true)
                            }
                            CrossfaderBar(compact = true)
                            Spacer(Modifier.height(Space.s))
                        }

                        // Right Pane: Mode Switcher + Full Active Panel (independently scrollable)
                        Column(
                            Modifier
                                .weight(0.95f)
                                .fillMaxHeight(),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            ConsoleTabsBar()
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = Color(0xFF121820),
                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
                                modifier = Modifier.fillMaxWidth().weight(1f),
                            ) {
                                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                                    ActiveConsoleContent(
                                        inputs = inputs,
                                        outputs = outputs,
                                        selectedInputId = selectedInputId,
                                        micActive = micActive,
                                        micLevel = micLevel,
                                        speaking = speaking,
                                        onToggleMic = { toggleMic() },
                                    )
                                }
                            }
                        }
                    }
                } else {
                    // PORTRAIT MODE: Full scrollable DJ Console
                    Column(
                        Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                    ) {
                        if (hasAnyVideo) {
                            Box(Modifier.padding(horizontal = Space.m, vertical = 4.dp)) {
                                VideoStageBanner(heightDp = null)
                            }
                        }
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = Space.m, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(Space.s),
                        ) {
                            DeckCard(deckA, playerA, Modifier.weight(1f), compact = false)
                            DeckCard(deckB, playerB, Modifier.weight(1f), compact = false)
                        }
                        Box(Modifier.padding(horizontal = Space.m, vertical = 4.dp)) {
                            CrossfaderBar(compact = false)
                        }
                        Box(Modifier.padding(horizontal = Space.m, vertical = 6.dp)) {
                            ConsoleTabsBar()
                        }
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = Color(0xFF121820),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = Space.m, vertical = 4.dp),
                        ) {
                            ActiveConsoleContent(
                                inputs = inputs,
                                outputs = outputs,
                                selectedInputId = selectedInputId,
                                micActive = micActive,
                                micLevel = micLevel,
                                speaking = speaking,
                                onToggleMic = { toggleMic() },
                            )
                        }
                        Spacer(Modifier.height(Space.xl))
                    }
                }
            }
        }

        // Deck Track Loader Sheet
        pickerForDeck?.let { targetDeck ->
            ModalBottomSheet(
                onDismissRequest = { pickerForDeck = null },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            ) {
                var filterVideo by remember { mutableStateOf(false) }
                val filtered = remember(libraryItems, filterVideo) {
                    libraryItems.filter { if (filterVideo) it.kind == LocalMedia.Kind.VIDEO else it.kind == LocalMedia.Kind.AUDIO }
                }
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 520.dp).padding(horizontal = Space.screen),
                    verticalArrangement = Arrangement.spacedBy(Space.s),
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(getString(R.string.dj_load_deck, targetDeck.id), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                        FilledTonalButton(
                            onClick = { docPicker.launch(arrayOf("audio/*", "video/*")) },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        ) {
                            Icon(Icons.Rounded.FolderOpen, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(getString(R.string.dj_browse_files))
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                        listOf(false to getString(R.string.kind_audio), true to getString(R.string.dj_videos)).forEach { (isVid, lbl) ->
                            Surface(
                                shape = CircleShape,
                                color = if (filterVideo == isVid) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier.clip(CircleShape).clickable { filterVideo = isVid },
                            ) {
                                Text(lbl, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp))
                            }
                        }
                    }
                    if (filtered.isEmpty()) {
                        Text(
                            getString(if (filterVideo) R.string.dj_no_videos else R.string.dj_no_audio),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = Space.l),
                        )
                    } else {
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(filtered, key = { it.uri.toString() }) { m ->
                                Surface(
                                    shape = MaterialTheme.shapes.medium,
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable {
                                        loadDeck(targetDeck, m.uri, m.title, m.kind == LocalMedia.Kind.VIDEO)
                                        pickerForDeck = null
                                    },
                                ) {
                                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Icon(
                                            if (m.kind == LocalMedia.Kind.VIDEO) Icons.Rounded.Videocam else Icons.Rounded.MusicNote,
                                            null,
                                            tint = targetDeck.accent,
                                        )
                                        Column(Modifier.weight(1f)) {
                                            Text(m.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(
                                                listOfNotNull(m.artist, Format.durationMs(m.durationMs)).joinToString(" · "),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(Space.l))
                }
            }
        }
    }

    @Composable
    private fun FullscreenPartyStage() {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            PartyVideoStage(Modifier.fillMaxSize())
            Row(
                Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Surface(shape = CircleShape, color = Color.Black.copy(alpha = 0.6f)) {
                    Text(
                        "PARTY STAGE · A ${(100 - (crossfader * 100).toInt())}% / B ${(crossfader * 100).toInt()}%",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
                IconButton(
                    onClick = { fullscreenStage = false },
                    modifier = Modifier.clip(CircleShape).background(Color.Black.copy(alpha = 0.6f)),
                ) {
                    Icon(Icons.Rounded.FullscreenExit, getString(R.string.exit_fullscreen), tint = Color.White)
                }
            }
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = Color.Black.copy(alpha = 0.65f),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(16.dp)
                    .fillMaxWidth(),
            ) {
                Row(
                    Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("A", color = deckA.accent, fontWeight = FontWeight.Bold)
                    Slider(
                        value = crossfader,
                        onValueChange = { crossfader = it; applyMixVolumes() },
                        modifier = Modifier.weight(1f),
                    )
                    Text("B", color = deckB.accent, fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    @Composable
    private fun VideoStageBanner(heightDp: Int?) {
        val mod = if (heightDp != null) {
            Modifier.fillMaxWidth().height(heightDp.dp)
        } else {
            Modifier.fillMaxWidth().aspectRatio(16f / 9f)
        }
        Box(mod.clip(RoundedCornerShape(14.dp)).background(Color.Black)) {
            PartyVideoStage(Modifier.fillMaxSize())
            Surface(
                shape = CircleShape,
                color = Color.Black.copy(alpha = 0.62f),
                modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).clip(CircleShape).clickable { fullscreenStage = true },
            ) {
                Row(Modifier.padding(horizontal = 10.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(Icons.Rounded.Fullscreen, null, Modifier.size(15.dp), tint = Color.White)
                    Text("Party TV", style = MaterialTheme.typography.labelSmall, color = Color.White)
                }
            }
        }
    }

    @Composable
    private fun CrossfaderBar(compact: Boolean) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = Color(0xFF121820),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = if (compact) 6.dp else 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("DECK A", style = MaterialTheme.typography.labelSmall, color = deckA.accent, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.weight(1f))
                    Surface(
                        shape = CircleShape,
                        color = if (autoMixing) MaterialTheme.colorScheme.primary else Color(0xFF1E2836),
                        modifier = Modifier.clip(CircleShape).clickable { triggerAutoMix() },
                    ) {
                        Row(Modifier.padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Icon(Icons.Rounded.AutoAwesome, null, Modifier.size(14.dp), tint = if (autoMixing) Color.Black else Color.White)
                            Text(
                                if (autoMixing) getString(R.string.dj_mixing) else getString(R.string.dj_auto_mix),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (autoMixing) Color.Black else Color.White,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    Text("DECK B", style = MaterialTheme.typography.labelSmall, color = deckB.accent, fontWeight = FontWeight.Bold)
                }
                Slider(
                    value = crossfader,
                    onValueChange = {
                        autoMixJob?.cancel()
                        autoMixing = false
                        crossfader = it
                        applyMixVolumes()
                    },
                    modifier = if (compact) Modifier.height(28.dp) else Modifier,
                    colors = SliderDefaults.colors(
                        thumbColor = Color.White,
                        activeTrackColor = deckB.accent,
                        inactiveTrackColor = deckA.accent,
                    ),
                )
            }
        }
    }

    @Composable
    private fun ConsoleTabsBar() {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Space.xs),
        ) {
            ConsoleTab.entries.forEach { tab ->
                val active = activeTab == tab
                Surface(
                    shape = CircleShape,
                    color = if (active) MaterialTheme.colorScheme.primary else Color(0xFF151C25),
                    border = if (active) null else BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
                    modifier = Modifier.weight(1f).clip(CircleShape).clickable { activeTab = tab },
                ) {
                    Box(Modifier.padding(vertical = 7.dp), contentAlignment = Alignment.Center) {
                        Text(
                            getString(tab.label),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (active) Color.Black else Color(0xFFD0DAE5),
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun ActiveConsoleContent(
        inputs: List<AudioEndpoint>,
        outputs: List<AudioEndpoint>,
        selectedInputId: Int?,
        micActive: Boolean,
        micLevel: Float,
        speaking: Boolean,
        onToggleMic: () -> Unit,
    ) {
        when (activeTab) {
            ConsoleTab.FX -> FxEqPanel()
            ConsoleTab.SFX -> PartyPadsPanel()
            ConsoleTab.MIC -> MicDevicesPanel(
                inputs = inputs,
                outputs = outputs,
                selectedInputId = selectedInputId,
                micActive = micActive,
                micLevel = micLevel,
                speaking = speaking,
                onToggleMic = onToggleMic,
                onSelectInput = { micRouter.selectInput(it) },
                onRefresh = { micRouter.refreshDevices() },
            )
        }
    }

    @OptIn(UnstableApi::class)
    @Composable
    private fun PartyVideoStage(modifier: Modifier) {
        val alphaA = (1f - crossfader).coerceIn(0f, 1f)
        val alphaB = crossfader.coerceIn(0f, 1f)
        Box(modifier.background(Color.Black)) {
            if (deckA.isVideo) {
                AndroidView(
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            useController = false
                            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                            player = playerA
                        }
                    },
                    update = { it.player = playerA },
                    modifier = Modifier.fillMaxSize().alpha(if (deckB.isVideo) alphaA else 1f),
                )
            }
            if (deckB.isVideo) {
                AndroidView(
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            useController = false
                            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                            player = playerB
                        }
                    },
                    update = { it.player = playerB },
                    modifier = Modifier.fillMaxSize().alpha(if (deckA.isVideo) alphaB else 1f),
                )
            }
        }
    }

    @kotlin.OptIn(ExperimentalFoundationApi::class)
    @Composable
    private fun DeckCard(deck: DeckState, player: ExoPlayer, modifier: Modifier, compact: Boolean) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = Color(0xFF121820),
            border = BorderStroke(1.dp, deck.accent.copy(alpha = if (deck.isPlaying) 0.55f else 0.16f)),
            modifier = modifier,
        ) {
            Column(Modifier.padding(if (compact) 8.dp else 10.dp), verticalArrangement = Arrangement.spacedBy(if (compact) 5.dp else 8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Surface(shape = CircleShape, color = deck.accent.copy(alpha = 0.2f)) {
                        Text(
                            "DECK ${deck.id}",
                            style = MaterialTheme.typography.labelSmall,
                            color = deck.accent,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                        )
                    }
                    if (deck.isVideo) {
                        Icon(Icons.Rounded.Videocam, getString(R.string.kind_video), Modifier.size(14.dp), tint = deck.accent)
                    }
                    Spacer(Modifier.weight(1f))
                    Surface(
                        shape = CircleShape,
                        color = Color(0xFF1D2733),
                        modifier = Modifier.clip(CircleShape).clickable { pickerForDeck = deck },
                    ) {
                        Row(Modifier.padding(horizontal = 8.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            Icon(Icons.Rounded.LibraryMusic, null, Modifier.size(13.dp), tint = Color.White)
                            Text(getString(R.string.dj_load), style = MaterialTheme.typography.labelSmall, color = Color.White)
                        }
                    }
                }

                Text(deck.title ?: getString(R.string.dj_tap_load), style = MaterialTheme.typography.labelMedium, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)

                val jogSize = if (compact) 54.dp else 80.dp
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(if (compact) 58.dp else 84.dp)
                        .clickable {
                            if (deck.uri == null) pickerForDeck = deck
                            else if (player.isPlaying) player.pause() else player.play()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    val angleRad = Math.toRadians(deck.jogAngle.toDouble())
                    val accentColor = deck.accent
                    Canvas(Modifier.size(jogSize)) {
                        val r = size.minDimension / 2f
                        drawCircle(Color(0xFF0A0E14), radius = r)
                        drawCircle(accentColor.copy(alpha = 0.35f), radius = r - 2f, style = Stroke(width = 3f))
                        drawCircle(Color.White.copy(alpha = 0.12f), radius = r * 0.72f, style = Stroke(width = 1.5f))
                        drawCircle(Color.White.copy(alpha = 0.12f), radius = r * 0.48f, style = Stroke(width = 1.5f))
                        val dx = (cos(angleRad) * (r * 0.72f)).toFloat()
                        val dy = (sin(angleRad) * (r * 0.72f)).toFloat()
                        drawLine(accentColor, center, Offset(center.x + dx, center.y + dy), strokeWidth = 4f)
                        drawCircle(accentColor, radius = if (compact) 6f else 9f)
                    }
                }

                val dur = deck.durMs.coerceAtLeast(1L)
                Slider(
                    value = (deck.posMs.toFloat() / dur).coerceIn(0f, 1f),
                    onValueChange = { frac ->
                        if (deck.durMs > 0L) player.seekTo((frac * deck.durMs).toLong())
                    },
                    modifier = Modifier.height(20.dp),
                    colors = SliderDefaults.colors(thumbColor = deck.accent, activeTrackColor = deck.accent),
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(Format.durationMs(deck.posMs), style = MaterialTheme.typography.labelSmall, color = Color(0xFF9AA7B4))
                    Text("${deck.bpm} BPM", style = MaterialTheme.typography.labelSmall, color = deck.accent, modifier = Modifier.clickable {
                        val now = System.currentTimeMillis()
                        if (deck.tapHistory.isNotEmpty() && now - deck.tapHistory.last() > 2500L) deck.tapHistory.clear()
                        deck.tapHistory += now
                        if (deck.tapHistory.size > 6) deck.tapHistory.removeAt(0)
                        DjMath.bpmFromTaps(deck.tapHistory)?.let {
                            deck.bpm = it
                            pushFxParams()
                        }
                    })
                }

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (deck.isPlaying) deck.accent else Color(0xFF1D2733),
                        modifier = Modifier.weight(1f).height(if (compact) 30.dp else 34.dp).clip(RoundedCornerShape(10.dp)).clickable {
                            if (deck.uri == null) pickerForDeck = deck
                            else if (player.isPlaying) player.pause() else player.play()
                        },
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(if (deck.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, getString(R.string.music_play), tint = if (deck.isPlaying) Color.Black else Color.White, modifier = Modifier.size(18.dp))
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xFF1D2733),
                        modifier = Modifier.weight(0.8f).height(if (compact) 30.dp else 34.dp).clip(RoundedCornerShape(10.dp)).clickable {
                            player.seekTo(0L)
                            player.pause()
                        },
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text("CUE", style = MaterialTheme.typography.labelSmall, color = Color.White, fontWeight = FontWeight.Bold)
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (deck.loopSec > 0) deck.accent.copy(alpha = 0.25f) else Color(0xFF1D2733),
                        border = if (deck.loopSec > 0) BorderStroke(1.dp, deck.accent) else null,
                        modifier = Modifier.weight(0.85f).height(if (compact) 30.dp else 34.dp).clip(RoundedCornerShape(10.dp)).clickable {
                            val next = when (deck.loopSec) { 0 -> 2; 2 -> 4; 4 -> 8; else -> 0 }
                            deck.loopSec = next
                            deck.loopAnchorMs = player.currentPosition.coerceAtLeast(0L)
                        },
                    ) {
                        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Loop, null, Modifier.size(13.dp), tint = if (deck.loopSec > 0) deck.accent else Color.White)
                            if (deck.loopSec > 0) Text("${deck.loopSec}s", style = MaterialTheme.typography.labelSmall, color = deck.accent)
                        }
                    }
                }

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (i in 0 until 4) {
                        val cuePos = deck.hotCues[i]
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (cuePos != null) deck.accent.copy(alpha = 0.28f) else Color(0xFF1A222C),
                            border = if (cuePos != null) BorderStroke(1.dp, deck.accent) else null,
                            modifier = Modifier
                                .weight(1f)
                                .height(24.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .combinedClickable(
                                    onClick = {
                                        if (deck.uri == null) return@combinedClickable
                                        if (cuePos == null) {
                                            deck.hotCues[i] = player.currentPosition.coerceAtLeast(0L)
                                        } else {
                                            player.seekTo(cuePos)
                                            if (!player.isPlaying) player.play()
                                        }
                                    },
                                    onLongClick = { deck.hotCues[i] = null },
                                ),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text("C${i + 1}", style = MaterialTheme.typography.labelSmall, color = if (cuePos != null) deck.accent else Color(0xFF7D8B99))
                            }
                        }
                    }
                }

                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        "${String.format(java.util.Locale.US, "%.2f", deck.speed)}×",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF9AA7B4),
                        modifier = Modifier.clickable {
                            deck.speed = 1f
                            player.setPlaybackSpeed(1f)
                        },
                    )
                    Slider(
                        value = deck.speed,
                        onValueChange = { s ->
                            deck.speed = s
                            player.setPlaybackSpeed(s)
                        },
                        valueRange = 0.5f..2.0f,
                        modifier = Modifier.weight(1f).height(20.dp),
                    )
                }
            }
        }
    }

    @Composable
    private fun FxEqPanel() {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("Club", "Bass Drop", "Echo Dub", "Party 3D", "Vocal", "Flat").forEach { preset ->
                    val sel = fxPreset == preset
                    Surface(
                        shape = CircleShape,
                        color = if (sel) MaterialTheme.colorScheme.primary else Color(0xFF1C2430),
                        modifier = Modifier.clip(CircleShape).clickable { applyPreset(preset) },
                    ) {
                        Text(
                            preset,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (sel) Color.Black else Color.White,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
            }

            // Instant DJ Filter Sweep (LPF <-> Bypass <-> HPF)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val filterLabel = when {
                    filterSweep < -0.04f -> "LPF"
                    filterSweep > 0.04f -> "HPF"
                    else -> "Filter"
                }
                Text(
                    filterLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (kotlin.math.abs(filterSweep) > 0.04f) Color(0xFF00E5FF) else Color.White,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.width(68.dp).clickable { filterSweep = 0f; pushFxParams() },
                )
                Slider(
                    value = filterSweep,
                    onValueChange = { filterSweep = it; fxPreset = "Custom"; pushFxParams() },
                    valueRange = -1f..1f,
                    modifier = Modifier.weight(1f).height(26.dp),
                )
                Text(
                    "${(filterSweep * 100).toInt()}%",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFF00E5FF),
                    modifier = Modifier.width(38.dp).clickable { filterSweep = 0f; pushFxParams() },
                )
            }

            // 3-Band Isolator EQ with Instant Kill Switches
            EqBandRow("LOW", eqLow, killLow, { eqLow = it; fxPreset = "Custom"; pushFxParams() }, { killLow = !killLow; pushFxParams() })
            EqBandRow("MID", eqMid, killMid, { eqMid = it; fxPreset = "Custom"; pushFxParams() }, { killMid = !killMid; pushFxParams() })
            EqBandRow("HIGH", eqHigh, killHigh, { eqHigh = it; fxPreset = "Custom"; pushFxParams() }, { killHigh = !killHigh; pushFxParams() })

            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))

            // Instant Real-Time Club FX Sliders (Zero HAL Delay!)
            FxSliderRow("Bass Boost", bassStrength, Color(0xFF00E5FF)) { bassStrength = it; fxPreset = "Custom"; pushFxParams() }
            FxSliderRow("3D Spatial", virtualizerStrength, Color(0xFFB2FF59)) { virtualizerStrength = it; fxPreset = "Custom"; pushFxParams() }
            FxSliderRow("Club Echo", echoWet, Color(0xFFFFAB40)) { echoWet = it; fxPreset = "Custom"; pushFxParams() }
            FxSliderRow("Jet Flanger", flangerWet, Color(0xFFE040FB)) { flangerWet = it; fxPreset = "Custom"; pushFxParams() }
            FxSliderRow("Reverb", reverbWet, Color(0xFF40C4FF)) { reverbWet = it; fxPreset = "Custom"; pushFxParams() }
        }
    }

    @Composable
    private fun FxSliderRow(label: String, value: Float, accent: Color, onChange: (Float) -> Unit) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = Color.White, modifier = Modifier.width(76.dp))
            Slider(
                value = value,
                onValueChange = onChange,
                modifier = Modifier.weight(1f).height(26.dp),
                colors = SliderDefaults.colors(thumbColor = accent, activeTrackColor = accent),
            )
            Text("${(value * 100).toInt()}%", style = MaterialTheme.typography.labelSmall, color = accent, modifier = Modifier.width(36.dp))
        }
    }

    @Composable
    private fun EqBandRow(label: String, value: Float, killed: Boolean, onChange: (Float) -> Unit, onToggleKill: () -> Unit) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = Color.White, modifier = Modifier.width(42.dp))
            Slider(
                value = value,
                onValueChange = onChange,
                valueRange = -1f..1f,
                enabled = !killed,
                modifier = Modifier.weight(1f).height(26.dp),
            )
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = if (killed) Color(0xFFE53935) else Color(0xFF1C2430),
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onToggleKill),
            ) {
                Text("KILL", style = MaterialTheme.typography.labelSmall, color = Color.White, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
            }
        }
    }

    @Composable
    private fun PartyPadsPanel() {
        val padColors = listOf(
            Color(0xFFFF5252), Color(0xFF00E5FF), Color(0xFFFFAB40), Color(0xFFE040FB),
            Color(0xFFB2FF59), Color(0xFFFF4081), Color(0xFF40C4FF), Color(0xFFFFD740),
        )
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(getString(R.string.dj_sfx), style = MaterialTheme.typography.labelMedium, color = Color(0xFF9AA7B4))
                Slider(value = sfxVolume, onValueChange = { sfxVolume = it }, modifier = Modifier.weight(1f).height(24.dp))
                Text("${(sfxVolume * 100).toInt()}%", style = MaterialTheme.typography.labelSmall, color = Color.White)
            }
            PartySfxBoard.Pad.entries.chunked(4).forEachIndexed { rowIdx, rowPads ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    rowPads.forEachIndexed { colIdx, pad ->
                        val c = padColors[(rowIdx * 4 + colIdx) % padColors.size]
                        val hot = lastTriggeredPad == pad
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = c.copy(alpha = if (hot) 0.36f else 0.16f),
                            border = BorderStroke(if (hot) 2.dp else 1.2.dp, c.copy(alpha = if (hot) 1f else 0.65f)),
                            modifier = Modifier
                                .weight(1f)
                                .height(64.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .clickable {
                                    sfxBoard.trigger(pad, sfxVolume)
                                    lastTriggeredPad = pad
                                    lifecycleScope.launch {
                                        delay(220)
                                        if (lastTriggeredPad == pad) lastTriggeredPad = null
                                    }
                                },
                        ) {
                            Column(
                                Modifier.fillMaxSize().padding(6.dp),
                                verticalArrangement = Arrangement.Center,
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(pad.tag, style = MaterialTheme.typography.labelSmall, color = c, fontWeight = FontWeight.Bold)
                                Text(pad.label, style = MaterialTheme.typography.labelSmall, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun MicDevicesPanel(
        inputs: List<AudioEndpoint>,
        outputs: List<AudioEndpoint>,
        selectedInputId: Int?,
        micActive: Boolean,
        micLevel: Float,
        speaking: Boolean,
        onToggleMic: () -> Unit,
        onSelectInput: (Int) -> Unit,
        onRefresh: () -> Unit,
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = onToggleMic,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (micActive) Color(0xFFE53935) else MaterialTheme.colorScheme.primary,
                        contentColor = if (micActive) Color.White else Color.Black,
                    ),
                ) {
                    Icon(if (micActive) Icons.Rounded.Mic else Icons.Rounded.MicOff, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (micActive) getString(R.string.dj_mic_stop) else getString(R.string.dj_mic_start))
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        if (!micActive) getString(R.string.dj_mic_off) else if (speaking) getString(R.string.dj_mic_voice) else getString(R.string.dj_mic_listening),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (speaking) Color(0xFFB2FF59) else Color(0xFF9AA7B4),
                    )
                    LinearProgressIndicator(
                        progress = { micLevel },
                        modifier = Modifier.fillMaxWidth().height(8.dp).clip(CircleShape),
                        color = if (micLevel > 0.75f) Color(0xFFFF5252) else Color(0xFFB2FF59),
                        trackColor = Color(0xFF1F2A36),
                    )
                }
            }

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(getString(R.string.dj_mic_gain), style = MaterialTheme.typography.labelMedium, color = Color.White, modifier = Modifier.width(72.dp))
                Slider(value = micGain, onValueChange = { micGain = it; micRouter.micGain = it }, valueRange = 0.2f..2.8f, modifier = Modifier.weight(1f).height(26.dp))
                Text("${(micGain * 100).toInt()}%", style = MaterialTheme.typography.labelSmall, color = Color(0xFF00E5FF), modifier = Modifier.width(40.dp))
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(getString(R.string.dj_mic_echo), style = MaterialTheme.typography.labelMedium, color = Color.White, modifier = Modifier.width(72.dp))
                Slider(value = micEcho, onValueChange = { micEcho = it; micRouter.micEcho = it }, valueRange = 0f..0.65f, modifier = Modifier.weight(1f).height(26.dp))
                Text("${(micEcho * 100).toInt()}%", style = MaterialTheme.typography.labelSmall, color = Color(0xFFB2FF59), modifier = Modifier.width(40.dp))
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(getString(R.string.dj_duck), style = MaterialTheme.typography.bodyMedium, color = Color.White)
                    Text(getString(R.string.dj_duck_desc), style = MaterialTheme.typography.labelSmall, color = Color(0xFF9AA7B4))
                }
                Switch(checked = autoDuck, onCheckedChange = { autoDuck = it })
            }

            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(getString(R.string.dj_choose_mic), style = MaterialTheme.typography.titleSmall, color = Color.White, modifier = Modifier.weight(1f))
                IconButton(onClick = onRefresh, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Rounded.Refresh, getString(R.string.dj_refresh_devices), Modifier.size(18.dp), tint = Color(0xFF00E5FF))
                }
            }
            inputs.forEach { ep ->
                val picked = ep.id == selectedInputId
                val icon = when (ep.typeLabel) {
                    "BLUETOOTH" -> Icons.Rounded.BluetoothAudio
                    "WIRED" -> Icons.Rounded.Headphones
                    "USB" -> Icons.Rounded.Usb
                    else -> Icons.Rounded.PhoneAndroid
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (picked) Color(0xFF1A2C38) else Color(0xFF18202A),
                    border = if (picked) BorderStroke(1.2.dp, Color(0xFF00E5FF)) else null,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onSelectInput(ep.id) },
                ) {
                    Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(icon, null, tint = if (picked) Color(0xFF00E5FF) else Color(0xFF9AA7B4), modifier = Modifier.size(20.dp))
                        Column(Modifier.weight(1f)) {
                            Text(ep.name, style = MaterialTheme.typography.bodyMedium, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(ep.typeLabel, style = MaterialTheme.typography.labelSmall, color = Color(0xFF9AA7B4))
                        }
                        if (picked) Icon(Icons.Rounded.CheckCircle, getString(R.string.selected), tint = Color(0xFF00E5FF), modifier = Modifier.size(20.dp))
                    }
                }
            }

            if (outputs.isNotEmpty()) {
                Text(getString(R.string.dj_outputs), style = MaterialTheme.typography.labelMedium, color = Color(0xFF9AA7B4))
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    outputs.forEach { out ->
                        Surface(shape = CircleShape, color = Color(0xFF1C2430)) {
                            Row(Modifier.padding(horizontal = 10.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                Icon(
                                    if (out.isBluetooth) Icons.Rounded.BluetoothAudio else Icons.Rounded.Speaker,
                                    null,
                                    Modifier.size(14.dp),
                                    tint = Color(0xFFB2FF59),
                                )
                                Text(out.name, style = MaterialTheme.typography.labelSmall, color = Color.White)
                            }
                        }
                    }
                }
            }
        }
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
