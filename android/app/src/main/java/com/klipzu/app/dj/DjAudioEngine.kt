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
import kotlin.random.Random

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
) {
    val isBypass: Boolean
        get() = !noVoice && !killLow && !killMid && !killHigh &&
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
 * - 4-Comb + 2-Allpass Schroeder Club Reverb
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

    // Flanger modulated delay line (~15ms)
    private val flangerBufSize = (sampleRate * 0.02).toInt().coerceAtLeast(256)
    private val flangerL = FloatArray(flangerBufSize)
    private val flangerR = FloatArray(flangerBufSize)
    private var flangerIdx = 0
    private var flangerPhase = 0.0

    // Lightweight Schroeder reverb (4 prime comb filters + 2 allpass filters per stereo sum)
    private val combDelays = intArrayOf(
        (sampleRate * 0.0297).toInt().coerceAtLeast(16),
        (sampleRate * 0.0371).toInt().coerceAtLeast(16),
        (sampleRate * 0.0411).toInt().coerceAtLeast(16),
        (sampleRate * 0.0437).toInt().coerceAtLeast(16),
    )
    private val combs = Array(combDelays.size) { FloatArray(combDelays[it]) }
    private val combIdx = IntArray(combDelays.size)
    private val apDelays = intArrayOf(
        (sampleRate * 0.0050).toInt().coerceAtLeast(8),
        (sampleRate * 0.0017).toInt().coerceAtLeast(8),
    )
    private val allpass = Array(apDelays.size) { FloatArray(apDelays[it]) }
    private val apIdx = IntArray(apDelays.size)

    // Smoothed parameters to avoid clicks on instant slider jumps
    private var curEcho = 0f
    private var curFlanger = 0f
    private var curReverb = 0f
    private var curWidth = 0f
    private var curCut = 0f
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

    fun reset() {
        eqLow.reset(); eqMid.reset(); eqHigh.reset(); punch.reset(); sweepFilter.reset(); noVoiceLow.reset(); noVoiceHigh.reset()
        echoL.fill(0f); echoR.fill(0f); echoIdx = 0
        flangerL.fill(0f); flangerR.fill(0f); flangerIdx = 0
        combs.forEach { it.fill(0f) }; combIdx.fill(0)
        allpass.forEach { it.fill(0f) }; apIdx.fill(0)
        limiter.reset()
    }

    fun process(buf: FloatArray, frames: Int, p: DjFxParams) {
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
                val delayF = (sampleRate * (0.0008 + lfo * 0.0045)).toInt().coerceIn(1, flangerBufSize - 1)
                val readIdx = (flangerIdx - delayF + flangerBufSize) % flangerBufSize
                l = l * (1f - curFlanger * 0.45f) + flangerL[readIdx] * (curFlanger * 0.65f)
                r = r * (1f - curFlanger * 0.45f) + flangerR[readIdx] * (curFlanger * 0.65f)
                flangerIdx = (flangerIdx + 1) % flangerBufSize
            }

            // 4. Tempo-Synced Ping-Pong Echo / Delay
            if (curEcho > 0.005f) {
                val readIdx = (echoIdx - beatSamples + maxEchoSamples) % maxEchoSamples
                val delL = echoL[readIdx]
                val delR = echoR[readIdx]
                val fb = (0.32f + curEcho * 0.35f).coerceAtMost(0.68f)
                echoL[echoIdx] = (l + delR * fb).coerceIn(-1.2f, 1.2f)
                echoR[echoIdx] = (r + delL * fb).coerceIn(-1.2f, 1.2f)
                echoIdx = (echoIdx + 1) % maxEchoSamples
                l += delL * curEcho * 0.72f
                r += delR * curEcho * 0.72f
            } else {
                echoL[echoIdx] = 0f
                echoR[echoIdx] = 0f
                echoIdx = (echoIdx + 1) % maxEchoSamples
            }

            // 5. Real-Time Schroeder Room/Hall Reverb
            if (curReverb > 0.005f) {
                val monoIn = 0.5f * (l + r)
                val fb = (0.72f + curReverb * 0.16f).coerceAtMost(0.88f)
                var combSum = 0f
                for (k in combs.indices) {
                    val cBuf = combs[k]
                    val ci = combIdx[k]
                    val y = cBuf[ci]
                    cBuf[ci] = (monoIn + y * fb).coerceIn(-1.5f, 1.5f)
                    combIdx[k] = (ci + 1) % cBuf.size
                    combSum += y
                }
                var rev = combSum * 0.25f
                for (k in allpass.indices) {
                    val aBuf = allpass[k]
                    val ai = apIdx[k]
                    val bufOut = aBuf[ai]
                    val y = -rev + bufOut
                    aBuf[ai] = (rev + bufOut * 0.5f).coerceIn(-1.5f, 1.5f)
                    apIdx[k] = (ai + 1) % aBuf.size
                    rev = y
                }
                l += rev * curReverb * 0.65f
                r -= rev * curReverb * 0.55f // stereo decorrelated reverb
            }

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

    /** Repeats what plays during the next [seconds]. False when nothing has played yet. */
    fun startLoop(seconds: Double): Boolean {
        val rate = sampleRate; val ch = channels
        if (rate <= 0 || ch <= 0) return false
        looper.start((seconds * rate).toInt(), ch)
        return true
    }

    fun stopLoop() = looper.stop()

    fun clearLoop() = looper.clear()

    /** A hand on the record: grab it, move it [ms] of song from where you grabbed it, let it go. False when nothing plays. */
    fun grab(): Boolean = vinyl?.also { it.grab() } != null
    fun move(ms: Float) { vinyl?.move(ms / 1000 * sampleRate) }
    fun letGo() { vinyl?.letGo() }
    fun brake(): Boolean = vinyl?.also { it.brake() } != null
    fun spinBack(): Boolean = vinyl?.also { it.spinBack() } != null

    /** Another song: no echo or loop of the old one may leak into it. */
    fun newSong() { looper.clear(); newSong = true }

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
        if (newSong) { newSong = false; d?.reset(); vinyl?.clear() }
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
        if (d == null || v == null || (p.isBypass && !looper.busy() && !v.busy())) {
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
        if (looper.busy()) looper.process(buf, frames, channels)
        if (v.busy()) v.process(buf, frames) else v.remember(buf, frames)
        if (p.isBypass) {
            bypassed = true
        } else {
            // Old echo and reverb tails must not come back when effects are switched on again.
            if (bypassed) { d.reset(); bypassed = false }
            d.process(buf, frames, p)
        }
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
class DeckSink(sink: AudioSink, private val feed: DeckFeed) : ForwardingAudioSink(sink) {
    override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
        val done = super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
        feed.onSong(presentationTimeUs)
        return done
    }

    override fun getCurrentPositionUs(sourceEnded: Boolean): Long =
        super.getCurrentPositionUs(sourceEnded).also { if (it != AudioSink.CURRENT_POSITION_NOT_SET) feed.onHeard(it) }

    override fun play() { super.play(); feed.onPlay() }
    override fun pause() { super.pause(); feed.onPause() }
    override fun flush() { super.flush(); feed.onJump() }
    override fun reset() { super.reset(); feed.onJump() }
}

/**
 * Ultra-low-latency hardware-mixed Party SFX soundboard using Android [SoundPool].
 * Pre-synthesizes all 8 offline party SFX pads to local cache WAVs at startup so tapping ANY pad
 * triggers in <15ms with full polyphony (zero AudioTrack allocation lag!).
 */
class PartySfxBoard(
    context: Context,
    /** Gets the sound of every pad you tap, for recording the mix. */
    private val onPlayed: (pcm: FloatArray, volume: Float) -> Unit = { _, _ -> },
) {
    enum class Pad(val label: String, val tag: String) {
        AIRHORN("Airhorn", "HYPE"),
        SUB_DROP("Sub Drop", "808"),
        RISER("Riser", "BUILD"),
        LASER("Laser", "ZAP"),
        SCRATCH("Scratch", "VINYL"),
        SIREN("Dub Siren", "PARTY"),
        KICK("Club Kick", "BOOM"),
        CLAP("Crowd Clap", "SNAP"),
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
            val dir = File(appContext.cacheDir, "dj_sfx_v2").apply { mkdirs() }
            Pad.entries.forEach { pad ->
                val wav = File(dir, "${pad.name.lowercase()}.wav")
                if (!wav.exists() || wav.length() < 100L) {
                    val pcm = synthesize(pad)
                    writeWav(wav, pcm, SAMPLE_RATE)
                }
                readWav(wav)?.let { sounds[pad] = it }
                val sid = runCatching { soundPool.load(wav.absolutePath, 1) }.getOrDefault(0)
                if (sid != 0) soundIds[pad] = sid
            }
        }
    }

    /** Triggers [pad] immediately (<15ms latency, supports overlapping rapid taps). */
    fun trigger(pad: Pad, volume: Float = 0.92f) {
        val sid = soundIds[pad] ?: return
        val v = volume.coerceIn(0f, 1f)
        soundPool.play(sid, v, v, 1, 0, 1.0f)
        sounds[pad]?.let { onPlayed(it, v) }
    }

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

        private fun synthesize(pad: Pad): ShortArray = when (pad) {
            Pad.AIRHORN -> buildPcm(0.90) { t, dur ->
                val env = (t / 0.015).coerceAtMost(1.0) * ((dur - t) / 0.14).coerceIn(0.0, 1.0)
                val f1 = 440.0; val f2 = 554.37; val f3 = 659.25; val f4 = 885.0
                val raw = saw(f1 * t) * 0.34 + saw(f2 * t) * 0.28 + saw(f3 * t) * 0.22 + saw(f4 * t) * 0.16
                raw * env * 0.80
            }
            Pad.SUB_DROP -> buildPcm(1.20) { t, dur ->
                val phase = 2.0 * PI * (34.0 * t + (125.0 / 2.4) * (1.0 - exp(-2.4 * t)))
                val env = (t / 0.008).coerceAtMost(1.0) * exp(-2.0 * t) * ((dur - t) / 0.05).coerceIn(0.0, 1.0)
                sin(phase) * env * 0.96
            }
            Pad.RISER -> buildPcm(1.40) { t, dur ->
                val p = t / dur
                val freq = 160.0 + 1650.0 * p * p
                val env = p * ((dur - t) / 0.06).coerceIn(0.0, 1.0)
                (saw(freq * t) * 0.5 + sin(2.0 * PI * freq * 0.5 * t) * 0.35 + (Random.nextDouble() * 2 - 1) * 0.15 * p) * env * 0.74
            }
            Pad.LASER -> buildPcm(0.42) { t, _ ->
                val freq = 2400.0 * exp(-8.5 * t) + 180.0
                val env = exp(-5.0 * t)
                sin(2.0 * PI * freq * t) * env * 0.88
            }
            Pad.SCRATCH -> buildPcm(0.40) { t, dur ->
                val env = (t / 0.012).coerceAtMost(1.0) * ((dur - t) / 0.04).coerceIn(0.0, 1.0)
                val mod = sin(2.0 * PI * 9.5 * t)
                val freq = 520.0 + 460.0 * mod
                (saw(freq * t) * 0.65 + (Random.nextDouble() * 2 - 1) * 0.18) * env * 0.78
            }
            Pad.SIREN -> buildPcm(1.05) { t, dur ->
                val env = (t / 0.02).coerceAtMost(1.0) * ((dur - t) / 0.12).coerceIn(0.0, 1.0)
                val freq = 720.0 + 360.0 * sin(2.0 * PI * 4.5 * t)
                sin(2.0 * PI * freq * t) * env * 0.78
            }
            Pad.KICK -> buildPcm(0.30) { t, _ ->
                val f = 155.0 * exp(-24.0 * t) + 46.0
                val env = exp(-9.5 * t)
                val click = if (t < 0.007) (Random.nextDouble() * 2 - 1) * 0.42 else 0.0
                (sin(2.0 * PI * f * t) * env + click) * 0.96
            }
            Pad.CLAP -> buildPcm(0.28) { t, _ ->
                val burst = if (t < 0.012 || (t in 0.022..0.034) || (t in 0.044..0.056)) 1.0 else exp(-16.0 * (t - 0.056).coerceAtLeast(0.0))
                (Random.nextDouble() * 2.0 - 1.0) * burst * 0.76
            }
        }

        private fun saw(cycles: Double): Double = 2.0 * (cycles - kotlin.math.floor(cycles + 0.5))

        private fun buildPcm(durationSec: Double, sampleAt: (Double, Double) -> Double): ShortArray {
            val count = (SAMPLE_RATE * durationSec).toInt()
            val out = ShortArray(count)
            for (i in 0 until count) {
                val t = i.toDouble() / SAMPLE_RATE
                val v = sampleAt(t, durationSec).coerceIn(-0.98, 0.98)
                out[i] = (v * Short.MAX_VALUE).toInt().toShort()
            }
            return out
        }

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

    @Volatile var micGain: Float = 1.4f
    @Volatile var micEcho: Float = 0.25f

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
        if (_active.value && _selectedInputId.value != null && parsedIn.none { it.id == _selectedInputId.value }) stopMic()

        if (_selectedInputId.value == null || parsedIn.none { it.id == _selectedInputId.value }) {
            _selectedInputId.value = parsedIn.firstOrNull()?.id
        }

        val rawOut = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        _outputs.value = rawOut
            .filter { it.type in SUPPORTED_OUTPUT_TYPES }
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
            enableBluetoothMicRoute(chosen.deviceInfo)
        } else {
            disableBluetoothMicRoute()
        }

        val sampleRate = if (chosen?.isBluetooth == true) 16_000 else 44_100
        val minRecBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(1024)

        val audioSource = if (chosen?.isBluetooth == true) {
            MediaRecorder.AudioSource.VOICE_COMMUNICATION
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
        }.getOrNull() ?: return false

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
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
                        .setUsage(AudioAttributes.USAGE_MEDIA)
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
            return false
        }

        _outputs.value.firstOrNull {
            it.deviceInfo.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                it.deviceInfo.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                it.deviceInfo.type == AudioDeviceInfo.TYPE_WIRED_HEADSET
        }?.let { out ->
            runCatching { player.setPreferredDevice(out.deviceInfo) }
        }

        _active.value = true
        loopJob = scope.launch(Dispatchers.IO) {
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }
            val chunk = ShortArray(256)
            val heard = FloatArray(chunk.size)
            val delaySamples = (sampleRate * 0.14).toInt().coerceAtLeast(1024)
            val echoRing = FloatArray(delaySamples)
            var ringIdx = 0
            var quietHold = 0
            try {
                recorder.startRecording()
                player.play()
                while (isActive && _active.value) {
                    val n = recorder.read(chunk, 0, chunk.size)
                    if (n < 0) break // the mic is gone (unplugged, or taken by a call)
                    if (n == 0) continue
                    val gain = micGain.coerceIn(0f, 3f)
                    val echoMix = micEcho.coerceIn(0f, 0.7f)
                    var sumSq = 0.0
                    for (i in 0 until n) {
                        val dry = (chunk[i].toFloat() / 32768f) * gain
                        val delayed = echoRing[ringIdx]
                        val wet = dry + delayed * echoMix
                        echoRing[ringIdx] = (dry + delayed * (echoMix * 0.52f)).coerceIn(-0.95f, 0.95f)
                        ringIdx = (ringIdx + 1) % delaySamples
                        val outF = (wet / (1f + abs(wet) * 0.35f)).coerceIn(-0.96f, 0.96f)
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
                    player.write(chunk, 0, n)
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
        disableBluetoothMicRoute()
    }

    private fun enableBluetoothMicRoute(device: AudioDeviceInfo) {
        runCatching {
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
        runCatching {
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
        isBluetoothType(type) -> 0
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
