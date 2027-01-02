package com.klipzu.app.dj

import android.content.Context
import android.media.AudioDeviceInfo
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.DefaultAudioTrackBufferSizeProvider
import com.klipzu.app.R
import com.klipzu.app.dj.midi.MidiAction
import com.klipzu.app.download.MediaSaver
import com.klipzu.app.library.LocalMedia
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** A song or video on its way to a deck. */
@androidx.compose.runtime.Immutable
data class DjTrack(
    val uri: Uri, val title: String, val artist: String?, val isVideo: Boolean,
    /** Known already for songs found online. */
    val info: TrackInfo? = null,
    /** The DJ chose it, so it may also choose when to play it. */
    val fromSet: Boolean = false,
    /** [info] only covers the beginning: enough to start, and the rest is listened to while it plays. */
    val glance: Boolean = false,
    /** You put it in its place in Up next, so it's played in that order whoever chose it. */
    val pinned: Boolean = false,
    /** Unique queue identity so duplicate URIs reorder and animate cleanly. */
    val uid: Long = nextUid(),
    /** Optional Media3 SimpleCache key for instant Play-While-Caching remote streams. */
    val cacheKey: String? = null,
) {
    /** The DJ may play it whenever it fits best. */
    val free get() = fromSet && !pinned

    constructor(m: LocalMedia) : this(m.uri, m.title, m.artist, m.kind == LocalMedia.Kind.VIDEO)

    companion object {
        private val seq = java.util.concurrent.atomic.AtomicLong(1L)
        fun nextUid(): Long = seq.getAndIncrement()
    }
}

/** One deck: its player, its sound path, and everything the screen shows about it. Change it through [DjMixer]. */
@OptIn(UnstableApi::class)
class Deck(val id: String, val accent: Color, context: Context, recorder: MixRecorder, speaker: SecondSpeaker) {
    internal val processor = DjAudioProcessor()
    /** The player's volume, for the recording (the tap hears the sound before it). */
    @Volatile internal var gain = 0f
    val player: ExoPlayer

    var track by mutableStateOf<DjTrack?>(null)
        internal set
    var isPlaying by mutableStateOf(false)
        internal set
    var posMs by mutableLongStateOf(0L)
        internal set
    var durMs by mutableLongStateOf(0L)
        internal set
    var volume by mutableFloatStateOf(1f)
    /** The chosen tempo. For a moment the player may run a little faster or slower to catch the beat. */
    var speed by mutableFloatStateOf(1f)
        internal set
    /** 0 when unknown. */
    var bpm by mutableFloatStateOf(0f)
        internal set
    var beatMs by mutableFloatStateOf(0f)
        internal set
    var peaks by mutableStateOf<ByteArray?>(null)
        internal set
    var bass by mutableStateOf<ByteArray?>(null)
        internal set
    var highs by mutableStateOf<ByteArray?>(null)
        internal set
    var mids by mutableStateOf<ByteArray?>(null)
        internal set
    /** Master Tempo / Key Lock: when true, BPM sync preserves natural vocal pitch. */
    var keyLock by mutableStateOf(true)
        internal set
    var analyzing by mutableStateOf(false)
        internal set
    var synced by mutableStateOf(false)
        internal set
    var fx by mutableStateOf(DjPresets.first().fx)
        internal set
    var preset by mutableStateOf<String?>(DjPresets.first().name)
        internal set
    /** The DJ effect that is on, and how much of it. It ends with the song. */
    var unit by mutableStateOf<DjUnit?>(null)
        internal set
    var unitAmount by mutableFloatStateOf(0.6f)
        internal set
    /** The song's own key, see [DjKey]. */
    internal var ownKey by mutableStateOf(DjKey.UNKNOWN)
    /** Half steps up or down from the song's own key. */
    var pitch by mutableStateOf(0)
        internal set
    /** The key you hear. */
    val key get() = DjKey.shifted(ownKey, pitch)
    /** How far a hand turned the record while scratching, in ms of song. */
    internal var hand by mutableFloatStateOf(0f)
    internal var loudness = 0f
    internal var trim = 0f
    internal var depth = 0f
    internal var beatSure = 1f
    /** A way of ending the song that is under way, and when it's over. */
    internal var ending: Ending? = null
    internal var endingAt = 0L
    var meter by mutableFloatStateOf(0f)
        internal set
    /** Beats in the loop that is on, or 0. */
    var loopBeats by mutableFloatStateOf(0f)
        internal set
    /** Beats in the loop held with a finger, or 0. */
    var rollBeats by mutableFloatStateOf(0f)
        internal set
    var loopStart by mutableLongStateOf(0L)
        internal set
    var loopLength by mutableLongStateOf(0L)
        internal set
    var cueMs by mutableLongStateOf(0L)
        internal set
    val hotCues = mutableStateListOf<Long?>(null, null, null, null, null, null, null, null)
    /** Live 4-stem gain multipliers (1f = active, 0f = killed). */
    var stemVocal by mutableFloatStateOf(1f)
        internal set
    var stemDrum by mutableFloatStateOf(1f)
        internal set
    var stemBass by mutableFloatStateOf(1f)
        internal set
    var stemMelody by mutableFloatStateOf(1f)
        internal set
    /** Per-deck Pre-Fader Listen (Headphone Cue) toggle for Split Cue mode. */
    var pflCue by mutableStateOf(false)
        internal set
    /** Extra bars granted by Co-Pilot '+8 Bars' override for this track. */
    internal var mixOutExtendMs by mutableFloatStateOf(0f)

    /** Where the song under the loop was when the loop began. */
    internal var loopBase = 0L
    /** Loaded, but not played yet. */
    internal var fresh by mutableStateOf(false)
    /** What is being done to the song from now on, until it's changed. */
    internal var ride = DjRide()
    /** What is going to be done to it, and when. */
    internal var plan: DjPlan?
        get() = processor.plan
        set(value) { processor.plan = value }
    /** What is being done to the sound you hear now. */
    internal val hands: DjRide get() = plan?.at(player.currentPosition.toFloat()) ?: ride
    /** The kind of music, as far as the DJ can tell. */
    internal var style by mutableStateOf(DjStyle.PARTY)
    internal var styled = false
    /** Known once the song has been listened to. */
    internal var parts: SongParts? = null
    /** Pre-planned deterministic track-level remix script for the current play window. */
    internal var script: DjBrain.PerformanceScript? = null
    internal var anchors: RemixAnchors? = null
    /** Bars already executed or skipped in [script] (seek-safe duplicate guard). */
    internal val executedScriptBars = HashSet<Int>()
    /** True once this track has been audible on-air long enough to record in [DjPlayHistory]. */
    internal var onAirRecorded = false
    internal var onAirMs = 0L
    /** An online song on its way to this deck. */
    var coming by mutableStateOf<Coming?>(null)
        internal set
    internal var fetching: Job? = null
    internal var analysis: Job? = null
    internal val taps = ArrayList<Long>()
    internal var tapped = false

    // Beat matching.
    internal var settleAt = 0L
    internal var nudgeUntil = 0L
    /** Beat error before the last nudge began, and commanded nudge distance (ms). */
    internal var nudgeFrom = 0f
    internal var nudged = 0f
    internal var jumpsLeft = 0
    internal val offsets = ArrayList<Float>()
    /** A moment of the other deck's song (ms) and the moment of this one that must be heard with it. */
    internal var anchor: Pair<Float, Float>? = null
    /** The next start of the sound is our own jump to the beat, not yours. */
    internal var jumping = false
    internal val jump = BeatJump()
    internal var resumeAfterScrub = false
    internal var pinnedCacheKey: String? = null

    val looping get() = loopLength > 0L
    /** The tempo you hear, or 0. */
    val liveBpm get() = bpm * speed
    internal val beatLength get() = 60_000f / if (bpm > 0f) bpm else 120f

    init {
        val feed = DeckFeed(recorder::run)
        val second = DeckFeed(speaker::run)
        val tap = PcmTap { pcm, frames, channels, rate -> feed.onPcm(pcm, frames, channels, rate, gain); second.onPcm(pcm, frames, channels, rate, gain) }
        // A short buffer, so knobs, loops and the crossfader are heard at once.
        val renderers = object : DefaultRenderersFactory(context) {
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
                DeckSink(DefaultAudioSink.Builder(context)
                    .setAudioProcessorChain(DeckAudioChain(processor, tap) { feed.onSpeed(it); second.onSpeed(it) })
                    .setAudioTrackBufferSizeProvider(
                        DefaultAudioTrackBufferSizeProvider.Builder()
                            .setMinPcmBufferDurationUs(40_000).setMaxPcmBufferDurationUs(80_000).setPcmBufferMultiplicationFactor(1)
                            .build()
                    )
                    .build(), processor, feed, second)
        }
        player = ExoPlayer.Builder(context, renderers)
            .setMediaSourceFactory(
                androidx.media3.exoplayer.source.DefaultMediaSourceFactory(DjStreamCache.dataSourceFactory(context)),
            )
            // Two players asking for audio focus would pause each other, so the screen asks for both.
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), false)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
    }

    /** How much of the song (ms) is already on its way to the speaker and can't be changed any more. */
    internal fun ahead(): Float = (processor.songUs / 1000f - player.currentPosition).let { if (processor.songUs >= 0 && it in 0f..1_500f) it else 150f } + 60f

    /** Where the sound is, also inside a loop (the player itself goes on under it). */
    internal fun position(): Long {
        val raw = player.currentPosition.coerceAtLeast(0)
        return if (looping) DjMath.loopPosition(loopStart, loopLength, raw - loopBase) else raw
    }
}

/**
 * Jumping to the beat takes the player a moment, longer for some files than others, and the other song plays on
 * meanwhile. This learns how long, so the next jump aims ahead.
 */
internal class BeatJump {
    private var lag = 0f
    private var jumped = false

    /** How far to jump (ms you hear) when the beat is [off] away. */
    fun aim(off: Float): Float { jumped = true; return off + lag }

    /** The beat was measured to be [off] away. */
    fun landed(off: Float) { if (jumped) lag = (lag + off).coerceIn(0f, 600f); jumped = false }

    /** Something else moved the song: the next reading says nothing about the last jump. */
    fun forget() { jumped = false }
}

/** The most a song's speed changes to catch the beat while nobody hears it. */
private const val HURRY = 0.4f

/**
 * How much faster (or slower, below 0) a song plays to make up for being [off] ms behind the beat, and for how many ms.
 * It may hurry while nobody hears it, which is for [silent] ms more. After that it takes its time, so the change isn't heard.
 */
internal fun beatNudge(off: Float, silent: Long): Pair<Float, Long> {
    val hurry = silent > 500
    // In silence it's quick, so there is time to look again before the song is heard.
    val by = if (hurry) (abs(off) / 800f).coerceIn(0.02f, HURRY) else (abs(off) / 1_500f).coerceIn(0.02f, 0.03f)
    val ms = (abs(off) / by).toLong()
    return (if (off > 0) by else -by) to if (hurry) min(ms, silent) else ms
}

/** A named set of effects. The names are names of music, the same in every language. */
class DjPreset(val name: String, val fx: DjFxParams)

/** Ways to hear music that are popular now. They work on every song, until you switch them off. */
enum class Vibe(val label: Int, val speed: Float = 1f) {
    OFF(R.string.dj_vibe_off), SLOWED(R.string.dj_vibe_slowed, 0.85f), SPED_UP(R.string.dj_vibe_sped, 1.2f), AROUND(R.string.dj_vibe_8d), NEXT_ROOM(R.string.dj_vibe_room);

    fun on(p: DjFxParams) = when (this) {
        OFF, SPED_UP -> p
        SLOWED -> p.copy(reverbWet = max(p.reverbWet, 0.32f))
        AROUND -> p.copy(orbit = true, reverbWet = max(p.reverbWet, 0.12f))
        NEXT_ROOM -> p.copy(filterSweep = if (p.filterSweep == 0f) -0.62f else p.filterSweep, reverbWet = max(p.reverbWet, 0.22f))
    }
}

val DjPresets = listOf(
    DjPreset("Party Boost", DjFxParams(bassBoost = 0.65f, low = 0.05f, mid = -0.08f, high = 0.25f, spatialWidth = 0.15f)),
    DjPreset("Hip-hop", DjFxParams(bassBoost = 0.80f, low = 0.15f, mid = -0.05f, high = 0.15f, spatialWidth = 0.10f)),
    DjPreset("Pop", DjFxParams(bassBoost = 0.40f, low = -0.05f, mid = 0.15f, high = 0.25f, spatialWidth = 0.20f)),
    DjPreset("Jazz", DjFxParams(bassBoost = 0.20f, low = 0.10f, mid = 0.05f, high = 0.12f, spatialWidth = 0.25f, reverbWet = 0.10f)),
    DjPreset("EDM", DjFxParams(bassBoost = 0.75f, mid = -0.15f, high = 0.35f, spatialWidth = 0.35f)),
    DjPreset("Budots", DjFxParams(bassBoost = 0.90f, low = 0.10f, mid = 0.05f, high = 0.35f, spatialWidth = 0.20f)),
    DjPreset("Rock", DjFxParams(bassBoost = 0.35f, low = 0.15f, mid = -0.10f, high = 0.30f, spatialWidth = 0.15f)),
    DjPreset("R&B", DjFxParams(bassBoost = 0.60f, low = 0.15f, mid = 0.05f, high = 0.10f, spatialWidth = 0.20f, reverbWet = 0.06f)),
    DjPreset("K-pop", DjFxParams(bassBoost = 0.50f, mid = 0.10f, high = 0.35f, spatialWidth = 0.30f)),
    DjPreset("Reggae", DjFxParams(bassBoost = 0.70f, low = 0.25f, mid = -0.10f, high = 0.05f, spatialWidth = 0.15f, reverbWet = 0.08f)),
    DjPreset("House", DjFxParams(bassBoost = 0.65f, low = 0.05f, mid = -0.05f, high = 0.25f, spatialWidth = 0.30f)),
    DjPreset("Acoustic", DjFxParams(bassBoost = 0.10f, low = 0.05f, mid = 0.12f, high = 0.18f, spatialWidth = 0.15f, reverbWet = 0.08f)),
    DjPreset("Chill", DjFxParams(bassBoost = 0.35f, low = 0.10f, mid = -0.05f, high = -0.10f, spatialWidth = 0.30f, reverbWet = 0.12f)),
    DjPreset("Club", DjFxParams(bassBoost = 0.45f, spatialWidth = 0.30f, low = 0.30f, mid = 0.05f, high = 0.25f, reverbWet = 0.14f)),
    DjPreset("Bass Drop", DjFxParams(bassBoost = 0.90f, spatialWidth = 0.25f, low = 0.70f, mid = -0.10f, high = 0.15f, reverbWet = 0.08f)),
    DjPreset("Echo Dub", DjFxParams(bassBoost = 0.40f, spatialWidth = 0.45f, low = 0.25f, mid = 0.10f, high = 0.20f, echoWet = 0.42f, reverbWet = 0.28f)),
    DjPreset("Party 3D", DjFxParams(bassBoost = 0.60f, spatialWidth = 0.85f, low = 0.35f, mid = 0.15f, high = 0.35f, echoWet = 0.15f, reverbWet = 0.34f)),
    DjPreset("Vocal", DjFxParams(bassBoost = 0.15f, spatialWidth = 0.20f, low = -0.20f, mid = 0.65f, high = 0.35f, echoWet = 0.10f, reverbWet = 0.18f)),
    DjPreset("Flat", DjFxParams()),
)

/**
 * The whole console without its screen: two decks, crossfader, beat matching, loops, automatic mixing, pads,
 * mic and recording. Runs on the main thread; call [tick] about 20 times a second.
 */
@OptIn(UnstableApi::class)
class DjMixer(
    context: Context,
    private val scope: CoroutineScope,
    /** Asks for the phone's sound. False during a call. */
    private val mayPlay: () -> Boolean,
    private val onCantPlay: (DjTrack) -> Unit = {},
) {
    private val app = context.applicationContext
    private val recorder = MixRecorder(app)
    private val micSource = MixTimeline.Source()
    private val store = TrackStore(File(app.filesDir, "dj"))
    @kotlin.OptIn(ExperimentalCoroutinesApi::class)
    private val storeThread = Dispatchers.IO.limitedParallelism(1)
    private val storeScope = CoroutineScope(kotlinx.coroutines.SupervisorJob() + storeThread)

    /** Plays everything on another speaker as well. */
    val speaker = SecondSpeaker(app)

    val a = Deck("A", DECK_A, app, recorder, speaker)
    val b = Deck("B", DECK_B, app, recorder, speaker)
    val decks = listOf(a, b)

    val pads = PartySfxBoard(app, object : PadListener {
        override fun mayPlay() = this@DjMixer.mayPlay()
        override val listening get() = recorder.recording || speaker.playing != null
        override fun heard(voice: PartySfxBoard.Voice, pcm: FloatArray, frames: Int, channels: Int, rate: Int, volume: Float) {
            recorder.write(voice.inRecording, pcm, frames, channels, rate, volume)
            speaker.write(voice.onSpeaker, pcm, frames, channels, rate, volume)
        }
    })
    val mic = PartyMicRouter(app, scope, { pcm, frames, rate -> recorder.write(micSource, pcm, frames, 1, rate, 1f) }, ::onCall)

    // ---- Speakers ----

    /** The speaker you chose for the music, by its id, or null for the one Android picks. */
    var output by mutableStateOf<Int?>(null)
        private set
    /** Split-Cue Headphone PFL: Mono Master on Left, Mono Cue (off-crossfader deck) on Right. */
    var splitCue by mutableStateOf(false)
        private set
    private var outputDevice: AudioDeviceInfo? = null
    /** Where the music is sent now, or null for where Android wants it. */
    private var sentTo: AudioDeviceInfo? = null
    private val hold = SpeakerHold()
    private var inCall = false
    private var afterCall: Job? = null

    fun playOn(speaker: AudioEndpoint?) {
        output = speaker?.id
        outputDevice = speaker?.deviceInfo
        if (speaker != null && this.speaker.playing == speaker.id) this.speaker.stop()
        route()
        sizeUp(mic.outputs.value)
    }

    /** A headset whose mic is in use only plays calls, so the music becomes part of the call. */
    private fun onCall(on: Boolean, lost: Boolean) {
        inCall = on
        afterCall?.cancel()
        // Android announces the change like headphones being pulled out, which would pause the music.
        if (on) decks.forEach { it.player.setHandleAudioBecomingNoisy(false) }
        else afterCall = scope.launch { delay(3_000); decks.forEach { it.player.setHandleAudioBecomingNoisy(true) } }
        if (lost && output == null) decks.forEach { it.player.pause() }
        route()
    }

    private fun route() {
        // Music on another speaker than the headset keeps its full quality.
        val join = inCall && (outputDevice == null || outputDevice?.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
        val device = if (join) null else outputDevice
        val sound = AudioAttributes.Builder().setUsage(if (join) C.USAGE_VOICE_COMMUNICATION else C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build()
        for (d in decks) {
            if (d.player.audioAttributes != sound) d.player.setAudioAttributes(sound, false)
            d.player.setPreferredAudioDevice(device)
        }
        sentTo = device
        pads.device = device
        pads.inCall = join
        mic.voiceOn = voiceDevice ?: device
    }

    private fun sizeUp(all: List<AudioEndpoint>) {
        small = outputDevice?.let { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER } ?: all.all { it.deviceInfo.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
        decks.forEach(::pushFx)
    }

    /** Where your voice comes out, by its id, or null for along with the music. */
    var voiceOutput by mutableStateOf<Int?>(null)
        private set
    private var voiceDevice: AudioDeviceInfo? = null
    fun voiceOn(speaker: AudioEndpoint?) {
        voiceOutput = speaker?.id
        voiceDevice = speaker?.deviceInfo
        route()
    }

    /** A speaker you chose is gone. */
    private fun checkSpeakers(all: List<AudioEndpoint>) {
        // Android may give the same speaker a new number while it plays.
        fun find(id: Int, was: AudioDeviceInfo?) = all.firstOrNull { it.id == id } ?: all.firstOrNull { it.deviceInfo.type == was?.type && it.deviceInfo.productName?.toString() == was.productName?.toString() }
        output?.let { id -> find(id, outputDevice).let { if (it?.id != id && (it != null || outputDevice?.type != AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)) playOn(it) } }
        voiceOutput?.let { id -> find(id, voiceDevice).let { if (it?.id != id && (it != null || voiceDevice?.type != AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)) voiceOn(it) } }
    }

    /** 0f = only A, 1f = only B. */
    var crossfader by mutableFloatStateOf(0f)
        private set
    /** Off at first: for singing along the music has to stay as it is. */
    var autoDuck by mutableStateOf(false)
    /** The crossfader only fades at its very ends, for quick cuts and scratching. */
    var sharpFader by mutableStateOf(false)
    private var duck = 1f
    /** Transient audio-focus ducking (e.g. 0.25f on AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK, 1f on GAIN). */
    internal var focusDuck = 1f
    /** Persistent cross-session play history & per-vibe seed rotation store. */
    internal val playHistory = DjPlayHistory(File(app.filesDir, "dj/play_history.json"))
    /** The sound comes out of the phone itself. */
    private var small = false

    var autoDj by mutableStateOf(false)
        private set
    /** How long an automatic mix from one song to the next takes, in beats. */
    var mixBeats by mutableStateOf(16)
    val queue = mutableStateListOf<DjTrack>()
    /** Songs Auto DJ may pick from when the queue is empty. */
    var library: List<LocalMedia> = emptyList()
    private val recent = ArrayDeque<Uri>()
    private var failures = 0

    var recording by mutableStateOf(false)
        private set
    /** The last recording is still being written to the phone. */
    var savingRecording by mutableStateOf(false)
        private set
    var recordingSince = 0L
        private set

    /** Whether Auto DJ remixes: the best part of each song, different mixes and tricks. Off: plain, whole songs. */
    var remix by mutableStateOf(true)
    private val prefs = app.getSharedPreferences("dj_mixer", Context.MODE_PRIVATE)
    /** How much the DJ does while it remixes. Remembered. */
    var energy by mutableStateOf(DjEnergy.entries.firstOrNull { it.name == prefs.getString("energy", null) } ?: DjEnergy.SKILLED)
        private set
    fun changeEnergy(to: DjEnergy) {
        energy = to
        brain.energy = to
        prefs.edit().putString("energy", to.name).apply()
        rebuildAllScripts()
    }
    /** Active DJ Persona shaping transition vocabulary, phrasing, and Energy Arc pacing. */
    var persona by mutableStateOf(DjPersona.entries.firstOrNull { it.name == prefs.getString("persona", null) } ?: DjPersona.CLUB_RESIDENT)
        private set
    fun changePersona(to: DjPersona) {
        persona = to
        brain.persona = to
        prefs.edit().putString("persona", to.name).apply()
        optimizeQueue()
        rebuildAllScripts()
    }
    /** Active MC Mic voice FX preset. */
    var micPreset by mutableStateOf(MicPreset.CLEAN)
        private set
    fun selectMicPreset(to: MicPreset) {
        micPreset = to
        mic.micPreset = to
    }

    /** Viral Live Remix: instant pure-DSP club drum-bed genre flip, beat-synced fader chop, and custom DJ producer tag. */
    var genreFlip by mutableStateOf(GenreFlip.OFF)
        private set
    fun selectGenreFlip(to: GenreFlip) {
        genreFlip = if (genreFlip == to) GenreFlip.OFF else to
        decks.forEach(::pushFx)
    }

    var chopPattern by mutableStateOf(ChopPattern.OFF)
        private set
    fun selectChopPattern(to: ChopPattern) {
        chopPattern = if (chopPattern == to) ChopPattern.OFF else to
        decks.forEach(::pushFx)
    }

    var preDropMute by mutableStateOf(false)
        private set
    fun togglePreDropMute(on: Boolean) {
        if (preDropMute != on) {
            preDropMute = on
            decks.forEach(::pushFx)
        }
    }

    var viralRemixMode by mutableStateOf(prefs.getBoolean("viral_remix", false))
        private set
    fun toggleViralRemixMode() {
        viralRemixMode = !viralRemixMode
        prefs.edit().putBoolean("viral_remix", viralRemixMode).apply()
    }

    var hasProducerTag by mutableStateOf(DjTagStore.hasTag(app))
        private set

    fun triggerProducerTag() {
        val lead = if (crossfader <= 0.5f) a else b
        lead.processor.triggerProducerTag()
    }

    fun saveDefaultOrCustomTag(pcm: FloatArray? = null) {
        scope.launch(Dispatchers.IO) {
            val raw = pcm ?: DjTagStore.synthesizeDefaultTag()
            val processed = DjTagStore.savePcm(DjTagStore.tagFile(app), raw, micPreset)
            a.processor.setProducerTag(processed)
            b.processor.setProducerTag(processed)
            withContext(Dispatchers.Main) { hasProducerTag = true }
        }
    }

    /** Live Co-Pilot HUD state shown above the crossfader while Auto DJ is active. */
    internal data class CoPilotState(
        val beatsUntilMix: Int,
        val nextMix: Mix,
        val nextTrackTitle: String,
        val nextTrackKey: String,
        val arcStage: EnergyArc.Stage,
        val extendedBars: Int = 0,
    )
    internal var coPilot by mutableStateOf<CoPilotState?>(null)
        private set
    private var forcedNextMix: Mix? = null
    private val copilotCycle = listOf(
        Mix.RUNNING_DROP_SWAP,
        Mix.HOOK_TEASE_MASHUP,
        Mix.SYLLABLE_STUTTER_SWITCH,
        Mix.STUTTER_ESCALATE_BREATH_DROP,
        Mix.ACAPELLA_ECHO_OUT,
        Mix.INTRO_LOOP_BLEND,
        Mix.BUILD,
        Mix.MASHUP_DROP,
        Mix.TONE_PLAY,
        Mix.SPIN,
        Mix.BLEND,
    )

    /** Kaoss-style XY Touch FX Pad modes. */
    enum class XyFxMode { FILTER_REVERB, DOTTED_ECHO_HPF, FLANGER_SWEEP }

    /** Most recent completed mix recording + logged chapters for 1-tap Video Export. */
    var lastRecordedMix by mutableStateOf<MediaSaver.Saved?>(null)
        private set
    var lastRecordedChapters by mutableStateOf<List<TrackChapter>>(emptyList())
        private set

    var songLength by mutableStateOf(SongLength.MEDIUM)
    /** What the DJ is doing right now (a text), or null. */
    var doing by mutableStateOf<Int?>(null)
        private set
    /** While a set of songs from the internet plays, nothing else comes in between. */
    internal var onlyQueue = false
    /** The music ran out while the next song was still on its way. */
    private var ranOut = false
    /** What you asked the Live DJ for: a hint for what kind of music the songs are. */
    internal var wish: String? = null
    /** The DJ chooses the sound of every song by the kind of music it is. */
    var autoSound by mutableStateOf(true)
        private set
    /** The DJ may play a funny sound now and then. */
    var jokes by mutableStateOf(true)
    var vibe by mutableStateOf(Vibe.OFF)
        private set
    private var lastScriptEnergy = energy
    private var lastScriptLength = songLength
    private var lastScriptJokes = jokes

    /** Layers a live, tempo-locked, genre-matched DJ drum groove over the leading deck. */
    var beatLayer by mutableStateOf(false)
        private set

    fun toggleBeatLayer(on: Boolean = !beatLayer) {
        beatLayer = on
        syncBeatLayer()
    }

    private fun syncBeatLayer() {
        val lead = if (beatLayer) leading().takeIf { it.isPlaying && it.bpm > 0f } else null
        val kit = pads.kit ?: DrumKit.synth()
        for (d in decks) {
            val confident = (d.parts?.beatSure ?: d.beatSure) >= DjBrain.MIN_POCKET_BEAT_SURE
            d.processor.beatGroove = if (d === lead && confident && fade == null && trick != Trick.DRUMS) {
                DjAudioProcessor.BeatGroove(
                    d.beatLength, d.parts?.drop ?: d.beatMs, d.style, kit,
                    aggressive = energy == DjEnergy.AGGRESSIVE,
                    trackBassShare = d.info()?.let(DjStyle::bassShare) ?: 0.65f,
                )
            } else null
        }
    }

    private val brain = DjBrain().also { it.energy = energy; it.persona = persona; it.loadFrom(prefs) }
    internal var random by brain::random
    /** Songs mixed in since the set began, for its ups and downs. */
    private var played = 0
    /** Rolling window of the most recent 3 artists played so Auto DJ avoids back-to-back artist repeats. */
    private val recentArtistList = ArrayDeque<String>()
    internal fun recentArtists(): List<String> = recentArtistList.toList()

    private var trick by mutableStateOf<Trick?>(null)
    /** True when the current trick was initiated by Auto DJ rather than a manual tap. */
    private var trickAuto = false
    /** The deck of the trick, and its first and last moment in song time. */
    private var trickDeck: Deck? = null
    private var trickFrom = 0f
    private var trickTo = 0f
    /** The phrase a trick was already chosen for. */
    private var trickPhrase = Int.MIN_VALUE
    /** The phrase whose middle was already looked at. */
    private var fillPhrase = Int.MIN_VALUE

    /**
     * On the way from one song to the next. The mix begins when [from] is at [at] and [to] at [entry] (both in ms
     * of their songs), and takes [beats] beats of the old song. Before that, the new song already plays without a
     * sound, so it's exactly in time when you hear it; the way DJs use their headphones.
     */
    private class Fade(
        val from: Deck, val to: Deck, val mix: Mix?, val at: Float, val beat: Float, val beats: Float,
        val entry: Float, val startAt: Float, val cue: Long, val slider: Float,
        val rampFromSpeed: Float = from.speed, val rampToSpeed: Float = from.speed,
    ) {
        val end = at + beats * beat
        var started = false
        var checked = false
        /** The start of the new song was measured. */
        var timed = false
    }
    /** How long a song takes to sound after it's started, ms: learned from every mix, so the next one is on time at once. */
    private var startLag = 0f
    /** How much further a change of speed really moves a song than it was meant to. A busy phone ends it late, every time. */
    private var overshoot = 1f
    private var fade by mutableStateOf<Fade?>(null)
    /** Both songs are to be heard at the moment. */
    private var sharing = false
    private fun share(on: Boolean) { if (sharing != on) { sharing = on; decks.forEach(::pushFx) } }
    val mixing get() = fade != null
    /** The trick that is on now. */
    val tricking get() = trick
    private var glideAt = 0L

    init {
        scope.launch(Dispatchers.IO) {
            val loaded = DjTagStore.loadPcm(DjTagStore.tagFile(app)) ?: DjTagStore.synthesizeDefaultTag()
            a.processor.setProducerTag(loaded)
            b.processor.setProducerTag(loaded)
        }
        scope.launch {
            mic.outputs.collect { all ->
                checkSpeakers(all)
                sizeUp(all)
            }
        }
        decks.forEach { d ->
            pushFx(d)
            d.player.addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    d.isPlaying = isPlaying
                    if (isPlaying) { 
                        d.fresh = false; failures = 0
                        if (d.jumping) d.jumping = false else lookForBeat(d)
                    }
                }

                override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                    if (playWhenReady && !mayPlay()) d.player.pause()
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_ENDED) ended(d)
                }

                override fun onPlayerError(error: PlaybackException) {
                    d.track?.let(onCantPlay)
                    clearDeck(d)
                    failures++
                    // A broken file must not end the party.
                    if (autoDj && fade == null && !other(d).isPlaying) ranOut = true
                }
            })
        }
    }

    fun other(d: Deck) = if (d === a) b else a
    private var lastOnAirTick = 0L
    private fun now() = SystemClock.elapsedRealtime()

    // ---- Songs ----

    /** Finds the tempo and waveform of a song, or remembers them from last time. */
    suspend fun listen(uri: Uri): TrackInfo? {
        val key = uri.toString()
        withContext(storeThread) { store.load(key) }?.info?.let { return it }
        val info = withContext(Dispatchers.IO) { runCatching { TrackReader.analyze(app, uri, { !isActive }) {} }.getOrNull() } ?: return null
        withContext(storeThread) { store.save(key, TrackStore.Saved(info, listOf(null, null, null, null))) }
        return info
    }

    /** Like [listen], but no further than it takes to start the song well. Second: whether that was all of it. */
    suspend fun glance(uri: Uri): Pair<TrackInfo, Boolean>? {
        withContext(storeThread) { store.load(uri.toString()) }?.info?.let { return it to true }
        return withContext(Dispatchers.IO) {
            var enough: TrackInfo? = null
            val all = runCatching {
                TrackReader.analyze(app, uri, { !isActive || enough != null }) { 
                    // Some videos tell a story first: go on until there's music.
                    val seconds = it.peaks.size / TrackInfo.PEAKS_PER_SECOND
                    if (seconds >= GLANCE_SEC && (seconds >= 150 || SongParts.of(it).sure)) enough = it
                }
            }.getOrNull()
            all?.let { it to true } ?: enough?.let { it to false }
        }
    }

    /** Finds out what kind of music it is, and gives it the sound that goes with that. */
    private fun taste(d: Deck, info: TrackInfo?) {
        val t = d.track ?: return
        d.style = DjStyle.of(t.title, t.artist, wish.takeIf { t.fromSet }, info)
        if (autoSound) {
            d.fx = DjStyle.sound(d.style, info).copy(noVoice = d.fx.noVoice)
            d.preset = d.style.preset
        }
        pushFx(d)
    }

    fun chooseSounds(on: Boolean) {
        autoSound = on
        if (on) decks.forEach { d -> taste(d, d.info()) }
    }

    private fun Deck.info(): TrackInfo? {
        return TrackInfo(bpm, beatMs, peaks ?: return null, bass ?: return null, ownKey, loudness, depth, highs ?: ByteArray(0), mids ?: ByteArray(0), beatSure)
    }

    private fun rebuildScript(d: Deck) {
        val parts = d.parts ?: return
        val songMs = d.durMs.takeIf { it > 0L } ?: (d.peaks?.size?.let { it * 1_000L / TrackInfo.PEAKS_PER_SECOND } ?: 180_000L)
        val playBudget = if (songLength.ms > 0L) songLength.ms else songMs
        val mixMsVal = mixMs(d).toLong()
        val mixIn = parts.mixInFor(songLength)
        val mixOut = parts.mixOutMs(playBudget, songMs, mixMsVal).toFloat().coerceAtLeast(mixIn + 8f * parts.beat)
        val built = brain.buildScript(parts, d.style, mixIn, mixOut, energy, jokes)
        d.script = built
        d.executedScriptBars.clear()
        Log.i(
            "KlipzuDj",
            "SCRIPT track=${d.track?.title} bpm=${"%.1f".format(d.bpm)} beatSure=${"%.2f".format(parts.beatSure)} replayGain=${"%.1f".format(d.trim)}dB mixIn=${mixIn.toLong()}ms mixOut=${mixOut.toLong()}ms plannedMoves=${built.moves.map { "${it.trick}@bar${it.bar}" }}",
        )
    }

    private fun rebuildAllScripts() {
        lastScriptEnergy = energy
        lastScriptLength = songLength
        lastScriptJokes = jokes
        decks.forEach { if (it.parts != null) rebuildScript(it) }
    }

    /** [all]: the whole song was heard. Before that its tempo is known, but not its best part. */
    private fun learn(d: Deck, info: TrackInfo, all: Boolean = true) {
        d.peaks = info.peaks; d.bass = info.bass
        d.highs = info.highs.takeIf { it.isNotEmpty() }
        d.mids = info.mids.takeIf { it.isNotEmpty() }
        if (!d.tapped) { d.bpm = info.bpm; d.beatMs = info.beatMs }
        d.beatSure = info.beatSure
        if (all) {
            val sp = SongParts.of(info)
            d.parts = sp
            val baseAnchors = DjMotifFinder.find(info, sp)
            d.anchors = baseAnchors
            val tr = d.track
            if (tr != null && info.bpm > 0f) {
                scope.launch {
                    val refined = DjMotifFinder.fetchSyncedLrcAnchors(tr.title, tr.artist, baseAnchors, info.beatMs, 60_000f / info.bpm)
                    if (d.track === tr) d.anchors = refined
                }
            }
        }
        d.ownKey = info.key
        d.loudness = info.loudness
        d.trim = info.trim
        d.depth = info.depth
        // Once: a song whose sound changes while it plays sounds broken.
        if (!d.styled && info.bpm > 0f) { d.styled = true; taste(d, info) }
        if (all) rebuildScript(d)
        pushFx(d)
    }

    fun load(d: Deck, track: DjTrack) {
        if (d.coming != null) { d.fetching?.cancel(); d.coming = null }
        endTrick()
        if (fade?.let { it.from === d || it.to === d } == true) cancelFade()
        d.analysis?.cancel()
        dropLoop(d)
        endEnding(d)
        d.processor.newSong()
        d.ownKey = DjKey.UNKNOWN; d.loudness = 0f; d.trim = 0f; d.beatSure = 1f
        setPitch(d, 0)
        d.track = track
        d.anchor = null
        d.styled = false
        taste(d, null)
        d.posMs = 0; d.durMs = 0; d.cueMs = 0
        d.bpm = 0f; d.beatMs = 0f; d.peaks = null; d.bass = null; d.highs = null; d.mids = null; d.tapped = false; d.taps.clear()
        d.synced = false
        d.parts = null
        d.script = null
        d.executedScriptBars.clear()
        d.onAirRecorded = false
        d.onAirMs = 0L
        d.stemVocal = 1f; d.stemDrum = 1f; d.stemBass = 1f; d.stemMelody = 1f
        d.mixOutExtendMs = 0f
        d.ride = DjRide()
        d.unit = null
        for (i in d.hotCues.indices) d.hotCues[i] = null
        d.fresh = true
        setSpeed(d, vibe.speed)
        DjStreamCache.unpin(d.pinnedCacheKey)
        d.pinnedCacheKey = track.cacheKey
        DjStreamCache.pin(track.cacheKey)
        d.player.pause()
        d.player.setMediaItem(
            MediaItem.Builder().setUri(track.uri)
                .apply { track.cacheKey?.let { setCustomCacheKey(it) } }
                .setMediaMetadata(MediaMetadata.Builder().setTitle(track.title).setArtist(track.artist ?: "DJ Studio · Deck ${d.id}").build())
                .build()
        )
        d.player.prepare()
        recent.remove(track.uri); recent.addLast(track.uri)
        while (recent.size > 40) recent.removeFirst()
        track.artist?.trim()?.takeIf { it.isNotEmpty() }?.let { art ->
            recentArtistList.removeAll { it.equals(art, ignoreCase = true) }
            recentArtistList.addLast(art)
            while (recentArtistList.size > 3) recentArtistList.removeFirst()
        }

        val key = track.cacheKey ?: track.uri.toString()
        d.analyzing = track.info == null || track.glance
        track.info?.let { learn(d, it) }
        d.analysis = scope.launch {
            val saved = withContext(storeThread) { store.load(key) }
            saved?.cues?.forEachIndexed { i, c -> if (i < d.hotCues.size && d.hotCues[i] == null) d.hotCues[i] = c }
            if (track.info != null && !track.glance) return@launch
            val began = now()
            val cached = saved?.info
            if (cached != null) {
                d.analyzing = false
                learn(d, cached)
                if (saved.needsUpgrade && track.cacheKey == null) {
                    val upgraded = withContext(Dispatchers.IO) {
                        runCatching { TrackReader.analyze(app, track.uri, { !isActive }) {} }.getOrNull()
                    }
                    if (upgraded != null && d.track === track) {
                        Log.i("KlipzuDj", "upgraded ${d.id} cache to v5 in ${now() - began} ms: beatSure=${upgraded.beatSure}")
                        learn(d, upgraded)
                        remember(d)
                    }
                }
                return@launch
            }
            val streamKey = track.cacheKey
            if (streamKey != null) {
                // Play-While-Caching: analyze a private safe snapshot of SimpleCache spans on Dispatchers.Default
                // without ever blocking Deck A playback or colliding with active Media3 cache writes.
                val snapFile = File(app.cacheDir, "dj_snap_${d.id}_${track.uid}.tmp")
                try {
                    var waited = 0
                    while (isActive && !DjStreamCache.hasCachedStart(app, streamKey, 256 * 1024L) && waited < 15_000) {
                        delay(250L)
                        waited += 250
                    }
                    val firstBytes = withContext(Dispatchers.IO) {
                        DjStreamCache.snapshotCachedPrefix(app, streamKey, snapFile, maxBytes = 2L * 1024 * 1024)
                    }
                    if (firstBytes >= 128 * 1024L && isActive && d.track === track) {
                        val quickInfo = withContext(Dispatchers.Default) {
                            runCatching { TrackReader.analyze(app, Uri.fromFile(snapFile), { !isActive }) {} }.getOrNull()
                        }
                        if (quickInfo != null && d.track === track) {
                            learn(d, quickInfo, all = false)
                        }
                    }
                    // Wait for the rest of the stream to settle in SimpleCache, then compute full grid + waveform.
                    var prevBytes = firstBytes
                    var stableTicks = 0
                    var fullWait = 0
                    while (isActive && d.track === track && fullWait < 45_000) {
                        delay(600L)
                        fullWait += 600
                        val cur = DjStreamCache.cachedBytes(app, streamKey)
                        if (cur > prevBytes) {
                            prevBytes = cur
                            stableTicks = 0
                        } else if (cur > 0L) {
                            stableTicks++
                            if (stableTicks >= 3) break
                        }
                    }
                    val fullBytes = withContext(Dispatchers.IO) {
                        DjStreamCache.snapshotCachedPrefix(app, streamKey, snapFile)
                    }
                    if (fullBytes >= 128 * 1024L && isActive && d.track === track) {
                        val fullInfo = withContext(Dispatchers.Default) {
                            runCatching { TrackReader.analyze(app, Uri.fromFile(snapFile), { !isActive }) {} }.getOrNull()
                        }
                        if (fullInfo != null && d.track === track) {
                            d.analyzing = false
                            learn(d, fullInfo, all = true)
                            remember(d)
                            return@launch
                        }
                    }
                } finally {
                    snapFile.delete()
                }
                d.analyzing = false
                return@launch
            }
            val info = withContext(Dispatchers.IO) {
                runCatching {
                    TrackReader.analyze(app, track.uri, { !isActive }) { soFar ->
                        scope.launch { if (d.track === track && d.analyzing && !track.glance) {
                            if (d.bpm == 0f && soFar.bpm > 0f) Log.i("KlipzuDj", "beat of ${d.id} known after ${now() - began} ms")
                            learn(d, soFar, all = false)
                        } }
                    }
                }.getOrNull()
            }
            Log.i("KlipzuDj", "listened to ${d.id} in ${now() - began} ms: ${info?.bpm} bpm, beatSure=${info?.beatSure}, key ${info?.let { DjKey.name(it.key) }}, ${info?.loudness} dB")
            d.analyzing = false
            if (info != null) {
                learn(d, info)
                remember(d)
            }
        }
    }

    private fun remember(d: Deck) {
        val key = d.track?.let { it.cacheKey ?: it.uri.toString() } ?: return
        val peaks = d.peaks; val bass = d.bass
        val info = if (peaks != null && bass != null && !d.analyzing) {
            TrackInfo(d.bpm, d.beatMs, peaks, bass, d.ownKey, d.loudness, d.depth, d.highs ?: ByteArray(0), d.mids ?: ByteArray(0), d.beatSure)
        } else null
        val cues = d.hotCues.toList()
        // Managed SupervisorJob scope: finishes saving even if the screen is closing.
        storeScope.launch { store.save(key, TrackStore.Saved(info, cues)) }
    }

    fun togglePlay(d: Deck) {
        if (d.player.playWhenReady && d.player.playbackState != Player.STATE_ENDED) d.player.pause() else {
            // Not from the silence some songs and videos begin with.
            if (d.fresh && d.position() == 0L) d.parts?.sound?.takeIf { it > 2_000f }?.let { seek(d, (it - 500).toLong()) }
            play(d)
        }
    }

    private fun play(d: Deck) {
        endEnding(d)
        if (d.player.playbackState == Player.STATE_ENDED) d.player.seekTo(0)
        d.player.play()
    }

    /** While playing: back to the cue point and stop. While stopped: put the cue point here. */
    fun cue(d: Deck) {
        if (d.player.playWhenReady) {
            d.player.pause()
            seek(d, d.cueMs)
        } else d.cueMs = d.position()
    }

    fun hotCue(d: Deck, i: Int) {
        if (d.track == null || i !in d.hotCues.indices) return
        val at = d.hotCues[i]
        if (at == null) {
            val raw = d.position()
            val quantized = if (d.bpm > 0f && d.beatLength > 0f) {
                val snapped = d.beatMs + kotlin.math.round((raw - d.beatMs) / d.beatLength) * d.beatLength
                snapped.toLong().coerceAtLeast(0L)
            } else raw
            d.hotCues[i] = quantized
            remember(d)
        } else {
            seek(d, at)
            play(d)
        }
    }

    fun clearHotCue(d: Deck, i: Int) {
        if (i !in d.hotCues.indices) return
        d.hotCues[i] = null
        remember(d)
    }

    /** Live Slicer: jumps phase-locked to slice [sliceIndex] (0..7) within the current 8-beat phrase. */
    fun sliceJump(d: Deck, sliceIndex: Int) {
        if (d.track == null || d.bpm <= 0f) return
        val idx = sliceIndex.coerceIn(0, 7)
        val beat = d.beatLength
        val phraseLen = 8f * beat
        val anchor = d.parts?.drop ?: d.beatMs
        val pos = d.position().toFloat()
        val phraseStart = anchor + floor((pos - anchor) / phraseLen) * phraseLen
        val target = (phraseStart + idx * beat).toLong().coerceAtLeast(0L)
        seek(d, target)
        if (!d.isPlaying) play(d)
    }

    /** Instant Doubles: clones [from]'s track, BPM, beatgrid, key, speed, and live position onto the other deck in sync. */
    fun instantDoubles(from: Deck): Boolean {
        val track = from.track ?: return false
        val to = other(from)
        val targetPos = from.position()
        val targetSpeed = from.speed
        val targetPitch = from.pitch
        val targetKeyLock = from.keyLock
        val info = from.info()
        load(to, track.copy(info = info, glance = false, pinned = true))
        to.keyLock = targetKeyLock
        setSpeed(to, targetSpeed)
        setPitch(to, targetPitch)
        if (from.bpm > 0f) {
            to.bpm = from.bpm
            to.beatMs = from.beatMs
            to.synced = true
        }
        seek(to, targetPos)
        if (from.isPlaying) play(to)
        Log.i("KlipzuDj", "Instant Doubles ${from.id} -> ${to.id} at ${targetPos}ms (${to.bpm} BPM)")
        return true
    }

    fun seek(d: Deck, ms: Long) {
        dropLoop(d)
        val to = ms.coerceIn(0, d.durMs.takeIf { it > 0 } ?: Long.MAX_VALUE)
        if (trickDeck === d) endTrick()
        // You moved one of the songs yourself, so they don't meet where they should any more.
        if (fade?.let { it.from === d || it.to === d } == true) cancelFade()
        d.player.seekTo(to)
        d.posMs = to
        lookForBeat(d)
    }

    /** Dragging the record or the waveform: quiet while you move it, then on from there. */
    fun startScrub(d: Deck) {
        d.resumeAfterScrub = d.player.playWhenReady
        d.player.pause()
    }

    fun scrubBy(d: Deck, ms: Float) { if (d.track != null) seek(d, (d.posMs + ms).toLong()) }

    fun endScrub(d: Deck) { if (d.resumeAfterScrub) d.player.play(); d.resumeAfterScrub = false }

    /** A hand on the record while it plays: it scratches, and the song goes on in time when you let go. */
    fun grab(d: Deck): Boolean = d.isPlaying && d.ending == null && d.processor.grab()

    /** [ms] of song from where you grabbed it. */
    fun scratch(d: Deck, ms: Float) { d.hand = ms; d.processor.move(ms) }

    fun letGo(d: Deck) { d.hand = 0f; d.processor.letGo() }

    /** Forward or back by [beats], staying in time. */
    fun jumpBeats(d: Deck, beats: Int) { if (d.track != null) seek(d, d.position() + (beats * d.beatLength).toLong()) }

    /** Stops the song the way DJs do. Auto DJ goes on with the next one. */
    fun end(d: Deck, how: Ending) {
        if (!d.isPlaying || d.ending != null) return
        endTrick()
        if (fade?.let { it.from === d || it.to === d } == true) cancelFade()
        when (how) {
            Ending.BRAKE -> d.processor.brake()
            Ending.SPIN -> d.processor.spinBack()
            Ending.ECHO -> ride(d, DjRide(echo = 0.8f))
            Ending.LOOP -> {}
        }
        d.ending = how
        d.endingAt = now() + how.ms
        if (how == Ending.LOOP) {
            val beat = d.beatLength
            val from = (d.player.currentPosition + d.ahead()).let { if (d.bpm > 0f) d.beatMs + ceil((it - d.beatMs) / beat) * beat else it }
            val rolls = listOf(0f to 1f, 2f to 0.5f, 3f to 0.25f, 3.5f to 0.125f).let { all -> all.mapIndexed { i, (at, long) -> DjPlan.Roll(from + at * beat, from + (all.getOrNull(i + 1)?.first ?: 4f) * beat, long * beat) } }
            val end = from + 4 * beat
            d.plan = DjPlan(from, end, rolls, after = DjRide(cut = 1f, echo = 0.6f, ringOut = true)) { ms -> DjRide(filter = 0.02f + 0.6f * (ms - from) / (end - from)) }
            d.endingAt = now() + ((end - d.player.currentPosition) / d.speed).toLong() + 1_200
        }
        Log.i("KlipzuDj", "ending $how")
    }

    private fun stepEnding(d: Deck) {
        val how = d.ending ?: return
        val left = d.endingAt - now()
        // First the echo fills up, then the song is gone.
        if (how == Ending.ECHO && left < how.ms - 500) ride(d, DjRide(echo = 0.8f, cut = 1f))
        if (left > 0 && d.isPlaying) return
        d.player.pause()
        d.isPlaying = false
        endEnding(d)
        if (autoDj && !other(d).isPlaying) ranOut = true
    }

    private fun endEnding(d: Deck) {
        if (d.ending == null) return
        if (d.ending == Ending.LOOP) d.plan = null
        d.ending = null
        d.processor.letGo()
        ride(d, DjRide())
    }

    // ---- Tempo and key ----

    /** Up or down by half steps; the tempo stays. */
    fun setPitch(d: Deck, halfSteps: Int) {
        d.pitch = halfSteps.coerceIn(-6, 6)
        // Key Lock keeps vocals at natural pitch across BPM sync; off bends pitch like vinyl.
        val base = if (d.keyLock) vibe.speed else d.speed
        val pitch = (2f.pow(d.pitch / 12f) * base).coerceIn(0.5f, 2f)
        if (d.player.playbackParameters.pitch != pitch) d.player.playbackParameters = PlaybackParameters(d.player.playbackParameters.speed, pitch)
    }

    /** Toggles Master Tempo / Key Lock for [d]. */
    fun setKeyLock(d: Deck, on: Boolean) {
        if (d.keyLock == on) return
        d.keyLock = on
        setPitch(d, d.pitch)
    }

    fun changeVibe(to: Vibe) {
        val by = to.speed / vibe.speed
        vibe = to
        decks.forEach { d -> setSpeed(d, d.speed * by); setPitch(d, d.pitch); pushFx(d) }
    }

    /** The speed at which [d] goes along with [lead]. */
    private fun speedWith(lead: Deck, d: Deck) = vibe.speed * DjMath.syncSpeed(lead.liveBpm, d.bpm * vibe.speed)

    /** The smallest change that makes [d]'s key go with the other deck's. False when a key is unknown. */
    fun matchKey(d: Deck): Boolean {
        val lead = other(d).key
        if (d.ownKey == DjKey.UNKNOWN || lead == DjKey.UNKNOWN) return false
        DjKey.bestShift(d.ownKey, lead, 3)?.let { setPitch(d, it) }
        return true
    }

    private fun setSpeed(d: Deck, speed: Float) {
        d.speed = speed.coerceIn(0.5f, 2f)
        d.nudgeUntil = 0
        val targetPitch = if (d.keyLock) d.player.playbackParameters.pitch else (2f.pow(d.pitch / 12f) * d.speed).coerceIn(0.5f, 2f)
        if (d.player.playbackParameters.speed != d.speed || d.player.playbackParameters.pitch != targetPitch) {
            d.player.playbackParameters = PlaybackParameters(d.speed, targetPitch)
        }
    }

    fun changeTempo(d: Deck, speed: Float) {
        d.synced = false
        setSpeed(d, speed)
    }

    /** Tap along with the music: finds the tempo, and that the beat is where you tap. */
    fun tapBeat(d: Deck) {
        val t = now()
        if (d.taps.isNotEmpty() && t - d.taps.last() > 2_500) d.taps.clear()
        d.taps += t
        if (d.taps.size > 8) d.taps.removeAt(0)
        if (d.taps.size < 4) return
        val gap = (d.taps.last() - d.taps.first()) / (d.taps.size - 1f)
        d.bpm = (60_000f / gap / d.speed).coerceIn(45f, 220f)
        d.beatMs = d.position().toFloat().mod(d.beatLength)
        d.tapped = true
        pushFx(d)
        remember(d)
    }

    /** For when the detected tempo is half or double what you feel. */
    fun scaleBpm(d: Deck, by: Float) {
        val to = d.bpm * by
        if (to !in 40f..260f) return
        d.bpm = to
        d.tapped = true
        pushFx(d)
        remember(d)
    }

    /** Matches [d]'s tempo and beat to the other deck and keeps them together. False when a tempo is unknown. */
    fun sync(d: Deck): Boolean {
        if (d.synced) { stopSync(d); return true }
        val lead = other(d)
        if (d.bpm <= 0f || lead.bpm <= 0f) return false
        stopSync(lead)
        d.synced = true
        setSpeed(d, speedWith(lead, d))
        lookForBeat(d)
        return true
    }

    /** Also ends a beat correction halfway: the deck would keep its slightly wrong speed. */
    private fun stopSync(d: Deck) {
        d.synced = false
        d.offsets.clear()
        setSpeed(d, d.speed)
    }

    private fun lookForBeat(d: Deck) {
        for (x in decks) if (x.synced || x.anchor != null) { x.jumpsLeft = 3; x.jump.forget(); x.nudgeFrom = 0f; x.nudged = 0f; x.settleAt = now() + 400; x.offsets.clear() }
        d.nudgeUntil = 0
        if (d.player.playbackParameters.speed != d.speed) d.player.setPlaybackSpeed(d.speed)
    }

    private fun keepBeat(d: Deck) {
        val anchor = d.anchor
        if (!d.synced && anchor == null) return
        val lead = other(d)
        val t = now()
        val want = if (d.synced) speedWith(lead, d) else d.speed
        if (abs(want - d.speed) > 0.0005f) { setSpeed(d, want); d.settleAt = t + 400 }
        if (d.nudgeUntil > 0) {
            if (t < d.nudgeUntil) return
            setSpeed(d, d.speed)
            d.settleAt = t + 600
        }
        if (t < d.settleAt || !d.isPlaying || !lead.isPlaying || d.looping || lead.looping) { d.offsets.clear(); return }
        // One reading of the players' clocks can be tens of ms off, so go by the middle one of several.
        d.offsets += if (anchor != null) (lead.player.currentPosition - anchor.first) / lead.speed - (d.player.currentPosition - anchor.second) / d.speed
        else DjMath.beatError(
            lead.player.currentPosition, lead.beatMs, lead.speed, lead.liveBpm,
            d.player.currentPosition, d.beatMs, d.speed, d.liveBpm,
        )
        if (d.offsets.size < 9) return
        val off = d.offsets.sorted()[d.offsets.size / 2]
        d.offsets.clear()
        Log.i("KlipzuDj", "beat of ${d.id}: ${off.toInt()} ms off at ${recorder.nowMs()}")
        d.jump.landed(off)
        if (abs(d.nudged) > 20f) {
            val actual = d.nudgeFrom - off
            overshoot = (overshoot + 0.8f * (actual / d.nudged - overshoot)).coerceIn(0.7f, 2.5f)
        }
        d.nudgeFrom = 0f
        d.nudged = 0f
        val f = fade?.takeIf { it.to === d && d.plan?.before?.cut == 1f }
        // How long nobody hears this deck yet, so it may hurry.
        val silent = f?.let { ((it.at - it.from.player.currentPosition) / it.from.speed).toLong().coerceAtLeast(0) } ?: 0
        if (f != null && !f.timed) { f.timed = true; startLag = (startLag + 0.7f * off).coerceIn(0f, 300f) }
        when {
            abs(off) < 15f -> d.settleAt = t + 2_000
            // A jump stops the sound for a moment, and how long nobody knows: only when a change of speed would take too long.
            abs(off) > (if (anchor != null) max(FAR_OFF, silent * HURRY) else 90f) && d.jumpsLeft > 0 -> {
                d.jumpsLeft--
                d.jumping = true
                d.player.seekTo((d.player.currentPosition + d.jump.aim(off) * d.speed).toLong().coerceAtLeast(0))
                d.settleAt = t + 700
            }
            else -> {
                // Too little to hear: a bit faster or slower until the beats meet.
                val cmd = off / overshoot
                val (by, ms) = beatNudge(cmd, silent)
                d.nudgeFrom = off
                d.nudged = if (silent > 500 && ms < abs(cmd / by) - 1) 0f else cmd
                d.player.setPlaybackSpeed(d.speed * (1f + by))
                d.nudgeUntil = t + ms
            }
        }
    }

    // ---- Loops ----

    private fun startLoop(d: Deck, beats: Float): Boolean {
        if (!d.isPlaying) return false
        d.processor.takeOver()
        if (trickDeck === d) endTrick()
        if (fade?.let { it.from === d || it.to === d } == true) cancelFade()
        val at = d.position()
        val length = (beats * d.beatLength).toDouble()
        if (!d.processor.startLoop(length / 1000)) return false
        d.loopStart = at
        d.loopBase = d.player.currentPosition
        d.loopLength = length.toLong()
        return true
    }

    /** Turns a loop of [beats] on, changes its length, or turns it off (the song goes on from the loop). */
    fun loop(d: Deck, beats: Float) {
        if (d.loopBeats == beats) endLoop(d) else if (startLoop(d, beats)) d.loopBeats = beats
    }

    private fun endLoop(d: Deck) {
        val at = d.position()
        val raw = d.player.currentPosition
        d.processor.stopLoop()
        d.loopBeats = 0f; d.rollBeats = 0f; d.loopLength = 0
        if (raw - at > 50) { d.player.seekTo(at); lookForBeat(d) }
    }

    /** Repeats while your finger is down. Letting go lands where the song would have been. */
    fun holdRoll(d: Deck, beats: Float) { if (startLoop(d, beats)) d.rollBeats = beats }

    fun releaseRoll(d: Deck) {
        if (d.rollBeats == 0f) return
        if (d.loopBeats > 0f) { endLoop(d); return }
        d.processor.stopLoop()
        d.rollBeats = 0f; d.loopLength = 0
    }

    private fun dropLoop(d: Deck) {
        if (!d.looping) return
        d.processor.clearLoop()
        d.loopBeats = 0f; d.rollBeats = 0f; d.loopLength = 0
    }

    // ---- Effects ----

    /** Changes the effects of [on]; [preset] names them, or null for your own mix. */
    fun editFx(on: List<Deck>, preset: String? = null, change: (DjFxParams) -> DjFxParams) {
        autoSound = false
        on.forEach { d ->
            d.fx = change(d.fx)
            d.preset = preset
            pushFx(d)
        }
    }

    /** Turns the singer down. Not a sound of its own, so the DJ goes on choosing those. */
    fun lessVoice(on: List<Deck>, less: Boolean) = on.forEach { d -> d.fx = d.fx.copy(noVoice = less); pushFx(d) }

    /** Switches a DJ effect on or off, or sets how much of it there is. */
    fun useUnit(on: List<Deck>, unit: DjUnit?, amount: Float) = on.forEach { d -> d.unit = unit; d.unitAmount = amount; pushFx(d) }

    /** Toggles live 4-stem kill on [d]: 0=VOC, 1=DRM, 2=BAS, 3=MEL. */
    fun toggleStem(d: Deck, stem: Int) {
        when (stem) {
            0 -> d.stemVocal = if (d.stemVocal > 0.5f) 0f else 1f
            1 -> d.stemDrum = if (d.stemDrum > 0.5f) 0f else 1f
            2 -> d.stemBass = if (d.stemBass > 0.5f) 0f else 1f
            3 -> d.stemMelody = if (d.stemMelody > 0.5f) 0f else 1f
        }
        pushFx(d)
    }

    /** Toggles per-deck Pre-Fader Listen (Headphone Cue) for Split Cue mode. */
    fun togglePfl(d: Deck) {
        d.pflCue = !d.pflCue
        if (d.pflCue && !splitCue) splitCue = true
        applyVolumes()
        decks.forEach(::pushFx)
    }

    fun toggleSplitCue() {
        splitCue = !splitCue
        if (splitCue && decks.none { it.pflCue }) {
            other(leading()).pflCue = true
        }
        applyVolumes()
        decks.forEach(::pushFx)
    }

    /** Kaoss-style XY Touch FX Pad handler: X sweeps filter/rate, Y sweeps wet/depth. */
    fun applyXyFx(d: Deck, mode: XyFxMode, x: Float, y: Float, active: Boolean) {
        if (!active) {
            d.fx = d.fx.copy(filterSweep = 0f, reverbWet = 0f, echoWet = 0f, flangerWet = 0f)
            pushFx(d)
            return
        }
        val cx = x.coerceIn(0f, 1f)
        val cy = y.coerceIn(0f, 1f)
        val sweep = (cx * 2f - 1f).coerceIn(-0.92f, 0.92f)
        d.fx = when (mode) {
            XyFxMode.FILTER_REVERB -> d.fx.copy(filterSweep = sweep, reverbWet = (cy * 0.72f).coerceIn(0f, 0.72f), echoWet = 0f, flangerWet = 0f)
            XyFxMode.DOTTED_ECHO_HPF -> d.fx.copy(filterSweep = (cx * 0.85f).coerceIn(0f, 0.85f), echoWet = (cy * 0.72f).coerceIn(0f, 0.72f), reverbWet = 0f, flangerWet = 0f)
            XyFxMode.FLANGER_SWEEP -> d.fx.copy(filterSweep = sweep * 0.75f, flangerWet = (cy * 0.78f).coerceIn(0f, 0.78f), echoWet = 0f, reverbWet = 0f)
        }
        pushFx(d)
    }

    /** Co-Pilot override: fire queued transition cleanly on the very next Beat 1. */
    fun dropNow(): Boolean {
        if (fade != null) return false
        val live = leading()
        val next = other(live)
        if (next.track == null) load(next, nextSong() ?: return false)
        val nextBeat1 = barAfter(live, live.player.currentPosition + live.ahead())
        startFade(live, next, nextBeat1)
        return true
    }

    /** Co-Pilot override: cycle the upcoming transition playbook live. */
    internal fun switchNextMove(): Mix {
        val current = forcedNextMix ?: coPilot?.nextMix
        val idx = if (current == null) 0 else (copilotCycle.indexOf(current) + 1) % copilotCycle.size
        val chosen = copilotCycle[idx]
        forcedNextMix = chosen
        coPilot = coPilot?.copy(nextMix = chosen)
        return chosen
    }

    /** Co-Pilot override: extend current track's mixOutMs by [bars] bars (default +8 bars = 32 beats). */
    fun extendMixOut(bars: Int = 8): Int {
        val live = leading()
        if (live.durMs <= 0L) return 0
        val addMs = bars * 4f * live.beatLength
        val maxExtra = (live.durMs - live.player.currentPosition - mixMs(live) - 4_000f).coerceAtLeast(0f)
        live.mixOutExtendMs = (live.mixOutExtendMs + addMs).coerceAtMost(maxExtra)
        val totalBars = (live.mixOutExtendMs / (4f * live.beatLength)).toInt()
        coPilot = coPilot?.copy(extendedBars = totalBars)
        return totalBars
    }

    /** Routes normalized USB-OTG hardware MIDI controller actions onto the live console. */
    fun applyMidiAction(action: MidiAction) {
        val v = action.value
        val bipolar = (v * 2f - 1f).coerceIn(-1f, 1f)
        when (action.control) {
            com.klipzu.app.dj.midi.MidiControl.PLAY_A -> togglePlay(a)
            com.klipzu.app.dj.midi.MidiControl.PLAY_B -> togglePlay(b)
            com.klipzu.app.dj.midi.MidiControl.CUE_A -> cue(a)
            com.klipzu.app.dj.midi.MidiControl.CUE_B -> cue(b)
            com.klipzu.app.dj.midi.MidiControl.SYNC_A -> sync(a)
            com.klipzu.app.dj.midi.MidiControl.SYNC_B -> sync(b)
            com.klipzu.app.dj.midi.MidiControl.CROSSFADER -> moveCrossfader(v)
            com.klipzu.app.dj.midi.MidiControl.VOLUME_A -> { a.volume = v.coerceIn(0f, 1f); applyVolumes() }
            com.klipzu.app.dj.midi.MidiControl.VOLUME_B -> { b.volume = v.coerceIn(0f, 1f); applyVolumes() }
            com.klipzu.app.dj.midi.MidiControl.EQ_LOW_A -> editFx(listOf(a)) { it.copy(low = bipolar) }
            com.klipzu.app.dj.midi.MidiControl.EQ_MID_A -> editFx(listOf(a)) { it.copy(mid = bipolar) }
            com.klipzu.app.dj.midi.MidiControl.EQ_HIGH_A -> editFx(listOf(a)) { it.copy(high = bipolar) }
            com.klipzu.app.dj.midi.MidiControl.EQ_LOW_B -> editFx(listOf(b)) { it.copy(low = bipolar) }
            com.klipzu.app.dj.midi.MidiControl.EQ_MID_B -> editFx(listOf(b)) { it.copy(mid = bipolar) }
            com.klipzu.app.dj.midi.MidiControl.EQ_HIGH_B -> editFx(listOf(b)) { it.copy(high = bipolar) }
            com.klipzu.app.dj.midi.MidiControl.FILTER_A -> editFx(listOf(a)) { it.copy(filterSweep = bipolar) }
            com.klipzu.app.dj.midi.MidiControl.FILTER_B -> editFx(listOf(b)) { it.copy(filterSweep = bipolar) }
            com.klipzu.app.dj.midi.MidiControl.JOG_A -> if (a.track != null) scrubBy(a, action.relativeDelta * 65f)
            com.klipzu.app.dj.midi.MidiControl.JOG_B -> if (b.track != null) scrubBy(b, action.relativeDelta * 65f)
            com.klipzu.app.dj.midi.MidiControl.STEM_VOC_A -> toggleStem(a, 0)
            com.klipzu.app.dj.midi.MidiControl.STEM_DRM_A -> toggleStem(a, 1)
            com.klipzu.app.dj.midi.MidiControl.STEM_BAS_A -> toggleStem(a, 2)
            com.klipzu.app.dj.midi.MidiControl.STEM_MEL_A -> toggleStem(a, 3)
            com.klipzu.app.dj.midi.MidiControl.STEM_VOC_B -> toggleStem(b, 0)
            com.klipzu.app.dj.midi.MidiControl.STEM_DRM_B -> toggleStem(b, 1)
            com.klipzu.app.dj.midi.MidiControl.STEM_BAS_B -> toggleStem(b, 2)
            com.klipzu.app.dj.midi.MidiControl.STEM_MEL_B -> toggleStem(b, 3)
            com.klipzu.app.dj.midi.MidiControl.HOT_CUE_A_1 -> hotCue(a, 0)
            com.klipzu.app.dj.midi.MidiControl.HOT_CUE_A_2 -> hotCue(a, 1)
            com.klipzu.app.dj.midi.MidiControl.HOT_CUE_A_3 -> hotCue(a, 2)
            com.klipzu.app.dj.midi.MidiControl.HOT_CUE_A_4 -> hotCue(a, 3)
            com.klipzu.app.dj.midi.MidiControl.HOT_CUE_B_1 -> hotCue(b, 0)
            com.klipzu.app.dj.midi.MidiControl.HOT_CUE_B_2 -> hotCue(b, 1)
            com.klipzu.app.dj.midi.MidiControl.HOT_CUE_B_3 -> hotCue(b, 2)
            com.klipzu.app.dj.midi.MidiControl.HOT_CUE_B_4 -> hotCue(b, 3)
        }
    }

    private fun pushFx(d: Deck) {
        val fx = d.fx.copy(unit = d.unit, unitAmount = d.unitAmount, beat = if (d.bpm > 0f) d.beatLength else 0f, beatAt = d.parts?.drop ?: d.beatMs)
        val ridden = fx.copy(bpm = (if (d.bpm > 0f) d.bpm else 120f).toInt()).let(d.ride::on).let(vibe::on)
        val isLead = if (crossfader <= 0.5f) d === a else d === b
        d.processor.params = ridden.copy(
            // Combine Auto DJ stem automation with manual 4-stem live kills.
            stemVocal = (ridden.stemVocal * d.stemVocal).coerceIn(0f, 1.25f),
            stemDrum = (ridden.stemDrum * d.stemDrum).coerceIn(0f, 1.25f),
            stemBass = (ridden.stemBass * d.stemBass).coerceIn(0f, 1.25f),
            stemMelody = (ridden.stemMelody * d.stemMelody).coerceIn(0f, 1.25f),
            // Two songs at once are louder than one: -3.5 dB headroom keeps Bluetooth A2DP clean and limiter-free.
            trim = d.trim - if (sharing) 3.5f else 0f,
            small = small,
            // True Pre-Fader Split Cue: Left = Master Mix, Right = Pre-Fader Listen (never attenuated by crossfader).
            splitCue = splitCue,
            splitMasterGain = if (splitCue) d.gain else 1f,
            splitPflGain = if (splitCue && d.pflCue) 1f else 0f,
            cueChannel = 0,
            genreFlip = if (isLead) genreFlip else GenreFlip.OFF,
            chopPattern = if (isLead) chopPattern else ChopPattern.OFF,
            preDropMute = if (isLead) preDropMute else false,
            deckSpeed = d.speed,
        )
    }

    private fun ride(d: Deck, to: DjRide) { if (d.ride != to) { d.ride = to; pushFx(d) } }

    // ---- Mixing ----

    fun moveCrossfader(x: Float) {
        cancelFade(userOverride = true)
        crossfader = x.coerceIn(0f, 1f)
        applyVolumes()
    }

    private fun applyDeckVolume(d: Deck, g: Float) {
        val v = (d.volume * g * duck).coerceIn(0f, 1f)
        d.gain = v
        if (splitCue) {
            // Keep ExoPlayer at unity so Pre-Fader Listen (Right channel) stays audible even when fader/crossfader is 0.
            if (d.player.volume != 1f) d.player.volume = 1f
            pushFx(d)
        } else {
            if (d.player.volume != v) d.player.volume = v
        }
    }

    private fun applyVolumes() {
        // During an automatic mix the plans of both decks do it, in time.
        val (gainA, gainB) = if (fade != null) 1f to 1f else if (sharpFader) DjMath.cutGains(crossfader) else DjMath.equalPowerGains(crossfader)
        applyDeckVolume(a, gainA)
        applyDeckVolume(b, gainB)
    }

    /** The deck you hear most. */
    fun leading(): Deck {
        val near = if (crossfader <= 0.5f) a else b
        return if (!near.isPlaying && other(near).isPlaying) other(near) else near
    }

    /** Mixes over to the other deck, in time when both tempos are known. False when there is nothing to mix to. */
    fun mixNow(): Boolean {
        if (fade != null) { cancelFade(); return true }
        val from = if (crossfader < 0.5f) a else b
        val to = other(from)
        if (to.track == null) load(to, nextSong() ?: return false)
        // What is on that deck was played, or thrown out.
        else if (autoDj && !to.fresh && !to.isPlaying) nextSong()?.let { load(to, it) }
        startFade(from, to)
        return true
    }

    /** How long the mix out of [from] takes, in ms of its song, clamped gracefully on slow/short sets. */
    private fun mixMs(from: Deck): Float {
        val playBudgetMs = if (songLength.ms > 0L) songLength.ms else from.durMs
        val effBeats = SongParts.effectiveMixBeats(mixBeats, from.beatLength, playBudgetMs)
        val ms = effBeats * from.beatLength
        return if (from.durMs > 0) min(ms, from.durMs / 5f) else ms
    }

    /** The first beat 1 of [d] from [ms] on, as far as anyone can tell which one that is. */
    private fun barAfter(d: Deck, ms: Float): Float {
        if (d.bpm <= 0f) return ms
        val from = d.parts?.drop ?: d.beatMs
        val bar = 4 * d.beatLength
        return from + ceil((ms - from) / bar - 0.001f) * bar
    }

    /** Mixes from one deck to the other. It begins when [from] is at [at], or else as soon as the new song is in time. */
    private fun startFade(from: Deck, to: Deck, at: Float? = null) {
        endTrick()
        cancelFade()
        val auto = autoDj && remix && !to.isPlaying
        if (!from.isPlaying) {
            // Nothing to mix out of.
            if (auto && to.fresh) to.parts?.let { seek(to, it.startBefore(16)) }
            crossfader = if (to === b) 1f else 0f
            played++
            play(to)
            return
        }
        val steady = from.parts?.steady != false && to.parts?.steady != false
        // Key Lock keeps pitch steady up to ±8%; without Key Lock, limit beatmatched bends to ±6% and route larger gaps to vinyl/wash playbooks.
        val maxStretch = if (to.keyLock) MAX_AUTO_STRETCH else MAX_PITCH_BEND_STRETCH
        val bpmDelta = if (to.bpm > 0f && from.bpm > 0f) abs(speedWith(from, to) / vibe.speed - 1f) else 1f
        val isHalfDouble = to.bpm > 0f && from.bpm > 0f && (from.liveBpm / (to.bpm * vibe.speed)).let { r -> r > 1.45f || r < 0.68f }
        val fits = to.bpm > 0f && from.bpm > 0f && steady && bpmDelta <= maxStretch
        val together = to.synced || !to.isPlaying && fits
        if (!to.isPlaying) {
            if (together && !to.synced) { stopSync(from); to.synced = true }
            setSpeed(to, if (together) speedWith(from, to) else vibe.speed)
        }
        var keysFit = from.key == DjKey.UNKNOWN || to.key == DjKey.UNKNOWN || DjKey.fit(from.key, to.key)
        // Limit static pre-start ±1 semitone pitch shift to CLUB tracks; keep Key Lock pure (pitch = 1.0f) on GROOVE/CALM vocals
        // so Media3 SonicAudioProcessor never introduces formant artifacts on R&B/vocal tracks.
        if (auto && together && !keysFit && to.style.tier == DjStyle.Tier.CLUB) {
            DjKey.bestShift(to.key, from.key, 1)?.let { setPitch(to, to.pitch + it); keysFit = true }
        }
        val keyCompat = if (from.key == DjKey.UNKNOWN || to.key == DjKey.UNKNOWN) 1 else DjKey.compatibility(from.key, to.key)

        val pos = from.player.currentPosition.toFloat()
        val beat = from.beatLength
        // The new song plays along silently for this long (ms you hear).
        val cue = if (to.isPlaying) 0f else if (at != null) CUE_MS else CUE_SOON_MS
        var begin = at ?: barAfter(from, pos + max(cue * from.speed, from.ahead()))
        val rate = to.speed / from.speed
        val step = beat * rate // one beat of the mix, in ms of the new song
        val deckAVocal = from.parts?.isVocalAt(begin + 2f * beat) ?: false
        val toEntryHint = to.parts?.let { p -> p.entry(cue * to.speed + 8f * beat) - 8f * beat }?.coerceAtLeast(0f) ?: to.player.currentPosition.toFloat()
        val deckBVocal = to.parts?.isVocalAt(toEntryHint + 2f * to.beatLength) ?: false
        val deckBEarlyVocal = to.parts?.hasEarlyVocalIntro(toEntryHint) ?: false
        val deckBDropReady = to.parts != null && to.parts!!.drop >= 8f * step
        val phaseErrMs = if (to.isPlaying && from.bpm > 0f && to.bpm > 0f) {
            DjMath.beatError(
                from.player.currentPosition, from.beatMs, from.speed, from.liveBpm,
                to.player.currentPosition, to.beatMs, to.speed, to.liveBpm,
            )
        } else 0f
        val phaseLocked = together && from.bpm > 0f && to.bpm > 0f && (!to.isPlaying || abs(phaseErrMs) < 45f)
        val mix = if (auto) {
            val overrideMix = forcedNextMix
            forcedNextMix = null
            overrideMix ?: brain.mix(
                DjBrain.TransitionContext(
                    from = from.style,
                    to = to.style,
                    beatSureA = from.parts?.beatSure ?: from.beatSure,
                    beatSureB = to.parts?.beatSure ?: to.beatSure,
                    phraseSureA = from.parts?.phraseSure ?: 1f,
                    phraseSureB = to.parts?.phraseSure ?: 1f,
                    bpmDelta = bpmDelta,
                    isHalfDouble = isHalfDouble,
                    keyCompat = keyCompat,
                    deckAVocal = deckAVocal,
                    deckBVocal = deckBVocal,
                    phaseLocked = phaseLocked,
                    together = together,
                    keyLock = from.keyLock && to.keyLock,
                    deckBEarlyVocal = deckBEarlyVocal,
                    deckBDropReady = deckBDropReady,
                    phaseErrMs = phaseErrMs,
                    remixMode = viralRemixMode,
                )
            )
        } else if (together) Mix.BLEND else null

        // TEMPO_RAMP_BRIDGE: keep Deck B at its native 1.0x tempo and smoothly ramp Deck A's 4-beat loop into it (Key Lock ON).
        val rampFrom = from.speed
        val rampTo = if (mix == Mix.TEMPO_RAMP_BRIDGE && from.bpm > 0f && to.bpm > 0f && from.keyLock) {
            if (!to.isPlaying) { stopSync(to); setSpeed(to, vibe.speed) }
            (vibe.speed * DjMath.syncSpeed(to.bpm * vibe.speed, from.bpm * vibe.speed)).coerceIn(0.84f, 1.18f)
        } else from.speed

        var beats = floor(min(mixMs(from) / beat, (mix?.beats ?: 64).toFloat()) / 4f).coerceAtLeast(1f) * 4f
        // RUNNING_DROP_SWAP: guarantee exact Beat-1 drop landing at f.end (use 8-beat tease if drop < 16 beats).
        if (mix == Mix.RUNNING_DROP_SWAP && to.parts != null) {
            val dropBeats = floor(to.parts!!.drop / step / 8f) * 8f
            if (dropBeats in 8f..beats) beats = dropBeats
        }
        if (mix == Mix.WORD_ECHO_OUT && from.parts != null) {
            val snappedEnd = from.parts!!.vocalDropWindow(begin + beats * beat, maxDeltaBeats = 8)
            val minBegin = pos + from.ahead()
            val minEnd = minBegin + beats * beat
            val maxEnd = if (from.durMs > 0) from.durMs - 700f else Float.MAX_VALUE
            if (maxEnd > minEnd) {
                val clampedEnd = snappedEnd.coerceIn(minEnd, maxEnd)
                begin = (clampedEnd - beats * beat).coerceAtLeast(minBegin)
            }
        }
        if (from.durMs > 0) {
            val room = from.durMs - 700f
            if (begin + beats * beat > room) beats = floor((room - begin) / beat / 4f) * 4f
            if (beats < 4f) { begin = pos + from.ahead(); beats = ((room - begin) / beat).coerceAtLeast(1f) }
        }

        val here = to.player.currentPosition.toFloat()
        val rawEntry = when {
            to.isPlaying -> here + (begin - pos) * rate
            mix == Mix.RUNNING_DROP_SWAP && to.parts != null && to.parts!!.drop >= beats * step ->
                (to.parts!!.drop - beats * step).coerceAtLeast(0f)
            // The new song lifts off just when the old one is gone.
            auto && to.fresh && to.parts != null -> to.parts!!.let { p ->
                val best = p.entry(cue * to.speed + beats * step)
                (if (to.durMs > 0 && best > to.durMs * 0.6f) p.drop else best) - beats * step
            }.coerceAtLeast(0f)
            else -> {
                // Where you left it, or as little later as it takes to get in time.
                val first = if (autoDj) here else max(here, cue * to.speed)
                if (to.bpm > 0f) to.beatMs + ceil((first - to.beatMs) / to.beatLength - 0.001f) * to.beatLength else first
            }
        }
        // Snap beatmatched Bank A Deck B entry cleanly to the kick beatgrid (<= 15 ms) without shifting Bank B apart mixes off drop.
        val entry = if (!to.isPlaying && together && mix?.apart != true && to.bpm > 0f && mix != Mix.RUNNING_DROP_SWAP) {
            val snapped = to.beatMs + kotlin.math.round((rawEntry - to.beatMs) / to.beatLength) * to.beatLength
            snapped.coerceAtLeast(0f)
        } else rawEntry
        val f = Fade(from, to, mix, begin, beat, beats, entry, begin - min(cue * to.speed, entry) / rate, to.cueMs, crossfader, rampFrom, rampTo)
        if (!to.isPlaying) {
            seek(to, (entry - cue * to.speed).coerceAtLeast(0f).toLong())
            to.anchor = begin to entry
        }
        f.started = to.isPlaying
        val swapVoices = auto && (keysFit || mix == Mix.WORD_ECHO_OUT || mix == Mix.WASH_OUT || mix == Mix.TEMPO_RAMP_BRIDGE || mix == Mix.ACAPELLA_ECHO_OUT)
        fun ofOld(b: Float) = mix?.old(b, beats)?.let { if (swapVoices) it else it.copy(noVoice = false, stemVocal = 1f) } ?: DjRide(cut = Mix.fade(b / beats))
        fun ofNew(b: Float) = mix?.new(b, beats)?.let { if (swapVoices) it else it.copy(noVoice = false, stemVocal = 1f) } ?: DjRide(cut = Mix.fade(1f - b / beats))
        val turns = mix?.turns(beats).orEmpty()
        // At most 1 build-up FX + at most 1 Beat-1 drop impact per transition (never stacked).
        val trPads = if (auto) brain.transitionPads(to.style, mix, now(), jokes, beat) else DjBrain.TransitionPads(null, null)
        val buildUpPcm = trPads.buildUp?.let(pads::pcm)
        val buildHits = buildList {
            buildUpPcm?.let { add(riseTo(f.end, begin, it)) }
            if (mix == Mix.SPIN) {
                pads.pcm(PartySfxBoard.Pad.REWIND)?.let { add(DjPlan.Hit((f.end - Ending.SPIN.ms).coerceAtLeast(begin), it, 0.45f)) }
            }
            if (auto && energy == DjEnergy.AGGRESSIVE && mix == Mix.BUILD && trPads.buildUp != PartySfxBoard.Pad.DRUM_ROLL && from.style.tier != DjStyle.Tier.CALM) {
                val kit = pads.kit ?: DrumKit.synth()
                val snareBeats = min(8, beats.toInt())
                addAll(kit.snareBuild(f.end - snareBeats * beat, beat, snareBeats, to.style))
            }
        }
        from.plan = DjPlan(
            begin, f.end,
            rolls = mix?.loops(beats).orEmpty().map { (a, b, long) -> DjPlan.Roll(begin + a * beat, begin + b * beat, long * beat) },
            hits = buildHits,
            spinAt = if (mix == Mix.SPIN) f.end - Ending.SPIN.ms else -1f,
            moves = mix?.oldMoves(begin, beat, beats).orEmpty(),
            cuts = turns.map { begin + it * beat }, after = ofOld(beats),
        ) { ms -> ofOld((ms - begin) / beat) }
        val dropImpactPcm = trPads.dropImpact?.let(pads::pcm)
        to.plan = DjPlan(
            entry, entry + beats * step,
            rolls = mix?.newLoops(beats).orEmpty().map { (a, b, long) -> DjPlan.Roll(entry + a * step, entry + b * step, long * step) },
            hits = listOfNotNull(dropImpactPcm?.let { DjPlan.Hit(entry + beats * step, it, SHOUT) }),
            moves = mix?.newMoves(entry, step, beats, random, to.style).orEmpty(),
            cuts = turns.map { entry + it * step }, before = if (to.isPlaying) DjRide() else DjRide(cut = 1f),
        ) { ms -> ofNew((ms - entry) / step) }
        fade = f
        played++
        Log.i("KlipzuDj", "mix ${mix ?: "plain"} at ${begin.toLong()} ms for ${beats.toInt()} beats, ${from.liveBpm} to ${to.bpm} bpm, ${from.style} to ${to.style}${if (auto) " | " + brain.lastTransitionTrace else ""}")
    }

    private fun stepFade() {
        val f = fade ?: return
        val pos = f.from.player.currentPosition.toFloat()
        val over = f.from.player.playbackState == Player.STATE_ENDED
        if (!f.started && (over || pos >= f.startAt - startLag * f.from.speed)) { f.started = true; play(f.to) }
        if (f.started && !f.to.player.playWhenReady) {
            // Both: a phone call, and they go on together after it. Only the new one: you stopped it.
            if (f.from.player.playWhenReady || f.from.isPlaying) cancelFade()
            return
        }
        if (!over && !f.from.player.playWhenReady && !f.from.isPlaying) {
            // You stopped the old song.
            if (f.started) { if (pos < f.at) cancelFade() else finishFade(f) }
            return
        }
        // Still loading: rather mix a little later than into silence.
        if (!f.checked && pos >= f.at - 1.5f * f.beat) {
            f.checked = true
            if (!f.to.isPlaying && !f.to.jumping && f.from.durMs - pos > 20_000) { cancelFade(); return }
        }
        val x = ((pos - f.at) / (f.end - f.at)).coerceIn(0f, 1f)
        // TEMPO_RAMP_BRIDGE: smoothly ramp Deck A's 4-beat loop into Deck B's native tempo across the first half.
        if (f.mix == Mix.TEMPO_RAMP_BRIDGE && f.rampFromSpeed != f.rampToSpeed && x > 0f) {
            val rampProgress = (x * 2f).coerceIn(0f, 1f)
            val targetSpeed = f.rampFromSpeed + (f.rampToSpeed - f.rampFromSpeed) * rampProgress
            if (abs(f.from.player.playbackParameters.speed - targetSpeed) > 0.002f) {
                f.from.player.playbackParameters = PlaybackParameters(targetSpeed, f.from.player.playbackParameters.pitch)
            }
        }
        share(f.started && x > 0f && x < 1f && f.mix?.apart != true)
        val end = if (f.to === b) 1f else 0f
        val shown = if (f.mix?.apart == true || f.mix == Mix.BUILD || f.mix == Mix.SCRATCH || f.mix == Mix.DROP_SWAP) floor(x) else x
        crossfader = f.slider + (end - f.slider) * shown
        // A little longer, for the last echo.
        if (over || pos >= f.end + TAIL_BEATS * f.beat) finishFade(f)
    }

    private fun finishFade(f: Fade) {
        fade = null
        share(false)
        crossfader = if (f.to === b) 1f else 0f
        if (f.mix == Mix.TEMPO_RAMP_BRIDGE) setSpeed(f.from, vibe.speed)
        f.from.player.pause()
        f.from.processor.letGo()
        decks.forEach { it.plan = null; it.anchor = null }
        seek(f.from, f.from.cueMs)
        stopSync(f.to)
        trickPhrase = Int.MIN_VALUE
        fillPhrase = Int.MIN_VALUE
        f.mix?.let { brain.learnMix(it, 0.05f); brain.saveTo(prefs) }
        brain.newSong()
    }

    private fun cancelFade(userOverride: Boolean = false) {
        val f = fade ?: return
        fade = null
        share(false)
        if (f.mix == Mix.TEMPO_RAMP_BRIDGE) setSpeed(f.from, f.rampFromSpeed)
        if (userOverride && f.mix != null && f.from.player.currentPosition >= f.at) {
            brain.learnMix(f.mix, -0.25f)
            brain.saveTo(prefs)
        }
        val unheard = f.started && f.from.player.currentPosition < f.at && f.to.plan?.before?.cut == 1f
        decks.forEach { it.plan = null; it.anchor = null }
        f.from.processor.letGo()
        // It never began, so it isn't held to the other song's tempo either.
        if (!f.started && !f.to.isPlaying) f.to.synced = false
        if (unheard) {
            f.to.player.pause()
            f.to.isPlaying = false
            f.to.fresh = true
            f.to.synced = false
        }
    }

    // ---- Tricks ----

    /** Executes pre-planned [PerformanceScript] moves (seek-safe) or event-driven phrase turnarounds. */
    private fun chooseTrick(d: Deck, untilMix: Float) {
        val parts = d.parts ?: return
        if (trick != null || d.bpm <= 0f || d.looping || d.ending != null) return
        val pos = d.player.currentPosition.toFloat()
        val ahead = d.ahead()
        val script = d.script
        if (script != null && script.energy == energy) {
            // Strict seek-safe execution window: manual waveform seeking never fires a burst of overdue moves.
            for (move in script.moves) {
                if (move.bar in d.executedScriptBars) continue
                val triggerAt = move.atMs - move.trick.beats * parts.beat
                if (pos + ahead > triggerAt) continue // already passed (e.g. seeked over)
                if (pos + ahead < triggerAt - 2.5f * parts.beat) break // future move
                if (move.atMs > pos + untilMix - 4f * parts.beat) continue
                d.executedScriptBars += move.bar
                // Live vocal re-check for Class B Vocal-Sensitive moves: never chop a singer mid-word.
                if (move.safetyClass == Trick.SafetyClass.VOCAL_SENSITIVE && parts.isVocalAt(move.atMs - 2f * parts.beat, 2)) {
                    Log.i("KlipzuDj", "SKIP mode=$energy bar=${move.bar} reason=MID_VOCAL blocked=${move.trick}")
                    return
                }
                Log.i("KlipzuDj", "MOVE mode=$energy bar=${move.bar} class=${move.safetyClass} action=${move.trick} score=${"%.2f".format(move.score)}")
                startTrick(
                    d, move.trick, move.atMs, parts.beat,
                    listOfNotNull(move.shout?.let(pads::pcm)?.let { DjPlan.Hit(move.atMs, it, SHOUT) }),
                    auto = true,
                )
                return
            }
            return
        }
        val beat = parts.beatsAt(d.player.currentPosition)
        val phrase = floor(beat / SongParts.PHRASE).toInt()
        val at = beat - phrase * SongParts.PHRASE
        val start = parts.drop + phrase * SongParts.PHRASE * parts.beat
        if (at < 8f && phrase != fillPhrase && untilMix > (24 - at) * parts.beat) {
            fillPhrase = phrase
            val t = brain.fill(parts, phrase, d.style, now())
            brain.lastTrace?.let { Log.i("KlipzuDj", it.format()) }
            if (t != null && at + ahead / parts.beat < 16 - t.beats) return startTrick(d, t, start + 16 * parts.beat, parts.beat, auto = true)
        }
        if (phrase == trickPhrase || at < 8f || at > 24f) return
        trickPhrase = phrase
        // The way out of a song is a trick of its own.
        if (untilMix < (SongParts.PHRASE - at + 8) * parts.beat) return
        val idea = brain.idea(parts, phrase, d.style, now(), jokes)
        brain.lastTrace?.let { Log.i("KlipzuDj", it.format()) }
        if (idea == null) return
        if (at + ahead / parts.beat > idea.trick.from) return
        val to = start + SongParts.PHRASE * parts.beat
        startTrick(d, idea.trick, to, parts.beat, listOfNotNull(idea.shout?.let(pads::pcm)?.let { DjPlan.Hit(to, it, SHOUT) }), auto = true)
    }

    /** Does [t] on the song you hear, on the next beat that suits it, until a bar is over. The same trick again stops it. */
    fun doTrick(t: Trick) {
        val same = trick == t
        val wasAuto = trickAuto
        endTrick()
        if (same) {
            if (wasAuto) { brain.learnTrick(t, -0.25f); brain.saveTo(prefs) }
            return
        }
        val d = leading()
        if (!d.isPlaying || d.ending != null || fade != null) return
        brain.learnTrick(t, 0.35f)
        brain.saveTo(prefs)
        val soon = d.player.currentPosition + d.ahead()
        // A loop has to begin on its beat; the others may as well come in halfway.
        val least = if (t.whole) t.beats else t.beats * 0.6f
        startTrick(d, t, barAfter(d, soon + least * d.beatLength), d.beatLength, auto = false)
    }

    private fun startTrick(d: Deck, t: Trick, to: Float, beat: Float, hits: List<DjPlan.Hit> = emptyList(), auto: Boolean = false) {
        trick = t; trickDeck = d; trickAuto = auto
        trickFrom = to - t.beats * beat
        trickTo = to + t.tail * beat
        val aggressive = energy == DjEnergy.AGGRESSIVE
        val bassShare = d.info()?.let(DjStyle::bassShare) ?: 0.65f
        val extraHits = if (aggressive && d.style.tier != DjStyle.Tier.CALM && (t == Trick.ACAPELLA_FLASH || t == Trick.STUTTER)) {
            val kit = pads.kit ?: DrumKit.synth()
            hits + listOf(
                DjPlan.Hit(to, kit.kick, 0.44f),
                DjPlan.Hit(to, kit.crash, 0.34f),
            )
        } else hits
        d.plan = t.plan(
            to, beat, extraHits, pads.kit, pads.pcm(PartySfxBoard.Pad.RISER),
            pads.voices.randomOrNull(random), random, d.style,
            aggressive = aggressive, trackBassShare = bassShare,
        )
        Log.i("KlipzuDj", "trick $t until ${to.toLong()} ms${if (extraHits.isEmpty()) "" else ", with impact"}")
    }

    private fun stepTrick() {
        val d = trickDeck ?: return
        val doneNaturally = d.player.currentPosition >= trickTo
        if (doneNaturally || !d.isPlaying || fade != null || d.looping) {
            if (doneNaturally && trickAuto) trick?.let { brain.learnTrick(it, 0.10f); brain.saveTo(prefs) }
            endTrick()
        }
    }

    private fun endTrick() {
        if (trick == null) return
        trick = null
        trickAuto = false
        trickDeck?.plan = null
        trickDeck = null
    }

    // ---- Auto DJ ----

    /** Plays song after song from the queue, then from your music. False when there is nothing to play. */
    fun switchAutoDj(on: Boolean): Boolean {
        autoDj = false
        if (!on) { endTrick(); ranOut = false; return true }
        played = 0
        failures = 0
        ranOut = false
        if (decks.none { it.player.playWhenReady }) {
            val d = if (crossfader <= 0.5f) a else b
            if (d.track == null) load(d, nextSong() ?: return false)
            if (remix && d.fresh && d.player.currentPosition == 0L) d.parts?.let { seek(d, it.startBefore(16)) }
            moveCrossfader(if (d === a) 0f else 1f)
            play(d)
        }
        autoDj = true
        return true
    }

    /** The first song of a set is there: mixes into it from what plays now, or starts with it. */
    internal fun startSet() {
        val live = leading()
        val next = other(live)
        val song = nextSong() ?: return
        autoDj = true
        played = 0
        failures = 0
        ranOut = false
        if (live.isPlaying) {
            load(next, song)
            startFade(live, next)
        } else {
            load(live, song)
            if (remix) live.parts?.let { seek(live, it.startBefore(16)) }
            moveCrossfader(if (live === a) 0f else 1f)
            play(live)
        }
    }

    // ---- Up next ----

    /** The deck where Auto DJ has the next song ready, if it has. */
    private val upNext: Deck? get() = if (!autoDj || fade != null) null else other(leading()).takeIf { it.fresh && !it.isPlaying && it.track != null }

    /** What comes next, in order: first the song that is ready on the other deck ([readied]), then [queue]. */
    val coming: List<DjTrack> get() = listOfNotNull(upNext?.track) + queue
    /** Whether the first of [coming] is on a deck already. */
    val readied get() = upNext != null

    /** The song that plays is nearly over, or over already, and nothing comes after it. */
    internal val runningOut: Boolean get() {
        if (!autoDj || fade != null || queue.isNotEmpty()) return false
        val live = leading()
        if (other(live).let { it.fresh || it.isPlaying || it.coming != null }) return false
        return ranOut || live.isPlaying && live.durMs > 0 && live.durMs - live.player.currentPosition < RUNNING_OUT_MS
    }

    /** Adds a song you chose: after your others, before those the DJ chose. */
    fun enqueue(track: DjTrack) { queue.add(queue.indexOfLast { !it.free } + 1, track) }

    /** Moves [track] to place [to] in [coming]. Everything up to there then plays in the order you see. */
    fun arrange(track: DjTrack, to: Int) {
        val all = coming.toMutableList()
        val deck = upNext
        val from = all.indexOfFirst { it == track }
        if (from < 0) return
        val at = to.coerceIn(all.indices)
        if (at == from) return
        all.add(at, all.removeAt(from))
        // The song that was ready and had to make room comes right after.
        val last = if (deck != null && at == 0) 1 else at
        for (i in 0..last) all[i] = all[i].copy(pinned = true)
        settle(deck, all)
    }

    /** Completely clears [d] back to an empty state so no stale BPM, key, time, or waveform leaks. */
    fun clearDeck(d: Deck) {
        d.analysis?.cancel()
        d.analysis = null
        d.fetching?.cancel()
        d.fetching = null
        d.coming = null
        DjStreamCache.unpin(d.pinnedCacheKey)
        d.pinnedCacheKey = null
        d.track = null
        d.fresh = false
        d.isPlaying = false
        d.posMs = 0L
        d.durMs = 0L
        d.bpm = 0f
        d.beatMs = 0f
        d.speed = 1f
        d.ownKey = DjKey.UNKNOWN
        d.pitch = 0
        d.synced = false
        d.analyzing = false
        d.peaks = null
        d.bass = null
        d.highs = null
        d.mids = null
        d.parts = null
        d.script = null
        d.anchors = null
        d.executedScriptBars.clear()
        d.loopBeats = 0f
        d.rollBeats = 0f
        d.loopStart = 0L
        d.loopLength = 0L
        d.cueMs = 0L
        d.meter = 0f
        d.hand = 0f
        d.ending = null
        d.endingAt = 0L
        d.mixOutExtendMs = 0f
        d.onAirRecorded = false
        d.onAirMs = 0L
        for (i in d.hotCues.indices) d.hotCues[i] = null
        d.processor.newSong()
        d.player.stop()
        d.player.clearMediaItems()
    }

    /** Takes [track] out of [coming]. Auto DJ gets another one ready if it was next. */
    fun drop(track: DjTrack) {
        val deck = upNext
        if (deck?.track == track) {
            deck.fresh = false
            hurrySince = 0L
            val replacement = nextSong()
            if (replacement != null) load(deck, replacement) else clearDeck(deck)
        } else queue.remove(track)
    }

    /** Plays [track] right after the song that is on. */
    fun playNext(track: DjTrack) {
        if (track !in coming) return
        val next = other(leading())
        if (upNext != null || !autoDj || fade != null || next.isPlaying || next.coming != null) { arrange(track, 0); return }
        // Nothing is ready yet, so it can go straight to the deck.
        queue.remove(track)
        load(next, track.copy(pinned = true))
    }

    /** Mixes into [track] right away. While a mix is going on, it comes after that. */
    fun playNow(track: DjTrack) {
        if (track !in coming) return
        val live = leading()
        val next = other(live)
        if (fade != null || live.isPlaying && next.isPlaying) { playNext(track); if (autoDj) hurrySince = now(); return }
        if (autoDj && next.coming == null) {
            playNext(track)
        } else {
            if (next.coming != null) { next.fetching?.cancel(); next.coming = null }
            queue.remove(track)
            load(next, track.copy(pinned = true))
        }
        if (live.isPlaying) hurrySince = now() else startFade(live, next)
    }

    /** Puts the songs where [all] has them: the first on [deck], if there is one, and the rest in the queue. */
    private fun settle(deck: Deck?, all: List<DjTrack>) {
        val rest = if (deck == null) all else all.drop(1)
        if (deck != null) {
            val first = all.first()
            if (deck.track?.uri != first.uri) { hurrySince = 0L; load(deck, first) }
        }
        queue.clear()
        queue.addAll(rest)
    }

    /** When you asked for the next song at once, or 0. */
    private var hurrySince = 0L

    /** Starts the mix you asked for as soon as the beats of the next song are known. */
    private fun hurryStep() {
        if (hurrySince == 0L || fade != null) return
        val live = leading()
        val next = other(live)
        if (!live.isPlaying || next.isPlaying || autoDj && !next.fresh && now() - hurrySince > 60_000) { hurrySince = 0L; return }
        if (next.track == null || autoDj && !next.fresh) return
        if (next.parts != null || !next.analyzing || now() - hurrySince > HURRY_MS) { hurrySince = 0L; startFade(live, next) }
    }

    /** Your own choices first, in your order; from the DJ's, the one that follows best on what plays now. */
    private fun nextSong(): DjTrack? {
        if (queue.isNotEmpty()) {
            val i = queue.indexOfFirst { !it.free }
            if (i >= 0) return queue.removeAt(i)
            return best(queue.toList()) { it.info }?.also { queue.remove(it) }
        }
        if (onlyQueue) return null
        val songs = library.filter { it.kind == LocalMedia.Kind.AUDIO && (it.durationMs == 0L || it.durationMs in 45_000..900_000) }
        if (songs.isEmpty()) return null
        // Offline / local fallback: skip 6h hard-skipped & recent tracks when fresh local songs exist,
        // and prefer local tracks matching the active vibe or leading deck's style.
        val unplayed = songs.filter { it.uri !in recent && !playHistory.isHardSkipped(it.title, it.artist, it.uri.toString()) }
            .ifEmpty { songs.filter { it.uri !in recent } }
            .ifEmpty { songs }
        val targetStyle = wish?.let { DjStyle.of("", null, it, null) } ?: leading().takeIf { it.track != null }?.style
        val vibeMatched = if (targetStyle != null) {
            unplayed.filter { m -> DjStyle.of(m.title, m.artist, null, heard[m.uri]) == targetStyle }.ifEmpty { unplayed }
        } else unplayed
        val some = vibeMatched.shuffled(random)
        // Those it knows already compete; the rest waits its turn.
        val known = some.filter { it.uri in heard }.take(20).map(::DjTrack)
        scout(some.filter { it.uri !in heard }.take(3).map { it.uri })
        return if (known.size >= 4) best(known) { heard[it.uri] } else some.firstOrNull()?.let(::DjTrack)
    }

    /** What is known about songs from your music (bounded LRU to prevent unbounded RAM growth). */
    private val heard = object : LinkedHashMap<Uri, TrackInfo>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Uri, TrackInfo>?): Boolean = size > 64
    }
    private var scouting: Job? = null

    /** Listens to a few songs in the background, so there's a choice next time. */
    private fun scout(uris: List<Uri>) {
        if (scouting?.isActive == true) return
        scouting = scope.launch { for (u in uris) listen(u)?.let { heard[u] = it } }
    }

    /**
     * Reorders unpinned (`free == true`) songs in [queue] via [SetlistOptimizer] (Camelot harmonic flow,
     * BPM staircase, 3-track artist cooldown, cross-session freshness, and energy wave) without touching
     * user-pinned/dragged tracks.
     */
    internal fun optimizeQueue() {
        val freeTracks = queue.filter { it.free }
        if (freeTracks.size <= 1) return
        val pinned = queue.filter { !it.free }
        val ordered = orderSetlist(freeTracks) { it.info }
        queue.clear()
        queue.addAll(pinned)
        queue.addAll(ordered)
    }

    private fun orderSetlist(songs: List<DjTrack>, info: (DjTrack) -> TrackInfo?): List<DjTrack> {
        if (songs.size <= 1) return songs
        fun lively(i: TrackInfo?) = if (i != null) i.bpm / 280f + DjStyle.bassShare(i) / 2f else 0.5f
        val live = leading().takeIf { it.isPlaying }
        val anchor = live?.let {
            SetlistOptimizer.Item(
                value = it.track,
                bpm = it.bpm,
                key = it.key,
                style = it.style,
                artist = it.track?.artist,
                energy = lively(it.info()),
            )
        }
        // Shuffle fresh unplayed candidates before lookahead optimization so ties stay varied across sessions.
        val (freshSongs, olderSongs) = songs.partition { playHistory.recencyPenalty(it.title, it.artist, it.uri.toString()) == 0f }
        val poolOrdered = freshSongs.shuffled(random) + olderSongs
        val items = poolOrdered.map { t ->
            val i = info(t)
            SetlistOptimizer.Item(
                value = t,
                bpm = i?.bpm ?: 0f,
                key = i?.key ?: DjKey.UNKNOWN,
                style = DjStyle.of(t.title, t.artist, wish.takeIf { t.fromSet }, null),
                artist = t.artist,
                energy = lively(i),
                recencyPenalty = playHistory.recencyPenalty(t.title, t.artist, t.uri.toString()),
            )
        }
        val history = buildList {
            addAll(recentArtistList)
            live?.track?.artist?.trim()?.takeIf { it.isNotEmpty() }?.let { add(it) }
        }
        return SetlistOptimizer.order(anchor, items, history, played, persona = persona)
    }

    private fun best(songs: List<DjTrack>, info: (DjTrack) -> TrackInfo?): DjTrack? =
        orderSetlist(songs, info).firstOrNull()

    /** Where in [live] the mix into the next song should begin, in ms of the song. */
    private fun leaveAt(live: Deck): Float {
        if (live.durMs <= 0) return Float.MAX_VALUE
        val mix = mixMs(live)
        val parts = live.parts
        val at = live.player.currentPosition.toFloat()
        val cue = CUE_MS * live.speed
        val last = (parts?.over(live.durMs) ?: live.durMs) - mix - 1_500f
        if (!remix || parts == null || songLength.ms == 0L) return barAfter(live, last - 4 * live.beatLength)
        val best = (parts.end(songLength.ms, live.durMs, mix.toLong()).toFloat() + live.mixOutExtendMs).coerceAtMost(last)
        if (at <= best - cue) return best
        // The next song came late: at the end of the next phrase then.
        val phrase = SongParts.PHRASE * parts.beat
        val next = parts.drop + ceil((at + cue - parts.drop) / phrase) * phrase
        return if (next <= last) next else barAfter(live, last - 4 * live.beatLength)
    }

    private fun autoDjStep() {
        if (!autoDj || fade != null || failures > 5 && !onlyQueue) return
        val live = leading()
        if (!live.isPlaying) {
            if (ranOut && decks.none { it.player.playWhenReady && it.player.playbackState != Player.STATE_ENDED }) goOn(live)
            return
        }
        ranOut = false
        val next = other(live)
        val at = live.player.currentPosition.toFloat()
        val untilMix = leaveAt(live) - at
        if (!next.isPlaying && !next.fresh && next.coming == null) {
            // Early Deck B pre-fetch: guarantee Deck B loads & analyzes at least 30s before mixOutMs.
            val wait = onlyQueue && queue.all { it.free } && queue.size < 3 && live.durMs > 0 && untilMix > PREFETCH_MS
            if (!wait) nextSong()?.let { load(next, it) }
        }
        // Post-transition tempo recovery: smoothly glide back toward native 1.0x BPM (<= 0.5% per bar over 8-16 bars).
        if (!live.synced && abs(live.speed - vibe.speed) > 0.001f && now() > glideAt) {
            val barMs = (4f * live.beatLength).toLong().coerceIn(1_500L, 4_000L)
            glideAt = now() + barMs
            setSpeed(live, live.speed + (vibe.speed - live.speed).coerceIn(-0.005f, 0.005f))
        }
        if (live.durMs > 0 && next.fresh && !live.looping && live.ending == null) {
            val cue = CUE_MS * live.speed
            // The beats of the next song may not be known yet. At the end of this one there's no more time to wait.
            val ready = !next.analyzing || next.parts != null
            val latest = live.durMs - at <= mixMs(live) + cue + 4_000
            if (untilMix <= cue + 1_500 && (ready || latest)) {
                startFade(live, next, (at + untilMix).takeIf { untilMix > cue * 0.6f })
                return
            }
        }
        if (remix) chooseTrick(live, untilMix)
    }

    /** The song ended before the next one was there. */
    private fun goOn(old: Deck) {
        val next = other(old)
        if (!next.fresh) load(next, nextSong() ?: return)
        ranOut = false
        startFade(old, next)
    }

    private fun ended(d: Deck) {
        dropLoop(d)
        if (!autoDj || fade != null || other(d).isPlaying) return
        ranOut = true
        goOn(d)
    }

    // ---- Recording ----

    fun startRecording(done: (MediaSaver.Saved?) -> Unit) {
        if (recording || savingRecording) return
        recording = true
        recordingSince = now()
        recorder.start(listOf(micSource)) { saved ->
            recording = false
            savingRecording = false
            if (saved != null) {
                lastRecordedMix = saved
                lastRecordedChapters = recorder.chaptersSnapshot()
            }
            done(saved)
        }
        leading().takeIf { it.track != null }?.let { d ->
            val t = d.track!!
            recorder.recordChapter(t.title, t.artist.orEmpty(), d.bpm.toInt(), DjKey.name(d.key))
        }
    }

    fun stopRecording() {
        if (!recording) return
        recording = false
        savingRecording = true
        recorder.stop()
    }

    fun recordedMs() = if (recording) now() - recordingSince else 0L

    // ----

    /** Positions for the screen, as often as it draws. */
    fun refresh() = decks.forEach { d ->
        if (d.isPlaying) {
            d.posMs = d.position()
            d.processor.syncRemixPlayback(d.posMs, d.speed)
        }
    }

    fun tick() {
        if (energy != lastScriptEnergy || songLength != lastScriptLength || jokes != lastScriptJokes) {
            rebuildAllScripts()
        }
        for (d in decks) {
            d.posMs = d.position()
            d.player.duration.let { if (it > 0) d.durMs = it }
            d.meter = maxOf(if (d.isPlaying) d.processor.level * d.volume else 0f, d.meter * 0.82f).let { if (it < 0.01f) 0f else it }
            // The song goes on under a loop: before it runs out, move it back.
            if (d.looping && d.isPlaying && d.durMs > 0 && d.durMs - d.player.currentPosition < 1_500) {
                val done = (d.player.currentPosition - d.loopBase).mod(d.loopLength)
                val back = minOf(d.loopStart, d.durMs - 10_000).coerceAtLeast(0)
                d.player.seekTo(back)
                d.loopBase = back - done
            }
        }
        // Record into persistent DjPlayHistory ONLY once a track is actually audible on-air (>= 8s),
        // never on silent pre-fetch load(), so switching genres early never burns unplayed songs.
        val tickNow = now()
        val dt = if (lastOnAirTick > 0L) (tickNow - lastOnAirTick).coerceIn(0L, 500L) else 50L
        lastOnAirTick = tickNow
        val leadDeck = leading()
        if (leadDeck.isPlaying && leadDeck.gain > 0.1f) {
            val t = leadDeck.track
            if (t != null) {
                if (recording) {
                    recorder.recordChapter(t.title, t.artist.orEmpty(), leadDeck.bpm.toInt(), DjKey.name(leadDeck.key))
                }
                if (!leadDeck.onAirRecorded) {
                    leadDeck.onAirMs += dt
                    if (leadDeck.onAirMs >= ON_AIR_RECORD_MS) {
                        leadDeck.onAirRecorded = true
                        playHistory.recordPlayed(t.title, t.artist, t.uri.toString(), wish.orEmpty())
                    }
                }
            }
        }
        hold.keep(sentTo?.takeIf { decks.any { it.player.playWhenReady } })
        decks.forEach(::keepBeat)
        decks.forEach(::stepEnding)
        stepTrick()
        stepFade()
        hurryStep()
        autoDjStep()
        // Update live Co-Pilot HUD while Auto DJ is active.
        coPilot = if (autoDj && leadDeck.isPlaying && leadDeck.durMs > 0L) {
            val upcoming = other(leadDeck).takeIf { it.track != null }?.track ?: queue.firstOrNull()
            val untilMs = (leaveAt(leadDeck) - leadDeck.player.currentPosition).coerceAtLeast(0f)
            val beatsLeft = if (leadDeck.beatLength > 0f) (untilMs / leadDeck.beatLength).toInt().coerceAtLeast(0) else 0
            val previewMix = fade?.mix ?: forcedNextMix ?: when (persona) {
                DjPersona.RNB_SELECTOR -> Mix.ACAPELLA_ECHO_OUT
                DjPersona.BATTLE_3STYLE -> Mix.TONE_PLAY
                DjPersona.PINOY_FIESTA -> Mix.BUILD
                DjPersona.WORKOUT_ESCALATOR -> Mix.RUNNING_DROP_SWAP
                DjPersona.CLUB_RESIDENT -> Mix.INTRO_LOOP_BLEND
            }
            val nextKey = other(leadDeck).takeIf { it.track != null }?.let { DjKey.name(it.key) }
                ?: upcoming?.info?.let { DjKey.name(it.key) }.orEmpty()
            CoPilotState(
                beatsUntilMix = beatsLeft,
                nextMix = previewMix,
                nextTrackTitle = upcoming?.title.orEmpty(),
                nextTrackKey = nextKey,
                arcStage = EnergyArc.stage(played, persona),
                extendedBars = if (leadDeck.beatLength > 0f) (leadDeck.mixOutExtendMs / (4f * leadDeck.beatLength)).toInt() else 0,
            )
        } else null
        doing = fade?.let { f -> if (f.from.player.currentPosition < f.at) R.string.dj_now_cue else (f.mix ?: Mix.BLEND).label }
            ?: trick?.label?.takeIf { (trickDeck?.player?.currentPosition ?: 0) >= trickFrom }
        if (beatLayer) syncBeatLayer()
        mic.beatMs = leading().let { if (it.isPlaying && it.bpm > 0f) it.beatLength / it.speed else 0f }
        mic.micAutoDuck = autoDuck
        val bed = pads.bedOn && pads.lowerMusic
        val micDuck = if (autoDuck && mic.active.value) mic.currentDuckGain else 1f
        val baseLoud = if (bed) UNDER_BED else micDuck
        val loud = (baseLoud * focusDuck).coerceIn(0f, 1f)
        // Music makes room for other music gently; MicDuckEnvelope already shapes 40ms attack / 350ms release.
        duck += (loud - duck) * if (bed) 0.08f else 0.5f
        applyVolumes()
    }

    fun release() {
        autoDj = false
        fade = null
        speaker.stop()
        recorder.stop()
        hold.keep(null)
        decks.forEach {
            it.analysis?.cancel()
            it.fetching?.cancel()
            DjStreamCache.unpin(it.pinnedCacheKey)
            it.pinnedCacheKey = null
            it.player.release()
        }
        mic.stopMonitoringDevices()
        pads.release()
    }

    companion object {
        val DECK_A = com.klipzu.app.ui.theme.StudioColors.deckA
        val DECK_B = com.klipzu.app.ui.theme.StudioColors.deckB
        /** Further off the beat than this (ms), a song in a mix jumps to it. */
        private const val FAR_OFF = 400f
        /** Auto-Mix only matches tempos this close with Key Lock ON: more would make the song sound wrong. */
        private const val MAX_AUTO_STRETCH = 0.08f
        /** When Key Lock is OFF (vinyl pitch bend), tighten smooth blends to ±6% and route larger gaps to vinyl/wash playbooks. */
        private const val MAX_PITCH_BEND_STRETCH = 0.06f
        /** How long the next song plays along without a sound to get in time, ms. The shorter one is for when you tap Auto-Mix. */
        private const val CUE_MS = 6_000f
        private const val CUE_SOON_MS = 5_000f
        /** Guarantee Deck B pre-fetch & analysis starts at least 30 seconds before mixOutMs. */
        internal const val PREFETCH_MS = 30_000f
        /** Minimum audible on-air playback before a track is persisted into DjPlayHistory. */
        internal const val ON_AIR_RECORD_MS = 8_000L
        private const val TAIL_BEATS = 4f
        /** How loud the DJ's own effects are. */
        private const val SHOUT = 0.5f
        /** What is left of the songs while music to talk over plays. */
        private const val UNDER_BED = 0.06f
        /** Time enough to get a song that is on the phone and mix into it, ms. */
        private const val RUNNING_OUT_MS = 45_000L
        /** How long "play now" waits for the beats of a song it doesn't know, ms. */
        private const val HURRY_MS = 6_000L
        private const val GLANCE_SEC = 45
    }
}
