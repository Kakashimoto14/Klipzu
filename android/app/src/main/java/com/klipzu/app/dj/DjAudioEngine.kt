package com.klipzu.app.dj

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.SoundPool
import android.os.Build
import android.os.Process
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessorChain
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import com.klipzu.app.audio.Biquad
import com.klipzu.app.audio.PeakLimiter
import com.klipzu.app.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure equal-power crossfader & DJ math helpers (100% JVM-testable).
 */
object DjMath {
    /**
     * Equal-power crossfade gains for [crossfader] in `0f..1f` (`0f` = full Deck A, `1f` = full Deck B).
     * Keeps perceived loudness constant across center mix (`cos(pi/4) = sin(pi/4) ≈ 0.707`, sum of squares = 1.0).
     */
    fun equalPowerGains(crossfader: Float): Pair<Float, Float> {
        val x = crossfader.coerceIn(0f, 1f)
        val angle = x * (PI / 2.0)
        return cos(angle).toFloat() to sin(angle).toFloat()
    }

    /** For quick cuts and scratching: both decks at full volume except at the very ends. */
    fun cutGains(crossfader: Float): Pair<Float, Float> {
        val x = crossfader.coerceIn(0f, 1f)
        return ((1f - x) * 12f).coerceAtMost(1f) to (x * 12f).coerceAtMost(1f)
    }

    /** Estimates BPM from a rolling list of tap timestamps in milliseconds. */
    fun bpmFromTaps(tapsMs: List<Long>): Int? {
        if (tapsMs.size < 2) return null
        val intervals = tapsMs.zipWithNext { a, b -> b - a }.filter { it in 220L..2000L }
        if (intervals.isEmpty()) return null
        val avgMs = intervals.average()
        return (60_000.0 / avgMs).toInt().coerceIn(45, 220)
    }

    /**
     * The speed at which a song of [bpm] goes along with one playing at [masterBpm]. A song at half or
     * double the tempo fits too, so the speed is never changed more than needed. 1 when a tempo is unknown.
     */
    fun syncSpeed(masterBpm: Float, bpm: Float): Float {
        if (masterBpm <= 0f || bpm <= 0f) return 1f
        var r = masterBpm / bpm
        while (r > 1.4143f) r /= 2f
        while (r < 0.7071f) r *= 2f
        return r
    }

    /**
     * How far (in ms you hear) deck "b" must move forward for its beats to fall on those of deck "a"; negative
     * to move back. Each deck: position and beat in song time, tempo as heard ([bpmA] includes the speed).
     */
    fun beatError(posA: Long, beatA: Float, speedA: Float, bpmA: Float, posB: Long, beatB: Float, speedB: Float, bpmB: Float): Float {
        if (bpmA <= 0f || bpmB <= 0f) return 0f
        // At half and double tempo, every beat of the slow song falls on one of the fast song.
        val beat = 60_000f / max(bpmA, bpmB)
        val a = ((posA - beatA) / speedA).mod(beat)
        val b = ((posB - beatB) / speedB).mod(beat)
        val e = (a - b).mod(beat)
        return if (e > beat / 2) e - beat else e
    }

    /** Where a loop is now: it began at [anchor], is [length] long, and the song under it moved by [moved]. */
    fun loopPosition(anchor: Long, length: Long, moved: Long): Long =
        if (length <= 0) anchor + moved else anchor + moved.coerceAtLeast(0) % length
}

/** Immutable snapshot of real-time DJ console DSP parameters (read lock-free on the audio thread). */
data class DjFxParams(
    /** 3-band DJ isolator EQ in -1f..1f (or -2f when KILL is active). */
    val low: Float = 0f,
    val mid: Float = 0f,
    val high: Float = 0f,
    val killLow: Boolean = false,
    val killMid: Boolean = false,
    val killHigh: Boolean = false,
    /** How deep and punchy the bass is, 0f..1f. See [DjPunch]. */
    val bassBoost: Float = 0f,
    /** Mid/Side 3D stereo widener 0f..1f. */
    val spatialWidth: Float = 0f,
    /** Club DJ Filter Sweep: -1f = deep Low-Pass, 0f = bypass, +1f = crisp High-Pass. */
    val filterSweep: Float = 0f,
    /** Tempo-synced club echo/delay wet mix 0f..1f. */
    val echoWet: Float = 0f,
    /** Jet-engine DJ flanger wet mix 0f..1f. */
    val flangerWet: Float = 0f,
    /** Smooth room/hall/arena reverb wet mix 0f..1f. */
    val reverbWet: Float = 0f,
    /** Active BPM for tempo-synced echo timing. */
    val bpm: Int = 124,
    /** Takes the bass out for a while (0f..1f): two bass lines at once sound muddy during an automatic mix. */
    val bassOut: Float = 0f,
    /** Silences the song itself (0f..1f) while its echo rings on. */
    val cut: Float = 0f,
    /** Takes out what is in the middle of the stereo sound, which is mostly the singer. */
    val noVoice: Boolean = false,
    /** Evens out how loud songs are, in dB. */
    val trim: Float = 0f,
    /** The sound comes out of a small speaker, like the phone's own. */
    val small: Boolean = false,
    /** The echo rings on, but takes in nothing new. */
    val ringOut: Boolean = false,
    /** The sound slowly circles around you (best with earphones). */
    val orbit: Boolean = false,
) {
    val isBypass: Boolean
        get() = !noVoice && !orbit && !killLow && !killMid && !killHigh &&
            abs(low) < 0.01f && abs(mid) < 0.01f && abs(high) < 0.01f &&
            bassBoost < 0.01f && spatialWidth < 0.01f && abs(filterSweep) < 0.02f &&
            echoWet < 0.01f && flangerWet < 0.01f && reverbWet < 0.01f && bassOut < 0.01f && cut < 0.01f && abs(trim) < 0.05f
}

/**
 * Pure, zero-latency in-process DJ DSP engine (100% JVM-testable, zero Android AudioFX binder lag):
 * - 3-Band Isolator EQ + Instant Kills (Low 220Hz, Mid 1.1kHz, High 5.5kHz)
 * - Punchy Sub-Bass Shelf (85Hz)
 * - Resonant DJ Filter Sweep (LPF < 0 < HPF)
 * - Mid/Side 3D Spatial Stereo Widener
 * - Tempo-Synced Club Echo / Feedback Delay
 * - LFO Jet Flanger
 * - Stereo room to stadium reverb ([DjHall])
 * - [PeakLimiter] (prevents clipping when stacking FX)
 */
class DjDsp(private val sampleRate: Int, private val channels: Int) {
    private var applied: DjFxParams? = null
    private val eqLow = Biquad(channels)
    private val eqMid = Biquad(channels)
    private val eqHigh = Biquad(channels)
    private val punch = DjPunch(sampleRate)
    private var volume = 1f
    private var curVolume = -1f
    private var curBass = 0f
    /** Slower than the knobs: how loud a song is becomes known while it already plays. */
    private val volumeAlpha = 1f / (0.4f * sampleRate)
    private val sweepFilter = Biquad(channels)
    private val noVoiceLow = Biquad(1).apply { coefs = lowPass(170.0, 0.707, sampleRate) }
    private val noVoiceHigh = Biquad(1).apply { coefs = highPass(7_500.0, 0.707, sampleRate) }
    private var curNoVoice = 0f
    private var sweepActive = false
    private val limiter = PeakLimiter(sampleRate)

    // Tempo-synced stereo echo ring buffer (up to 1.2s)
    private val maxEchoSamples = (sampleRate * 1.2).toInt().coerceAtLeast(4096)
    private val echoL = FloatArray(maxEchoSamples)
    private val echoR = FloatArray(maxEchoSamples)
    private var echoIdx = 0
    private var curBeat = 0f
    private var echoSoftL = 0f
    private var echoSoftR = 0f
    private var echoDeepL = 0f
    private var echoDeepR = 0f
    private val echoSoft = (1.0 - exp(-2 * PI * 5_500 / sampleRate)).toFloat()
    private val echoDeep = (1.0 - exp(-2 * PI * 160 / sampleRate)).toFloat()

    // Flanger modulated delay line (~15ms)
    private val flangerBufSize = (sampleRate * 0.02).toInt().coerceAtLeast(256)
    private val flangerL = FloatArray(flangerBufSize)
    private val flangerR = FloatArray(flangerBufSize)
    private var flangerIdx = 0
    private var flangerPhase = 0.0

    private val hall = DjHall(sampleRate)

    // Smoothed parameters to avoid clicks on instant slider jumps
    private var curEcho = 0f
    private var curFlanger = 0f
    private var curReverb = 0f
    private var curWidth = 0f
    private var curCut = 0f
    private var curSend = 1f
    private var curOrbit = 0f
    private var orbitPhase = 0.0
    private val smoothAlpha = (1.0 - exp(-1.0 / (0.012 * sampleRate))).toFloat()

    fun configure(p: DjFxParams) {
        if (p == applied) return
        val lowSet = if (p.killLow) -28.0 else (p.low.coerceIn(-1f, 1f) * 12.0)
        val lowDb = lowSet + (-28.0 - lowSet) * p.bassOut.coerceIn(0f, 1f)
        val midDb = if (p.killMid) -28.0 else (p.mid.coerceIn(-1f, 1f) * 12.0)
        val highDb = if (p.killHigh) -28.0 else (p.high.coerceIn(-1f, 1f) * 12.0)

        eqLow.coefs = Biquad.lowShelf(220.0, lowDb, sampleRate)
        eqMid.coefs = Biquad.peaking(1100.0, 1.0, midDb, sampleRate)
        eqHigh.coefs = Biquad.highShelf(5500.0, highDb, sampleRate)
        // Room for what is turned up, so the limiter at the end hardly has to work.
        volume = 10f.pow((p.trim - 0.35f * max(0.0, lowDb).toFloat() - 0.5f * max(0.0, midDb).toFloat() - 0.4f * max(0.0, highDb).toFloat()) / 20f)

        val sw = p.filterSweep.coerceIn(-1f, 1f)
        if (sw < -0.02f) {
            // Logarithmic Low-Pass sweep: 14 kHz -> 180 Hz
            val norm = 1.0 + sw // 0..0.98
            val cutoff = (180.0 * (14000.0 / 180.0).pow(norm)).coerceIn(180.0, sampleRate * 0.45)
            sweepFilter.coefs = lowPass(cutoff, 1.35, sampleRate)
            sweepActive = true
        } else if (sw > 0.02f) {
            // Logarithmic High-Pass sweep: 45 Hz -> 5.5 kHz
            val norm = sw.toDouble()
            val cutoff = (45.0 * (5500.0 / 45.0).pow(norm)).coerceIn(45.0, sampleRate * 0.42)
            sweepFilter.coefs = highPass(cutoff, 1.35, sampleRate)
            sweepActive = true
        } else {
            sweepActive = false
        }
        applied = p
    }

    /** The sound at a place between two samples; stepping from one to the next would crackle. */
    private fun between(buf: FloatArray, place: Float): Float {
        val p = if (place < 0f) place + buf.size else place
        val i = p.toInt().coerceIn(0, buf.size - 1)
        return buf[i] + (buf[if (i + 1 == buf.size) 0 else i + 1] - buf[i]) * (p - i)
    }

    fun reset() {
        eqLow.reset(); eqMid.reset(); eqHigh.reset(); punch.reset(); sweepFilter.reset(); noVoiceLow.reset(); noVoiceHigh.reset()
        echoL.fill(0f); echoR.fill(0f); echoIdx = 0
        flangerL.fill(0f); flangerR.fill(0f); flangerIdx = 0
        hall.reset(); echoSoftL = 0f; echoSoftR = 0f; echoDeepL = 0f; echoDeepR = 0f; curBeat = 0f
        limiter.reset()
    }

    /** [extra]: a mono sound on top, one sample for each frame. */
    fun process(buf: FloatArray, frames: Int, p: DjFxParams, extra: FloatArray? = null) {
        configure(p)
        val ch = channels
        val bpm = p.bpm.coerceIn(55, 210)
        // Tempo-synced 1/2-beat (eighth note) club echo delay
        val beatSamples = ((60.0 / bpm) * 0.5 * sampleRate).toInt().coerceIn(256, maxEchoSamples - 1)
        val flangerInc = (2.0 * PI * 0.45) / sampleRate
        val targetEcho = p.echoWet.coerceIn(0f, 0.85f)
        val targetFlanger = p.flangerWet.coerceIn(0f, 0.85f)
        val targetReverb = p.reverbWet.coerceIn(0f, 0.85f)
        val targetWidth = p.spatialWidth.coerceIn(0f, 1f)
        val targetBass = p.bassBoost.coerceIn(0f, 1f) * (1f - p.bassOut.coerceIn(0f, 1f)) * if (p.killLow) 0f else 1f
        val targetCut = p.cut.coerceIn(0f, 1f)

        var idx = 0
        for (f in 0 until frames) {
            curEcho += (targetEcho - curEcho) * smoothAlpha
            curFlanger += (targetFlanger - curFlanger) * smoothAlpha
            curReverb += (targetReverb - curReverb) * smoothAlpha
            curWidth += (targetWidth - curWidth) * smoothAlpha
            curCut += (targetCut - curCut) * smoothAlpha
            curSend += ((if (p.ringOut) 0f else 1f) - curSend) * smoothAlpha
            curOrbit += ((if (p.orbit) 1f else 0f) - curOrbit) * smoothAlpha
            curNoVoice += ((if (p.noVoice) 1f else 0f) - curNoVoice) * smoothAlpha
            curBass += (targetBass - curBass) * smoothAlpha
            curVolume = if (curVolume < 0f) volume else curVolume + (volume - curVolume) * volumeAlpha

            // 1. Per-channel 3-band EQ, Sub-Bass, and DJ Filter Sweep
            for (c in 0 until ch) {
                var x = buf[idx + c].toDouble() * (1f - curCut) * curVolume
                x = eqLow.step(x, c)
                x = eqMid.step(x, c)
                x = eqHigh.step(x, c)
                if (sweepActive) x = sweepFilter.step(x, c)
                buf[idx + c] = x.toFloat()
            }

            var l = buf[idx]
            var r = if (ch >= 2) buf[idx + 1] else l
            // Voices are nearly always in the middle, between the kick drum and the cymbals.
            if (ch >= 2 && curNoVoice > 0.005f) {
                val m = 0.5f * (l + r)
                val less = curNoVoice * (noVoiceLow.step(m.toDouble(), 0) + noVoiceHigh.step(m.toDouble(), 0) - m).toFloat()
                l += less
                r += less
            }
            if (curBass > 0.005f) {
                val more = punch.next(0.5f * (l + r), curBass, p.small)
                l += more
                r += more
            }

            // 2. 3D Mid/Side Stereo Widener
            if (ch >= 2 && curWidth > 0.005f) {
                val midSig = 0.5f * (l + r)
                val sideSig = 0.5f * (l - r) * (1f + curWidth * 1.45f)
                l = midSig + sideSig
                r = midSig - sideSig
            }

            // 3. LFO Jet Flanger
            if (curFlanger > 0.005f) {
                flangerL[flangerIdx] = l
                flangerR[flangerIdx] = r
                val lfo = (0.5 + 0.5 * sin(flangerPhase))
                flangerPhase += flangerInc
                if (flangerPhase > 2.0 * PI) flangerPhase -= 2.0 * PI
                val from = flangerIdx - (sampleRate * (0.0008 + lfo * 0.0045)).toFloat()
                l = l * (1f - curFlanger * 0.45f) + between(flangerL, from) * (curFlanger * 0.65f)
                r = r * (1f - curFlanger * 0.45f) + between(flangerR, from) * (curFlanger * 0.65f)
                flangerIdx = (flangerIdx + 1) % flangerBufSize
            }

            // 4. Tempo-Synced Ping-Pong Echo / Delay. A new tempo glides in, like the motor of a tape echo.
            curBeat = if (curBeat == 0f) beatSamples.toFloat() else curBeat + (beatSamples - curBeat) * 0.0002f
            if (curEcho > 0.005f) {
                val delL = between(echoL, echoIdx - curBeat)
                val delR = between(echoR, echoIdx - curBeat)
                // Each time around it gets softer and thinner, so it never covers the song.
                echoSoftL += (delL - echoSoftL) * echoSoft; echoSoftR += (delR - echoSoftR) * echoSoft
                echoDeepL += (echoSoftL - echoDeepL) * echoDeep; echoDeepR += (echoSoftR - echoDeepR) * echoDeep
                val fb = (0.36f + curEcho * 0.36f).coerceAtMost(0.7f)
                echoL[echoIdx] = (l * curSend + (echoSoftR - echoDeepR) * fb).coerceIn(-1.2f, 1.2f)
                echoR[echoIdx] = (r * curSend + (echoSoftL - echoDeepL) * fb).coerceIn(-1.2f, 1.2f)
                l += delL * curEcho * 0.72f
                r += delR * curEcho * 0.72f
            } else {
                echoL[echoIdx] = 0f
                echoR[echoIdx] = 0f
            }
            echoIdx = (echoIdx + 1) % maxEchoSamples

            // 5. The room
            if (curReverb > 0.005f) {
                hall.next(0.5f * (l + r) * curSend, curReverb)
                l += hall.l * curReverb * 1.5f
                r += hall.r * curReverb * 1.5f
            }

            if (ch >= 2 && curOrbit > 0.005f) {
                orbitPhase += 2.0 * PI * 0.1 / sampleRate
                if (orbitPhase > 2.0 * PI) orbitPhase -= 2.0 * PI
                // From ear to ear, never quite leaving either.
                val side = (sin(orbitPhase) * 0.8 * curOrbit).toFloat()
                val m = 0.5f * (l + r)
                val toMid = 0.5f * curOrbit
                l = (l + (m - l) * toMid) * (1f - max(0f, side))
                r = (r + (m - r) * toMid) * (1f + minOf(0f, side))
            }
            if (extra != null) { l += extra[f]; r += extra[f] }

            // 6. Peak limiter: both channels get the same gain, so the stereo image stays put
            val gain = limiter.next(if (ch >= 2) max(abs(l), abs(r)) else abs(l))
            buf[idx] = l * gain
            if (ch >= 2) buf[idx + 1] = r * gain
            idx += ch
        }
    }

    companion object {
        fun lowPass(f: Double, q: Double, rate: Int): Biquad.Coefs {
            val w = 2.0 * PI * f / rate
            val c = cos(w)
            val alpha = sin(w) / (2.0 * q)
            val a0 = 1.0 + alpha
            return Biquad.Coefs(
                b0 = ((1.0 - c) / 2.0) / a0,
                b1 = (1.0 - c) / a0,
                b2 = ((1.0 - c) / 2.0) / a0,
                a1 = (-2.0 * c) / a0,
                a2 = (1.0 - alpha) / a0,
            )
        }

        fun highPass(f: Double, q: Double, rate: Int): Biquad.Coefs {
            val w = 2.0 * PI * f / rate
            val c = cos(w)
            val alpha = sin(w) / (2.0 * q)
            val a0 = 1.0 + alpha
            return Biquad.Coefs(
                b0 = ((1.0 + c) / 2.0) / a0,
                b1 = -(1.0 + c) / a0,
                b2 = ((1.0 + c) / 2.0) / a0,
                a1 = (-2.0 * c) / a0,
                a2 = (1.0 - alpha) / a0,
            )
        }
    }
}

/**
 * Runs a deck's [DjDsp] and [DjLooper] inside ExoPlayer's audio sink, so every knob and loop is heard at once.
 * [params] is read for every buffer; set it from any thread.
 */
@OptIn(UnstableApi::class)
class DjAudioProcessor : BaseAudioProcessor() {
    @Volatile var params = DjFxParams()
    private val looper = DjLooper()
    @Volatile private var vinyl: DjVinyl? = null
    /** Loudest sample lately, 0f..1f, for the level meter. */
    @Volatile var level = 0f
        private set

    private var dsp: DjDsp? = null
    private var scratch = FloatArray(0)
    private var encoding = C.ENCODING_INVALID
    @Volatile private var channels = 0
    @Volatile private var sampleRate = 0
    @Volatile private var newSong = false
    private var bypassed = true

    /** What the DJ is going to do to this song. May be replaced at any time. */
    @Volatile internal var plan: DjPlan? = null
    /** Song time (µs) of the next sound to come in, or -1 when unknown. Set by [DeckSink] on the audio thread. */
    @Volatile internal var songUs = -1L
    private var following: DjPlan? = null
    private var rolling: DjPlan.Roll? = null
    /** Your own loop replaces a roll of the plan, so the end of the plan must not end it. */
    @Volatile private var takenOver = false
    private var spun = false
    private val fired = HashSet<DjPlan.Hit>()
    private class Voice(val hit: DjPlan.Hit) { var at = 0.0 }
    private val voices = ArrayList<Voice>()
    private var piece = FloatArray(0)
    private var extra = FloatArray(0)

    /** Repeats what plays during the next [seconds]. False when nothing has played yet. */
    fun startLoop(seconds: Double): Boolean {
        val rate = sampleRate; val ch = channels
        if (rate <= 0 || ch <= 0) return false
        looper.start((seconds * rate).toInt(), ch)
        return true
    }

    /** Call before taking [plan] away to start a loop of your own. */
    fun takeOver() { if (plan != null) takenOver = true }

    fun stopLoop() = looper.stop()

    fun clearLoop() = looper.clear()

    /** A hand on the record: grab it, move it [ms] of song from where you grabbed it, let it go. False when nothing plays. */
    fun grab(): Boolean = vinyl?.also { it.grab() } != null
    fun move(ms: Float) { vinyl?.move(ms / 1000 * sampleRate) }
    fun letGo() { vinyl?.letGo() }
    fun brake(): Boolean = vinyl?.also { it.brake() } != null
    fun spinBack(): Boolean = vinyl?.also { it.spinBack() } != null

    /** Another song: no echo or loop of the old one may leak into it. */
    fun newSong() { plan = null; looper.clear(); newSong = true }

    private fun shape(d: DjDsp, v: DjVinyl, buf: FloatArray, frames: Int, p: DjFxParams, extra: FloatArray?) {
        if (looper.busy()) looper.process(buf, frames, channels)
        if (v.busy()) v.process(buf, frames) else v.remember(buf, frames)
        if (p.isBypass && extra == null) {
            bypassed = true
        } else {
            // Old echo and reverb tails must not come back when effects are switched on again.
            if (bypassed) { d.reset(); bypassed = false }
            d.process(buf, frames, p, extra)
        }
    }

    /** Carries out [todo] piece by piece, each piece ending where something changes. */
    private fun follow(todo: DjPlan?, d: DjDsp, v: DjVinyl, buf: FloatArray, frames: Int, p: DjFxParams) {
        if (todo !== following) {
            // The new one picks up a roll the old one was in, or ends it.
            if (rolling != null && todo?.rollAt(songUs / 1000f) == null) { if (!takenOver) looper.stop(); rolling = null }
            takenOver = false
            // Coming in after the moment itself, it's too late to pull the record back.
            spun = false
            fired.clear()
            following = todo
        }
        val ch = channels
        val most = (sampleRate / 100).coerceAtLeast(1)
        if (piece.size < most * ch) { piece = FloatArray(most * ch); extra = FloatArray(most) }
        var f = 0
        while (f < frames) {
            val ms = (songUs / 1000.0 + f * 1000.0 / sampleRate).toFloat()
            var n = minOf(most, frames - f)
            if (todo != null) {
                val turn = todo.turnAfter(ms)
                if (turn < Float.MAX_VALUE) n = minOf(n.toLong(), Math.round((turn - ms) / 1000.0 * sampleRate).coerceAtLeast(1)).toInt()
                val roll = todo.rollAt(ms)
                if (roll !== rolling) {
                    if (roll != null) looper.start((roll.length / 1000.0 * sampleRate).toInt(), ch) else looper.stop()
                    rolling = roll
                }
                if (!spun && todo.spinAt >= 0f && ms >= todo.spinAt - 0.01f) { spun = true; if (ms < todo.spinAt + 100f) v.spinBack() }
                for (h in todo.hits) if (h.at <= ms + 0.02f && h.at > ms - 30f && fired.add(h)) voices += Voice(h)
            }
            System.arraycopy(buf, f * ch, piece, 0, n * ch)
            val more = if (voices.isEmpty()) null else extra.also { x ->
                x.fill(0f)
                val step = PartySfxBoard.SAMPLE_RATE.toDouble() / sampleRate
                voices.removeAll { s ->
                    val pcm = s.hit.pcm
                    for (i in 0 until n) {
                        val k = s.at.toInt()
                        if (k >= pcm.size) break
                        x[i] += pcm[k] * s.hit.gain
                        s.at += step
                    }
                    s.at >= pcm.size
                }
            }
            shape(d, v, piece, n, todo?.at(ms)?.on(p) ?: p, more)
            System.arraycopy(piece, 0, buf, f * ch, n * ch)
            f += n
        }
        if (todo == null) rolling = null
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val supported = inputAudioFormat.encoding == C.ENCODING_PCM_16BIT || inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        if (!supported || inputAudioFormat.channelCount < 1 || inputAudioFormat.sampleRate <= 0) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        return inputAudioFormat
    }

    // Also called for every seek and speed change. Loops, echoes and filters carry on through those.
    override fun onFlush() {
        val f = inputAudioFormat
        if (f == AudioProcessor.AudioFormat.NOT_SET) {
            dsp = null
            return
        }
        if (dsp == null || channels != f.channelCount || encoding != f.encoding || sampleRate != f.sampleRate) {
            dsp = DjDsp(f.sampleRate, f.channelCount)
            channels = f.channelCount
            encoding = f.encoding
            sampleRate = f.sampleRate
            looper.clear()
            vinyl = DjVinyl(f.sampleRate, f.channelCount)
        }
        level = 0f
    }

    override fun onReset() {
        dsp = null
        vinyl = null
        scratch = FloatArray(0)
        encoding = C.ENCODING_INVALID
        channels = 0
        sampleRate = 0
        level = 0f
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val size = inputBuffer.remaining()
        if (size == 0) return
        val out = replaceOutputBuffer(size)
        val p = params
        val d = dsp
        if (newSong) { newSong = false; d?.reset(); vinyl?.clear(); voices.clear() }
        val todo = plan
        val float = encoding == C.ENCODING_PCM_FLOAT
        val samples = size / if (float) 4 else 2
        val frames = samples / channels.coerceAtLeast(1)
        if (scratch.size < samples) scratch = FloatArray(samples)
        val buf = scratch
        val v = vinyl
        val input = inputBuffer.order(ByteOrder.nativeOrder())
        val start = input.position()
        if (float) {
            for (i in 0 until samples) buf[i] = input.getFloat()
        } else {
            for (i in 0 until samples) buf[i] = input.getShort() / 32768f
        }
        if (d == null || v == null || (p.isBypass && !looper.busy() && !v.busy() && todo == null && following == null && voices.isEmpty())) {
            bypassed = true
            v?.remember(buf, frames)
            var top = 0f
            for (i in 0 until samples step 8) top = max(top, abs(buf[i]))
            level = top
            input.position(start)
            out.put(input)
            out.flip()
            return
        }
        if ((todo != null || following != null || voices.isNotEmpty()) && songUs >= 0) follow(todo, d, v, buf, frames, p)
        else shape(d, v, buf, frames, p, null)
        var top = 0f
        for (i in 0 until samples step 8) top = max(top, abs(buf[i]))
        level = top
        if (float) {
            for (i in 0 until samples) out.putFloat(buf[i])
        } else {
            for (i in 0 until samples) out.putShort((buf[i] * 32767f).toInt().coerceIn(-32768, 32767).toShort())
        }
        while (input.hasRemaining()) out.put(input.get())
        out.flip()
    }
}

/** Passes the sound on unchanged and shows it to [onPcm], for recording the mix. Runs after the speed change. */
@OptIn(UnstableApi::class)
class PcmTap(
    private val onPcm: (pcm: FloatArray, frames: Int, channels: Int, rate: Int) -> Unit,
) : BaseAudioProcessor() {
    private var scratch = FloatArray(0)

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat =
        if (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT || inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT) inputAudioFormat
        else AudioProcessor.AudioFormat.NOT_SET

    override fun queueInput(inputBuffer: ByteBuffer) {
        val size = inputBuffer.remaining()
        if (size == 0) return
        val f = inputAudioFormat
        val float = f.encoding == C.ENCODING_PCM_FLOAT
        val samples = size / if (float) 4 else 2
        if (scratch.size < samples) scratch = FloatArray(samples)
        val at = inputBuffer.position()
        inputBuffer.order(ByteOrder.nativeOrder())
        for (i in 0 until samples) scratch[i] = if (float) inputBuffer.getFloat(at + i * 4) else inputBuffer.getShort(at + i * 2) / 32768f
        onPcm(scratch, samples / f.channelCount, f.channelCount, f.sampleRate)
        replaceOutputBuffer(size).put(inputBuffer).flip()
    }
}

/** A deck's sound path: loops and effects, then the speed (keeping the pitch), then the recorder. */
@OptIn(UnstableApi::class)
class DeckAudioChain(deck: DjAudioProcessor, tap: PcmTap, private val onSpeed: (Float) -> Unit = {}) : AudioProcessorChain {
    private val sonic = SonicAudioProcessor()
    private val all = arrayOf<AudioProcessor>(deck, sonic, tap)

    override fun getAudioProcessors() = all

    override fun applyPlaybackParameters(playbackParameters: PlaybackParameters): PlaybackParameters {
        sonic.setSpeed(playbackParameters.speed)
        sonic.setPitch(playbackParameters.pitch)
        onSpeed(playbackParameters.speed)
        return playbackParameters
    }

    override fun applySkipSilenceEnabled(skipSilenceEnabled: Boolean) = false

    override fun getMediaDuration(playoutDuration: Long) = if (sonic.isActive) sonic.getMediaDuration(playoutDuration) else playoutDuration

    override fun getSkippedOutputFrameCount() = 0L
}

/** Tells the recording where the sound of a deck really is. */
@OptIn(UnstableApi::class)
class DeckSink(sink: AudioSink, private val deck: DjAudioProcessor, private vararg val feeds: DeckFeed) : ForwardingAudioSink(sink) {
    override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
        // The player counts from far above zero, so that nothing is ever negative.
        deck.songUs = presentationTimeUs % PLAYER_ZERO_US
        val done = super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
        feeds.forEach { it.onSong(presentationTimeUs) }
        return done
    }

    override fun getCurrentPositionUs(sourceEnded: Boolean): Long =
        super.getCurrentPositionUs(sourceEnded).also { if (it != AudioSink.CURRENT_POSITION_NOT_SET) feeds.forEach { f -> f.onHeard(it) } }

    override fun play() { super.play(); feeds.forEach { it.onPlay() } }
    override fun pause() { super.pause(); feeds.forEach { it.onPause() } }
    override fun flush() { super.flush(); feeds.forEach { it.onJump() } }
    override fun reset() { super.reset(); feeds.forEach { it.onJump() } }

    private companion object { const val PLAYER_ZERO_US = 1_000_000_000_000L }
}

/**
 * Ultra-low-latency hardware-mixed Party SFX soundboard using Android [SoundPool].
 * Pre-synthesizes all offline party SFX pads to local cache WAVs at startup so tapping ANY pad
 * triggers in <15ms with full polyphony (zero AudioTrack allocation lag!).
 */
class PartySfxBoard(
    context: Context,
    /** Gets the sound of every pad you tap, for recording the mix. */
    private val onPlayed: (pcm: FloatArray, volume: Float) -> Unit = { _, _ -> },
) {
    enum class Group(val label: Int) { HYPE(R.string.dj_pads_hype), FUNNY(R.string.dj_pads_funny), TREND(R.string.dj_pads_trend) }

    /** The names are written the way DJs and memes write them, the same in every language. */
    enum class Pad(val label: String, val tag: String, val group: Group) {
        AIRHORN("Airhorn", "HYPE", Group.HYPE),
        SUB_DROP("Sub Drop", "808", Group.HYPE),
        RISER("Riser", "BUILD", Group.HYPE),
        LASER("Laser", "ZAP", Group.HYPE),
        SCRATCH("Scratch", "VINYL", Group.HYPE),
        SIREN("Dub Siren", "PARTY", Group.HYPE),
        KICK("Club Kick", "BOOM", Group.HYPE),
        CLAP("Crowd Clap", "SNAP", Group.HYPE),
        CHEER("Crowd Cheer", "WOOO", Group.HYPE),
        DRUM_ROLL("Drum Roll", "TRRR", Group.HYPE),
        TRUCK_HORN("Truck Horn", "POT POT", Group.HYPE),
        IMPACT("Impact", "DROP", Group.HYPE),

        TROMBONE("Sad Trombone", "WOMP", Group.FUNNY),
        RIMSHOT("Rimshot", "BA DUM", Group.FUNNY),
        BOING("Boing", "SPRING", Group.FUNNY),
        CRICKETS("Crickets", "AWKWARD", Group.FUNNY),
        BUZZER("Wrong", "EHHH", Group.FUNNY),
        DING("Correct", "DING", Group.FUNNY),
        QUACK("Quack", "DUCK", Group.FUNNY),
        FART("Oops", "PFFT", Group.FUNNY),

        MEME_BOOM("Meme Boom", "BRUH", Group.TREND),
        SUSPENSE("Dun Dun Dun", "DRAMA", Group.TREND),
        TRIPLE_HORN("Horn x3", "MLG", Group.TREND),
        COWBELL("Cowbell", "PHONK", Group.TREND),
        LEVEL_UP("Level Up", "GAME", Group.TREND),
        SLIDE("Slide Down", "WHEEE", Group.TREND),
        GLITCH("Glitch", "BZZT", Group.TREND),
        HEARTBEAT("Heartbeat", "LUB DUB", Group.TREND),
    }

    private val appContext = context.applicationContext
    private val soundPool: SoundPool = SoundPool.Builder()
        .setMaxStreams(8)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        )
        .build()

    private val soundIds = ConcurrentHashMap<Pad, Int>()
    private val loadedIds = ConcurrentHashMap.newKeySet<Int>()
    private val sounds = ConcurrentHashMap<Pad, FloatArray>()

    init {
        soundPool.setOnLoadCompleteListener { _, sampleId, status ->
            if (status == 0) loadedIds.add(sampleId)
        }
    }

    /** Pre-synthesizes & loads all pads into SoundPool on IO thread so every tap is instantaneous. */
    fun warmup(scope: CoroutineScope) {
        scope.launch(Dispatchers.IO) {
            val dir = File(appContext.cacheDir, "dj_sfx_v3").apply { mkdirs() }
            File(appContext.cacheDir, "dj_sfx_v2").deleteRecursively()
            Pad.entries.forEach { pad ->
                val wav = File(dir, "${pad.name.lowercase()}.wav")
                if (!wav.exists() || wav.length() < 100L) {
                    val pcm = PadSounds.make(pad)
                    writeWav(wav, pcm, SAMPLE_RATE)
                }
                readWav(wav)?.let { sounds[pad] = it }
                val sid = runCatching { soundPool.load(wav.absolutePath, 1) }.getOrDefault(0)
                if (sid != 0) soundIds[pad] = sid
            }
            drums = DrumKit(sounds[Pad.KICK] ?: return@launch, sounds[Pad.CLAP] ?: return@launch, PadSounds.hat())
        }
    }

    /** Triggers [pad] immediately (<15ms latency, supports overlapping rapid taps). */
    fun trigger(pad: Pad, volume: Float = 0.92f) {
        val sid = soundIds[pad] ?: return
        val v = volume.coerceIn(0f, 1f)
        val pcm = sounds[pad]
        if ((device != null || inCall) && pcm != null) playOn(pcm, v) else soundPool.play(sid, v, v, 1, 0, 1.0f)
        sounds[pad]?.let { onPlayed(it, v) }
    }

    /** The speaker you chose for the music, or null for the one Android picks. */
    @Volatile internal var device: AudioDeviceInfo? = null
    @Volatile internal var inCall = false

    /** A SoundPool always plays where Android wants. */
    private fun playOn(pcm: FloatArray, volume: Float) {
        val track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder().setUsage(if (inCall) AudioAttributes.USAGE_VOICE_COMMUNICATION else AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
                )
                .setAudioFormat(AudioFormat.Builder().setSampleRate(SAMPLE_RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(pcm.size * 2).setTransferMode(AudioTrack.MODE_STATIC).build()
        }.getOrNull() ?: return
        track.write(ShortArray(pcm.size) { (pcm[it].coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort() }, 0, pcm.size)
        track.setVolume(volume)
        device?.let { track.setPreferredDevice(it) }
        runCatching { track.play() }
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ track.release() }, pcm.size * 1000L / SAMPLE_RATE + 800)
    }

    /** The sound itself, for playing it inside a song. Null until it's ready. */
    internal fun pcm(pad: Pad): FloatArray? = sounds[pad]

    /** Drums for the DJ's own beat, or null until they're ready. */
    internal val kit: DrumKit? get() = drums

    @Volatile private var drums: DrumKit? = null

    fun release() {
        runCatching { soundPool.release() }
        soundIds.clear()
        loadedIds.clear()
    }

    companion object {
        const val SAMPLE_RATE = 44_100

        private fun readWav(file: File): FloatArray? = runCatching {
            val b = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
            FloatArray((b.capacity() - 44) / 2) { b.getShort(44 + it * 2) / 32768f }
        }.getOrNull()

        private fun writeWav(file: File, pcm: ShortArray, sampleRate: Int) {
            val dataBytes = pcm.size * 2
            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("RIFF".toByteArray(Charsets.US_ASCII))
                putInt(36 + dataBytes)
                put("WAVE".toByteArray(Charsets.US_ASCII))
                put("fmt ".toByteArray(Charsets.US_ASCII))
                putInt(16) // PCM chunk size
                putShort(1) // AudioFormat = PCM
                putShort(1) // Mono
                putInt(sampleRate)
                putInt(sampleRate * 2) // ByteRate
                putShort(2) // BlockAlign
                putShort(16) // BitsPerSample
                put("data".toByteArray(Charsets.US_ASCII))
                putInt(dataBytes)
            }.array()
            val body = ByteBuffer.allocate(dataBytes).order(ByteOrder.LITTLE_ENDIAN)
            for (s in pcm) body.putShort(s)
            FileOutputStream(file).use { out ->
                out.write(header)
                out.write(body.array())
            }
        }
    }
}

/** Represents a real Android audio input or output device (Phone Mic, Bluetooth/EarPods, Wired, USB). */
data class AudioEndpoint(
    val id: Int,
    val name: String,
    val typeLabel: String,
    val isBluetooth: Boolean,
    val deviceInfo: AudioDeviceInfo,
)

/**
 * Low-Latency Live Party Microphone Router:
 * - Enumerates all connected input mics (Phone built-in, Bluetooth EarPods/AirPods/Headsets, Wired, USB)
 *   and active speaker outputs, updating dynamically via [AudioDeviceCallback].
 * - Routes chosen mic via [AudioRecord.setPreferredDevice] with [AudioTrack.PERFORMANCE_MODE_LOW_LATENCY],
 *   urgent audio thread priority, and tight 256-frame buffers for minimal monitoring delay!
 */
class PartyMicRouter(
    private val context: Context,
    private val scope: CoroutineScope,
    /** Gets what the mic plays, for recording the mix. */
    private val onPcm: (pcm: FloatArray, frames: Int, rate: Int) -> Unit = { _, _, _ -> },
    /**
     * A Bluetooth mic goes on (true) or off (false). Android then turns the whole headset into a phone call, where
     * music falls silent unless it joins the call. The second value: the headset is gone.
     */
    private val onCall: (Boolean, Boolean) -> Unit = { _, _ -> },
) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val _inputs = MutableStateFlow<List<AudioEndpoint>>(emptyList())
    val inputs: StateFlow<List<AudioEndpoint>> = _inputs

    private val _outputs = MutableStateFlow<List<AudioEndpoint>>(emptyList())
    val outputs: StateFlow<List<AudioEndpoint>> = _outputs

    private val _selectedInputId = MutableStateFlow<Int?>(null)
    val selectedInputId: StateFlow<Int?> = _selectedInputId

    private val _active = MutableStateFlow(false)
    val active: StateFlow<Boolean> = _active

    private val _micLevel = MutableStateFlow(0f)
    val micLevel: StateFlow<Float> = _micLevel

    private val _speaking = MutableStateFlow(false)
    val speaking: StateFlow<Boolean> = _speaking

    /** Whether you hear yourself. Off, your voice is still recorded, and there's nothing to howl. */
    @Volatile var hear: Boolean = true
    /** Where your voice comes out, or null for where Android plays the music. */
    @Volatile var voiceOn: AudioDeviceInfo? = null
    private var calling = false
    private var lost = false

    @Volatile var micGain: Float = 1.4f
    @Volatile var micEcho: Float = MicStyle.BIG.echo
    @Volatile var micHall: Float = MicStyle.BIG.hall
    @Volatile var style: MicStyle = MicStyle.BIG
        private set
    /** Higher or lower, in half steps, and bigger or smaller, -1f..1f. */
    @Volatile var micPitch: Float = 0f
    @Volatile var micSize: Float = 0f
    /** The length of a beat of the song that plays, in ms you hear, or 0. */
    @Volatile var beatMs: Float = 0f

    fun choose(to: MicStyle) { style = to; micEcho = to.echo; micHall = to.hall }

    private var loopJob: Job? = null

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) = refreshDevices()
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) = refreshDevices()
    }

    fun startMonitoringDevices() {
        refreshDevices()
        runCatching { audioManager.registerAudioDeviceCallback(deviceCallback, null) }
    }

    fun stopMonitoringDevices() {
        stopMic()
        runCatching { audioManager.unregisterAudioDeviceCallback(deviceCallback) }
    }

    fun refreshDevices() {
        val rawIn = audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)
        val parsedIn = rawIn
            .filter { it.type in SUPPORTED_INPUT_TYPES }
            .distinctBy { it.id }
            .map { info ->
                AudioEndpoint(
                    id = info.id,
                    name = friendlyName(info, isInput = true),
                    typeLabel = typeBadge(info.type),
                    isBluetooth = isBluetoothType(info.type),
                    deviceInfo = info,
                )
            }
            .sortedBy { inputSortPriority(it.deviceInfo.type) }
        _inputs.value = parsedIn

        // The live mic was unplugged. Falling back to the phone's own mic next to its speaker would howl.
        if (_active.value && _selectedInputId.value != null && parsedIn.none { it.id == _selectedInputId.value }) { lost = true; stopMic(); lost = false }

        if (_selectedInputId.value == null || parsedIn.none { it.id == _selectedInputId.value }) {
            _selectedInputId.value = parsedIn.firstOrNull()?.id
        }

        val rawOut = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        _outputs.value = rawOut
            .filter { it.type in SUPPORTED_OUTPUT_TYPES }
            // The phone call side of a headset is not a second speaker, and music doesn't play there.
            .filter { out -> out.type != AudioDeviceInfo.TYPE_BLUETOOTH_SCO || rawOut.none { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP } }
            .distinctBy { it.id }
            .map { info ->
                AudioEndpoint(
                    id = info.id,
                    name = friendlyName(info, isInput = false),
                    typeLabel = typeBadge(info.type),
                    isBluetooth = isBluetoothType(info.type),
                    deviceInfo = info,
                )
            }
            .sortedBy { outputSortPriority(it.deviceInfo.type) }
    }

    fun selectInput(endpointId: Int) {
        _selectedInputId.value = endpointId
        if (_active.value) {
            stopMic()
            startMic()
        }
    }

    @SuppressLint("MissingPermission")
    fun startMic(): Boolean {
        if (_active.value) return true
        refreshDevices()
        val chosen = _inputs.value.firstOrNull { it.id == _selectedInputId.value } ?: _inputs.value.firstOrNull()

        if (chosen?.isBluetooth == true) {
            calling = true
            onCall(true, false)
            enableBluetoothMicRoute(chosen.deviceInfo)
        } else hangUp()

        val sampleRate = if (chosen?.isBluetooth == true) 16_000
        // The phone's own rate: any other takes a longer way through Android, and you'd hear yourself late.
        else audioManager.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull()?.takeIf { it in 32_000..48_000 } ?: 48_000
        val minRecBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(1024)

        val audioSource = if (chosen?.isBluetooth == true) {
            MediaRecorder.AudioSource.VOICE_COMMUNICATION
        } else if (Build.VERSION.SDK_INT >= 29) {
            // Made for singing along: no delay for cleaning up the sound first.
            MediaRecorder.AudioSource.VOICE_PERFORMANCE
        } else {
            MediaRecorder.AudioSource.MIC
        }

        val recorder = runCatching {
            AudioRecord.Builder()
                .setAudioSource(audioSource)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(sampleRate)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                        .build()
                )
                .setBufferSizeInBytes(minRecBuf)
                .build()
        }.getOrNull() ?: run { hangUp(); return false }

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            hangUp()
            runCatching { recorder.release() }
            return false
        }
        chosen?.deviceInfo?.let { runCatching { recorder.setPreferredDevice(it) } }

        val minPlayBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(1024)

        val player = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(if (calling) AudioAttributes.USAGE_VOICE_COMMUNICATION else AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(sampleRate)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(minPlayBuf)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .apply {
                    if (Build.VERSION.SDK_INT >= 26) {
                        setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                    }
                }
                .build()
        }.getOrNull() ?: run {
            runCatching { recorder.release() }
            hangUp()
            return false
        }

        _active.value = true
        loopJob = scope.launch(Dispatchers.IO) {
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }
            val chunk = ShortArray(256)
            val heard = FloatArray(chunk.size)
            val voice = DjVoice(sampleRate)
            var playsOn: AudioDeviceInfo? = null
            var heardNow = true
            var quietHold = 0
            try {
                recorder.startRecording()
                player.play()
                while (isActive && _active.value) {
                    val n = recorder.read(chunk, 0, chunk.size)
                    if (n < 0) break // the mic is gone (unplugged, or taken by a call)
                    if (n == 0) continue
                    val gain = micGain.coerceIn(0f, 3f)
                    val echo = micEcho.coerceIn(0f, 0.8f)
                    val hall = micHall.coerceIn(0f, 1f)
                    val kind = style
                    val beat = beatMs
                    val pitch = micPitch.coerceIn(-12f, 12f)
                    val size = micSize.coerceIn(-1f, 1f)
                    var sumSq = 0.0
                    for (i in 0 until n) {
                        val dry = (chunk[i].toFloat() / 32768f) * gain
                        val outF = voice.next(dry, kind, echo, hall, beat, pitch, size).coerceIn(-0.96f, 0.96f)
                        sumSq += (dry * dry).toDouble()
                        heard[i] = outF
                        chunk[i] = (outF * Short.MAX_VALUE).toInt().toShort()
                    }
                    val rms = sqrt(sumSq / n).toFloat().coerceIn(0f, 1f)
                    val level = (rms * 3.2f).coerceIn(0f, 1f)
                    _micLevel.value = level
                    if (level > 0.12f) {
                        quietHold = 24
                        _speaking.value = true
                    } else if (quietHold > 0) {
                        quietHold--
                        if (quietHold == 0) _speaking.value = false
                    }
                    onPcm(heard, n, sampleRate)
                    voiceOn.let { if (it !== playsOn) { playsOn = it; runCatching { player.setPreferredDevice(it) } } }
                    if (hear != heardNow) {
                        heardNow = !heardNow
                        if (heardNow) player.play() else { player.pause(); player.flush() }
                    }
                    if (heardNow) player.write(chunk, 0, n)
                }
            } catch (_: Throwable) {
                // Clean exit on stop or device unplug
            } finally {
                _micLevel.value = 0f
                _speaking.value = false
                runCatching { recorder.stop() }
                runCatching { recorder.release() }
                runCatching { player.stop() }
                runCatching { player.release() }
                // Ended by itself, not by stopMic(): show that it's off.
                if (isActive) stopMic()
            }
        }
        return true
    }

    fun stopMic() {
        _active.value = false
        loopJob?.cancel()
        loopJob = null
        _micLevel.value = 0f
        _speaking.value = false
        hangUp()
    }

    private fun hangUp() {
        disableBluetoothMicRoute()
        if (calling) { calling = false; onCall(false, lost) }
    }

    private fun enableBluetoothMicRoute(device: AudioDeviceInfo) {
        runCatching {
            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
            if (Build.VERSION.SDK_INT >= 31) {
                val comm = audioManager.availableCommunicationDevices.firstOrNull {
                    it.id == device.id || isBluetoothType(it.type)
                }
                if (comm != null) audioManager.setCommunicationDevice(comm)
            } else {
                @Suppress("DEPRECATION")
                run {
                    audioManager.startBluetoothSco()
                    audioManager.isBluetoothScoOn = true
                }
            }
        }
    }

    private fun disableBluetoothMicRoute() {
        if (!calling) return
        runCatching {
            audioManager.mode = AudioManager.MODE_NORMAL
            if (Build.VERSION.SDK_INT >= 31) {
                audioManager.clearCommunicationDevice()
            } else {
                @Suppress("DEPRECATION")
                run {
                    audioManager.isBluetoothScoOn = false
                    audioManager.stopBluetoothSco()
                }
            }
        }
    }

    private fun friendlyName(info: AudioDeviceInfo, isInput: Boolean): String {
        val raw = info.productName?.toString()?.trim()?.takeIf { it.isNotBlank() && !it.equals(Build.MODEL, true) }
        return when (info.type) {
            AudioDeviceInfo.TYPE_BUILTIN_MIC -> context.getString(R.string.dj_phone_mic)
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> context.getString(R.string.dj_phone_speaker)
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> raw?.let { context.getString(R.string.dj_bt_mic_x, it) } ?: context.getString(R.string.dj_bt_headset)
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> raw?.let { context.getString(R.string.dj_bt_speaker_x, it) } ?: context.getString(R.string.dj_bt_speaker)
            AudioDeviceInfo.TYPE_WIRED_HEADSET -> raw ?: if (isInput) context.getString(R.string.dj_wired_mic) else context.getString(R.string.dj_wired_headset)
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> raw ?: context.getString(R.string.dj_wired_headphones)
            AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET -> raw ?: if (isInput) context.getString(R.string.dj_usb_mic) else context.getString(R.string.dj_usb_out)
            else -> {
                if (Build.VERSION.SDK_INT >= 31 && info.type == AudioDeviceInfo.TYPE_BLE_HEADSET) {
                    raw?.let { context.getString(R.string.dj_le_x, it) } ?: context.getString(R.string.dj_le)
                } else {
                    raw ?: if (isInput) context.getString(R.string.dj_ext_mic) else context.getString(R.string.dj_ext_speaker)
                }
            }
        }
    }

    private fun typeBadge(type: Int): String = when {
        type == AudioDeviceInfo.TYPE_BUILTIN_MIC || type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "BUILT-IN"
        isBluetoothType(type) -> "BLUETOOTH"
        type == AudioDeviceInfo.TYPE_WIRED_HEADSET || type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "WIRED"
        type == AudioDeviceInfo.TYPE_USB_DEVICE || type == AudioDeviceInfo.TYPE_USB_HEADSET -> "USB"
        else -> "AUDIO"
    }

    private fun isBluetoothType(type: Int): Boolean {
        if (type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP) return true
        if (Build.VERSION.SDK_INT >= 31 && (type == AudioDeviceInfo.TYPE_BLE_HEADSET || type == AudioDeviceInfo.TYPE_BLE_SPEAKER)) return true
        return false
    }

    private fun inputSortPriority(type: Int): Int = when {
        // Last: it turns all sound to the quality of a phone call, so only when you choose it.
        isBluetoothType(type) -> 5
        type == AudioDeviceInfo.TYPE_USB_DEVICE || type == AudioDeviceInfo.TYPE_USB_HEADSET -> 1
        type == AudioDeviceInfo.TYPE_WIRED_HEADSET -> 2
        type == AudioDeviceInfo.TYPE_BUILTIN_MIC -> 3
        else -> 4
    }

    private fun outputSortPriority(type: Int): Int = when {
        type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> 0
        Build.VERSION.SDK_INT >= 31 && (type == AudioDeviceInfo.TYPE_BLE_SPEAKER || type == AudioDeviceInfo.TYPE_BLE_HEADSET) -> 0
        type == AudioDeviceInfo.TYPE_USB_HEADSET || type == AudioDeviceInfo.TYPE_USB_DEVICE -> 1
        type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || type == AudioDeviceInfo.TYPE_WIRED_HEADSET -> 2
        type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> 3
        else -> 4
    }

    companion object {
        private val SUPPORTED_INPUT_TYPES: Set<Int> = buildSet {
            add(AudioDeviceInfo.TYPE_BUILTIN_MIC)
            add(AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
            add(AudioDeviceInfo.TYPE_WIRED_HEADSET)
            add(AudioDeviceInfo.TYPE_USB_DEVICE)
            add(AudioDeviceInfo.TYPE_USB_HEADSET)
            if (Build.VERSION.SDK_INT >= 31) add(AudioDeviceInfo.TYPE_BLE_HEADSET)
        }

        private val SUPPORTED_OUTPUT_TYPES: Set<Int> = buildSet {
            add(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
            add(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
            add(AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
            add(AudioDeviceInfo.TYPE_WIRED_HEADPHONES)
            add(AudioDeviceInfo.TYPE_WIRED_HEADSET)
            add(AudioDeviceInfo.TYPE_USB_DEVICE)
            add(AudioDeviceInfo.TYPE_USB_HEADSET)
            if (Build.VERSION.SDK_INT >= 31) {
                add(AudioDeviceInfo.TYPE_BLE_HEADSET)
                add(AudioDeviceInfo.TYPE_BLE_SPEAKER)
            }
        }
    }
}
