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
import java.nio.ByteBuffer
import java.nio.ByteOrder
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
        val hi = max(bpmA, bpmB)
        val lo = minOf(bpmA, bpmB)
        // When matching half-time vs double-time (~2x ratio), lock to the slower beat grid so Beat 1 never lands on an off-beat.
        val beat = if (hi / lo > 1.45f) 60_000f / lo else 60_000f / hi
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
    /** One of the famous DJ effects, and how much of it, 0f..1f. */
    val unit: DjUnit? = null,
    val unitAmount: Float = 0.6f,
    /** The song's beat, in ms, and the moment of one of its beats. Effects that move in time go by these. */
    val beat: Float = 0f,
    val beatAt: Float = 0f,
    /** Real-time 4-stem levels (1f = normal, 0f = muted; stemMusic aliases melody for backward compatibility). */
    val stemVocal: Float = 1f,
    val stemDrum: Float = 1f,
    val stemMusic: Float = 1f,
    val stemBass: Float = 1f,
    val stemMelody: Float = 1f,
    /** Legacy split-cue routing (0 = stereo, 1 = L, 2 = R) and true Pre-Fader Split Cue (Left = Master, Right = PFL). */
    val cueChannel: Int = 0,
    val splitCue: Boolean = false,
    val splitMasterGain: Float = 1f,
    val splitPflGain: Float = 0f,
    /** Auto DJ 3-band EQ carving offsets in dB (smoothed via 22 ms eqStepAlpha). */
    val midCutDb: Float = 0f,
    val highCutDb: Float = 0f,
    /** Viral Live Remix: instant synthesized club drum-bed genre flip & beat-synced fader chop gate. */
    val genreFlip: GenreFlip = GenreFlip.OFF,
    val chopPattern: ChopPattern = ChopPattern.OFF,
    val preDropMute: Boolean = false,
    val deckSpeed: Float = 1f,
) {
    val isBypass: Boolean
        get() = unit == null && !noVoice && !orbit && !killLow && !killMid && !killHigh &&
            cueChannel == 0 && !splitCue &&
            genreFlip == GenreFlip.OFF && chopPattern == ChopPattern.OFF && !preDropMute &&
            stemVocal >= 0.99f && stemDrum >= 0.99f && stemMusic >= 0.99f && stemBass >= 0.99f && stemMelody >= 0.99f &&
            abs(low) < 0.01f && abs(mid) < 0.01f && abs(high) < 0.01f &&
            abs(midCutDb) < 0.05f && abs(highCutDb) < 0.05f &&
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
    private val sweep = DjSweep(sampleRate, channels)
    private val units = DjUnits(sampleRate)
    private val stems = FourStemDsp(sampleRate)
    private val liveRemix = LiveRemixDsp(sampleRate)
    private val remixBuf = FloatArray(2)

    fun syncRemixPlayback(posMs: Long, speed: Float) = liveRemix.syncPlayback(posMs, speed)
    fun setProducerTag(pcm: FloatArray?) = liveRemix.setTagPcm(pcm)
    fun triggerProducerTag() = liveRemix.triggerTag()
    private var curSplitMaster = 1f
    private var curSplitPfl = 0f
    private val noVoiceLow = Biquad(1).apply { coefs = lowPass(170.0, 0.707, sampleRate) }
    private val noVoiceHigh = Biquad(1).apply { coefs = highPass(7_500.0, 0.707, sampleRate) }
    private var curNoVoice = 0f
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
    /** Quicker than the knobs, so cuts have a clean edge. */
    private val cutAlpha = (1.0 - exp(-1.0 / (0.0025 * sampleRate))).toFloat()
    private val smoothAlpha = (1.0 - exp(-1.0 / (0.012 * sampleRate))).toFloat()

    private var curLowDb = 0.0
    private var curMidDb = 0.0
    private var curHighDb = 0.0
    private var targetLowDb = 0.0
    private var targetMidDb = 0.0
    private var targetHighDb = 0.0
    private var eqInit = false
    private val eqStepAlpha = (1.0 - exp(-32.0 / (0.022 * sampleRate)))
    private val echoGlide = (1.0 - exp(-1.0 / (0.10 * sampleRate))).toFloat()

    private var appliedRide: DjRide? = null

    /** True once every FX smoother, filter, delay tail, and unit has settled to silence. */
    fun isIdle(p: DjFxParams): Boolean = isIdle(p, null)

    internal fun isIdle(p: DjFxParams, ride: DjRide?): Boolean {
        val effUnit = ride?.unit ?: p.unit
        val effVocal = if (ride != null) (p.stemVocal * ride.stemVocal).coerceIn(0f, 1.25f) else p.stemVocal
        val effDrum = if (ride != null) (p.stemDrum * ride.stemDrum).coerceIn(0f, 1.25f) else p.stemDrum
        val effBass = if (ride != null) (p.stemBass * ride.stemBass).coerceIn(0f, 1.25f) else p.stemBass
        val effMel = if (ride != null) (p.stemMelody * ride.stemMelody * ride.stemMusic * p.stemMusic).coerceIn(0f, 1.25f)
        else (p.stemMelody * p.stemMusic).coerceIn(0f, 1.25f)
        val rideIdle = ride == null || (
            ride.filter == 0f && ride.echo == 0f && ride.flanger == 0f && ride.bassOut == 0f &&
                ride.cut == 0f && ride.reverb == 0f && !ride.noVoice && !ride.ringOut &&
                ride.unit == null && ride.midCutDb == 0f && ride.highCutDb == 0f &&
                ride.stemVocal == 1f && ride.stemDrum == 1f && ride.stemBass == 1f &&
                ride.stemMelody == 1f && ride.stemMusic == 1f
            )
        return p.isBypass && rideIdle && !sweep.on && !units.wants(effUnit) && !liveRemix.hasActiveTail() &&
            stems.isIdle(effVocal, effDrum, effBass, effMel) &&
            curEcho < 0.004f && curFlanger < 0.004f && curReverb < 0.004f &&
            curWidth < 0.004f && curCut < 0.002f && curBass < 0.004f &&
            curNoVoice < 0.004f && curOrbit < 0.004f &&
            abs(curLowDb) < 0.05 && abs(curMidDb) < 0.05 && abs(curHighDb) < 0.05
    }

    fun configure(p: DjFxParams) = configure(p, null)

    internal fun configure(p: DjFxParams, ride: DjRide?) {
        if (p == applied && ride == appliedRide) return
        val effBassOut = ride?.bassOut ?: p.bassOut
        val effMidCutDb = ride?.midCutDb ?: p.midCutDb
        val effHighCutDb = ride?.highCutDb ?: p.highCutDb
        val lowSet = if (p.killLow) -28.0 else (p.low.coerceIn(-1f, 1f) * 12.0)
        targetLowDb = lowSet + (-28.0 - lowSet) * effBassOut.coerceIn(0f, 1f)
        targetMidDb = if (p.killMid) -28.0 else (p.mid.coerceIn(-1f, 1f) * 12.0 + effMidCutDb.coerceIn(-18f, 6f)).coerceIn(-28.0, 12.0)
        targetHighDb = if (p.killHigh) -28.0 else (p.high.coerceIn(-1f, 1f) * 12.0 + effHighCutDb.coerceIn(-18f, 6f)).coerceIn(-28.0, 12.0)
        if (!eqInit) {
            curLowDb = targetLowDb; curMidDb = targetMidDb; curHighDb = targetHighDb
            applyEqCoefs()
            eqInit = true
        }
        // Room for what is turned up, so the limiter at the end hardly has to work.
        volume = 10f.pow((p.trim - 0.35f * max(0.0, targetLowDb).toFloat() - 0.5f * max(0.0, targetMidDb).toFloat() - 0.4f * max(0.0, targetHighDb).toFloat()) / 20f)
        applied = p
        appliedRide = ride
    }

    private fun applyEqCoefs() {
        eqLow.setLowShelf(220.0, curLowDb, sampleRate)
        eqMid.setPeaking(1100.0, 1.0, curMidDb, sampleRate)
        eqHigh.setHighShelf(5500.0, curHighDb, sampleRate)
    }

    /** The sound at a place between two samples; stepping from one to the next would crackle. */
    private fun between(buf: FloatArray, place: Float): Float {
        val p = if (place < 0f) place + buf.size else place
        val i = p.toInt().coerceIn(0, buf.size - 1)
        return buf[i] + (buf[if (i + 1 == buf.size) 0 else i + 1] - buf[i]) * (p - i)
    }

    fun reset() {
        eqLow.reset(); eqMid.reset(); eqHigh.reset(); punch.reset(); sweep.reset(); units.reset(); stems.reset(); liveRemix.reset(); noVoiceLow.reset(); noVoiceHigh.reset()
        echoL.fill(0f); echoR.fill(0f); echoIdx = 0
        flangerL.fill(0f); flangerR.fill(0f); flangerIdx = 0
        hall.reset(); echoSoftL = 0f; echoSoftR = 0f; echoDeepL = 0f; echoDeepR = 0f; curBeat = 0f
        curLowDb = 0.0; curMidDb = 0.0; curHighDb = 0.0; eqInit = false
        curEcho = 0f; curFlanger = 0f; curReverb = 0f; curWidth = 0f; curCut = 0f; curBass = 0f; curNoVoice = 0f; curOrbit = 0f
        curSplitMaster = 1f; curSplitPfl = 0f
        limiter.reset()
    }

    /** [extra]: a mono sound on top, one sample for each frame. [songMs]: where in the song [buf] begins, or below 0. */
    fun process(buf: FloatArray, frames: Int, p: DjFxParams, extra: FloatArray? = null, songMs: Double = -1.0) =
        process(buf, frames, p, extra, songMs, null)

    internal fun process(buf: FloatArray, frames: Int, p: DjFxParams, extra: FloatArray?, songMs: Double, ride: DjRide?) {
        configure(p, ride)
        val ch = channels
        val bpm = p.bpm.coerceIn(55, 210)
        // Tempo-synced 3/4 dotted-eighth/club echo (classic Pioneer DJM groove) clamped to ring buffer
        val beatSamples = ((60.0 / bpm) * 0.75 * sampleRate).toInt().coerceIn(256, maxEchoSamples - 1)
        // Beat-synced stereo quadrature jet flanger (1 full sweep cycle per 8 beats)
        val flangerInc = (2.0 * PI * (bpm / 60.0 / 8.0)) / sampleRate
        val effFilter = if (ride != null && ride.filter != 0f) ride.filter else p.filterSweep
        val effEchoWet = if (ride != null) max(p.echoWet, ride.echo) else p.echoWet
        val effFlangerWet = if (ride != null) max(p.flangerWet, ride.flanger) else p.flangerWet
        val effReverbWet = if (ride != null) max(p.reverbWet, ride.reverb) else p.reverbWet
        val effBassOut = ride?.bassOut ?: p.bassOut
        val effCut = ride?.cut ?: p.cut
        val effNoVoice = p.noVoice || (ride?.noVoice == true)
        val effRingOut = ride?.ringOut ?: p.ringOut
        val effUnit = ride?.unit ?: p.unit
        val effUnitAmount = if (ride?.unit != null) ride.unitAmount else p.unitAmount
        val targetEcho = effEchoWet.coerceIn(0f, 0.85f)
        val targetFlanger = effFlangerWet.coerceIn(0f, 0.85f)
        val targetReverb = effReverbWet.coerceIn(0f, 0.85f)
        val targetWidth = p.spatialWidth.coerceIn(0f, 1f)
        val targetBass = p.bassBoost.coerceIn(0f, 1f) * (1f - effBassOut.coerceIn(0f, 1f)) * if (p.killLow) 0f else 1f
        val targetCut = effCut.coerceIn(0f, 1f)
        val flipOn = p.genreFlip != GenreFlip.OFF
        val remixActive = flipOn || p.chopPattern != ChopPattern.OFF || p.preDropMute || liveRemix.hasActiveTail()
        if (remixActive && songMs >= 0.0) {
            liveRemix.syncPlayback(songMs.toLong(), p.deckSpeed)
        }
        val beatLenMs = if (p.beat > 150f) p.beat else 60_000f / bpm
        val effVocalStem = if (ride != null) (p.stemVocal * ride.stemVocal).coerceIn(0f, 1.25f) else p.stemVocal
        val baseDrumStem = if (ride != null) (p.stemDrum * ride.stemDrum).coerceIn(0f, 1.25f) else p.stemDrum
        val baseBassStem = if (ride != null) (p.stemBass * ride.stemBass).coerceIn(0f, 1.25f) else p.stemBass
        val effDrum = if (flipOn) minOf(baseDrumStem, 0.08f) else baseDrumStem
        val effBass = if (flipOn) minOf(baseBassStem, 0.07f) else baseBassStem
        val melGain = if (ride != null) (p.stemMelody * ride.stemMelody * ride.stemMusic * p.stemMusic).coerceIn(0f, 1.25f)
        else (p.stemMelody * p.stemMusic).coerceIn(0f, 1.25f)
        val stemsActive = !stems.isIdle(effVocalStem, effDrum, effBass, melGain)

        var idx = 0
        for (f in 0 until frames) {
            curEcho += (targetEcho - curEcho) * smoothAlpha
            curFlanger += (targetFlanger - curFlanger) * smoothAlpha
            curReverb += (targetReverb - curReverb) * smoothAlpha
            curWidth += (targetWidth - curWidth) * smoothAlpha
            curCut += (targetCut - curCut) * cutAlpha
            if ((f and 31) == 0) {
                sweep.turn(effFilter.coerceIn(-1f, 1f))
                if (abs(targetLowDb - curLowDb) > 0.02 || abs(targetMidDb - curMidDb) > 0.02 || abs(targetHighDb - curHighDb) > 0.02) {
                    curLowDb += (targetLowDb - curLowDb) * eqStepAlpha
                    curMidDb += (targetMidDb - curMidDb) * eqStepAlpha
                    curHighDb += (targetHighDb - curHighDb) * eqStepAlpha
                    applyEqCoefs()
                }
            }
            curSend += ((if (effRingOut) 0f else 1f) - curSend) * smoothAlpha
            curOrbit += ((if (p.orbit) 1f else 0f) - curOrbit) * smoothAlpha
            curNoVoice += ((if (effNoVoice) 1f else 0f) - curNoVoice) * smoothAlpha
            curBass += (targetBass - curBass) * smoothAlpha
            curVolume = if (curVolume < 0f) volume else curVolume + (volume - curVolume) * volumeAlpha

            // 1. Per-channel 3-band Isolator EQ, Sub-Bass, and Club Filter Sweep
            for (c in 0 until ch) {
                var x = buf[idx + c].toDouble() * (1f - curCut) * curVolume
                x = eqLow.step(x, c)
                x = eqMid.step(x, c)
                x = eqHigh.step(x, c)
                buf[idx + c] = if (sweep.on) sweep.step(x.toFloat(), c) else x.toFloat()
            }

            var l = buf[idx]
            var r = if (ch >= 2) buf[idx + 1] else l
            // Real-time 4-Stem Separation (Vocals / Drums / Bass / Melody) — zero-overhead bypass at unity.
            // On Genre Flip, deeply carve original DRM & BAS (-22 dB: 0.08f / 0.07f) so the new groove slams cleanly.
            if (stemsActive) {
                stems.next(l, r, effVocalStem, effDrum, effBass, melGain)
                l = stems.l
                r = stems.r
            }
            // Voices sit mostly in the center between sub-bass (<170Hz) and air (>7.5kHz).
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

            // 3. Beat-Synced Stereo Quadrature Jet Flanger (musical club blend, max wet <= 0.55f, zero tin-can comb harshness)
            if (curFlanger > 0.005f) {
                val effWet = curFlanger.coerceAtMost(0.55f)
                val lfoL = 0.5 + 0.5 * sin(flangerPhase)
                val lfoR = 0.5 + 0.5 * cos(flangerPhase)
                flangerPhase += flangerInc
                if (flangerPhase > 2.0 * PI) flangerPhase -= 2.0 * PI
                val fromL = flangerIdx - (sampleRate * (0.0008 + lfoL * lfoL * 0.0058)).toFloat()
                val fromR = flangerIdx - (sampleRate * (0.0008 + lfoR * lfoR * 0.0058)).toFloat()
                val jetL = between(flangerL, fromL)
                val jetR = between(flangerR, fromR)
                val fb = effWet * 0.52f
                flangerL[flangerIdx] = kotlin.math.tanh((l + jetL * fb).toDouble()).toFloat()
                flangerR[flangerIdx] = kotlin.math.tanh((r + jetR * fb).toDouble()).toFloat()
                l = l * (1f - effWet * 0.45f) + jetL * effWet
                r = r * (1f - effWet * 0.45f) + jetR * effWet
                flangerIdx = (flangerIdx + 1) % flangerBufSize
            }

            // 4. Pro Club Beat FX Units (VirtualDJ / Pioneer DJM suite)
            if (units.wants(effUnit)) {
                units.next(l, r, p, if (songMs >= 0) songMs + f * 1000.0 / sampleRate else -1.0, effUnit, effUnitAmount)
                l = units.l
                r = units.r
            }

            // 5. Tempo-Synced 3/4 Dotted Ping-Pong Tape Echo
            curBeat = if (curBeat == 0f) beatSamples.toFloat() else curBeat + (beatSamples - curBeat) * echoGlide
            if (curEcho > 0.005f) {
                val delL = between(echoL, echoIdx - curBeat)
                val delR = between(echoR, echoIdx - curBeat)
                echoSoftL += (delL - echoSoftL) * echoSoft; echoSoftR += (delR - echoSoftR) * echoSoft
                echoDeepL += (echoSoftL - echoDeepL) * echoDeep; echoDeepR += (echoSoftR - echoDeepR) * echoDeep
                val fb = (0.36f + curEcho * 0.38f).coerceAtMost(0.74f)
                echoL[echoIdx] = kotlin.math.tanh((l * curSend + (echoSoftR - echoDeepR) * fb).toDouble()).toFloat()
                echoR[echoIdx] = kotlin.math.tanh((r * curSend + (echoSoftL - echoDeepL) * fb).toDouble()).toFloat()
                l += delL * curEcho * 0.72f
                r += delR * curEcho * 0.72f
            } else {
                echoL[echoIdx] = 0f
                echoR[echoIdx] = 0f
            }
            echoIdx = (echoIdx + 1) % maxEchoSamples

            // 6. True Stereo Club Reverb
            if (curReverb > 0.005f) {
                hall.next(l * curSend, r * curSend, curReverb)
                l += hall.l * curReverb * 1.5f
                r += hall.r * curReverb * 1.5f
            }

            if (ch >= 2 && curOrbit > 0.005f) {
                orbitPhase += 2.0 * PI * 0.1 / sampleRate
                if (orbitPhase > 2.0 * PI) orbitPhase -= 2.0 * PI
                val side = (sin(orbitPhase) * 0.8 * curOrbit).toFloat()
                val m = 0.5f * (l + r)
                val toMid = 0.5f * curOrbit
                l = (l + (m - l) * toMid) * (1f - max(0f, side))
                r = (r + (m - r) * toMid) * (1f + minOf(0f, side))
            }
            if (extra != null) {
                // Keep -1.5 dB headroom when drum/pad overlays sum onto the deck so Bluetooth A2DP never pumps.
                l = l * 0.86f + extra[f]
                r = r * 0.86f + extra[f]
            }

            // 6b. Viral Live Remix: club-loud Genre Flip drum bed, beat-synced Fader Chop, Pre-Drop Mute & Producer Tag
            if (remixActive) {
                liveRemix.processSample(
                    inL = l,
                    inR = r,
                    genre = p.genreFlip,
                    chop = p.chopPattern,
                    preDropMute = p.preDropMute,
                    beatMs = p.beatAt,
                    beatLengthMs = beatLenMs,
                    speed = p.deckSpeed,
                    out = remixBuf,
                )
                l = remixBuf[0]
                r = remixBuf[1]
            }

            // 7. Linked Stereo Peak Limiter (<= -0.5 dBFS ceiling, never clips)
            val gain = limiter.next(if (ch >= 2) max(abs(l), abs(r)) else abs(l))
            var outL = (l * gain).let { if (it.isFinite()) it.coerceIn(-1f, 1f) else 0f }
            var outR = (r * gain).let { if (it.isFinite()) it.coerceIn(-1f, 1f) else 0f }
            // 8. True Pre-Fader Split-Cue Headphone Routing (Left = Master Mix, Right = Pre-Fader Cue/PFL)
            if (ch >= 2 && p.splitCue) {
                curSplitMaster += (p.splitMasterGain.coerceIn(0f, 1.2f) - curSplitMaster) * smoothAlpha
                curSplitPfl += (p.splitPflGain.coerceIn(0f, 1.2f) - curSplitPfl) * smoothAlpha
                val mono = 0.5f * (outL + outR)
                outL = mono * curSplitMaster
                outR = mono * curSplitPfl
            } else if (ch >= 2 && p.cueChannel != 0) {
                val mono = 0.5f * (outL + outR)
                if (p.cueChannel == 1) { outL = mono; outR = 0f }
                else if (p.cueChannel == 2) { outL = 0f; outR = mono }
            }
            buf[idx] = outL
            if (ch >= 2) buf[idx + 1] = outR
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
    private var move: DjPlan.Move? = null
    private class Voice {
        var hit: DjPlan.Hit? = null
        var gainScale = 1f
        var at = 0.0
        var last = 0.0
        var loud = 0f
        var gate = 0f
        var hpIn = 0f
        var hpOut = 0f
        fun reset(hit: DjPlan.Hit, gainScale: Float = 1f): Voice {
            this.hit = hit; this.gainScale = gainScale
            at = 0.0; last = 0.0; loud = 0f; gate = 0f; hpIn = 0f; hpOut = 0f
            return this
        }
    }
    private val voices = ArrayList<Voice>(16)
    private val voicePool = ArrayList<Voice>(16)
    private var piece = FloatArray(0)
    private var extra = FloatArray(0)
    private var loudAlpha = 0f
    private var gateAlpha = 0f
    private var hpCoef = 0f

    private fun acquireVoice(hit: DjPlan.Hit, gainScale: Float = 1f): Voice {
        val v = if (voicePool.isNotEmpty()) voicePool.removeAt(voicePool.lastIndex) else Voice()
        return v.reset(hit, gainScale)
    }

    private fun recycleVoice(v: Voice) {
        v.hit = null
        if (voicePool.size < 24) voicePool.add(v)
    }

    internal class BeatGroove(
        val beatMs: Float,
        val phaseMs: Float,
        val style: DjStyle,
        val kit: DrumKit,
        val gain: Float = 0.85f,
        val aggressive: Boolean = false,
        val trackBassShare: Float = 0.65f,
    )

    @Volatile internal var beatGroove: BeatGroove? = null
    private var lastGrooveBar = Long.MIN_VALUE
    private var grooveHits: List<DjPlan.Hit> = emptyList()
    private val grooveFired = HashSet<DjPlan.Hit>()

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

    @Volatile private var pendingTagPcm: FloatArray? = null
    fun syncRemixPlayback(posMs: Long, speed: Float) { dsp?.syncRemixPlayback(posMs, speed) }
    fun setProducerTag(pcm: FloatArray?) { pendingTagPcm = pcm; dsp?.setProducerTag(pcm) }
    fun triggerProducerTag() {
        val d = dsp ?: return
        pendingTagPcm?.let { d.setProducerTag(it) }
        d.triggerProducerTag()
    }

    /** A hand on the record: grab it, move it [ms] of song from where you grabbed it, let it go. False when nothing plays. */
    fun grab(): Boolean = vinyl?.also { it.grab() } != null
    fun move(ms: Float) { vinyl?.move(ms / 1000 * sampleRate) }
    fun letGo() { vinyl?.letGo() }
    fun brake(): Boolean = vinyl?.also { it.brake() } != null
    fun spinBack(): Boolean = vinyl?.also { it.spinBack() } != null

    /** Another song: no echo or loop of the old one may leak into it. */
    fun newSong() { plan = null; beatGroove = null; looper.clear(); newSong = true }

    private fun shape(d: DjDsp, v: DjVinyl, buf: FloatArray, frames: Int, p: DjFxParams, extra: FloatArray?, ms: Double, ride: DjRide? = null) {
        if (looper.busy()) looper.process(buf, frames, channels)
        if (v.busy()) v.process(buf, frames) else v.remember(buf, frames)
        if (extra == null && d.isIdle(p, ride)) {
            bypassed = true
        } else {
            // Old echo and reverb tails must not come back when effects are switched on again.
            if (bypassed) { d.reset(); bypassed = false }
            d.process(buf, frames, p, extra, ms, ride)
        }
    }

    /** Carries out [todo] piece by piece, each piece ending where something changes. */
    private fun follow(todo: DjPlan?, groove: BeatGroove?, d: DjDsp, v: DjVinyl, buf: FloatArray, frames: Int, p: DjFxParams) {
        if (todo !== following) {
            // The new one picks up a roll the old one was in, or ends it.
            if (rolling != null && todo?.rollAt(songUs / 1000f) == null) { if (!takenOver) looper.stop(); rolling = null }
            takenOver = false
            // Coming in after the moment itself, it's too late to pull the record back.
            spun = false
            fired.clear()
            if (move != null && todo?.moves?.contains(move) != true) { v.endPlay(); move = null }
            following = todo
        }
        if (groove == null) { lastGrooveBar = Long.MIN_VALUE; grooveHits = emptyList(); grooveFired.clear() }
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
                for (m in todo.moves) if (m !== move && ms >= m.at - 0.01f && ms < m.at + 30f) { move = m; v.play(m.hand) }
                for (h in todo.hits) if (h.at <= ms + 0.02f && h.at > ms - 30f && fired.add(h)) voices += acquireVoice(h)
            }
            if (groove != null && groove.beatMs > 100f) {
                val barLen = 4f * groove.beatMs
                val barIdx = kotlin.math.floor((ms - groove.phaseMs) / barLen).toLong()
                if (barIdx != lastGrooveBar) {
                    lastGrooveBar = barIdx
                    grooveFired.clear()
                    val barStart = groove.phaseMs + barIdx * barLen
                    grooveHits = groove.kit.pattern(
                        barStart, groove.beatMs, 4, groove.style,
                        includeFill = false,
                        trackBassShare = groove.trackBassShare,
                        aggressive = groove.aggressive,
                    )
                }
                for (h in grooveHits) if (h.at <= ms + 0.02f && h.at > ms - 25f && grooveFired.add(h)) {
                    voices += acquireVoice(h, groove.gain)
                }
            }
            System.arraycopy(buf, f * ch, piece, 0, n * ch)
            val more = if (voices.isEmpty()) null else extra.also { x ->
                x.fill(0f)
                val step = PartySfxBoard.SAMPLE_RATE.toDouble() / sampleRate
                var vi = voices.size - 1
                while (vi >= 0) {
                    val s = voices[vi]
                    val hit = s.hit ?: run { voices.removeAt(vi); vi--; continue }
                    val pcm = hit.pcm
                    val hand = hit.hand
                    val effGain = hit.gain * s.gainScale
                    val done = if (hand != null) {
                        for (i in 0 until n) {
                            val t = s.at * 1000 / sampleRate
                            val place = hand.placeAt(t) / 1000 * PartySfxBoard.SAMPLE_RATE
                            val speed = place - s.last
                            s.last = place
                            s.loud += (DjScratch.loudness(speed / step) - s.loud) * loudAlpha
                            s.gate += ((if (hand.openAt(t) && t < hand.ms) 1f else 0f) - s.gate) * gateAlpha
                            if (s.gate * s.loud > 0.0005f) {
                                val raw = DjNeedle.read(pcm, pcm.size, 1, 0, place, speed, 0, pcm.size - 1L) * s.loud * s.gate
                                // Gentle 140Hz HPF keeps scratched voices crisp and out of the song's kick drum.
                                val hp = hpCoef * (s.hpOut + raw - s.hpIn)
                                s.hpIn = raw; s.hpOut = hp
                                x[i] += hp * effGain
                            }
                            s.at += 1
                        }
                        s.at * 1000 / sampleRate > hand.ms + 20
                    } else {
                        for (i in 0 until n) {
                            val k = s.at.toInt()
                            if (k >= pcm.size) break
                            val frac = (s.at - k).toFloat()
                            val sample = if (k + 1 < pcm.size) pcm[k] + (pcm[k + 1] - pcm[k]) * frac else pcm[k]
                            x[i] += sample * effGain
                            s.at += step
                        }
                        s.at >= pcm.size
                    }
                    if (done) recycleVoice(voices.removeAt(vi))
                    vi--
                }
            }
            shape(d, v, piece, n, p, more, ms.toDouble(), todo?.at(ms))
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
            loudAlpha = (1.0 - exp(-1.0 / (0.0022 * sampleRate))).toFloat()
            gateAlpha = (1.0 - exp(-1.0 / (0.0015 * sampleRate))).toFloat()
            hpCoef = exp(-2.0 * PI * 140.0 / sampleRate).toFloat()
            looper.clear()
            vinyl = DjVinyl(f.sampleRate, f.channelCount)
        }
        level = 0f
    }

    override fun onReset() {
        dsp = null
        vinyl = null
        looper.clear()
        for (i in voices.lastIndex downTo 0) recycleVoice(voices.removeAt(i))
        plan = null
        beatGroove = null
        following = null
        rolling = null
        fired.clear()
        grooveFired.clear()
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
        if (newSong) { newSong = false; d?.reset(); vinyl?.clear(); voices.clear(); lastGrooveBar = Long.MIN_VALUE; grooveFired.clear() }
        val todo = plan
        val groove = beatGroove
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
        if (d == null || v == null || (d.isIdle(p) && !looper.busy() && !v.busy() && todo == null && groove == null && following == null && voices.isEmpty())) {
            bypassed = true
            v?.remember(buf, frames)
            level = peakStereo(buf, samples)
            input.position(start)
            out.put(input)
            out.flip()
            return
        }
        if ((todo != null || groove != null || following != null || voices.isNotEmpty()) && songUs >= 0) follow(todo, groove, d, v, buf, frames, p)
        else shape(d, v, buf, frames, p, null, songUs / 1000.0)
        level = peakStereo(buf, samples)
        if (float) {
            for (i in 0 until samples) out.putFloat(buf[i])
        } else {
            for (i in 0 until samples) out.putShort((buf[i] * 32767f).toInt().coerceIn(-32768, 32767).toShort())
        }
        while (input.hasRemaining()) out.put(input.get())
        out.flip()
    }

    private fun peakStereo(buf: FloatArray, samples: Int): Float {
        var top = 0f
        var i = 0
        while (i < samples) {
            top = max(top, abs(buf[i]))
            if (i + 1 < samples) top = max(top, abs(buf[i + 1]))
            i += 8
        }
        return top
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

    private val _duckGain = MutableStateFlow(1f)
    val duckGain: StateFlow<Float> = _duckGain

    /** Lock-free volatile mirrors updated on the audio thread so 20Hz DJ ticks never contend with StateFlow. */
    @Volatile var currentMicLevel: Float = 0f
        private set
    @Volatile var isSpeaking: Boolean = false
        private set
    @Volatile var currentDuckGain: Float = 1f
        private set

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
    @Volatile var micPreset: MicPreset = MicPreset.CLEAN
    @Volatile var micAutoDuck: Boolean = true
    /** Higher or lower, in half steps, and bigger or smaller, -1f..1f. */
    @Volatile var micPitch: Float = 0f
    @Volatile var micSize: Float = 0f
    /** The length of a beat of the song that plays, in ms you hear, or 0. */
    @Volatile var beatMs: Float = 0f

    fun choose(to: MicStyle) { style = to; micEcho = to.echo; micHall = to.hall }

    private var micThread: Thread? = null
    @Volatile private var activeRecorder: AudioRecord? = null
    @Volatile private var running = false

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

        activeRecorder = recorder
        running = true
        _active.value = true
        val levelStride = (sampleRate / 256 / 24).coerceIn(1, 8)
        micThread = Thread({
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }
            val chunk = ShortArray(256)
            val heard = FloatArray(chunk.size)
            val voice = DjVoice(sampleRate)
            val presetDsp = MicPresetDsp(sampleRate)
            val duckEnv = MicDuckEnvelope(sampleRate)
            var playsOn: AudioDeviceInfo? = null
            var heardNow = true
            var quietHold = 0
            var levelTick = 0
            var peakLevel = 0f
            try {
                recorder.startRecording()
                player.play()
                while (running && _active.value) {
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
                    val preset = micPreset
                    var sumSq = 0.0
                    for (i in 0 until n) {
                        val dry = (chunk[i].toFloat() / 32768f) * gain
                        val fxVoice = voice.next(dry, kind, echo, hall, beat, pitch, size)
                        val outF = presetDsp.next(fxVoice, preset, beat).coerceIn(-0.96f, 0.96f)
                        sumSq += (dry * dry).toDouble()
                        heard[i] = outF
                        chunk[i] = (outF * Short.MAX_VALUE).toInt().toShort()
                    }
                    val rms = sqrt(sumSq / n).toFloat().coerceIn(0f, 1f)
                    val level = (rms * 3.2f).coerceIn(0f, 1f)
                    currentMicLevel = level
                    if (level > peakLevel) peakLevel = level
                    val prevSpeaking = isSpeaking
                    if (level > 0.12f) {
                        quietHold = 24
                        isSpeaking = true
                    } else if (quietHold > 0) {
                        quietHold--
                        if (quietHold == 0) isSpeaking = false
                    }
                    val duckNow = if (micAutoDuck) duckEnv.stepBlock(isSpeaking, n) else 1f
                    currentDuckGain = duckNow
                    if (isSpeaking != prevSpeaking) _speaking.value = isSpeaking
                    if (++levelTick >= levelStride) {
                        _micLevel.value = peakLevel
                        _duckGain.value = duckNow
                        peakLevel = 0f
                        levelTick = 0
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
                currentMicLevel = 0f
                isSpeaking = false
                currentDuckGain = 1f
                _micLevel.value = 0f
                _speaking.value = false
                _duckGain.value = 1f
                if (activeRecorder === recorder) activeRecorder = null
                runCatching { recorder.stop() }
                runCatching { recorder.release() }
                runCatching { player.stop() }
                runCatching { player.release() }
                // Ended by itself (unplugged or taken by a call), not by stopMic(): update state on Main thread.
                if (running) {
                    running = false
                    scope.launch(Dispatchers.Main.immediate) { stopMic() }
                }
            }
        }, "dj-mic").apply { isDaemon = true; start() }
        return true
    }

    fun stopMic() {
        running = false
        _active.value = false
        val rec = activeRecorder
        activeRecorder = null
        runCatching { rec?.stop() }
        val t = micThread
        micThread = null
        if (t != null && t !== Thread.currentThread()) {
            t.interrupt()
            // Avoid blocking the Main UI thread with Thread.join; let IO join cleanly.
            if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
                scope.launch(Dispatchers.IO) { runCatching { t.join(200) } }
            } else {
                runCatching { t.join(200) }
            }
        }
        currentMicLevel = 0f
        isSpeaking = false
        currentDuckGain = 1f
        _micLevel.value = 0f
        _speaking.value = false
        _duckGain.value = 1f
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
