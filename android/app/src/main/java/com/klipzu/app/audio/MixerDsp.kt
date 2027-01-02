package com.klipzu.app.audio

import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * What the mixer does to Klipzu Music's sound. Gains are in dB.
 * The original files are never changed: this only shapes what is played.
 */
@Serializable
data class MixerParams(
    val enabled: Boolean = false,
    /** One gain per [MixerDsp.BANDS_HZ] band, each within ±[MixerDsp.MAX_BAND_DB]. */
    val bands: List<Float> = List(MixerDsp.BANDS_HZ.size) { 0f },
    val preampDb: Float = 0f,
    /** Low shelf around 110 Hz, 0..[MixerDsp.MAX_TONE_DB]. */
    val bassDb: Float = 0f,
    /** High shelf around 7 kHz, 0..[MixerDsp.MAX_TONE_DB]. */
    val trebleDb: Float = 0f,
    /** 0..1: lifts the speech presence range and trims low-mid boom. */
    val vocal: Float = 0f,
    /** -1 (left only) .. 0 (centre) .. 1 (right only). */
    val balance: Float = 0f,
    /** Lowers the overall level by the curve's biggest boost, so boosting doesn't clip. */
    val autoLevel: Boolean = true,
) {
    /** Keeps every value in its safe range, whatever was saved or passed in. */
    fun clamped(): MixerParams = copy(
        bands = List(MixerDsp.BANDS_HZ.size) { i -> (bands.getOrNull(i) ?: 0f).finite().coerceIn(-MixerDsp.MAX_BAND_DB, MixerDsp.MAX_BAND_DB) },
        preampDb = preampDb.finite().coerceIn(-MixerDsp.MAX_PREAMP_DB, MixerDsp.MAX_PREAMP_DB),
        bassDb = bassDb.finite().coerceIn(0f, MixerDsp.MAX_TONE_DB),
        trebleDb = trebleDb.finite().coerceIn(0f, MixerDsp.MAX_TONE_DB),
        vocal = vocal.finite().coerceIn(0f, 1f),
        balance = balance.finite().coerceIn(-1f, 1f),
    )

    /** True when nothing would change the sound (the processor then passes audio through untouched). */
    val isNeutral: Boolean
        get() = bands.all { it == 0f } && preampDb == 0f && bassDb == 0f && trebleDb == 0f && vocal == 0f && balance == 0f

    private fun Float.finite() = if (isNaN() || isInfinite()) 0f else this
}

/**
 * The mixer's signal processing, free of Android so it is unit tested: biquad filters (RBJ Audio EQ
 * Cookbook), preamp with automatic headroom, stereo balance and a peak limiter.
 * Works on interleaved float samples in -1..1; one instance per stream.
 */
class MixerDsp(private val sampleRate: Int, private val channels: Int) {
    companion object {
        val BANDS_HZ = floatArrayOf(31f, 62f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f)
        const val MAX_BAND_DB = 12f
        const val MAX_TONE_DB = 9f
        const val MAX_PREAMP_DB = 12f
        /** The limiter keeps peaks at or below this (about -0.5 dBFS). */
        const val LIMIT = 0.944f
        /** Smooth musical Q factor (1.0..1.35) for zero narrow resonant peaks or boxy "tin can" coloration. */
        private const val BAND_Q = 1.20
        private const val BASS_HZ = 110.0
        private const val TREBLE_HZ = 7000.0

        fun dbToGain(db: Double) = 10.0.pow(db / 20.0)

        /** Automatic negative preamp compensation: `-max(0f, maxBandBoostDb)` so boosting never clips or pumps. */
        fun recommendedPreampDb(bands: List<Float>): Float = -(bands.maxOrNull() ?: 0f).coerceAtLeast(0f)

        /** The filters a [MixerParams] asks for (empty when neutral), for [sampleRate]. */
        internal fun design(p: MixerParams, sampleRate: Int): List<Biquad.Coefs> {
            val nyquist = sampleRate / 2.0
            val out = mutableListOf<Biquad.Coefs>()
            BANDS_HZ.forEachIndexed { i, f ->
                val g = p.bands.getOrElse(i) { 0f }.toDouble()
                // A band too close to Nyquist can't be shaped correctly at this rate: leave it out.
                if (g != 0.0 && f < nyquist * 0.9) out += Biquad.peaking(f.toDouble(), BAND_Q, g, sampleRate)
            }
            if (p.bassDb > 0f) out += Biquad.lowShelf(BASS_HZ, p.bassDb.toDouble(), sampleRate)
            if (p.trebleDb > 0f && TREBLE_HZ < nyquist * 0.9) out += Biquad.highShelf(TREBLE_HZ, p.trebleDb.toDouble(), sampleRate)
            if (p.vocal > 0f) {
                out += Biquad.peaking(3000.0, 1.0, 5.0 * p.vocal, sampleRate)
                out += Biquad.peaking(250.0, 0.8, -2.0 * p.vocal, sampleRate)
            }
            return out
        }

        /** The curve's highest point in dB (0 if it only cuts), from a fine frequency grid. */
        fun peakBoostDb(p: MixerParams, sampleRate: Int = 48000): Double =
            peakBoostDb(design(p, sampleRate), sampleRate)

        private fun peakBoostDb(filters: List<Biquad.Coefs>, sampleRate: Int): Double {
            if (filters.isEmpty()) return 0.0
            var peak = 0.0
            var f = 20.0
            val maxF = minOf(20000.0, sampleRate / 2.0 * 0.95)
            while (f < maxF) {
                var db = 0.0
                for (i in filters.indices) db += filters[i].magnitudeDb(f, sampleRate)
                if (db > peak) peak = db
                f *= 1.04
            }
            return peak
        }

        /** The response in dB at [hz], for drawing the curve on screen. */
        fun responseDb(p: MixerParams, hz: Double, sampleRate: Int = 48000): Double {
            val filters = design(p, sampleRate)
            val base = p.preampDb + (if (p.autoLevel) -peakBoostDb(filters, sampleRate) else 0.0)
            var sum = base
            for (i in filters.indices) sum += filters[i].magnitudeDb(hz, sampleRate)
            return sum
        }

        /** Fast batch response curve: designs filters and auto-headroom once for all [freqs]. */
        fun responseCurve(p: MixerParams, freqs: DoubleArray, sampleRate: Int = 48000): FloatArray {
            if (!p.enabled) return FloatArray(freqs.size)
            val filters = design(p, sampleRate)
            val base = p.preampDb + (if (p.autoLevel) -peakBoostDb(filters, sampleRate) else 0.0)
            return FloatArray(freqs.size) { idx ->
                var db = base
                val hz = freqs[idx]
                for (i in filters.indices) db += filters[i].magnitudeDb(hz, sampleRate)
                db.toFloat()
            }
        }

        /** Preamp plus automatic headroom, in dB. */
        fun overallGainDb(p: MixerParams, sampleRate: Int = 48000): Double =
            p.preampDb + (if (p.autoLevel) -peakBoostDb(p, sampleRate) else 0.0)

        private val TOTAL_SLOTS = BANDS_HZ.size + 4
        private val FLAT = Biquad.Coefs(1.0, 0.0, 0.0, 0.0, 0.0)
    }

    private var params: MixerParams? = null
    // Fixed per-band slots so turning any band through 0 dB never shifts filter memory onto another frequency.
    private val slots = Array(TOTAL_SLOTS) { Biquad(channels) }
    private val active = BooleanArray(TOTAL_SLOTS)
    private var activeCount = 0
    private val activeIdx = IntArray(TOTAL_SLOTS)
    private var gain = 1.0
    private var targetGain = 1.0
    private var leftGain = 1.0
    private var rightGain = 1.0
    private var targetLeftGain = 1.0
    private var targetRightGain = 1.0
    private var limiterGain = 1.0
    // About 80 ms for the limiter to recover after a peak, and 30 ms to glide to a new preamp/balance.
    private val release = 1.0 - kotlin.math.exp(-1.0 / (0.08 * sampleRate))
    private val glide = 1.0 - kotlin.math.exp(-1.0 / (0.03 * sampleRate))

    /** Applies new settings. Filter memory stays with its own band, so moving sliders never clicks. */
    fun configure(p: MixerParams) {
        if (p == params) return
        val nyquist = sampleRate / 2.0
        var count = 0
        for (i in BANDS_HZ.indices) {
            val f = BANDS_HZ[i].toDouble()
            val g = p.bands.getOrElse(i) { 0f }.toDouble()
            if (g != 0.0 && f < nyquist * 0.9) {
                slots[i].setPeaking(f, BAND_Q, g, sampleRate)
                if (!active[i]) slots[i].reset()
                active[i] = true
                activeIdx[count++] = i
            } else {
                active[i] = false
                slots[i].setFlat()
            }
        }
        val b = BANDS_HZ.size
        if (p.bassDb > 0f) {
            slots[b].setLowShelf(BASS_HZ, p.bassDb.toDouble(), sampleRate)
            if (!active[b]) slots[b].reset()
            active[b] = true
            activeIdx[count++] = b
        } else {
            active[b] = false
            slots[b].setFlat()
        }
        if (p.trebleDb > 0f && TREBLE_HZ < nyquist * 0.9) {
            slots[b + 1].setHighShelf(TREBLE_HZ, p.trebleDb.toDouble(), sampleRate)
            if (!active[b + 1]) slots[b + 1].reset()
            active[b + 1] = true
            activeIdx[count++] = b + 1
        } else {
            active[b + 1] = false
            slots[b + 1].setFlat()
        }
        if (p.vocal > 0f) {
            slots[b + 2].setPeaking(3000.0, 1.0, 5.0 * p.vocal, sampleRate)
            if (!active[b + 2]) slots[b + 2].reset()
            active[b + 2] = true
            activeIdx[count++] = b + 2

            slots[b + 3].setPeaking(250.0, 0.8, -2.0 * p.vocal, sampleRate)
            if (!active[b + 3]) slots[b + 3].reset()
            active[b + 3] = true
            activeIdx[count++] = b + 3
        } else {
            active[b + 2] = false
            slots[b + 2].setFlat()
            active[b + 3] = false
            slots[b + 3].setFlat()
        }
        activeCount = count

        val peakDb = if (p.autoLevel && count > 0) peakBoostActiveSlots(count) else 0.0
        val overallDb = p.preampDb - peakDb
        targetGain = dbToGain(overallDb)
        val bal = p.balance.toDouble()
        targetLeftGain = if (channels == 2) (1.0 - bal).coerceIn(0.0, 1.0) else 1.0
        targetRightGain = if (channels == 2) (1.0 + bal).coerceIn(0.0, 1.0) else 1.0
        if (params == null) {
            gain = targetGain
            leftGain = targetLeftGain
            rightGain = targetRightGain
        }
        params = p
    }

    private fun peakBoostActiveSlots(count: Int): Double {
        var peak = 0.0
        var f = 20.0
        val maxF = minOf(20000.0, sampleRate / 2.0 * 0.95)
        while (f < maxF) {
            var db = 0.0
            for (k in 0 until count) db += slots[activeIdx[k]].magnitudeDb(f, sampleRate)
            if (db > peak) peak = db
            f *= 1.04
        }
        return peak
    }

    /** Clears filter memory (after a seek or a new song). */
    fun reset() {
        for (s in slots) s.reset()
        limiterGain = 1.0
        gain = targetGain
        leftGain = targetLeftGain
        rightGain = targetRightGain
    }

    /** Processes [frames] interleaved frames of [buf] in place. */
    fun process(buf: FloatArray, frames: Int) {
        val ch = channels
        val nActive = activeCount
        var i = 0
        for (frame in 0 until frames) {
            gain += (targetGain - gain) * glide
            if (ch == 2) {
                leftGain += (targetLeftGain - leftGain) * glide
                rightGain += (targetRightGain - rightGain) * glide
            }
            var peak = 0.0
            for (c in 0 until ch) {
                var x = buf[i + c].toDouble()
                for (k in 0 until nActive) x = slots[activeIdx[k]].step(x, c)
                x *= gain
                if (ch == 2) x *= if (c == 0) leftGain else rightGain
                buf[i + c] = x.toFloat()
                peak = max(peak, abs(x))
            }
            // Peak limiter: drops at once to stay under LIMIT, recovers smoothly.
            val ceiling = if (peak > LIMIT) LIMIT / peak else 1.0
            limiterGain = minOf(ceiling, limiterGain + (1.0 - limiterGain) * release)
            if (limiterGain < 1.0) for (c in 0 until ch) buf[i + c] = (buf[i + c] * limiterGain).toFloat()
            for (c in 0 until ch) buf[i + c] = buf[i + c].coerceIn(-1f, 1f)
            i += ch
        }
    }
}

/** One second-order filter section (transposed direct form II), with state per channel. */
class Biquad(channels: Int) {
    class Coefs(val b0: Double, val b1: Double, val b2: Double, val a1: Double, val a2: Double) {
        /** Gain in dB at [hz]. */
        fun magnitudeDb(hz: Double, sampleRate: Int): Double =
            magnitudeDb(b0, b1, b2, a1, a2, hz, sampleRate)
    }

    companion object {
        private fun norm(b0: Double, b1: Double, b2: Double, a0: Double, a1: Double, a2: Double) =
            Coefs(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)

        internal fun magnitudeDb(b0: Double, b1: Double, b2: Double, a1: Double, a2: Double, hz: Double, sampleRate: Int): Double {
            val w = 2 * PI * hz / sampleRate
            val c1 = cos(w); val s1 = sin(w); val c2 = cos(2 * w); val s2 = sin(2 * w)
            val nr = b0 + b1 * c1 + b2 * c2; val ni = -(b1 * s1 + b2 * s2)
            val dr = 1 + a1 * c1 + a2 * c2; val di = -(a1 * s1 + a2 * s2)
            val mag = sqrt((nr * nr + ni * ni) / (dr * dr + di * di))
            return 20 * log10(mag.coerceAtLeast(1e-12))
        }

        fun peaking(f: Double, q: Double, db: Double, rate: Int): Coefs {
            val a = 10.0.pow(db / 40); val w = 2 * PI * f / rate; val alpha = sin(w) / (2 * q); val c = cos(w)
            return norm(1 + alpha * a, -2 * c, 1 - alpha * a, 1 + alpha / a, -2 * c, 1 - alpha / a)
        }

        fun lowShelf(f: Double, db: Double, rate: Int): Coefs {
            val a = 10.0.pow(db / 40); val w = 2 * PI * f / rate; val c = cos(w)
            val alpha = sin(w) / 2 * sqrt(2.0) // shelf slope 1
            val sa = 2 * sqrt(a) * alpha
            return norm(
                a * ((a + 1) - (a - 1) * c + sa), 2 * a * ((a - 1) - (a + 1) * c), a * ((a + 1) - (a - 1) * c - sa),
                (a + 1) + (a - 1) * c + sa, -2 * ((a - 1) + (a + 1) * c), (a + 1) + (a - 1) * c - sa,
            )
        }

        fun highShelf(f: Double, db: Double, rate: Int): Coefs {
            val a = 10.0.pow(db / 40); val w = 2 * PI * f / rate; val c = cos(w)
            val alpha = sin(w) / 2 * sqrt(2.0)
            val sa = 2 * sqrt(a) * alpha
            return norm(
                a * ((a + 1) + (a - 1) * c + sa), -2 * a * ((a - 1) + (a + 1) * c), a * ((a + 1) + (a - 1) * c - sa),
                (a + 1) - (a - 1) * c + sa, 2 * ((a - 1) - (a + 1) * c), (a + 1) - (a - 1) * c - sa,
            )
        }
    }

    private var b0 = 1.0
    private var b1 = 0.0
    private var b2 = 0.0
    private var a1 = 0.0
    private var a2 = 0.0

    var coefs: Coefs
        get() = Coefs(b0, b1, b2, a1, a2)
        set(value) {
            b0 = value.b0; b1 = value.b1; b2 = value.b2; a1 = value.a1; a2 = value.a2
        }

    private val z1 = DoubleArray(channels)
    private val z2 = DoubleArray(channels)

    /** Sets normalized filter coefficients in place without heap allocation. */
    fun setCoefs(b0: Double, b1: Double, b2: Double, a1: Double, a2: Double) {
        this.b0 = b0; this.b1 = b1; this.b2 = b2; this.a1 = a1; this.a2 = a2
    }

    private fun setNorm(nb0: Double, nb1: Double, nb2: Double, a0: Double, na1: Double, na2: Double) {
        val inv = 1.0 / a0
        b0 = nb0 * inv; b1 = nb1 * inv; b2 = nb2 * inv; a1 = na1 * inv; a2 = na2 * inv
    }

    fun setFlat() { b0 = 1.0; b1 = 0.0; b2 = 0.0; a1 = 0.0; a2 = 0.0 }

    fun setPeaking(f: Double, q: Double, db: Double, rate: Int) {
        val a = 10.0.pow(db / 40); val w = 2 * PI * f / rate; val alpha = sin(w) / (2 * q); val c = cos(w)
        setNorm(1 + alpha * a, -2 * c, 1 - alpha * a, 1 + alpha / a, -2 * c, 1 - alpha / a)
    }

    fun setLowShelf(f: Double, db: Double, rate: Int) {
        val a = 10.0.pow(db / 40); val w = 2 * PI * f / rate; val c = cos(w)
        val alpha = sin(w) / 2 * sqrt(2.0)
        val sa = 2 * sqrt(a) * alpha
        setNorm(
            a * ((a + 1) - (a - 1) * c + sa), 2 * a * ((a - 1) - (a + 1) * c), a * ((a + 1) - (a - 1) * c - sa),
            (a + 1) + (a - 1) * c + sa, -2 * ((a - 1) + (a + 1) * c), (a + 1) + (a - 1) * c - sa,
        )
    }

    fun setHighShelf(f: Double, db: Double, rate: Int) {
        val a = 10.0.pow(db / 40); val w = 2 * PI * f / rate; val c = cos(w)
        val alpha = sin(w) / 2 * sqrt(2.0)
        val sa = 2 * sqrt(a) * alpha
        setNorm(
            a * ((a + 1) + (a - 1) * c + sa), -2 * a * ((a - 1) + (a + 1) * c), a * ((a + 1) + (a - 1) * c - sa),
            (a + 1) - (a - 1) * c + sa, 2 * ((a - 1) - (a + 1) * c), (a + 1) - (a - 1) * c - sa,
        )
    }

    fun setLowPass(f: Double, q: Double, rate: Int) {
        val w = 2.0 * PI * f / rate
        val c = cos(w)
        val alpha = sin(w) / (2.0 * q)
        setNorm((1.0 - c) / 2.0, 1.0 - c, (1.0 - c) / 2.0, 1.0 + alpha, -2.0 * c, 1.0 - alpha)
    }

    fun setHighPass(f: Double, q: Double, rate: Int) {
        val w = 2.0 * PI * f / rate
        val c = cos(w)
        val alpha = sin(w) / (2.0 * q)
        setNorm((1.0 + c) / 2.0, -(1.0 + c), (1.0 + c) / 2.0, 1.0 + alpha, -2.0 * c, 1.0 - alpha)
    }

    fun magnitudeDb(hz: Double, sampleRate: Int): Double =
        magnitudeDb(b0, b1, b2, a1, a2, hz, sampleRate)

    fun step(x: Double, ch: Int): Double {
        val y = b0 * x + z1[ch]
        z1[ch] = b1 * x - a1 * y + z2[ch]
        z2[ch] = b2 * x - a2 * y
        // Flush denormals, which are slow on some CPUs.
        if (abs(z1[ch]) < 1e-20) z1[ch] = 0.0
        if (abs(z2[ch]) < 1e-20) z2[ch] = 0.0
        return y
    }

    fun reset() { z1.fill(0.0); z2.fill(0.0) }
}
