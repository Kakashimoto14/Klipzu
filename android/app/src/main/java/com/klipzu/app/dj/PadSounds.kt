package com.klipzu.app.dj

import com.klipzu.app.audio.Biquad
import com.klipzu.app.dj.PartySfxBoard.Companion.SAMPLE_RATE
import com.klipzu.app.dj.PartySfxBoard.Pad
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sin
import kotlin.random.Random

/** Makes the sounds of the pads. All of them are calculated here, so none is a recording that belongs to someone. */
internal object PadSounds {
    fun make(pad: Pad): ShortArray = when (pad) {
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
        Pad.CHEER -> crowd()
        Pad.DRUM_ROLL -> buildPcm(1.60) { t, _ ->
            // Faster and louder, then one last hit.
            if (t < 1.25) {
                val every = 0.062 - 0.02 * t / 1.25
                val since = t % every
                (noise() * 0.7 + sin(2.0 * PI * 190.0 * since) * 0.5) * exp(-45.0 * since) * (0.3 + 0.5 * t / 1.25)
            } else (noise() * 0.6 + sin(2.0 * PI * 110.0 * (t - 1.25)) * 0.6) * exp(-9.0 * (t - 1.25))
        }
        Pad.TRUCK_HORN -> buildPcm(0.95) { t, _ ->
            // Two short toots and a longer one.
            val env = max(toot(t, 0.0, 0.16), max(toot(t, 0.22, 0.16), toot(t, 0.46, 0.45)))
            (saw(277.2 * t) * 0.3 + saw(349.2 * t) * 0.3 + saw(415.3 * t) * 0.25) * env * 0.95
        }
        Pad.IMPACT -> buildPcm(1.80) { t, _ ->
            val f = 38.0 + 60.0 * exp(-14.0 * t)
            sin(2.0 * PI * f * t) * exp(-2.6 * t) * 0.75 + noise() * 0.35 * exp(-7.0 * t)
        }
        Pad.TROMBONE -> {
            // Four sinking notes, the last one long and wobbling.
            fun note(t: Double) = (t / 0.42).toInt().coerceAtMost(3)
            val base = doubleArrayOf(293.7, 277.2, 261.6, 246.9)
            val cycles = turns(2.60) { t -> val i = note(t); val at = t - i * 0.42; base[i] * if (i == 3) 1 + 0.03 * sin(2.0 * PI * 5.5 * at) - 0.08 * at else 1 - 0.05 * at }
            cycles.shaped { t, x ->
                val i = note(t); val at = t - i * 0.42
                brass(x) * (at / 0.03).coerceAtMost(1.0) * (if (i == 3) exp(-1.6 * at) else ((0.40 - at) / 0.06).coerceIn(0.0, 1.0)) * 0.8
            }
        }
        Pad.RIMSHOT -> buildPcm(1.40) { t, _ ->
            fun tom(from: Double, hz: Double) = if (t < from) 0.0 else sin(2.0 * PI * hz * (t - from)) * exp(-16.0 * (t - from)) + noise() * 0.25 * exp(-60.0 * (t - from))
            val cymbal = if (t < 0.52) 0.0 else (noise() * 0.55 + sin(2.0 * PI * 5_230.0 * t) * 0.1 + sin(2.0 * PI * 7_410.0 * t) * 0.1) * exp(-5.0 * (t - 0.52))
            (tom(0.0, 210.0) + tom(0.17, 150.0) + tom(0.52, 90.0) + cymbal) * 0.62
        }
        Pad.BOING -> sweep(0.75) { t -> 190.0 + 170.0 * abs(sin(2.0 * PI * (7.0 - 3.0 * t) * t)) + 160.0 * t }.shaped { t, x -> x * exp(-3.2 * t) * 0.9 }
        Pad.CRICKETS -> buildPcm(2.20) { t, _ ->
            // Three chirps, a pause, three chirps.
            val chirp = t % 0.75
            val on = chirp < 0.36 && chirp % 0.12 < 0.07
            if (on) sin(2.0 * PI * 4_300.0 * t) * sin(PI * (chirp % 0.12) / 0.07) * (0.6 + 0.4 * sin(2.0 * PI * 55.0 * t)) * 0.5 else 0.0
        }
        Pad.BUZZER -> buildPcm(0.90) { t, dur -> (square(116.0 * t) * 0.4 + square(123.0 * t) * 0.35) * (t / 0.01).coerceAtMost(1.0) * ((dur - t) / 0.05).coerceIn(0.0, 1.0) }
        Pad.DING -> buildPcm(1.20) { t, _ -> bell(1_318.5, t) * 0.5 + if (t > 0.13) bell(1_760.0, t - 0.13) * 0.55 else 0.0 }
        Pad.QUACK -> buildPcm(0.75) { t, _ ->
            val at = if (t < 0.36) t else t - 0.36
            val f = 330.0 - 260.0 * at
            // Through the nose: a buzz with the middle pushed up.
            val buzz = saw(f * at) * 0.5 + sin(2.0 * PI * 1_150.0 * at) * abs(saw(f * at)) * 0.7
            buzz * (at / 0.015).coerceAtMost(1.0) * ((0.24 - at) / 0.08).coerceIn(0.0, 1.0) * 0.85
        }
        Pad.FART -> sweep(0.80) { t -> 95.0 - 45.0 * t + 14.0 * sin(2.0 * PI * 11.0 * t) }.shaped { t, x ->
            (if (x > 0.2) 1.0 else -0.35) * (0.7 + 0.3 * noise()) * (t / 0.02).coerceAtMost(1.0) * ((0.78 - t) / 0.2).coerceIn(0.0, 1.0) * 0.7
        }
        Pad.MEME_BOOM -> buildPcm(2.20) { t, _ ->
            // Deep and dull, as if from the next room, and it hangs in the air.
            val f = 44.0 + 75.0 * exp(-20.0 * t)
            val body = sin(2.0 * PI * f * t) + 0.45 * sin(4.0 * PI * f * t) + 0.2 * sin(6.0 * PI * f * t)
            body * (exp(-3.2 * t) * 0.62) + noise() * 0.2 * exp(-35.0 * t)
        }
        Pad.SUSPENSE -> buildPcm(2.60) { t, _ ->
            fun note(from: Double, hz: Double, long: Double) = if (t < from) 0.0 else (brass(hz * t) * 0.55 + brass(hz * 1.4142 * t) * 0.35 + brass(hz / 2 * t) * 0.4) * ((t - from) / 0.02).coerceAtMost(1.0) * exp(-(t - from) / long)
            (note(0.0, 196.0, 0.16) + note(0.38, 185.0, 0.16) + note(0.80, 146.8, 0.75)) * 0.72
        }
        Pad.TRIPLE_HORN -> buildPcm(1.15) { t, _ ->
            val env = max(toot(t, 0.0, 0.13), max(toot(t, 0.17, 0.13), toot(t, 0.34, 0.75)))
            (saw(440.0 * t) * 0.34 + saw(554.37 * t) * 0.28 + saw(659.25 * t) * 0.22 + saw(885.0 * t) * 0.16) * env * 0.85
        }
        Pad.COWBELL -> buildPcm(1.10) { t, _ ->
            // A short run, the way phonk uses it.
            val notes = doubleArrayOf(1.0, 1.0, 1.189, 1.0, 0.8909, 0.8409)
            val i = (t / 0.15).toInt().coerceAtMost(notes.lastIndex)
            val at = t - i * 0.15
            (square(587.0 * notes[i] * t) + square(845.0 * notes[i] * t)) * 0.3 * exp(-11.0 * at)
        }
        Pad.LEVEL_UP -> buildPcm(0.95) { t, _ ->
            val notes = doubleArrayOf(523.3, 659.3, 784.0, 1_046.5)
            val i = (t / 0.09).toInt().coerceAtMost(3)
            square(notes[i] * t) * 0.35 * if (i < 3) 1.0 else exp(-5.0 * (t - 0.27))
        }
        Pad.SLIDE -> sweep(1.00) { t -> 1_500.0 * exp(-1.7 * t) + 25.0 * sin(2.0 * PI * 7.0 * t) }.shaped { t, x -> x * (t / 0.02).coerceAtMost(1.0) * ((1.0 - t) / 0.15).coerceIn(0.0, 1.0) * 0.6 }
        Pad.GLITCH -> buildPcm(0.55) { t, dur ->
            val i = (t / 0.055).toInt()
            val f = doubleArrayOf(220.0, 1_760.0, 440.0, 90.0, 2_640.0, 330.0, 110.0, 3_100.0, 550.0, 70.0)[i % 10]
            (if (i % 3 == 2) noise() * 0.35 else square(f * t) * 0.4) * ((dur - t) / 0.02).coerceIn(0.0, 1.0)
        }
        Pad.HEARTBEAT -> buildPcm(1.70) { t, _ ->
            fun beat(from: Double, loud: Double) = if (t < from) 0.0 else sin(2.0 * PI * (42.0 + 40.0 * exp(-30.0 * (t - from))) * (t - from)) * exp(-14.0 * (t - from)) * loud
            beat(0.0, 0.95) + beat(0.22, 0.7) + beat(0.85, 0.95) + beat(1.07, 0.7)
        }
    }

    /** A closed hi-hat, for the DJ's own drums. */
    fun hat(): FloatArray {
        var last = 0.0
        return FloatArray(SAMPLE_RATE / 14) { i ->
            val x = noise()
            val high = x - last
            last = x
            (high * 0.5 * exp(-55.0 * i / SAMPLE_RATE)).toFloat()
        }
    }

    /** Many people at once: noise through the shape of an "aah", swelling and dying away. */
    private fun crowd(): ShortArray {
        val low = Biquad(1).apply { coefs = DjDsp.highPass(500.0, 0.7, SAMPLE_RATE) }
        val top = Biquad(1).apply { coefs = DjDsp.lowPass(2_600.0, 0.9, SAMPLE_RATE) }
        val aah = Biquad(1).apply { coefs = Biquad.peaking(1_050.0, 1.6, 12.0, SAMPLE_RATE) }
        return buildPcm(2.40) { t, dur ->
            val swell = (t / 0.25).coerceAtMost(1.0) * ((dur - t) / 1.2).coerceIn(0.0, 1.0)
            val whistle = if (t in 0.5..0.95) sin(2.0 * PI * (2_100.0 + 900.0 * sin(PI * (t - 0.5) / 0.45)) * t) * 0.05 else 0.0
            (aah.step(top.step(low.step(noise(), 0), 0), 0) * 0.42 * (0.85 + 0.15 * sin(2.0 * PI * 6.0 * t)) + whistle) * swell
        }
    }

    /** How often a tone whose pitch follows [hz] has gone round. Counted along, so the pitch has no jumps. */
    private fun turns(seconds: Double, hz: (Double) -> Double): DoubleArray {
        var phase = 0.0
        return DoubleArray((SAMPLE_RATE * seconds).toInt()) { i -> phase += hz(i.toDouble() / SAMPLE_RATE) / SAMPLE_RATE; phase }
    }

    private fun sweep(seconds: Double, hz: (Double) -> Double): DoubleArray = turns(seconds, hz).also { v -> for (i in v.indices) v[i] = sin(2.0 * PI * v[i]) }

    private fun DoubleArray.shaped(by: (t: Double, x: Double) -> Double): ShortArray =
        buildPcm(size.toDouble() / SAMPLE_RATE) { t, _ -> by(t, this[(t * SAMPLE_RATE + 0.5).toInt().coerceAtMost(lastIndex)]) }

    private fun toot(t: Double, from: Double, long: Double) = if (t < from || t > from + long) 0.0 else ((t - from) / 0.012).coerceAtMost(1.0) * ((from + long - t) / 0.05).coerceIn(0.0, 1.0)

    private fun brass(cycles: Double) = (1..6).sumOf { sin(2.0 * PI * cycles * it) / (it * 0.8 + 0.4) } * 0.45

    private fun bell(hz: Double, t: Double) = sin(2.0 * PI * hz * t) * exp(-4.0 * t) + 0.35 * sin(2.0 * PI * hz * 2.76 * t) * exp(-8.0 * t)

    private fun square(cycles: Double) = if (cycles - floor(cycles) < 0.5) 1.0 else -1.0

    private fun noise() = Random.nextDouble() * 2 - 1

    private fun saw(cycles: Double): Double = 2.0 * (cycles - floor(cycles + 0.5))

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
}
