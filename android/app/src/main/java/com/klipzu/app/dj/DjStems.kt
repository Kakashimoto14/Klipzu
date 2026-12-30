package com.klipzu.app.dj

import java.io.File
import java.security.MessageDigest
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp

/**
 * Tier 1 zero-allocation real-time 4-stem DJ DSP isolator (Vocals / Drums / Bass / Melody).
 *
 * Uses a phase-coherent 4-band complementary Linkwitz-Riley-style crossover (`180 Hz`, `300 Hz`, `5500 Hz`)
 * built from cascaded 1-pole low-pass filters and exact telescoping subtraction so that
 * `subBass + lowMid + mid + high == input` with exact unity gain and zero crossover notches when all
 * four stem gains are `1.0f`.
 *
 * Inside each band:
 * - **Sub-bass (`< 180 Hz`) & Low-mid (`180–300 Hz`):** fast (4 ms) vs slow (45 ms) transient envelope
 *   prominence routes punchy kick/snare attacks proportionally to Drums (`DRM`) while sustained low-end
 *   stays in Bass (`BAS`), with `weightDrm + weightBas == 1.0f` at every sample.
 * - **Mid (`300–5500 Hz`):** Mid/Side separation routes center vocal energy (`82%`) to Vocals (`VOC`)
 *   and stereo side + residual harmonic center (`18%`) to Melody (`MEL`).
 * - **High (`> 5500 Hz`):** fast/slow transient prominence routes crisp hi-hat attacks to Drums (`DRM`)
 *   and sustained harmonic air to Melody (`MEL`), with `weightHiDrm + weightHiMel == 1.0f`.
 */
class FourStemDsp(sampleRate: Int) {
    private val safeRate = sampleRate.coerceAtLeast(8_000)

    // Complementary 2nd-order cascaded 1-pole crossover coefficients
    private val subA = (1.0 - exp(-2.0 * PI * 180.0 / safeRate)).toFloat()
    private val lowMidA = (1.0 - exp(-2.0 * PI * 300.0 / safeRate)).toFloat()
    private val highA = (1.0 - exp(-2.0 * PI * 5_500.0 / safeRate)).toFloat()

    // 28 ms click-free gain smoothing
    private val smoothA = (1.0 - exp(-1.0 / (0.028 * safeRate))).toFloat()

    // Fast (4 ms) vs slow (45 ms) percussive transient envelope followers
    private val fastEnvA = (1.0 - exp(-1.0 / (0.004 * safeRate))).toFloat()
    private val slowEnvA = (1.0 - exp(-1.0 / (0.045 * safeRate))).toFloat()

    // Cascaded 1-pole LP states (zero heap allocations)
    private var sub1L = 0f; private var sub2L = 0f
    private var sub1R = 0f; private var sub2R = 0f
    private var lm1L = 0f; private var lm2L = 0f
    private var lm1R = 0f; private var lm2R = 0f
    private var hi1L = 0f; private var hi2L = 0f
    private var hi1R = 0f; private var hi2R = 0f

    // Percussive transient envelopes for low and high bands
    private var lowFastEnv = 0f
    private var lowSlowEnv = 0f
    private var hiFastEnv = 0f
    private var hiSlowEnv = 0f

    // Smoothed stem gains
    private var curVocal = 1f
    private var curDrum = 1f
    private var curBass = 1f
    private var curMelody = 1f

    /** Stereo output of [next]. */
    var l = 0f
        private set
    var r = 0f
        private set

    /** True when target and smoothed stem gains are all at unity (`0.995f..1.005f`). */
    fun isIdle(vocal: Float, drum: Float, bass: Float, melody: Float): Boolean =
        vocal in UNITY_MIN..UNITY_MAX &&
            drum in UNITY_MIN..UNITY_MAX &&
            bass in UNITY_MIN..UNITY_MAX &&
            melody in UNITY_MIN..UNITY_MAX &&
            curVocal in UNITY_MIN..UNITY_MAX &&
            curDrum in UNITY_MIN..UNITY_MAX &&
            curBass in UNITY_MIN..UNITY_MAX &&
            curMelody in UNITY_MIN..UNITY_MAX

    fun reset() {
        sub1L = 0f; sub2L = 0f; sub1R = 0f; sub2R = 0f
        lm1L = 0f; lm2L = 0f; lm1R = 0f; lm2R = 0f
        hi1L = 0f; hi2L = 0f; hi1R = 0f; hi2R = 0f
        lowFastEnv = 0f; lowSlowEnv = 0f
        hiFastEnv = 0f; hiSlowEnv = 0f
        curVocal = 1f; curDrum = 1f; curBass = 1f; curMelody = 1f
        l = 0f; r = 0f
    }

    /** Processes one stereo frame with zero heap allocations. */
    fun next(inL: Float, inR: Float, vocal: Float, drum: Float, bass: Float, melody: Float) {
        if (isIdle(vocal, drum, bass, melody)) {
            l = inL
            r = inR
            return
        }
        curVocal += (vocal.coerceIn(0f, 1.25f) - curVocal) * smoothA
        curDrum += (drum.coerceIn(0f, 1.25f) - curDrum) * smoothA
        curBass += (bass.coerceIn(0f, 1.25f) - curBass) * smoothA
        curMelody += (melody.coerceIn(0f, 1.25f) - curMelody) * smoothA

        if (curVocal in UNITY_MIN..UNITY_MAX &&
            curDrum in UNITY_MIN..UNITY_MAX &&
            curBass in UNITY_MIN..UNITY_MAX &&
            curMelody in UNITY_MIN..UNITY_MAX
        ) {
            l = inL
            r = inR
            return
        }

        // 1. Cascaded 1-pole low-pass filters at 180 Hz, 300 Hz, and 5500 Hz
        sub1L += (inL - sub1L) * subA; sub2L += (sub1L - sub2L) * subA
        sub1R += (inR - sub1R) * subA; sub2R += (sub1R - sub2R) * subA

        lm1L += (inL - lm1L) * lowMidA; lm2L += (lm1L - lm2L) * lowMidA
        lm1R += (inR - lm1R) * lowMidA; lm2R += (lm1R - lm2R) * lowMidA

        hi1L += (inL - hi1L) * highA; hi2L += (hi1L - hi2L) * highA
        hi1R += (inR - hi1R) * highA; hi2R += (hi1R - hi2R) * highA

        // 2. Complementary telescoping bands: sub + lowMid + mid + high == in (exact unity)
        val subL = sub2L
        val subR = sub2R
        val lowMidL = lm2L - sub2L
        val lowMidR = lm2R - sub2R
        val midL = hi2L - lm2L
        val midR = hi2R - lm2R
        val highL = inL - hi2L
        val highR = inR - hi2R

        // 3. Low transient detector (4 ms fast vs 45 ms slow) splits kick/snare vs sustained bass
        val lowEnergy = maxOf(abs(lm2L), abs(lm2R))
        lowFastEnv += (lowEnergy - lowFastEnv) * fastEnvA
        lowSlowEnv += (lowEnergy - lowSlowEnv) * slowEnvA
        val lowRatio = lowFastEnv / (lowSlowEnv + EPS)

        val subWeightDrm = ((lowRatio - 1.05f) * 0.90f).coerceIn(0f, 0.85f)
        val subWeightBas = 1f - subWeightDrm
        val subGain = subWeightDrm * curDrum + subWeightBas * curBass

        val lmWeightDrm = (0.20f + ((lowRatio - 1.00f) * 0.85f).coerceIn(0f, 0.72f)).coerceIn(0f, 1f)
        val lmWeightBas = 1f - lmWeightDrm
        val lmGain = lmWeightDrm * curDrum + lmWeightBas * curBass

        // 4. Mid band (300–5500 Hz): Mid/Side vocal prominence
        val center = 0.5f * (midL + midR)
        val side = 0.5f * (midL - midR)
        val vocalPart = center * 0.82f * curVocal
        val melCenter = center * 0.18f * curMelody
        val melSide = side * curMelody
        val midOutL = vocalPart + melCenter + melSide
        val midOutR = vocalPart + melCenter - melSide

        // 5. High band (> 5500 Hz): fast transient hi-hats -> DRM, harmonic air -> MEL
        val hiEnergy = maxOf(abs(highL), abs(highR))
        hiFastEnv += (hiEnergy - hiFastEnv) * fastEnvA
        hiSlowEnv += (hiEnergy - hiSlowEnv) * slowEnvA
        val hiRatio = hiFastEnv / (hiSlowEnv + EPS)

        val weightHiDrm = (0.35f + ((hiRatio - 1.00f) * 0.75f).coerceIn(0f, 0.60f)).coerceIn(0f, 1f)
        val weightHiMel = 1f - weightHiDrm
        val hiGain = weightHiDrm * curDrum + weightHiMel * curMelody

        l = subL * subGain + lowMidL * lmGain + midOutL + highL * hiGain
        r = subR * subGain + lowMidR * lmGain + midOutR + highR * hiGain
    }

    private companion object {
        const val UNITY_MIN = 0.995f
        const val UNITY_MAX = 1.005f
        const val EPS = 1e-5f
    }
}

/** Specification for an optional Tier 2 on-device neural stem separation model. */
data class StemModelSpec(
    val id: String,
    val version: String,
    val sha256: String,
    val sizeBytes: Long,
)

/** Tier 2 neural stem separation provider contract for offline/background deck precomputation. */
interface NeuralStemProvider {
    val isReady: Boolean
    suspend fun precomputeDeck(uri: String, outDir: File): Boolean
    fun release()
}

/**
 * Manages optional Tier 2 stem separation model artifacts under `<baseDir>/dj/models`
 * with streaming SHA-256 integrity verification.
 */
class StemModelManager(baseDir: File) {
    val modelsDir: File = File(baseDir, "dj/models")

    fun modelFile(spec: StemModelSpec): File {
        val safeId = sanitizeToken(spec.id)
        val safeVersion = sanitizeToken(spec.version)
        return File(modelsDir, "${safeId}_${safeVersion}.model")
    }

    fun isInstalled(spec: StemModelSpec): Boolean {
        val file = modelFile(spec)
        if (!file.exists() || !file.isFile) return false
        if (spec.sizeBytes > 0L && file.length() != spec.sizeBytes) return false
        if (spec.sha256.isNotBlank() && !verifySha256(file, spec.sha256)) return false
        return true
    }

    fun deleteModel(spec: StemModelSpec): Boolean {
        val file = modelFile(spec)
        return !file.exists() || file.delete()
    }

    fun verifySha256(file: File, expectedHex: String): Boolean {
        if (!file.exists() || !file.isFile) return false
        val target = expectedHex.trim().lowercase()
        if (target.length != 64) return false
        val actual = runCatching { sha256Hex(file) }.getOrNull() ?: return false
        return actual == target
    }

    private fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        file.inputStream().use { input ->
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
            }
        }
        val bytes = digest.digest()
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            sb.append(HEX_CHARS[v ushr 4])
            sb.append(HEX_CHARS[v and 0x0F])
        }
        return sb.toString()
    }

    private fun sanitizeToken(raw: String): String =
        raw.trim().replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "model" }

    private companion object {
        const val HEX_CHARS = "0123456789abcdef"
    }
}
