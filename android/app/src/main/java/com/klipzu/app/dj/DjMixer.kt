package com.klipzu.app.dj

import android.content.Context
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

/** A song or video on its way to a deck. */
data class DjTrack(val uri: Uri, val title: String, val artist: String?, val isVideo: Boolean) {
    constructor(m: LocalMedia) : this(m.uri, m.title, m.artist, m.kind == LocalMedia.Kind.VIDEO)
}

/** One deck: its player, its sound path, and everything the screen shows about it. Change it through [DjMixer]. */
@OptIn(UnstableApi::class)
class Deck(val id: String, val accent: Color, context: Context, recorder: MixRecorder) {
    internal val processor = DjAudioProcessor()
    internal val source = MixTimeline.Source()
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
    internal var bassOut = 0f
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
    internal var resumeAfterScrub = false

    val looping get() = loopLength > 0L
    /** The tempo you hear, or 0. */
    val liveBpm get() = bpm * speed
    internal val beatLength get() = 60_000f / if (bpm > 0f) bpm else 120f

    init {
        val tap = PcmTap(
            wanted = { recorder.recording },
            onRestart = { recorder.restart(source) },
            onPcm = { pcm, frames, channels, rate -> recorder.write(source, pcm, frames, channels, rate, gain) },
        )
        // A short buffer, so knobs, loops and the crossfader are heard at once.
        val renderers = object : DefaultRenderersFactory(context) {
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
                DefaultAudioSink.Builder(context)
                    .setAudioProcessorChain(DeckAudioChain(processor, tap))
                    .setAudioTrackBufferSizeProvider(
                        DefaultAudioTrackBufferSizeProvider.Builder()
                            .setMinPcmBufferDurationUs(40_000).setMaxPcmBufferDurationUs(80_000).setPcmBufferMultiplicationFactor(1)
                            .build()
                    )
                    .build()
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

/** A named set of effects. */
class DjPreset(val name: String, val fx: DjFxParams)

val DjPresets = listOf(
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
    private var duck = 1f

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

    private class Fade(val from: Deck, val to: Deck, val start: Float, val ms: Long, val at: Long, val swapBass: Boolean)
    private var fade by mutableStateOf<Fade?>(null)
    val mixing get() = fade != null
    private var glideAt = 0L

    init {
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

    fun load(d: Deck, track: DjTrack) {
        if (fade?.let { it.from === d || it.to === d } == true) cancelFade()
        d.analysis?.cancel()
        dropLoop(d)
        d.processor.newSong()
        d.track = track
        d.posMs = 0; d.durMs = 0; d.cueMs = 0
        d.bpm = 0f; d.beatMs = 0f; d.peaks = null; d.bass = null; d.tapped = false; d.taps.clear()
        d.synced = false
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
        d.analyzing = true
        d.analysis = scope.launch {
            val saved = withContext(storeThread) { store.load(key) }
            saved?.cues?.forEachIndexed { i, c -> if (i < d.hotCues.size && d.hotCues[i] == null) d.hotCues[i] = c }
            val info = saved?.info ?: withContext(Dispatchers.IO) {
                runCatching {
                    TrackReader.analyze(app, track.uri, { !isActive }) { (peaks, bass) ->
                        scope.launch { if (d.track === track && d.analyzing) { d.peaks = peaks; d.bass = bass } }
                    }
                }.getOrNull()
            }
            d.analyzing = false
            if (info != null) {
                d.peaks = info.peaks; d.bass = info.bass
                if (!d.tapped) { d.bpm = info.bpm; d.beatMs = info.beatMs }
                pushFx(d)
                remember(d)
            }
        }
    }

    private fun remember(d: Deck) {
        val key = d.track?.uri?.toString() ?: return
        val peaks = d.peaks; val bass = d.bass
        val info = if (peaks != null && bass != null && !d.analyzing) TrackInfo(d.bpm, d.beatMs, peaks, bass) else null
        val cues = d.hotCues.toList()
        // Its own scope: the screen may be closing.
        CoroutineScope(storeThread).launch { store.save(key, TrackStore.Saved(info, cues)) }
    }

    fun togglePlay(d: Deck) {
        if (d.player.playWhenReady && d.player.playbackState != Player.STATE_ENDED) d.player.pause() else play(d)
    }

    private fun play(d: Deck) {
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

    // ---- Tempo ----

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
        for (x in decks) if (x.synced) { x.jumpsLeft = 2; x.settleAt = now() + 400; x.offsets.clear() }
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
        when {
            abs(off) < 15f -> d.settleAt = t + 2_000
            abs(off) > 90f && d.jumpsLeft > 0 -> {
                d.jumpsLeft--
                d.jumping = true
                d.player.seekTo((d.player.currentPosition + off * d.speed).toLong().coerceAtLeast(0))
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
        d.processor.params = d.fx.copy(bpm = (if (d.bpm > 0f) d.bpm else 120f).toInt(), bassOut = d.bassOut)
    }

    private fun setBassOut(d: Deck, v: Float) { if (d.bassOut != v) { d.bassOut = v; pushFx(d) } }

    // ---- Mixing ----

    fun moveCrossfader(x: Float) {
        cancelFade()
        crossfader = x.coerceIn(0f, 1f)
        applyVolumes()
    }

    private fun applyVolumes() {
        val (gainA, gainB) = DjMath.equalPowerGains(crossfader)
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
        return if (from.durMs > 0) minOf(ms, from.durMs / 5) else ms
    }

    private fun startFade(from: Deck, to: Deck) {
        var together = false
        if (from.isPlaying) {
            if (to.synced) together = true
            else if (!to.isPlaying && to.bpm > 0f && from.bpm > 0f && abs(DjMath.syncSpeed(from.liveBpm, to.bpm) - 1f) <= MAX_AUTO_STRETCH) {
                together = sync(to)
            }
        }
        if (!to.isPlaying) play(to)
        fade = Fade(from, to, crossfader, if (from.isPlaying) fadeMs(from) else 800, now(), together)
    }

    private fun stepFade() {
        val f = fade ?: return
        // Paused by a call or an unplugged headset: don't fade into silence.
        if (!f.to.player.playWhenReady) { cancelFade(); return }
        val x = ((now() - f.at).toFloat() / f.ms).coerceIn(0f, 1f)
        val end = if (f.to === b) 1f else 0f
        crossfader = f.start + (end - f.start) * x
        if (f.swapBass) {
            // The bass changes over halfway, on its own, the way a DJ does it.
            val swap = ((x - 0.45f) / 0.1f).coerceIn(0f, 1f)
            setBassOut(f.to, 1f - swap)
            setBassOut(f.from, swap)
        }
        if (x < 1f) return
        fade = null
        f.from.player.pause()
        seek(f.from, f.from.cueMs)
        stopSync(f.to)
        decks.forEach { setBassOut(it, 0f) }
    }

    private fun cancelFade() {
        if (fade == null) return
        fade = null
        decks.forEach { setBassOut(it, 0f) }
    }

    // ---- Auto DJ ----

    /** Plays song after song from the queue, then from your music. False when there is nothing to play. */
    fun switchAutoDj(on: Boolean): Boolean {
        autoDj = false
        if (!on) return true
        failures = 0
        if (decks.none { it.player.playWhenReady }) {
            val d = if (crossfader <= 0.5f) a else b
            if (d.track == null) load(d, nextSong() ?: return false)
            moveCrossfader(if (d === a) 0f else 1f)
            play(d)
        }
        autoDj = true
        return true
    }

    private fun nextSong(): DjTrack? {
        if (queue.isNotEmpty()) return queue.removeAt(0)
        val songs = library.filter { it.kind == LocalMedia.Kind.AUDIO && (it.durationMs == 0L || it.durationMs in 45_000..900_000) }
        return (songs.filter { it.uri !in recent }.ifEmpty { songs }).randomOrNull()?.let(::DjTrack)
    }

    private fun autoDjStep() {
        if (!autoDj || fade != null || failures > 5) return
        val live = leading()
        if (!live.isPlaying) return
        val next = other(live)
        if (!next.isPlaying && !next.fresh) nextSong()?.let { load(next, it) }
        // Back to the song's own tempo, too slowly to notice.
        if (!live.synced && abs(live.speed - 1f) > 0.001f && now() > glideAt) {
            glideAt = now() + 3_000
            setSpeed(live, live.speed + (1f - live.speed).coerceIn(-0.005f, 0.005f))
        }
        if (live.durMs <= 0 || live.looping || !next.fresh) return
        val left = (live.durMs - live.player.currentPosition) / live.speed
        if (left <= fadeMs(live) + 2_500) startFade(live, next)
    }

    private fun ended(d: Deck) {
        dropLoop(d)
        if (!autoDj || fade != null) return
        val next = other(d)
        if (next.isPlaying) return
        if (next.track == null) load(next, nextSong() ?: return)
        startFade(d, next)
    }

    // ---- Recording ----

    fun startRecording(done: (MediaSaver.Saved?) -> Unit) {
        if (recording || savingRecording) return
        recording = true
        recordingSince = now()
        recorder.start(decks.map { it.source } + padSource + micSource) { recording = false; savingRecording = false; done(it) }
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

    private var probe = 0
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
        // TEMPORARY: where each song is, to compare with the recording.
        if (recording && ++probe % 10 == 0) Log.i("KlipzuDj", "probe ${recorder.nowMs()} A ${a.player.currentPosition} ${a.isPlaying} B ${b.player.currentPosition} ${b.isPlaying}")
        decks.forEach(::keepBeat)
        stepFade()
        autoDjStep()
        duck += ((if (autoDuck && mic.active.value && mic.speaking.value) 0.3f else 1f) - duck) * 0.35f
        applyVolumes()
    }

    fun release() {
        autoDj = false
        fade = null
        recorder.stop()
        decks.forEach { it.analysis?.cancel(); it.player.release() }
        mic.stopMonitoringDevices()
        pads.release()
    }

    companion object {
        val DECK_A = Color(0xFF35D7FF)
        val DECK_B = Color(0xFFFFB13D)
        private const val NUDGE = 0.02f
        /** Auto-Mix only matches tempos this close: more would make the song sound wrong. */
        private const val MAX_AUTO_STRETCH = 0.08f
    }
}
