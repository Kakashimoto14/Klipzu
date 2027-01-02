package com.klipzu.app.dj

import com.klipzu.app.R
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tan
import kotlin.math.tanh

/**
 * Pro club DJ effects (VirtualDJ / Pioneer DJM-900NXS2 style), all tempo-synced to the deck's beat grid.
 */
enum class DjUnit(val label: Int) {
    DUB_ECHO(R.string.dj_unit_dub_echo),
    FILTER_ROLL(R.string.dj_unit_filter_roll),
    SPIRAL(R.string.dj_unit_spiral),
    SPACE(R.string.dj_unit_space),
    CUT(R.string.dj_unit_cut),
    BEAT_GRID(R.string.dj_unit_grid),
    PHASER(R.string.dj_unit_phaser),
    WAH(R.string.dj_unit_wah),
    CRUSH(R.string.dj_unit_crush),
    DRIVE(R.string.dj_unit_drive),
    NOISE(R.string.dj_unit_noise),
    MOBIUS(R.string.dj_unit_mobius),
}

/**
 * Zero-allocation real-time club DJ FX processor (runs on the audio thread inside [DjDsp]).
 * Every unit crossfades smoothly in/out, preserves stereo imaging, and syncs to the deck's BPM & beat phase.
 */
internal class DjUnits(private val rate: Int) {
    /** The stereo result of [next]. */
    var l = 0f; private set
    var r = 0f; private set

    private var now: DjUnit? = null
    private var on = 0f
    private var amount = 0f
    private val glide = (1.0 - exp(-1.0 / (0.015 * rate))).toFloat()
    private val quick = (1.0 - exp(-1.0 / (0.0022 * rate))).toFloat()
    private var gateL = 1f
    private var gateR = 1f
    /** Fallback beat clock when the song's own beat isn't known yet. */
    private var free = 0.0
    private var count = 0

    // 12-stage stereo quadrature phaser
    private val stages = Array(2) { FloatArray(STAGES) }
    private val back = FloatArray(2)
    private var coefL = 0f
    private var coefR = 0f

    // Dual-channel State-Variable Filter (SVF) used by Wah, Crush, Noise, Filter Roll, Space
    private val low = FloatArray(2)
    private val band = FloatArray(2)
    private var g = 0.08f
    private var env = 0f
    private val envAttack = (1.0 - exp(-1.0 / (0.006 * rate))).toFloat()
    private val envRelease = (1.0 - exp(-1.0 / (0.11 * rate))).toFloat()

    // Crush sample & hold
    private val held = FloatArray(2)
    private var hold = 0f

    // Drive tone filter
    private val driveTone = FloatArray(2)
    private val driveLp = (1.0 - exp(-2.0 * PI * 4_800.0 / rate)).toFloat()

    // Shared stereo delay / roll buffer (1.4s covers 3/4-beat dub echo down to 45 BPM, spiral, & filter roll)
    private val line = Array(2) { FloatArray((rate * 1.4).toInt().coerceAtLeast(8192)) }
    private var write = 0
    private var turn = 0.0
    private val dubHp = FloatArray(2)
    private val dubLp = FloatArray(2)
    private val dubHpAlpha = (1.0 - exp(-2.0 * PI * 320.0 / rate)).toFloat()
    private val dubLpAlpha = (1.0 - exp(-2.0 * PI * 4_600.0 / rate)).toFloat()

    // Filter Roll beat-loop capture state
    private var rollStart = 0
    private var rollPos = 0
    private var rollLen = 0
    private var rollBucket = -1

    // Stereo decorrelated noise + Shepard Mobius phases
    private var seedL = 22222
    private var seedR = 77777
    private var pinkL = 0f
    private var pinkR = 0f
    private val mobiusPhase = DoubleArray(3) { it / 3.0 }

    // Space washout short stereo diffusers (zero-alloc)
    private val spaceA = FloatArray((rate * 0.037).toInt().coerceAtLeast(64))
    private val spaceB = FloatArray((rate * 0.053).toInt().coerceAtLeast(64))
    private val spaceC = FloatArray((rate * 0.071).toInt().coerceAtLeast(64))
    private val spaceD = FloatArray((rate * 0.089).toInt().coerceAtLeast(64))
    private var sIdxA = 0; private var sIdxB = 0; private var sIdxC = 0; private var sIdxD = 0
    private var spaceDampL = 0f; private var spaceDampR = 0f

    /** True while a unit is requested or still smoothly fading out. */
    fun wants(unit: DjUnit?): Boolean = unit != null || now != null || on > 0.002f

    fun reset() {
        now = null; on = 0f; gateL = 1f; gateR = 1f; hold = 0f; count = 0; env = 0f
        g = 0.08f; coefL = 0f; coefR = 0f
        clear()
    }

    private fun clear() {
        stages.forEach { it.fill(0f) }; back.fill(0f)
        low.fill(0f); band.fill(0f); held.fill(0f); driveTone.fill(0f)
        dubHp.fill(0f); dubLp.fill(0f)
        line.forEach { it.fill(0f) }
        spaceA.fill(0f); spaceB.fill(0f); spaceC.fill(0f); spaceD.fill(0f)
        spaceDampL = 0f; spaceDampR = 0f; pinkL = 0f; pinkR = 0f
        rollLen = 0; rollBucket = -1; rollPos = 0
        count = 0
        g = 0.08f
    }

    /** [ms]: where in the song this frame is, or below 0. */
    fun next(inL: Float, inR: Float, p: DjFxParams, ms: Double, effUnit: DjUnit? = p.unit, effAmount: Float = p.unitAmount) {
        if (effUnit != now && on < 0.002f) {
            now = effUnit
            clear()
            amount = effAmount.coerceIn(0f, 1f)
            gateL = 1f; gateR = 1f
        }
        val unit = now
        on += ((if (effUnit == unit && unit != null) 1f else 0f) - on) * glide
        if (unit == null) { l = inL; r = inR; return }
        amount += (effAmount.coerceIn(0f, 1f) - amount) * glide
        val length = if (p.beat > 0f) p.beat.toDouble() else 60_000.0 / p.bpm.coerceIn(55, 210)
        free += 1000.0 / rate / length
        val beat = if (ms >= 0 && p.beat > 0f) (ms - p.beatAt) / length else free
        // Guaranteed true on frame 0 of every newly activated unit because clear() resets count = 0.
        val step = (count++ and 15) == 0

        when (unit) {
            DjUnit.CUT -> {
                // VirtualDJ Trans (Transformer): crisp tempo-synced rhythmic chopper + subtle stereo ping-pong
                val part = when { amount < 0.25f -> 0.5; amount < 0.55f -> 0.25; amount < 0.82f -> 0.125; else -> 1.0 / 6.0 }
                val phase = (beat / part).mod(1.0)
                val open = phase < 0.52
                val alt = (floor(beat / part).toInt() and 1) == 0
                val panAmt = amount * 0.35f
                val targetL = if (open) (if (alt) 1f else 1f - panAmt) else 0f
                val targetR = if (open) (if (alt) 1f - panAmt else 1f) else 0f
                gateL += (targetL - gateL) * quick
                gateR += (targetR - gateR) * quick
                l = inL * gateL
                r = inR * gateR
            }
            DjUnit.BEAT_GRID -> {
                val grid = GRIDS[(amount * (GRIDS.size - 1)).roundToInt().coerceIn(0, GRIDS.lastIndex)]
                val x = (beat * 4).mod(16.0)
                val open = grid[x.toInt().coerceIn(0, 15)] == 'x' && x % 1.0 < 0.78
                val target = if (open) 1f else 0.04f
                gateL += (target - gateL) * quick
                l = inL * gateL
                r = inR * gateL
            }
            DjUnit.PHASER -> {
                // 12-stage stereo quadrature (90° L/R phase offset) club phaser synced to 4 bars
                if (step) {
                    val fL = 180.0 * 24.0.pow(wave(beat / 16.0))
                    val fR = 180.0 * 24.0.pow(wave(beat / 16.0 + 0.25))
                    val tL = tan(PI * fL.coerceAtMost(rate * 0.4) / rate).toFloat()
                    val tR = tan(PI * fR.coerceAtMost(rate * 0.4) / rate).toFloat()
                    coefL = (tL - 1f) / (tL + 1f)
                    coefR = (tR - 1f) / (tR + 1f)
                }
                l = phase(inL, 0, coefL)
                r = phase(inR, 1, coefR)
            }
            DjUnit.WAH -> {
                // Club Auto-Wah: combines audio envelope follower + beat-synced resonant SVF sweep
                val level = maxOf(abs(inL), abs(inR))
                env += (level - env) * if (level > env) envAttack else envRelease
                if (step) {
                    val mod = (0.55 * wave(beat / 2.0) + 0.45 * (env * 2.4).coerceIn(0.0, 1.0)).coerceIn(0.0, 1.0)
                    val hz = (260.0 * 14.0.pow(mod)).coerceAtMost(rate * 0.4)
                    g = tan(PI * hz / rate).toFloat().coerceAtLeast(1e-4f)
                }
                l = wah(inL, 0)
                r = wah(inR, 1)
            }
            DjUnit.CRUSH -> {
                // Pioneer DJM Sound Color Crush: decimation + bit crush + resonant LPF sheen
                if (step) {
                    val hz = (12_000.0 * (1_100.0 / 12_000.0).pow(amount.toDouble())).coerceAtMost(rate * 0.42)
                    g = tan(PI * hz / rate).toFloat().coerceAtLeast(1e-4f)
                }
                val every = 1f + amount * amount * 18f * rate / 48_000f
                val levels = 2f.pow(11f - 7.5f * amount)
                hold += 1f
                if (hold >= every) {
                    hold -= every
                    held[0] = (inL * levels).roundToInt() / levels
                    held[1] = (inR * levels).roundToInt() / levels
                }
                val cL = svfLowPass(held[0], 0, 0.72f)
                val cR = svfLowPass(held[1], 1, 0.72f)
                val wet = (0.25f + 0.75f * amount).coerceIn(0f, 1f)
                l = inL * (1f - wet * 0.65f) + cL * wet
                r = inR * (1f - wet * 0.65f) + cR * wet
            }
            DjUnit.DRIVE -> {
                // Warm analog tube overdrive: asymmetric soft saturation + tone shaping + loudness matching
                val drive = 1f + 11f * amount * amount
                val makeup = 1f / (0.48f + 0.52f * drive.pow(0.68f))
                val satL = tanh(inL * drive + 0.16f * amount * inL * inL) * (makeup + 0.08f)
                val satR = tanh(inR * drive + 0.16f * amount * inR * inR) * (makeup + 0.08f)
                driveTone[0] += (satL - driveTone[0]) * driveLp
                driveTone[1] += (satR - driveTone[1]) * driveLp
                val warmL = driveTone[0] * 0.75f + satL * 0.25f
                val warmR = driveTone[1] * 0.75f + satR * 0.25f
                val wet = (0.3f + 0.7f * amount).coerceIn(0f, 1f)
                l = inL * (1f - wet) + warmL * wet
                r = inR * (1f - wet) + warmR * wet
            }
            DjUnit.SPIRAL -> spiral(inL, inR, length)
            DjUnit.NOISE -> {
                // Pioneer DJM Sound Color Stereo Sweep Noise with kick-pumping sidechain (NaN-proof!)
                val up = (beat / 16.0).mod(1.0)
                if (step) {
                    val hz = (280.0 * 32.0.pow(up)).coerceAtMost(rate * 0.4)
                    g = tan(PI * hz / rate).toFloat().coerceAtLeast(1e-4f)
                }
                seedL = seedL * 196_314_165 + 907_633_515
                seedR = seedR * 196_314_165 + 907_633_515
                val wL = seedL / 2.147_483_648e9f
                val wR = seedR / 2.147_483_648e9f
                // Blend slight pink tilt for fuller, less harsh club sweep noise
                pinkL = 0.65f * pinkL + 0.35f * wL
                pinkR = 0.65f * pinkR + 0.35f * wR
                val srcL = 0.55f * wL + 0.45f * pinkL
                val srcR = 0.55f * wR + 0.45f * pinkR
                val pump = (0.28 + 0.72 * beat.mod(1.0).pow(0.65)).toFloat()
                val norm = g.coerceAtLeast(1e-4f).pow(0.25f)
                val gain = amount * (0.48f + 0.14f * up.toFloat()) / norm * pump
                l = inL + svfBandPass(srcL, 0, 0.72f) * gain
                r = inR + svfBandPass(srcR, 1, 0.72f) * gain
            }
            DjUnit.DUB_ECHO -> dubEcho(inL, inR, length)
            DjUnit.FILTER_ROLL -> filterRoll(inL, inR, length, beat, step)
            DjUnit.MOBIUS -> mobius(inL, inR, beat, step)
            DjUnit.SPACE -> space(inL, inR, step)
        }
        l = inL + (l - inL) * on
        r = inR + (r - inR) * on
    }

    /** 0..1 and back, once for each whole number. */
    private fun wave(x: Double) = 0.5 - 0.5 * cos(2 * PI * x)

    private fun phase(x: Float, c: Int, coef: Float): Float {
        val z = stages[c]
        var y = tanh((x + back[c] * 0.62f * amount).toDouble()).toFloat()
        for (i in z.indices) {
            val out = coef * y + z[i]
            z[i] = y - coef * out
            y = out
        }
        back[c] = y
        return (x + y * amount * 0.92f) / (1f + 0.55f * amount)
    }

    /** SVF bandpass output. */
    private fun svfBandPass(x: Float, c: Int, damp: Float): Float {
        val hp = (x - (damp + g) * band[c] - low[c]) / (1f + g * (g + damp))
        val bp = g * hp + band[c]
        band[c] = g * hp + bp
        val lp = g * bp + low[c]
        low[c] = g * bp + lp
        return bp * damp
    }

    /** SVF low-pass output. */
    private fun svfLowPass(x: Float, c: Int, damp: Float): Float {
        val hp = (x - (damp + g) * band[c] - low[c]) / (1f + g * (g + damp))
        val bp = g * hp + band[c]
        band[c] = g * hp + bp
        val lp = g * bp + low[c]
        low[c] = g * bp + lp
        return lp
    }

    /** SVF high-pass output. */
    private fun svfHighPass(x: Float, c: Int, damp: Float): Float {
        val hp = (x - (damp + g) * band[c] - low[c]) / (1f + g * (g + damp))
        val bp = g * hp + band[c]
        band[c] = g * hp + bp
        val lp = g * bp + low[c]
        low[c] = g * bp + lp
        return hp
    }

    private fun wah(x: Float, c: Int): Float {
        val y = svfBandPass(x, c, 0.32f)
        return x * (1f - 0.72f * amount) + y * 2.25f * amount
    }

    /** Pioneer DJM-style tempo-synced stereo ping-pong pitch spiral with HPF feedback cleanup. */
    private fun spiral(inL: Float, inR: Float, length: Double) {
        val size = line[0].size
        val late = (length * 0.5 / 1000.0 * rate).coerceIn(rate * 0.08, size - rate * 0.08)
        val grain = rate * 0.048
        val shiftRate = 0.045 + 0.065 * amount
        turn = (turn + shiftRate / grain).mod(1.0)
        fun head(c: Int): Float {
            var sum = 0f
            for (h in 0..1) {
                val x = (turn + h * 0.5).mod(1.0)
                val at = (write - late - (1.0 - x) * grain).mod(size.toDouble())
                val i = floor(at).toInt() % size
                val part = (at - floor(at)).toFloat()
                val s = line[c][i] + (line[c][(i + 1) % size] - line[c][i]) * part
                val win = sin(PI * x).toFloat()
                sum += s * win * win
            }
            return sum
        }
        val a = head(0); val b = head(1)
        // High-pass the feedback path so low bass doesn't build up in the spiral
        dubHp[0] += (a - dubHp[0]) * dubHpAlpha
        dubHp[1] += (b - dubHp[1]) * dubHpAlpha
        val cleanA = a - dubHp[0]
        val cleanB = b - dubHp[1]
        val fb = 0.42f + 0.44f * amount
        line[0][write] = tanh((inL * 0.85f + cleanB * fb).toDouble()).toFloat()
        line[1][write] = tanh((inR * 0.85f + cleanA * fb).toDouble()).toFloat()
        write = (write + 1) % size
        val dry = 1f - 0.35f * amount
        l = inL * dry + cleanA * amount * 0.85f
        r = inR * dry + cleanB * amount * 0.85f
    }

    /** Pioneer DJM 3/4 dotted-beat stereo ping-pong Dub Echo with tape HPF/LPF feedback decay. */
    private fun dubEcho(inL: Float, inR: Float, length: Double) {
        val size = line[0].size
        val delaySamples = ((length * 0.75 / 1000.0) * rate).toInt().coerceIn(512, size - 2)
        val readIdx = (write - delaySamples + size) % size
        val dL = line[0][readIdx]
        val dR = line[1][readIdx]
        dubLp[0] += (dL - dubLp[0]) * dubLpAlpha
        dubLp[1] += (dR - dubLp[1]) * dubLpAlpha
        dubHp[0] += (dubLp[0] - dubHp[0]) * dubHpAlpha
        dubHp[1] += (dubLp[1] - dubHp[1]) * dubHpAlpha
        val shapedL = dubLp[0] - dubHp[0]
        val shapedR = dubLp[1] - dubHp[1]
        val fb = (0.34f + 0.48f * amount).coerceAtMost(0.82f)
        line[0][write] = tanh((inL + shapedR * fb).toDouble()).toFloat()
        line[1][write] = tanh((inR + shapedL * fb).toDouble()).toFloat()
        write = (write + 1) % size
        val wet = 0.78f * amount
        l = inL + shapedL * wet
        r = inR + shapedR * wet
    }

    /** VirtualDJ Filter Roll: tempo-synced stutter loop + rising resonant high-pass sweep. */
    private fun filterRoll(inL: Float, inR: Float, length: Double, beat: Double, step: Boolean) {
        val size = line[0].size
        line[0][write] = inL
        line[1][write] = inR
        // Division tightens with amount: 1/2 beat -> 1/4 beat -> 1/8 beat -> 1/16 beat
        val bucket = when { amount < 0.30f -> 0; amount < 0.60f -> 1; amount < 0.85f -> 2; else -> 3 }
        val div = when (bucket) { 0 -> 0.5; 1 -> 0.25; 2 -> 0.125; else -> 0.0625 }
        val targetLen = ((length * div / 1000.0) * rate).toInt().coerceIn(256, size / 2)
        if (rollLen == 0 || bucket != rollBucket) {
            rollBucket = bucket
            rollLen = targetLen
            rollStart = (write - rollLen + size) % size
            rollPos = 0
        }
        val idx = (rollStart + rollPos) % size
        var sL = line[0][idx]
        var sR = line[1][idx]
        // 3ms micro-crossfade at loop seam so stutter rolls never click
        val seam = (rate / 333).coerceIn(16, rollLen / 4)
        if (rollPos < seam) {
            val w = rollPos.toFloat() / seam
            val prev = (rollStart + rollLen - seam + rollPos) % size
            sL = sL * w + line[0][prev] * (1f - w)
            sR = sR * w + line[1][prev] * (1f - w)
        }
        rollPos = (rollPos + 1) % rollLen
        write = (write + 1) % size
        if (step) {
            val hz = (120.0 * (1_250.0 / 120.0).pow(amount.toDouble())).coerceAtMost(rate * 0.4)
            g = tan(PI * hz / rate).toFloat().coerceAtLeast(1e-4f)
        }
        val hpL = svfHighPass(sL, 0, 0.62f)
        val hpR = svfHighPass(sR, 1, 0.62f)
        val wet = (0.25f + 0.55f * amount).coerceIn(0f, 0.80f)
        l = inL * (1f - wet) + hpL * wet
        r = inR * (1f - wet) + hpR * wet
    }

    /** Pioneer DJM-900NXS2 Mobius Shepard Riser: endless rising harmonic saw illusion synced to BPM. */
    private fun mobius(inL: Float, inR: Float, beat: Double, step: Boolean) {
        val cycle = (beat / 16.0).mod(1.0)
        if (step) {
            val hz = (420.0 * 14.0.pow(cycle)).coerceAtMost(rate * 0.4)
            g = tan(PI * hz / rate).toFloat().coerceAtLeast(1e-4f)
        }
        var sumL = 0f; var sumR = 0f
        for (v in 0..2) {
            val pos = (cycle + v / 3.0).mod(1.0)
            val hz = 110.0 * 8.0.pow(pos) // 3-octave Shepard span
            val win = sin(PI * pos).toFloat()
            val envV = win * win
            mobiusPhase[v] = (mobiusPhase[v] + hz / rate).mod(1.0)
            val sawL = (2.0 * mobiusPhase[v] - 1.0).toFloat()
            val sawR = (2.0 * ((mobiusPhase[v] + 0.08 * (v + 1)).mod(1.0)) - 1.0).toFloat()
            sumL += sawL * envV
            sumR += sawR * envV
        }
        val pump = (0.32 + 0.68 * beat.mod(1.0).pow(0.7)).toFloat()
        val fL = svfBandPass(sumL * 0.35f, 0, 0.85f)
        val fR = svfBandPass(sumR * 0.35f, 1, 0.85f)
        val mix = amount * 0.55f * pump
        l = inL * (1f - amount * 0.25f) + fL * mix
        r = inR * (1f - amount * 0.25f) + fR * mix
    }

    /** Pioneer DJM Space / Club Washout: diffused stereo hall reverb + rising HPF transition dissolve. */
    private fun space(inL: Float, inR: Float, step: Boolean) {
        if (step) {
            val hz = (90.0 * (900.0 / 90.0).pow(amount.toDouble())).coerceAtMost(rate * 0.4)
            g = tan(PI * hz / rate).toFloat().coerceAtLeast(1e-4f)
        }
        val fb = 0.60f + 0.28f * amount
        val a = spaceA[sIdxA]; val b = spaceB[sIdxB]
        val c = spaceC[sIdxC]; val d = spaceD[sIdxD]
        // Hadamard-style orthogonal stereo diffusion matrix
        val m1 = 0.5f * (a + b + c + d)
        val m2 = 0.5f * (a - b + c - d)
        val m3 = 0.5f * (a + b - c - d)
        val m4 = 0.5f * (a - b - c + d)
        spaceDampL += (m1 - spaceDampL) * 0.35f
        spaceDampR += (m2 - spaceDampR) * 0.35f
        val hpL = svfHighPass(inL, 0, 0.85f)
        val hpR = svfHighPass(inR, 1, 0.85f)
        spaceA[sIdxA] = (hpL * 0.42f + spaceDampL * fb).coerceIn(-1.2f, 1.2f)
        spaceB[sIdxB] = (hpR * 0.42f + spaceDampR * fb).coerceIn(-1.2f, 1.2f)
        spaceC[sIdxC] = (hpL * 0.30f + m3 * fb).coerceIn(-1.2f, 1.2f)
        spaceD[sIdxD] = (hpR * 0.30f + m4 * fb).coerceIn(-1.2f, 1.2f)
        if (++sIdxA == spaceA.size) sIdxA = 0
        if (++sIdxB == spaceB.size) sIdxB = 0
        if (++sIdxC == spaceC.size) sIdxC = 0
        if (++sIdxD == spaceD.size) sIdxD = 0
        val dry = 1f - 0.38f * amount
        val wet = 0.85f * amount
        l = inL * dry + (m1 + m3) * 0.5f * wet
        r = inR * dry + (m2 + m4) * 0.5f * wet
    }

    private companion object {
        const val STAGES = 12
        /** Sixteenths of a bar in which the song is heard. */
        val GRIDS = listOf("x.x.x.x.x.x.xxxx", "x..x..x.x..x..x.", "xx.xx.x.xx.xx.xx", "x.xxx.x.x.xxx.xx", "x..xx.x..xx.xxxx")
    }
}

/**
 * Zero-allocation real-time 3-band DJ Stem Isolator (Vocals / Drums / Music).
 * Splits stereo audio into:
 * - **Drums/Bass:** sub-bass (< 240 Hz) + high-frequency transient shimmer (> 5.5 kHz)
 * - **Vocals:** center-panned mid-band (240 Hz – 5.5 kHz) via Mid/Side separation
 * - **Music/Harmony:** stereo side energy + residual harmonic bed in the mid-band
 * When all three stem gains are unity (1.0), bypassed with exact dry passthrough.
 */
class StemIsolator(sampleRate: Int) {
    private val lowA = (1.0 - exp(-2.0 * PI * 240.0 / sampleRate)).toFloat()
    private val highA = (1.0 - exp(-2.0 * PI * 5_500.0 / sampleRate)).toFloat()
    // 35 ms smooth ramp (~40-50 ms settle) so vocal/drum/music stem changes never click or pop.
    private val smoothA = (1.0 - exp(-1.0 / (0.035 * sampleRate))).toFloat()

    // 2nd-order cascaded one-pole states (zero heap allocations)
    private var lp1L = 0f; private var lp2L = 0f
    private var lp1R = 0f; private var lp2R = 0f
    private var hp1L = 0f; private var hp2L = 0f
    private var hp1R = 0f; private var hp2R = 0f

    private var curVocal = 1f
    private var curDrum = 1f
    private var curMusic = 1f

    var l = 0f
        private set
    var r = 0f
        private set

    fun isIdle(vocal: Float, drum: Float, music: Float): Boolean =
        vocal >= 0.99f && drum >= 0.99f && music >= 0.99f &&
            curVocal >= 0.99f && curDrum >= 0.99f && curMusic >= 0.99f

    fun reset() {
        lp1L = 0f; lp2L = 0f; lp1R = 0f; lp2R = 0f
        hp1L = 0f; hp2L = 0f; hp1R = 0f; hp2R = 0f
        curVocal = 1f; curDrum = 1f; curMusic = 1f
        l = 0f; r = 0f
    }

    fun next(inL: Float, inR: Float, vocal: Float, drum: Float, music: Float) {
        curVocal += (vocal.coerceIn(0f, 1.25f) - curVocal) * smoothA
        curDrum += (drum.coerceIn(0f, 1.25f) - curDrum) * smoothA
        curMusic += (music.coerceIn(0f, 1.25f) - curMusic) * smoothA
        if (curVocal in 0.995f..1.005f && curDrum in 0.995f..1.005f && curMusic in 0.995f..1.005f) {
            l = inL; r = inR
            return
        }
        // Low band (< 240 Hz): kick & bassline
        lp1L += (inL - lp1L) * lowA; lp2L += (lp1L - lp2L) * lowA
        lp1R += (inR - lp1R) * lowA; lp2R += (lp1R - lp2R) * lowA
        // High band (> 5.5 kHz): hi-hats & crisp percussion
        hp1L += (inL - hp1L) * highA; hp2L += (hp1L - hp2L) * highA
        hp1R += (inR - hp1R) * highA; hp2R += (hp1R - hp2R) * highA
        val hiL = inL - hp2L
        val hiR = inR - hp2R
        // Mid band (240 Hz .. 5.5 kHz): vocals (center) + instruments (stereo sides)
        val midL = hp2L - lp2L
        val midR = hp2R - lp2R
        val center = 0.5f * (midL + midR)
        val side = 0.5f * (midL - midR)
        // Blend center vocal vs stereo music + drums (low + hi percussion)
        val vocalPart = center * 0.82f * curVocal
        val musicCenter = center * 0.18f * curMusic
        val musicSide = side * curMusic
        val drumL = (lp2L + hiL) * curDrum
        val drumR = (lp2R + hiR) * curDrum
        l = drumL + vocalPart + musicCenter + musicSide
        r = drumR + vocalPart + musicCenter - musicSide
    }
}
