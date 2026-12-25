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
import com.klipzu.app.download.MediaSaver
import com.klipzu.app.library.LocalMedia
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.pow

/** A song or video on its way to a deck. */
data class DjTrack(
    val uri: Uri, val title: String, val artist: String?, val isVideo: Boolean,
    /** Known already for songs found online. */
    val info: TrackInfo? = null,
    /** The DJ chose it, so it may also choose when to play it. */
    val fromSet: Boolean = false,
    /** [info] only covers the beginning: enough to start, and the rest is listened to while it plays. */
    val glance: Boolean = false,
) {
    constructor(m: LocalMedia) : this(m.uri, m.title, m.artist, m.kind == LocalMedia.Kind.VIDEO)
}

/** One deck: its player, its sound path, and everything the screen shows about it. Change it through [DjMixer]. */
@OptIn(UnstableApi::class)
class Deck(val id: String, val accent: Color, context: Context, recorder: MixRecorder) {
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
    var analyzing by mutableStateOf(false)
        internal set
    var synced by mutableStateOf(false)
        internal set
    var fx by mutableStateOf(DjPresets.first().fx)
        internal set
    var preset by mutableStateOf<String?>(DjPresets.first().name)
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
    val hotCues = mutableStateListOf<Long?>(null, null, null, null)

    /** Where the song under the loop was when the loop began. */
    internal var loopBase = 0L
    /** Loaded, but not played yet. */
    internal var fresh = false
    internal var ride = DjRide()
    /** Known once the song has been listened to. */
    internal var parts: SongParts? = null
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
    internal var jumpsLeft = 0
    internal val offsets = ArrayList<Float>()
    /** The next start of the sound is our own jump to the beat, not yours. */
    internal var jumping = false
    internal val jump = BeatJump()
    internal var resumeAfterScrub = false

    val looping get() = loopLength > 0L
    /** The tempo you hear, or 0. */
    val liveBpm get() = bpm * speed
    internal val beatLength get() = 60_000f / if (bpm > 0f) bpm else 120f

    init {
        val feed = DeckFeed(recorder::run)
        val tap = PcmTap { pcm, frames, channels, rate -> feed.onPcm(pcm, frames, channels, rate, gain) }
        // A short buffer, so knobs, loops and the crossfader are heard at once.
        val renderers = object : DefaultRenderersFactory(context) {
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
                DeckSink(DefaultAudioSink.Builder(context)
                    .setAudioProcessorChain(DeckAudioChain(processor, tap, feed::onSpeed))
                    .setAudioTrackBufferSizeProvider(
                        DefaultAudioTrackBufferSizeProvider.Builder()
                            .setMinPcmBufferDurationUs(40_000).setMaxPcmBufferDurationUs(80_000).setPcmBufferMultiplicationFactor(1)
                            .build()
                    )
                    .build(), feed)
        }
        player = ExoPlayer.Builder(context, renderers)
            // Two players asking for audio focus would pause each other, so the screen asks for both.
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), false)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
    }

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

/** A named set of effects. The names are names of music, the same in every language. */
class DjPreset(val name: String, val fx: DjFxParams)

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
    private val padSource = MixTimeline.Source()
    private val micSource = MixTimeline.Source()
    private val store = TrackStore(File(app.filesDir, "dj"))
    @kotlin.OptIn(ExperimentalCoroutinesApi::class)
    private val storeThread = Dispatchers.IO.limitedParallelism(1)

    val a = Deck("A", DECK_A, app, recorder)
    val b = Deck("B", DECK_B, app, recorder)
    val decks = listOf(a, b)

    val pads = PartySfxBoard(app) { pcm, volume ->
        recorder.restart(padSource)
        recorder.write(padSource, pcm, pcm.size, 1, PartySfxBoard.SAMPLE_RATE, volume)
    }
    val mic = PartyMicRouter(app, scope) { pcm, frames, rate -> recorder.write(micSource, pcm, frames, 1, rate, 1f) }

    /** 0f = only A, 1f = only B. */
    var crossfader by mutableFloatStateOf(0f)
        private set
    var autoDuck by mutableStateOf(true)
    /** The crossfader only fades at its very ends, for quick cuts and scratching. */
    var sharpFader by mutableStateOf(false)
    private var duck = 1f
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
    var songLength by mutableStateOf(SongLength.MEDIUM)
    /** What the DJ is doing right now (a text), or null. */
    var doing by mutableStateOf<Int?>(null)
        private set
    /** While a set of songs from the internet plays, nothing else comes in between. */
    internal var onlyQueue = false
    /** The music ran out while the next song was still on its way. */
    private var ranOut = false
    private var lastMix: Mix? = null
    private var trick by mutableStateOf<Trick?>(null)
    private var lastTrick: Trick? = null
    /** The deck of the trick, and its first and last moment in song time. */
    private var trickDeck: Deck? = null
    private var trickFrom = 0f
    private var trickTo = 0f
    private var riser = false
    /** The phrase a trick was already chosen for, and the part of the stutter that is on. */
    private var trickPhrase = Int.MIN_VALUE
    private var stutter = 0f
    internal var random: kotlin.random.Random = kotlin.random.Random.Default

    private class Fade(val from: Deck, val to: Deck, val start: Float, val ms: Long, val at: Long, val swapBass: Boolean, val mix: Mix? = null) {
        /** How far the stutter of [Mix.BUILD] is. Of mixes with the songs [Mix.apart]: 1 once the old one ends, 2 once the new one started. */
        var stage = 0
        var riser = false
    }
    private var fade by mutableStateOf<Fade?>(null)
    val mixing get() = fade != null
    /** The trick that is on now. */
    val tricking get() = trick
    private var glideAt = 0L

    init {
        scope.launch {
            mic.outputs.collect { all -> small = all.all { it.deviceInfo.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }; decks.forEach(::pushFx) }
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
                    d.fresh = false
                    d.track = null
                    failures++
                }
            })
        }
    }

    fun other(d: Deck) = if (d === a) b else a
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
                TrackReader.analyze(app, uri, { !isActive || enough != null }) { if (it.peaks.size >= GLANCE_SEC * TrackInfo.PEAKS_PER_SECOND) enough = it }
            }.getOrNull()
            all?.let { it to true } ?: enough?.let { it to false }
        }
    }

    /** [all]: the whole song was heard. Before that its tempo is known, but not its best part. */
    private fun learn(d: Deck, info: TrackInfo, all: Boolean = true) {
        d.peaks = info.peaks; d.bass = info.bass
        if (!d.tapped) { d.bpm = info.bpm; d.beatMs = info.beatMs }
        if (all) d.parts = SongParts.of(info)
        d.ownKey = info.key
        d.loudness = info.loudness
        d.trim = info.trim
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
        d.ownKey = DjKey.UNKNOWN; d.loudness = 0f; d.trim = 0f
        setPitch(d, 0)
        d.track = track
        d.posMs = 0; d.durMs = 0; d.cueMs = 0
        d.bpm = 0f; d.beatMs = 0f; d.peaks = null; d.bass = null; d.tapped = false; d.taps.clear()
        d.synced = false
        d.parts = null
        d.ride = DjRide()
        for (i in d.hotCues.indices) d.hotCues[i] = null
        d.fresh = true
        setSpeed(d, 1f)
        d.player.pause()
        d.player.setMediaItem(
            MediaItem.Builder().setUri(track.uri)
                .setMediaMetadata(MediaMetadata.Builder().setTitle(track.title).setArtist(track.artist ?: "DJ Studio · Deck ${d.id}").build())
                .build()
        )
        d.player.prepare()
        recent.remove(track.uri); recent.addLast(track.uri)
        while (recent.size > 40) recent.removeFirst()

        val key = track.uri.toString()
        d.analyzing = track.info == null || track.glance
        track.info?.let { learn(d, it) }
        d.analysis = scope.launch {
            val saved = withContext(storeThread) { store.load(key) }
            saved?.cues?.forEachIndexed { i, c -> if (i < d.hotCues.size && d.hotCues[i] == null) d.hotCues[i] = c }
            if (track.info != null && !track.glance) return@launch
            val began = now()
            val info = saved?.info ?: withContext(Dispatchers.IO) {
                runCatching {
                    TrackReader.analyze(app, track.uri, { !isActive }) { soFar ->
                        scope.launch { if (d.track === track && d.analyzing && !track.glance) {
                            if (d.bpm == 0f && soFar.bpm > 0f) Log.i("KlipzuDj", "beat of ${d.id} known after ${now() - began} ms")
                            learn(d, soFar, all = false)
                        } }
                    }
                }.getOrNull()
            }
            Log.i("KlipzuDj", "listened to ${d.id} in ${now() - began} ms: ${info?.bpm} bpm, key ${info?.let { DjKey.name(it.key) }}, ${info?.loudness} dB")
            d.analyzing = false
            if (info != null) {
                learn(d, info)
                remember(d)
            }
        }
    }

    private fun remember(d: Deck) {
        val key = d.track?.uri?.toString() ?: return
        val peaks = d.peaks; val bass = d.bass
        val info = if (peaks != null && bass != null && !d.analyzing) TrackInfo(d.bpm, d.beatMs, peaks, bass, d.ownKey, d.loudness) else null
        val cues = d.hotCues.toList()
        // Its own scope: the screen may be closing.
        CoroutineScope(storeThread).launch { store.save(key, TrackStore.Saved(info, cues)) }
    }

    fun togglePlay(d: Deck) {
        if (d.player.playWhenReady && d.player.playbackState != Player.STATE_ENDED) d.player.pause() else play(d)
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
        if (d.track == null) return
        val at = d.hotCues[i]
        if (at == null) { d.hotCues[i] = d.position(); remember(d) } else { seek(d, at); play(d) }
    }

    fun clearHotCue(d: Deck, i: Int) { d.hotCues[i] = null; remember(d) }

    fun seek(d: Deck, ms: Long) {
        dropLoop(d)
        val to = ms.coerceIn(0, d.durMs.takeIf { it > 0 } ?: Long.MAX_VALUE)
        if (trickDeck === d) endTrick()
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
        }
        d.ending = how
        d.endingAt = now() + how.ms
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
        d.ending = null
        d.processor.letGo()
        ride(d, DjRide())
    }

    // ---- Tempo and key ----

    /** Up or down by half steps; the tempo stays. */
    fun setPitch(d: Deck, halfSteps: Int) {
        d.pitch = halfSteps.coerceIn(-6, 6)
        val pitch = 2f.pow(d.pitch / 12f)
        if (d.player.playbackParameters.pitch != pitch) d.player.playbackParameters = PlaybackParameters(d.player.playbackParameters.speed, pitch)
    }

    /** The smallest change that makes [d]'s key go with the other deck's. False when a key is unknown. */
    fun matchKey(d: Deck): Boolean {
        val lead = other(d).key
        if (d.ownKey == DjKey.UNKNOWN || lead == DjKey.UNKNOWN) return false
        listOf(0, 1, -1, 2, -2, 3, -3).firstOrNull { DjKey.fit(DjKey.shifted(d.ownKey, it), lead) }?.let { setPitch(d, it) }
        return true
    }

    private fun setSpeed(d: Deck, speed: Float) {
        d.speed = speed.coerceIn(0.5f, 2f)
        d.nudgeUntil = 0
        if (d.player.playbackParameters.speed != d.speed) d.player.setPlaybackSpeed(d.speed)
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
        setSpeed(d, DjMath.syncSpeed(lead.liveBpm, d.bpm))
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
        for (x in decks) if (x.synced) { x.jumpsLeft = 3; x.jump.forget(); x.settleAt = now() + 400; x.offsets.clear() }
        d.nudgeUntil = 0
        if (d.player.playbackParameters.speed != d.speed) d.player.setPlaybackSpeed(d.speed)
    }

    private fun keepBeat(d: Deck) {
        if (!d.synced) return
        val lead = other(d)
        val t = now()
        val want = DjMath.syncSpeed(lead.liveBpm, d.bpm)
        if (abs(want - d.speed) > 0.0005f) { setSpeed(d, want); d.settleAt = t + 400 }
        if (d.nudgeUntil > 0) {
            if (t < d.nudgeUntil) return
            setSpeed(d, d.speed)
            d.settleAt = t + 1_200
        }
        if (t < d.settleAt || !d.isPlaying || !lead.isPlaying || d.looping || lead.looping) { d.offsets.clear(); return }
        // One reading of the players' clocks can be tens of ms off, so go by the middle one of several.
        d.offsets += DjMath.beatError(
            lead.player.currentPosition, lead.beatMs, lead.speed, lead.liveBpm,
            d.player.currentPosition, d.beatMs, d.speed, d.liveBpm,
        )
        if (d.offsets.size < 9) return
        val off = d.offsets.sorted()[d.offsets.size / 2]
        d.offsets.clear()
        Log.i("KlipzuDj", "beat of ${d.id}: ${off.toInt()} ms off at ${recorder.nowMs()}")
        d.jump.landed(off)
        when {
            abs(off) < 15f -> d.settleAt = t + 2_000
            abs(off) > 90f && d.jumpsLeft > 0 -> {
                d.jumpsLeft--
                d.jumping = true
                d.player.seekTo((d.player.currentPosition + d.jump.aim(off) * d.speed).toLong().coerceAtLeast(0))
                d.settleAt = t + 700
            }
            else -> {
                // Too small to hear: a little faster or slower until the beats meet.
                d.player.setPlaybackSpeed(d.speed * if (off > 0) 1f + NUDGE else 1f - NUDGE)
                d.nudgeUntil = t + (abs(off) / NUDGE).toLong()
            }
        }
    }

    // ---- Loops ----

    private fun startLoop(d: Deck, beats: Float): Boolean {
        if (!d.isPlaying) return false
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
    fun editFx(on: List<Deck>, preset: String? = null, change: (DjFxParams) -> DjFxParams) = on.forEach { d ->
        d.fx = change(d.fx)
        d.preset = preset
        pushFx(d)
    }

    private fun pushFx(d: Deck) {
        d.processor.params = d.fx.copy(bpm = (if (d.bpm > 0f) d.bpm else 120f).toInt()).let(d.ride::on)
            .copy(trim = d.trim, small = small)
    }

    private fun ride(d: Deck, to: DjRide) { if (d.ride != to) { d.ride = to; pushFx(d) } }

    // ---- Mixing ----

    fun moveCrossfader(x: Float) {
        cancelFade()
        crossfader = x.coerceIn(0f, 1f)
        applyVolumes()
    }

    private fun applyVolumes() {
        val (gainA, gainB) = if (sharpFader && fade == null) DjMath.cutGains(crossfader) else DjMath.equalPowerGains(crossfader)
        for ((d, g) in listOf(a to gainA, b to gainB)) {
            val v = (d.volume * g * duck).coerceIn(0f, 1f)
            d.gain = v
            if (d.player.volume != v) d.player.volume = v
        }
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
        startFade(from, to)
        return true
    }

    private fun fadeMs(from: Deck): Long {
        val ms = if (from.bpm > 0f) (mixBeats * 60_000f / from.liveBpm).toLong() else mixBeats * 500L
        return if (from.durMs > 0) min(ms, from.durMs / 5) else ms
    }

    private fun startFade(from: Deck, to: Deck) {
        endTrick()
        var together = false
        var mix: Mix? = null
        if (from.isPlaying) {
            val fits = to.bpm > 0f && from.bpm > 0f && abs(DjMath.syncSpeed(from.liveBpm, to.bpm) - 1f) <= MAX_AUTO_STRETCH
            if (autoDj && remix && !to.isPlaying) {
                mix = Mix.next(lastMix, random, fits).also { lastMix = it }
                // The new song lifts off just when the old one is gone.
                if (to.fresh) to.parts?.let { seek(to, if (mix.apart) it.startBefore(4) else it.startBefore(mixBeats)) }
            }
            if (to.synced) together = true
            else if (!to.isPlaying && fits) together = sync(to)
        } else if (autoDj && remix && to.fresh) to.parts?.let { seek(to, it.startBefore(16)) }
        if (!to.isPlaying && mix?.apart != true) play(to)
        val ms = when {
            !from.isPlaying -> 800
            mix?.apart == true -> min(fadeMs(from), 8_000)
            else -> fadeMs(from)
        }
        fade = Fade(from, to, crossfader, ms, now(), together, mix)
        Log.i("KlipzuDj", "mix ${mix ?: "plain"} at ${from.posMs} ms, ${from.liveBpm} to ${to.bpm} bpm")
    }

    private fun stepFade() {
        val f = fade ?: return
        // Paused by a call or an unplugged headset: don't fade into silence.
        if (!f.to.player.playWhenReady && !(f.mix?.apart == true && f.stage < 2)) { cancelFade(); return }
        val x = ((now() - f.at).toFloat() / f.ms).coerceIn(0f, 1f)
        val end = if (f.to === b) 1f else 0f
        fun fadeTo(part: Float) { crossfader = f.start + (end - f.start) * part }
        // The bass changes over halfway, on its own, the way a DJ does it.
        val swap = if (f.swapBass) ((x - 0.45f) / 0.1f).coerceIn(0f, 1f) else -1f
        val bassFrom = swap.coerceAtLeast(0f)
        val bassTo = if (swap < 0f) 0f else 1f - swap
        when (f.mix) {
            null, Mix.BLEND -> {
                fadeTo(x)
                ride(f.from, DjRide(bassOut = bassFrom))
                ride(f.to, DjRide(bassOut = bassTo))
            }
            Mix.FILTER -> {
                fadeTo(x)
                ride(f.from, DjRide(filter = 0.8f * x, bassOut = bassFrom))
                ride(f.to, DjRide(filter = -0.8f * (1f - x / 0.6f).coerceAtLeast(0f), bassOut = bassTo))
            }
            Mix.BUILD -> {
                // Loops of 4, 2, 1 and half a beat, each as long as the rest together.
                val stage = when { x < 0.5f -> 0; x < 0.75f -> 1; x < 0.875f -> 2; x < 0.94f -> 3; else -> 4 }
                if (stage > f.stage) { f.stage = stage; startLoop(f.from, 8f / (1 shl stage)) }
                if (!f.riser && f.ms * (1f - x) <= RISER_MS) { f.riser = true; pads.trigger(PartySfxBoard.Pad.RISER, 0.5f * duck) }
                fadeTo(((x - 0.5f) * 0.6f).coerceAtLeast(0f))
                ride(f.from, DjRide(filter = 0.75f * ((x - 0.4f) / 0.6f).coerceAtLeast(0f), echo = if (stage == 4) 0.4f else 0f))
                ride(f.to, DjRide(bassOut = if (x < 1f) 1f else 0f))
            }
            Mix.ECHO -> {
                if (x >= 0.5f && f.stage == 0) { f.stage = 2; play(f.to) }
                fadeTo(if (f.stage == 0) 0f else x)
                ride(f.from, DjRide(echo = min(0.8f, 1.8f * x), filter = 0.35f * x, cut = if (x >= 0.5f) 1f else 0f))
            }
            Mix.SPIN -> {
                if (x >= 0.5f && f.stage == 0) { f.stage = 1; f.from.processor.spinBack() }
                if (x >= 0.5f + Ending.SPIN.ms.toFloat() / f.ms && f.stage == 1) { f.stage = 2; play(f.to) }
                fadeTo(if (f.stage < 2) 0f else 1f)
                ride(f.from, DjRide(filter = 0.4f * (x * 2f).coerceAtMost(1f)))
            }
        }
        if (x < 1f) return
        fade = null
        crossfader = end
        f.from.player.pause()
        f.from.processor.letGo()
        seek(f.from, f.from.cueMs)
        stopSync(f.to)
        decks.forEach { ride(it, DjRide()) }
    }

    private fun cancelFade() {
        val f = fade ?: return
        fade = null
        if (f.mix == Mix.BUILD && f.stage > 0 && f.from.loopBeats == 0f) endLoop(f.from)
        f.from.processor.letGo()
        decks.forEach { ride(it, DjRide()) }
    }

    // ---- Tricks ----

    /** Plays with the end of each phrase, the way a DJ keeps a song exciting. */
    private fun chooseTrick(d: Deck) {
        val parts = d.parts ?: return
        if (trick != null || d.bpm <= 0f || d.looping || d.ending != null) return
        val beat = parts.beatsAt(d.player.currentPosition)
        if (beat < 0f) return
        val phrase = (beat / SongParts.PHRASE).toInt()
        val at = beat - phrase * SongParts.PHRASE
        val soon = Trick.entries.minOf { it.from }
        if (phrase == trickPhrase || at < soon || at >= soon + 2) return
        trickPhrase = phrase
        val t = Trick.next(lastTrick, random) ?: return
        lastTrick = t
        val start = parts.drop + phrase * SongParts.PHRASE * parts.beat
        startTrick(d, t, start + t.from * parts.beat, start + SongParts.PHRASE * parts.beat)
    }

    /** Does [t] on the song you hear, from now until a bar is over. The same trick again stops it. */
    fun doTrick(t: Trick) {
        val same = trick == t
        endTrick()
        val d = leading()
        if (same || !d.isPlaying || d.ending != null || fade != null) return
        val at = d.player.currentPosition.toFloat()
        val beats = (at - d.beatMs) / d.beatLength
        // As long as the trick needs, and then up to the next beat 1 (as far as anyone can tell which one that is).
        val to = ceil((beats + (SongParts.PHRASE - t.from) * 0.75f) / 4f) * 4f
        startTrick(d, t, at, d.beatMs + to * d.beatLength)
    }

    private fun startTrick(d: Deck, t: Trick, from: Float, to: Float) {
        trick = t; trickDeck = d; trickFrom = from; trickTo = to
        riser = t != Trick.RISE
        Log.i("KlipzuDj", "trick $t")
    }

    private fun stepTrick() {
        val t = trick ?: return
        val d = trickDeck ?: return
        val at = d.player.currentPosition
        if (at >= trickTo || !d.isPlaying || fade != null || (d.looping && stutter == 0f && t.roll(0f) > 0f)) { endTrick(); return }
        if (at < trickFrom) return
        val beat = t.from + (at - trickFrom) / (trickTo - trickFrom) * (SongParts.PHRASE - t.from)
        val roll = t.roll(beat)
        if (roll > 0f && roll != stutter && startLoop(d, roll)) { stutter = roll; d.rollBeats = roll }
        if (!riser && trickTo - at <= RISER_MS * d.speed) { riser = true; pads.trigger(PartySfxBoard.Pad.RISER, 0.5f * duck) }
        ride(d, t.ride(beat))
    }

    private fun endTrick() {
        if (trick == null) return
        trick = null
        // Lands where the song would have been.
        trickDeck?.let { d ->
            if (stutter > 0f && d.rollBeats == stutter) releaseRoll(d)
            ride(d, DjRide())
        }
        trickDeck = null
        stutter = 0f
    }

    // ---- Auto DJ ----

    /** Plays song after song from the queue, then from your music. False when there is nothing to play. */
    fun switchAutoDj(on: Boolean): Boolean {
        autoDj = false
        if (!on) { endTrick(); ranOut = false; return true }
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

    /** Your own choices first, in your order; from the DJ's, the one whose tempo and key fit best. */
    private fun nextSong(): DjTrack? {
        if (queue.isNotEmpty()) {
            val i = queue.indexOfFirst { !it.fromSet }
            if (i >= 0) return queue.removeAt(i)
            val tempo = leading().takeIf { it.isPlaying }?.liveBpm ?: 0f
            val key = leading().key
            // A key that goes with this one is worth a slightly bigger step in tempo.
            val best = if (tempo > 0f) queue.minByOrNull { t ->
                val step = t.info?.bpm?.takeIf { it > 0f }?.let { abs(DjMath.syncSpeed(tempo, it) - 1f) } ?: 1f
                step + if (DjKey.fit(key, t.info?.key ?: DjKey.UNKNOWN)) 0f else 0.03f
            } else null
            return queue.removeAt(best?.let(queue::indexOf)?.coerceAtLeast(0) ?: 0)
        }
        if (onlyQueue) return null
        val songs = library.filter { it.kind == LocalMedia.Kind.AUDIO && (it.durationMs == 0L || it.durationMs in 45_000..900_000) }
        return (songs.filter { it.uri !in recent }.ifEmpty { songs }).randomOrNull()?.let(::DjTrack)
    }

    private fun autoDjStep() {
        if (!autoDj || fade != null || failures > 5) return
        val live = leading()
        if (!live.isPlaying) {
            if (ranOut && decks.none { it.player.playWhenReady && it.player.playbackState != Player.STATE_ENDED }) goOn(live)
            return
        }
        ranOut = false
        val next = other(live)
        if (!next.isPlaying && !next.fresh && next.coming == null) nextSong()?.let { load(next, it) }
        // Back to the song's own tempo, too slowly to notice.
        if (!live.synced && abs(live.speed - 1f) > 0.001f && now() > glideAt) {
            glideAt = now() + 3_000
            setSpeed(live, live.speed + (1f - live.speed).coerceIn(-0.005f, 0.005f))
        }
        if (live.durMs > 0 && next.fresh && (!live.looping || stutter > 0f)) {
            val at = live.player.currentPosition
            val left = (live.durMs - at) / live.speed
            if (left <= fadeMs(live) + 2_500) { startFade(live, next); return }
            val parts = live.parts
            if (remix && parts != null && songLength.ms > 0 && !next.analyzing) {
                val beat = parts.beatsAt(at)
                // Only as a phrase begins: if the next song came late, that's the next phrase.
                if (at >= parts.end(songLength.ms, live.durMs, (fadeMs(live) * live.speed).toLong()) - 30 && beat.mod(SongParts.PHRASE.toFloat()) < 1f) {
                    startFade(live, next)
                    return
                }
            }
        }
        if (remix) chooseTrick(live)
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
        recorder.start(listOf(padSource, micSource)) { recording = false; savingRecording = false; done(it) }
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
    fun refresh() = decks.forEach { d -> if (d.isPlaying) d.posMs = d.position() }

    fun tick() {
        for (d in decks) {
            d.posMs = d.position()
            d.player.duration.let { if (it > 0) d.durMs = it }
            d.meter = maxOf(if (d.isPlaying) d.processor.level * d.volume else 0f, d.meter * 0.82f).let { if (it < 0.01f) 0f else it }
            // The song goes on under a loop: before it runs out, move it back.
            if (d.looping && d.isPlaying && d.durMs > 0 && d.durMs - d.player.currentPosition < 1_500) {
                val done = (d.player.currentPosition - d.loopBase) % d.loopLength
                val back = minOf(d.loopStart, d.durMs - 10_000).coerceAtLeast(0)
                d.player.seekTo(back)
                d.loopBase = back - done
            }
        }
        decks.forEach(::keepBeat)
        decks.forEach(::stepEnding)
        stepTrick()
        stepFade()
        autoDjStep()
        doing = fade?.let { (it.mix ?: Mix.BLEND).label } ?: trick?.label
        duck += ((if (autoDuck && mic.active.value && mic.speaking.value) 0.3f else 1f) - duck) * 0.35f
        applyVolumes()
    }

    fun release() {
        autoDj = false
        fade = null
        recorder.stop()
        decks.forEach { it.analysis?.cancel(); it.fetching?.cancel(); it.player.release() }
        mic.stopMonitoringDevices()
        pads.release()
    }

    companion object {
        val DECK_A = Color(0xFF35D7FF)
        val DECK_B = Color(0xFFFFB13D)
        private const val NUDGE = 0.02f
        /** Auto-Mix only matches tempos this close: more would make the song sound wrong. */
        private const val MAX_AUTO_STRETCH = 0.08f
        private const val RISER_MS = 1_400
        private const val GLANCE_SEC = 45
    }
}
