package com.klipzu.app.dj

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.tanh

/** Live microphone vocal FX presets for the DJ console talk-over channel. */
enum class MicPreset(val label: String) {
    CLEAN("Clean"),
    CLUB_REVERB("Club Reverb"),
    SLAPBACK_ECHO("Slapback"),
    MEGAPHONE("Megaphone"),
}

/**
 * Zero-allocation real-time microphone vocal FX processor.
 *
 * - [MicPreset.CLEAN]: transparent passthrough with gentle 80 Hz rumble HPF.
 * - [MicPreset.CLUB_REVERB]: warm club hall tail via [DjHall].
 * - [MicPreset.SLAPBACK_ECHO]: crisp 110 ms slapback echo with damped feedback.
 * - [MicPreset.MEGAPHONE]: 350 Hz HPF + 3.2 kHz LPF bandpass with soft `tanh` saturation.
 */
class MicPresetDsp(sampleRate: Int) {
    private val safeRate = sampleRate.coerceAtLeast(8_000)

    // 80 Hz rumble high-pass filter
    private val hp80A = (1.0 - exp(-2.0 * PI * 80.0 / safeRate)).toFloat()
    private var hp80State = 0f

    // Club reverb engine
    private val hall = DjHall(safeRate)

    // 110 ms slapback echo delay line + 3.8 kHz feedback damping
    private val slapDelaySamples = (safeRate * 0.110).toInt().coerceAtLeast(64)
    private val slapBuf = FloatArray(slapDelaySamples + 16)
    private var slapIdx = 0
    private val slapDampA = (1.0 - exp(-2.0 * PI * 3_800.0 / safeRate)).toFloat()
    private var slapDamp = 0f

    // Megaphone 2nd-order cascaded 350 Hz HPF + 3.2 kHz LPF
    private val megaHpA = (1.0 - exp(-2.0 * PI * 350.0 / safeRate)).toFloat()
    private val megaLpA = (1.0 - exp(-2.0 * PI * 3_200.0 / safeRate)).toFloat()
    private var megaHp1 = 0f
    private var megaHp2 = 0f
    private var megaLp1 = 0f
    private var megaLp2 = 0f

    fun reset() {
        hp80State = 0f
        hall.reset()
        slapBuf.fill(0f)
        slapIdx = 0
        slapDamp = 0f
        megaHp1 = 0f
        megaHp2 = 0f
        megaLp1 = 0f
        megaLp2 = 0f
    }

    /** Processes one mono mic sample with zero heap allocations. */
    fun next(sample: Float, preset: MicPreset, beatMs: Float = 500f): Float {
        // Gentle 80 Hz rumble HPF applied to all presets
        hp80State += (sample - hp80State) * hp80A
        val clean = sample - hp80State

        return when (preset) {
            MicPreset.CLEAN -> clean

            MicPreset.CLUB_REVERB -> {
                hall.next(clean, 0.60f)
                val wet = 0.5f * (hall.l + hall.r)
                (clean * 0.85f + wet * 0.45f).coerceIn(-1.5f, 1.5f)
            }

            MicPreset.SLAPBACK_ECHO -> {
                var readIdx = slapIdx - slapDelaySamples
                if (readIdx < 0) readIdx += slapBuf.size
                val tap = slapBuf[readIdx]
                slapDamp += (tap - slapDamp) * slapDampA
                slapBuf[slapIdx] = tanh((clean + slapDamp * 0.32f).toDouble()).toFloat()
                if (++slapIdx == slapBuf.size) slapIdx = 0
                (clean * 0.88f + slapDamp * 0.46f).coerceIn(-1.5f, 1.5f)
            }

            MicPreset.MEGAPHONE -> {
                // 2-stage 350 Hz HPF
                megaHp1 += (clean - megaHp1) * megaHpA
                val h1 = clean - megaHp1
                megaHp2 += (h1 - megaHp2) * megaHpA
                val h2 = h1 - megaHp2
                // 2-stage 3.2 kHz LPF
                megaLp1 += (h2 - megaLp1) * megaLpA
                megaLp2 += (megaLp1 - megaLp2) * megaLpA
                // Soft megaphone horn saturation
                tanh((megaLp2 * 2.8f).toDouble()).toFloat() * 0.82f
            }
        }
    }
}

/**
 * Smooth automatic music ducking envelope for talk-over mic input.
 *
 * Ducks music smoothly to `-8 dB` ([DUCK_GAIN] = `0.3981f`) with a `40 ms` attack when speaking,
 * and recovers smoothly back to `1.0f` with a `350 ms` release when silent.
 */
class MicDuckEnvelope(sampleRate: Int) {
    private val safeRate = sampleRate.coerceAtLeast(8_000)
    private val attackAlpha = (1.0 - exp(-1.0 / (ATTACK_SEC * safeRate))).toFloat()
    private val releaseAlpha = (1.0 - exp(-1.0 / (RELEASE_SEC * safeRate))).toFloat()

    /** Current linear ducking gain in `[DUCK_GAIN, 1.0f]`. */
    var gain: Float = 1f
        private set

    fun reset() {
        gain = 1f
    }

    /** Advances the envelope by a single audio frame and returns the new gain. */
    fun step(speaking: Boolean): Float {
        val target = if (speaking) DUCK_GAIN else 1f
        val alpha = if (target < gain) attackAlpha else releaseAlpha
        gain += (target - gain) * alpha
        return gain
    }

    /** Convenience overload driven directly by microphone RMS level against [threshold]. */
    fun step(micRms: Float, threshold: Float = DEFAULT_THRESHOLD): Float =
        step(micRms > threshold)

    /** Advances the envelope by [frames] samples in closed form (zero per-sample loop overhead). */
    fun stepBlock(speaking: Boolean, frames: Int): Float {
        if (frames <= 0) return gain
        val target = if (speaking) DUCK_GAIN else 1f
        val tau = if (target < gain) ATTACK_SEC else RELEASE_SEC
        val blockAlpha = (1.0 - exp(-frames.toDouble() / (tau * safeRate))).toFloat()
        gain += (target - gain) * blockAlpha
        return gain
    }

    companion object {
        /** -8 dB linear gain (`10^(-8/20) ≈ 0.3981`). */
        const val DUCK_GAIN = 0.3981f
        const val DEFAULT_THRESHOLD = 0.025f
        private const val ATTACK_SEC = 0.040
        private const val RELEASE_SEC = 0.350
    }
}
