package com.klipzu.app.dj

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.audiofx.PresetReverb
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BluetoothAudio
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.GraphicEq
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
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.klipzu.app.library.LocalMedia
import com.klipzu.app.library.MediaRepo
import com.klipzu.app.music.MusicPlayer
import com.klipzu.app.ui.Format
import com.klipzu.app.ui.theme.KlipzuTheme
import com.klipzu.app.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.cos
import kotlin.math.sin

/**
 * Klipzu DJ Party Studio:
 * - Dual independent decks (Deck A & Deck B) supporting BOTH Audio AND Video tracks!
 * - Live Party Video Stage with crossfader-blended video output + Fullscreen TV Party Mode.
 * - Accurate equal-power crossfader, Auto-Mix, Hot Cues (1–4), Auto-Loop, Tempo/Pitch, Tap BPM.
 * - Hardware DSP effects (Bass Boost, 3-Band EQ + Kills, Reverb, 3D Virtualizer, Club/Party presets).
 * - Built-in offline PCM Party SFX soundboard (Airhorn, Sub Drop, Riser, Laser, Scratch, Siren, Kick, Clap).
 * - Live Party Microphone with real Android input device picker (Phone Mic, Bluetooth EarPods/AirPods,
 *   Wired Headset, USB Mic) + Output Speaker display + Mic Echo + Auto-Ducking!
 */
class DjStudioActivity : ComponentActivity() {

    private class DeckState(val id: String, val accent: Color) {
        var uri by mutableStateOf<Uri?>(null)
        var title by mutableStateOf("Tap Load track")
        var isVideo by mutableStateOf(false)
        var isPlaying by mutableStateOf(false)
        var posMs by mutableLongStateOf(0L)
        var durMs by mutableLongStateOf(0L)
        var volume by mutableFloatStateOf(1f)
        var speed by mutableFloatStateOf(1f)
        var loopSec by mutableIntStateOf(0) // 0 = off, 1/2/4/8s
        var loopAnchorMs by mutableLongStateOf(0L)
        var bpm by mutableIntStateOf(124)
        var jogAngle by mutableFloatStateOf(0f)
        val hotCues = mutableStateListOf<Long?>(null, null, null, null)
        val tapHistory = mutableListOf<Long>()
    }

    private enum class ConsoleTab(val label: String) {
        FX("FX & EQ"),
        SFX("Party Pads"),
        MIC("Mic & Devices"),
    }

    private lateinit var playerA: ExoPlayer
    private lateinit var playerB: ExoPlayer
    private val rackA = DeckEffectRack()
    private val rackB = DeckEffectRack()
    private lateinit var micRouter: PartyMicRouter

    private val deckA = DeckState("A", Color(0xFF00E5FF))
    private val deckB = DeckState("B", Color(0xFFB2FF59))

    private var crossfader by mutableFloatStateOf(0f) // 0f = A, 1f = B
    private var autoMixJob: Job? = null
    private var autoMixing by mutableStateOf(false)
    private var fullscreenStage by mutableStateOf(false)
    private var activeTab by mutableStateOf(ConsoleTab.FX)

    // Master FX rack state
    private var fxPreset by mutableStateOf("Club")
    private var bassStrength by mutableFloatStateOf(0.35f)
    private var virtualizerStrength by mutableFloatStateOf(0.25f)
    private var eqLow by mutableFloatStateOf(0.2f)
    private var eqMid by mutableFloatStateOf(0f)
    private var eqHigh by mutableFloatStateOf(0.15f)
    private var killLow by mutableStateOf(false)
    private var killMid by mutableStateOf(false)
    private var killHigh by mutableStateOf(false)
    private var reverbPreset by mutableStateOf(PresetReverb.PRESET_NONE)

    // Mic mixer state
    private var micGain by mutableFloatStateOf(1.4f)
    private var micEcho by mutableFloatStateOf(0.25f)
    private var autoDuck by mutableStateOf(true)

    // Track picker sheet state
    private var pickerForDeck by mutableStateOf<DeckState?>(null)
    private var libraryItems by mutableStateOf<List<LocalMedia>>(emptyList())

    @OptIn(UnstableApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // Pause background music service so the DJ decks have clean audio focus
        runCatching { MusicPlayer.toggle().takeIf { MusicPlayer.state.value.isPlaying } }

        val attrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        playerA = ExoPlayer.Builder(this).setAudioAttributes(attrs, false).build()
        playerB = ExoPlayer.Builder(this).setAudioAttributes(attrs, false).build()
        wirePlayerListener(playerA, deckA, rackA)
        wirePlayerListener(playerB, deckB, rackB)

        micRouter = PartyMicRouter(this, lifecycleScope)
        micRouter.startMonitoringDevices()

        // Load initial track if passed in Intent
        intent.data?.let { initialUri ->
            val mime = intent.getStringExtra(EXTRA_MIME) ?: contentResolver.getType(initialUri) ?: "audio/*"
            val title = intent.getStringExtra(EXTRA_TITLE) ?: "Track A"
            loadDeck(deckA, initialUri, title, mime.startsWith("video/", ignoreCase = true))
        }

        // Preload Klipzu + phone media list for the fast deck picker
        lifecycleScope.launch {
            libraryItems = withContext(Dispatchers.IO) {
                val kinds = setOf(LocalMedia.Kind.AUDIO, LocalMedia.Kind.VIDEO)
                val klipzu = runCatching { MediaRepo.scan(applicationContext, kinds, klipzuOnly = true) }.getOrDefault(emptyList())
                val all = runCatching { MediaRepo.scan(applicationContext, kinds, klipzuOnly = false) }.getOrDefault(emptyList())
                (klipzu + all).distinctBy { it.uri }
            }
        }

        // Smooth 60ms position, loop, jog-wheel, and auto-ducking ticker
        lifecycleScope.launch {
            while (true) {
                tickDeck(playerA, deckA)
                tickDeck(playerB, deckB)
                applyMixVolumes()
                delay(60)
            }
        }

        setContent {
            KlipzuTheme(com.klipzu.app.data.ThemeMode.DARK, dynamic = false) {
                DjConsoleScreen()
            }
        }
    }

    @OptIn(UnstableApi::class)
    private fun wirePlayerListener(player: ExoPlayer, deck: DeckState, rack: DeckEffectRack) {
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                deck.isPlaying = isPlaying
                if (isPlaying && player.audioSessionId != C.AUDIO_SESSION_ID_UNSET) {
                    rack.attach(player.audioSessionId)
                    applyEffectsToRacks()
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                deck.durMs = player.duration.coerceAtLeast(0L)
                if (player.audioSessionId != C.AUDIO_SESSION_ID_UNSET) {
                    rack.attach(player.audioSessionId)
                    applyEffectsToRacks()
                }
            }

            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                if (audioSessionId != C.AUDIO_SESSION_ID_UNSET) {
                    rack.attach(audioSessionId)
                    applyEffectsToRacks()
                }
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
        p.setMediaItem(MediaItem.fromUri(uri))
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
            deck.jogAngle = (deck.jogAngle + 6f * deck.speed) % 360f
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

    private fun applyEffectsToRacks() {
        val low = if (killLow) -1f else eqLow
        val mid = if (killMid) -1f else eqMid
        val high = if (killHigh) -1f else eqHigh
        rackA.applySettings(bassStrength, virtualizerStrength, low, mid, high, reverbPreset)
        rackB.applySettings(bassStrength, virtualizerStrength, low, mid, high, reverbPreset)
    }

    private fun applyPreset(name: String) {
        fxPreset = name
        killLow = false; killMid = false; killHigh = false
        when (name) {
            "Flat" -> { bassStrength = 0f; virtualizerStrength = 0f; eqLow = 0f; eqMid = 0f; eqHigh = 0f; reverbPreset = PresetReverb.PRESET_NONE }
            "Club" -> { bassStrength = 0.45f; virtualizerStrength = 0.30f; eqLow = 0.35f; eqMid = 0.05f; eqHigh = 0.25f; reverbPreset = PresetReverb.PRESET_SMALLROOM }
            "Bass Drop" -> { bassStrength = 0.90f; virtualizerStrength = 0.20f; eqLow = 0.80f; eqMid = -0.10f; eqHigh = 0.10f; reverbPreset = PresetReverb.PRESET_NONE }
            "Vocal" -> { bassStrength = 0.15f; virtualizerStrength = 0.20f; eqLow = -0.15f; eqMid = 0.65f; eqHigh = 0.35f; reverbPreset = PresetReverb.PRESET_MEDIUMHALL }
            "Arena" -> { bassStrength = 0.55f; virtualizerStrength = 0.70f; eqLow = 0.35f; eqMid = 0.15f; eqHigh = 0.30f; reverbPreset = PresetReverb.PRESET_LARGEHALL }
            "Party 3D" -> { bassStrength = 0.65f; virtualizerStrength = 0.90f; eqLow = 0.45f; eqMid = 0.20f; eqHigh = 0.45f; reverbPreset = PresetReverb.PRESET_PLATE }
        }
        applyEffectsToRacks()
    }

    private fun triggerAutoMix() {
        autoMixJob?.cancel()
        val target = if (crossfader < 0.5f) 1f else 0f
        val start = crossfader
        // Automatically start the destination deck if it has a loaded track and is paused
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

    override fun onDestroy() {
        autoMixJob?.cancel()
        micRouter.stopMonitoringDevices()
        rackA.release()
        rackB.release()
        playerA.release()
        playerB.release()
        super.onDestroy()
    }

    @OptIn(UnstableApi::class)
    @kotlin.OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun DjConsoleScreen() {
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
                if (!micRouter.startMic()) {
                    Toast.makeText(this, "Could not start mic on this device", Toast.LENGTH_SHORT).show()
                }
            } else {
                Toast.makeText(this, "Microphone permission is needed for Party Mic", Toast.LENGTH_SHORT).show()
            }
        }

        val docPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            val targetDeck = pickerForDeck
            pickerForDeck = null
            if (uri != null && targetDeck != null) {
                runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                val mime = contentResolver.getType(uri) ?: "audio/*"
                val name = uri.lastPathSegment?.substringAfterLast('/') ?: "Local track"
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
                if (!micRouter.startMic()) {
                    Toast.makeText(this, "Could not start live mic", Toast.LENGTH_SHORT).show()
                }
            }
        }

        val hasAnyVideo = deckA.isVideo || deckB.isVideo

        // Fullscreen Party TV / Video Stage Mode!
        if (fullscreenStage) {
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
                        Icon(Icons.Rounded.FullscreenExit, "Exit fullscreen", tint = Color.White)
                    }
                }
                // Compact floating crossfader at bottom in fullscreen party mode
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
            return
        }

        Surface(Modifier.fillMaxSize(), color = Color(0xFF0A0D11)) {
            Column(
                Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .verticalScroll(rememberScrollState()),
            ) {
                // 1. Top Club Console Header
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    IconButton(onClick = { finish() }) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = Color.White)
                    }
                    Column(Modifier.weight(1f)) {
                        Text("DJ Party Studio", style = MaterialTheme.typography.titleMedium, color = Color.White, fontWeight = FontWeight.Bold)
                        val activeOut = outputs.firstOrNull()?.name ?: "Phone speaker"
                        Text("Audio + Video · Out: $activeOut", style = MaterialTheme.typography.labelSmall, color = Color(0xFF9AA7B4), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (hasAnyVideo) {
                        IconButton(onClick = { fullscreenStage = true }) {
                            Icon(Icons.Rounded.Fullscreen, "Party stage fullscreen", tint = Color(0xFF00E5FF))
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

                // 2. Live Party Video Stage (visible when either deck plays a video!)
                if (hasAnyVideo) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = Space.m, vertical = 4.dp)
                            .aspectRatio(16f / 9f)
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color.Black),
                    ) {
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

                // 3. Dual Interactive Decks (Deck A & Deck B)
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = Space.m, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(Space.s),
                ) {
                    DeckCard(deckA, playerA, Modifier.weight(1f))
                    DeckCard(deckB, playerB, Modifier.weight(1f))
                }

                // 4. Master Equal-Power Crossfader + Auto-Mix
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = Color(0xFF121820),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = Space.m, vertical = 4.dp),
                ) {
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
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
                                        if (autoMixing) "Mixing…" else "Auto-Mix",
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
                            colors = SliderDefaults.colors(
                                thumbColor = Color.White,
                                activeTrackColor = deckB.accent,
                                inactiveTrackColor = deckA.accent,
                            ),
                        )
                    }
                }

                // 5. Console Mode Switcher (FX & EQ | Party Pads | Mic & Devices)
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = Space.m, vertical = 6.dp),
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
                            Box(Modifier.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                                Text(
                                    tab.label,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (active) Color.Black else Color(0xFFD0DAE5),
                                )
                            }
                        }
                    }
                }

                // 6. Active Console Panel
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = Color(0xFF121820),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = Space.m, vertical = 4.dp),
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
                            onToggleMic = { toggleMic() },
                            onSelectInput = { micRouter.selectInput(it) },
                            onRefresh = { micRouter.refreshDevices() },
                        )
                    }
                }
                Spacer(Modifier.height(Space.xl))
            }
        }

        // Deck Track Loader Sheet (Audio + Video from Library + File Picker)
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
                        Text("Load Deck ${targetDeck.id}", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                        FilledTonalButton(
                            onClick = { docPicker.launch(arrayOf("audio/*", "video/*")) },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        ) {
                            Icon(Icons.Rounded.FolderOpen, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Browse files")
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                        listOf(false to "Audio", true to "Videos (Party Stage)").forEach { (isVid, lbl) ->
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
                            "No ${if (filterVideo) "videos" else "audio tracks"} found yet. Tap Browse files to pick any audio or video on your phone.",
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
    private fun DeckCard(deck: DeckState, player: ExoPlayer, modifier: Modifier) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = Color(0xFF121820),
            border = BorderStroke(1.dp, deck.accent.copy(alpha = if (deck.isPlaying) 0.55f else 0.16f)),
            modifier = modifier,
        ) {
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // Header: Deck badge + Load button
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
                        Icon(Icons.Rounded.Videocam, "Video", Modifier.size(14.dp), tint = deck.accent)
                    }
                    Spacer(Modifier.weight(1f))
                    Surface(
                        shape = CircleShape,
                        color = Color(0xFF1D2733),
                        modifier = Modifier.clip(CircleShape).clickable { pickerForDeck = deck },
                    ) {
                        Row(Modifier.padding(horizontal = 8.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            Icon(Icons.Rounded.LibraryMusic, null, Modifier.size(13.dp), tint = Color.White)
                            Text("Load", style = MaterialTheme.typography.labelSmall, color = Color.White)
                        }
                    }
                }

                // Track title + time
                Text(deck.title, style = MaterialTheme.typography.labelMedium, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)

                // Rotating Vinyl Jog Wheel
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(84.dp)
                        .clickable {
                            if (deck.uri == null) pickerForDeck = deck
                            else if (player.isPlaying) player.pause() else player.play()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    val angleRad = Math.toRadians(deck.jogAngle.toDouble())
                    val accentColor = deck.accent
                    Canvas(Modifier.size(80.dp)) {
                        val r = size.minDimension / 2f
                        drawCircle(Color(0xFF0A0E14), radius = r)
                        drawCircle(accentColor.copy(alpha = 0.35f), radius = r - 2f, style = Stroke(width = 3f))
                        drawCircle(Color.White.copy(alpha = 0.12f), radius = r * 0.72f, style = Stroke(width = 1.5f))
                        drawCircle(Color.White.copy(alpha = 0.12f), radius = r * 0.48f, style = Stroke(width = 1.5f))
                        val dx = (cos(angleRad) * (r * 0.72f)).toFloat()
                        val dy = (sin(angleRad) * (r * 0.72f)).toFloat()
                        drawLine(accentColor, center, Offset(center.x + dx, center.y + dy), strokeWidth = 4f)
                        drawCircle(accentColor, radius = 9f)
                    }
                }

                // Seek progress + timestamp
                val dur = deck.durMs.coerceAtLeast(1L)
                Slider(
                    value = (deck.posMs.toFloat() / dur).coerceIn(0f, 1f),
                    onValueChange = { frac ->
                        if (deck.durMs > 0L) player.seekTo((frac * deck.durMs).toLong())
                    },
                    modifier = Modifier.height(22.dp),
                    colors = SliderDefaults.colors(thumbColor = deck.accent, activeTrackColor = deck.accent),
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(Format.durationMs(deck.posMs), style = MaterialTheme.typography.labelSmall, color = Color(0xFF9AA7B4))
                    Text("${deck.bpm} BPM", style = MaterialTheme.typography.labelSmall, color = deck.accent, modifier = Modifier.clickable {
                        val now = System.currentTimeMillis()
                        if (deck.tapHistory.isNotEmpty() && now - deck.tapHistory.last() > 2500L) deck.tapHistory.clear()
                        deck.tapHistory += now
                        if (deck.tapHistory.size > 6) deck.tapHistory.removeAt(0)
                        DjMath.bpmFromTaps(deck.tapHistory)?.let { deck.bpm = it }
                    })
                }

                // Play/Pause + Cue + Loop controls
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (deck.isPlaying) deck.accent else Color(0xFF1D2733),
                        modifier = Modifier.weight(1f).height(34.dp).clip(RoundedCornerShape(10.dp)).clickable {
                            if (deck.uri == null) pickerForDeck = deck
                            else if (player.isPlaying) player.pause() else player.play()
                        },
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(if (deck.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, "Play", tint = if (deck.isPlaying) Color.Black else Color.White, modifier = Modifier.size(20.dp))
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xFF1D2733),
                        modifier = Modifier.weight(0.8f).height(34.dp).clip(RoundedCornerShape(10.dp)).clickable {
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
                        modifier = Modifier.weight(0.85f).height(34.dp).clip(RoundedCornerShape(10.dp)).clickable {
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

                // 4 Hot Cue Pads (tap to set/jump, long-press to clear)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (i in 0 until 4) {
                        val cuePos = deck.hotCues[i]
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (cuePos != null) deck.accent.copy(alpha = 0.28f) else Color(0xFF1A222C),
                            border = if (cuePos != null) BorderStroke(1.dp, deck.accent) else null,
                            modifier = Modifier
                                .weight(1f)
                                .height(26.dp)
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

                // Pitch / Tempo slider (0.5x .. 2.0x)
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
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // Presets row
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("Club", "Bass Drop", "Party 3D", "Vocal", "Arena", "Flat").forEach { preset ->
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

            // 3-Band EQ with instant Kill buttons
            EqBandRow("LOW", eqLow, killLow, { eqLow = it; fxPreset = "Custom"; applyEffectsToRacks() }, { killLow = !killLow; applyEffectsToRacks() })
            EqBandRow("MID", eqMid, killMid, { eqMid = it; fxPreset = "Custom"; applyEffectsToRacks() }, { killMid = !killMid; applyEffectsToRacks() })
            EqBandRow("HIGH", eqHigh, killHigh, { eqHigh = it; fxPreset = "Custom"; applyEffectsToRacks() }, { killHigh = !killHigh; applyEffectsToRacks() })

            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))

            // Bass Boost + 3D Virtualizer
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Bass Boost", style = MaterialTheme.typography.labelMedium, color = Color.White, modifier = Modifier.width(80.dp))
                Slider(value = bassStrength, onValueChange = { bassStrength = it; fxPreset = "Custom"; applyEffectsToRacks() }, modifier = Modifier.weight(1f))
                Text("${(bassStrength * 100).toInt()}%", style = MaterialTheme.typography.labelSmall, color = Color(0xFF00E5FF), modifier = Modifier.width(36.dp))
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("3D Spatial", style = MaterialTheme.typography.labelMedium, color = Color.White, modifier = Modifier.width(80.dp))
                Slider(value = virtualizerStrength, onValueChange = { virtualizerStrength = it; fxPreset = "Custom"; applyEffectsToRacks() }, modifier = Modifier.weight(1f))
                Text("${(virtualizerStrength * 100).toInt()}%", style = MaterialTheme.typography.labelSmall, color = Color(0xFFB2FF59), modifier = Modifier.width(36.dp))
            }

            // Reverb room pills
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Reverb:", style = MaterialTheme.typography.labelSmall, color = Color(0xFF9AA7B4))
                listOf(
                    PresetReverb.PRESET_NONE to "Off",
                    PresetReverb.PRESET_SMALLROOM to "Room",
                    PresetReverb.PRESET_MEDIUMHALL to "Hall",
                    PresetReverb.PRESET_LARGEHALL to "Arena",
                    PresetReverb.PRESET_PLATE to "Plate",
                ).forEach { (preset, label) ->
                    val sel = reverbPreset == preset
                    Surface(
                        shape = CircleShape,
                        color = if (sel) Color(0xFF00E5FF) else Color(0xFF1C2430),
                        modifier = Modifier.clip(CircleShape).clickable { reverbPreset = preset; applyEffectsToRacks() },
                    ) {
                        Text(label, style = MaterialTheme.typography.labelSmall, color = if (sel) Color.Black else Color.White, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
                    }
                }
            }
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
                modifier = Modifier.weight(1f),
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
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Tap any pad to drop instant party SFX", style = MaterialTheme.typography.labelMedium, color = Color(0xFF9AA7B4))
            PartySfx.Pad.entries.chunked(4).forEachIndexed { rowIdx, rowPads ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    rowPads.forEachIndexed { colIdx, pad ->
                        val c = padColors[(rowIdx * 4 + colIdx) % padColors.size]
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = c.copy(alpha = 0.16f),
                            border = BorderStroke(1.2.dp, c.copy(alpha = 0.65f)),
                            modifier = Modifier
                                .weight(1f)
                                .height(68.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .clickable { PartySfx.trigger(lifecycleScope, pad) },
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
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // Live Mic Power + VU Meter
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
                    Text(if (micActive) "Stop Mic" else "Start Live Mic")
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        if (!micActive) "Mic muted" else if (speaking) "Voice active (ducking music)" else "Listening…",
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

            // Mic Gain, Echo & Auto-Duck controls
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Mic Gain", style = MaterialTheme.typography.labelMedium, color = Color.White, modifier = Modifier.width(72.dp))
                Slider(value = micGain, onValueChange = { micGain = it; micRouter.micGain = it }, valueRange = 0.2f..2.8f, modifier = Modifier.weight(1f))
                Text("${(micGain * 100).toInt()}%", style = MaterialTheme.typography.labelSmall, color = Color(0xFF00E5FF), modifier = Modifier.width(40.dp))
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Mic Echo", style = MaterialTheme.typography.labelMedium, color = Color.White, modifier = Modifier.width(72.dp))
                Slider(value = micEcho, onValueChange = { micEcho = it; micRouter.micEcho = it }, valueRange = 0f..0.65f, modifier = Modifier.weight(1f))
                Text("${(micEcho * 100).toInt()}%", style = MaterialTheme.typography.labelSmall, color = Color(0xFFB2FF59), modifier = Modifier.width(40.dp))
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Auto-Duck Music on Voice", style = MaterialTheme.typography.bodyMedium, color = Color.White)
                    Text("Lowers decks cleanly while you talk on mic", style = MaterialTheme.typography.labelSmall, color = Color(0xFF9AA7B4))
                }
                Switch(checked = autoDuck, onCheckedChange = { autoDuck = it })
            }

            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))

            // Available Microphone Input Devices (Phone, Bluetooth EarPods/AirPods, Wired, USB)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Choose Microphone Input", style = MaterialTheme.typography.titleSmall, color = Color.White, modifier = Modifier.weight(1f))
                IconButton(onClick = onRefresh, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Rounded.Refresh, "Refresh audio devices", Modifier.size(18.dp), tint = Color(0xFF00E5FF))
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
                        if (picked) Icon(Icons.Rounded.CheckCircle, "Selected", tint = Color(0xFF00E5FF), modifier = Modifier.size(20.dp))
                    }
                }
            }

            // Active Output Speakers (Bluetooth Speaker / EarPods / Phone Speaker)
            if (outputs.isNotEmpty()) {
                Text("Connected Speakers / Output", style = MaterialTheme.typography.labelMedium, color = Color(0xFF9AA7B4))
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
