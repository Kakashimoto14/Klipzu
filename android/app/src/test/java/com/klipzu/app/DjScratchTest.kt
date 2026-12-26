package com.klipzu.app

import com.klipzu.app.dj.DjBrain
import com.klipzu.app.dj.DjDsp
import com.klipzu.app.dj.DjEnergy
import com.klipzu.app.dj.DjFxParams
import com.klipzu.app.dj.DjHand
import com.klipzu.app.dj.DjNeedle
import com.klipzu.app.dj.DjScratch
import com.klipzu.app.dj.DjStyle
import com.klipzu.app.dj.DjUnit
import com.klipzu.app.dj.DjVinyl
import com.klipzu.app.dj.Mix
import com.klipzu.app.dj.SongParts
import com.klipzu.app.dj.Trick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** Scratching, the DJ's effects, and how much the DJ dares. */
class DjScratchTest {
    private val rate = 48_000
    private fun tone(n: Int, hz: Double) = FloatArray(n) { (0.5 * sin(2 * PI * hz * it / rate)).toFloat() }
    private fun rms(x: FloatArray, from: Int = 0, to: Int = x.size): Double { var s = 0.0; for (i in from until to) s += x[i] * x[i]; return sqrt(s / (to - from)) }

    @Test fun aFastRecordDoesntHiss() {
        fun at(hz: Double, speed: Double): Double {
            val x = tone(rate, hz)
            return rms(FloatArray(4_000) { DjNeedle.read(x, x.size, 1, 0, 20_000 + it * speed, speed, 0, x.size - 1L) })
        }
        assertEquals("nothing is lost at normal speed", 0.354, at(10_000.0, 1.0), 0.01)
        assertEquals("three times as fast, still clear", 0.354, at(1_000.0, 3.0), 0.01)
        assertTrue("what would be too high to play is gone, not folded back", at(12_000.0, 3.0) < 0.005)
        assertEquals("backwards too", 0.354, at(1_000.0, -2.0), 0.01)
    }

    @Test fun scratchesFitTheBeatAndStayOnTheRecord() {
        for (bar in DjScratch.CALLS + DjScratch.ANSWERS) {
            assertEquals("four beats", 4f, bar.map { it.beats }.sum(), 1e-4f)
            assertEquals("back where it began", 0f, bar.last().to, 0f)
        }
        for (seed in 0..20) for (beat in listOf(340f, 500f, 750f)) {
            val solo = DjScratch.solo(beat, 550f, Random(seed))
            assertEquals(8 * beat, solo.ms, 0.1f)
            var last = 0.0
            for (t in 0..solo.ms.toInt()) solo.placeAt(t.toDouble()).let {
                assertTrue("on the sound", it in 0.0..550.0)
                assertTrue("no faster than an arm: ${it - last}", abs(it - last) < 7.0)
                last = it
            }
            val song = DjScratch.song(beat, Random(seed))
            for (t in 0..song.ms.toInt() step 5) assertTrue("never ahead of the song", song.placeAt(t.toDouble()) <= t)
        }
        for (order in DjHand.JUGGLES) {
            val hand = DjHand.juggle(500f, order)
            assertEquals(4_000f, hand.ms, 0f)
            for (t in 0..4_000 step 5) assertTrue(hand.placeAt(t.toDouble()) <= t)
        }
    }

    /** A whole trick through the record: no clicks, and the song is back in time afterwards. */
    @Test fun theSongComesBackInTimeAfterEveryMove() {
        val hands = listOf(DjHand.stop(1_000f), DjHand.reverse(1_000f), DjHand.juggle(410f, DjHand.JUGGLES[0]), DjScratch.song(500f, Random(3)))
        for ((n, hand) in hands.withIndex()) {
            val song = tone(rate * 12, 300.0)
            val out = song.copyOf()
            val v = DjVinyl(rate, 1)
            val from = rate * 6
            v.remember(out.copyOf(from), from)
            v.play(hand)
            for (i in from until out.size step 480) { val p = out.copyOfRange(i, i + 480); v.process(p, 480); p.copyInto(out, i) }
            val end = from + (hand.ms * rate / 1000).toInt()
            assertTrue("$n does something", (from until end).maxOf { abs(out[it] - song[it]) } > 0.3f)
            assertTrue("$n doesn't click", (from until out.size).maxOf { abs(out[it] - out[it - 1]) } < 0.16f)
            assertFalse(v.busy())
            assertEquals("$n", 0f, (end + 480 until out.size).maxOf { abs(out[it] - song[it]) }, 1e-6f)
        }
    }

    @Test fun everyEffectIsHeardAndSafe() {
        val beat = 500f
        for (unit in DjUnit.entries) for (amount in listOf(0f, 0.6f, 1f)) {
            val x = FloatArray(rate * 4) { (0.45 * sin(2 * PI * 220 * (it / 2) / rate) + 0.3 * sin(2 * PI * 1_900 * (it / 2) / rate)).toFloat() }
            val dry = x.copyOf()
            val dsp = DjDsp(rate, 2)
            var at = 0
            while (at < rate * 2) {
                val p = x.copyOfRange(at * 2, (at + 480) * 2)
                dsp.process(p, 480, DjFxParams(unit = unit, unitAmount = amount, beat = beat), null, at * 1000.0 / rate)
                p.copyInto(x, at * 2)
                at += 480
            }
            assertTrue("$unit stays in bounds", x.all { it.isFinite() && abs(it) <= 1f })
            val change = rms(FloatArray(x.size) { x[it] - dry[it] }, rate)
            if (amount > 0f) assertTrue("$unit at $amount: $change", change > 0.02)
            val loud = rms(x, rate) / rms(dry, rate)
            assertTrue("$unit at $amount is $loud times as loud", loud in 0.4..1.45)
        }
    }

    @Test fun theCutIsOnTheBeat() {
        val x = FloatArray(rate) { 0.5f }
        val dsp = DjDsp(rate, 1)
        // From 10 s of the song, with beats of half a second.
        for (i in 0 until rate step 480) { val p = x.copyOfRange(i, i + 480); dsp.process(p, 480, DjFxParams(unit = DjUnit.CUT, unitAmount = 0.2f, beat = 500f), null, 10_000.0 + i / 48.0); p.copyInto(x, i) }
        fun ms(at: Int) = abs(x[at * 48])
        assertTrue("on", ms(520) > 0.4f && ms(620) > 0.4f)
        assertTrue("off", ms(660) < 0.02f && ms(740) < 0.02f)
        assertTrue("on again halfway", ms(770) > 0.4f)
    }

    @Test fun theFilterOpensWithoutClicks() {
        val x = tone(rate, 120.0)
        val dsp = DjDsp(rate, 1)
        for (i in 0 until rate step 480) {
            val p = x.copyOfRange(i, i + 480)
            // There, over the middle, and off again.
            dsp.process(p, 480, DjFxParams(filterSweep = when { i < 12_000 -> 0f; i < 24_000 -> 0.6f; i < 36_000 -> -0.5f; else -> 0f }))
            p.copyInto(x, i)
        }
        assertTrue("the bass is gone", rms(x, 18_000, 23_000) < 0.01)
        assertTrue("and back", rms(x, 42_000) > 0.3)
        assertTrue("${(1 until x.size).maxOf { abs(x[it] - x[it - 1]) }}", (1 until x.size).maxOf { abs(x[it] - x[it - 1]) } < 0.04f)
    }

    @Test fun anAggressiveDjDoesMoreAndASmoothOneLess() {
        val full = SongParts.Phrase(0.9f, 0.9f, true)
        val parts = SongParts(0f, 500f, 0, List(40) { full })
        fun play(energy: DjEnergy, style: DjStyle): List<Trick> {
            val brain = DjBrain(Random(5)).also { it.energy = energy }
            return (0 until 39).flatMap { listOfNotNull(brain.fill(parts, it, style), brain.idea(parts, it, style, it * 16_000L, true)?.trick) }
        }
        val counts = DjEnergy.entries.map { play(it, DjStyle.HIP_HOP).size }
        assertTrue("$counts", counts[0] < counts[1] && counts[1] * 2 < counts[2])
        val wild = play(DjEnergy.AGGRESSIVE, DjStyle.HIP_HOP).toSet()
        assertTrue("$wild", wild.containsAll(listOf(Trick.CUTS, Trick.SCRATCH, Trick.JUGGLE)))
        assertTrue("calm music stays calm", play(DjEnergy.AGGRESSIVE, DjStyle.JAZZ).isEmpty())
        val brain = DjBrain(Random(1)).also { it.energy = DjEnergy.SMOOTH }
        assertTrue((0..50).none { brain.mix(DjStyle.HIP_HOP, DjStyle.HIP_HOP, true, true) in listOf(Mix.SCRATCH, Mix.SLAM, Mix.CHOP) })
        brain.energy = DjEnergy.AGGRESSIVE
        assertTrue((0..50).any { brain.mix(DjStyle.HOUSE, DjStyle.HOUSE, true, true) == Mix.SCRATCH })
        assertTrue((0..50).all { brain.mix(DjStyle.JAZZ, DjStyle.HIP_HOP, true, true) in listOf(Mix.FILTER, Mix.BLEND, Mix.LOOP) })
    }

    @Test fun theDjsOwnSoundsAreThereAndNameTheirMakers() {
        val dir = java.io.File("src/main/assets/dj")
        val sources = java.io.File(dir, "SOURCES.txt").readText()
        for (name in listOf("cut_yeah", "cut_ahh", "kick", "clap", "hat")) {
            assertTrue(name, java.io.File(dir, "$name.ogg").length() > 1_000)
            assertTrue(name, Regex("(?m)^$name.ogg  by .+  https://freesound.org/").containsMatchIn(sources))
        }
    }
}
