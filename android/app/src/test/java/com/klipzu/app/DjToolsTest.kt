package com.klipzu.app

import com.klipzu.app.dj.DjDsp
import com.klipzu.app.dj.DjFxParams
import com.klipzu.app.dj.DjKey
import com.klipzu.app.dj.DjMath
import com.klipzu.app.dj.DjPresets
import com.klipzu.app.dj.DjVinyl
import com.klipzu.app.dj.KeyFinder
import com.klipzu.app.dj.TrackAnalyzer
import com.klipzu.app.dj.TrackInfo
import com.klipzu.app.dj.TrackStore
import java.io.DataOutputStream
import java.io.File
import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DjToolsTest {
    private val rate = 44_100

    // ---- Keys ----

    @Test fun keysHaveTheNamesDjsUse() {
        assertEquals("8B", DjKey.name(0))
        assertEquals("8A", DjKey.name(12 + 9))
        assertEquals("9B", DjKey.name(7))
        assertEquals("5A", DjKey.name(12))
        assertEquals("", DjKey.name(DjKey.UNKNOWN))
        assertEquals(24, (0..23).map(DjKey::name).toSet().size)
        assertTrue(DjKey.fit(0, 12 + 9))
        assertTrue(DjKey.fit(0, 7) && DjKey.fit(5, 0))
        assertFalse(DjKey.fit(0, 1) || DjKey.fit(0, DjKey.UNKNOWN))
        assertEquals(1, DjKey.shifted(11, 2))
        assertEquals(12 + 11, DjKey.shifted(12, -1))
    }

    /** Chords with overtones, a bass and drums. */
    private fun song(chords: List<IntArray>, seconds: Int = 24): FloatArray {
        val noise = java.util.Random(4)
        return FloatArray(rate * seconds) { i ->
            val t = i / rate.toDouble()
            val chord = chords[(t / 2).toInt() % chords.size]
            var s = 0.0
            for (n in chord) for (h in 1..4) s += sin(2 * PI * 440 * 2.0.pow((n - 69) / 12.0) * h * t) / h * 0.06
            s += sin(2 * PI * 440 * 2.0.pow((chord[0] - 24 - 69) / 12.0) * t) * 0.2
            val beat = t % 0.5
            s += sin(2 * PI * 55 * beat) * exp(-beat * 14) * 0.4 + noise.nextGaussian() * 0.12 * exp(-((t + 0.25) % 0.5) * 40)
            s.toFloat()
        }
    }

    private fun keyOf(song: FloatArray) = DjKey.name(KeyFinder(rate).also { f -> song.forEach(f::feed) }.key())

    @Test fun findsTheKeyOfASong() {
        val c = intArrayOf(60, 64, 67); val g = intArrayOf(55, 59, 62); val am = intArrayOf(57, 60, 64); val f = intArrayOf(53, 57, 60)
        assertEquals("8B", keyOf(song(listOf(c, f, g, c))))
        // The same song three half steps up.
        assertEquals("5B", keyOf(song(listOf(c, f, g, c).map { x -> IntArray(3) { x[it] + 3 } })))
        assertEquals("8A", keyOf(song(listOf(am, intArrayOf(62, 65, 69), intArrayOf(64, 67, 71), am))))
        assertEquals("", keyOf(FloatArray(rate * 10)))
    }

    @Test fun loudAndQuietSongsAreEvenedOut() {
        val s = song(listOf(intArrayOf(60, 64, 67)), 16)
        fun trim(by: Float) = TrackAnalyzer(rate).also { a -> a.feed(FloatArray(s.size) { s[it] * by }) }.finish().trim
        assertEquals(6f, trim(1f) - trim(2f), 0.3f)
        assertEquals(0f, TrackAnalyzer(rate).finish().trim, 0f)
    }

    /** Songs you already prepared keep their cue points after the update, and are listened to again. */
    @Test fun oldFilesKeepTheirCuePoints() {
        val dir = Files.createTempDirectory("dj").toFile()
        val store = TrackStore(dir)
        store.save("song", TrackStore.Saved(TrackInfo(128f, 12f, byteArrayOf(1), byteArrayOf(2), 5, -9f), listOf(null, 1500L, null, null)))
        store.load("song")!!.info!!.let { assertEquals(5, it.key); assertEquals(-9f, it.loudness, 0f) }
        // Version 1 is the same up to the new fields at the end.
        val file = dir.listFiles()!!.single()
        val bytes = file.readBytes()
        bytes[3] = 1
        File(file.path).outputStream().use { DataOutputStream(it).write(bytes) }
        val old = store.load("song")!!
        assertEquals(1500L, old.cues[1])
        assertNull(old.info)
    }

    // ---- A hand on the record ----

    private fun tone(n: Int, from: Int = 0, hz: Double = 440.0) = FloatArray(n) { (0.5 * sin(2 * PI * hz * (it + from) / rate)).toFloat() }
    private fun rms(x: FloatArray, from: Int = 0, to: Int = x.size): Double { var s = 0.0; for (i in from until to) s += x[i] * x[i]; return sqrt(s / (to - from)) }
    private fun crossings(x: FloatArray) = (1 until x.size).count { x[it - 1] < 0 && x[it] >= 0 }

    /** Runs [seconds] of a tone through the record in small pieces, as the player does. */
    private fun play(v: DjVinyl, from: Int, seconds: Double, each: (Int) -> Unit = {}): FloatArray {
        val n = (seconds * rate / 441).toInt()
        val out = FloatArray(n * 441)
        for (i in 0 until n) {
            each(i)
            val piece = tone(441, from + i * 441)
            v.process(piece, 441)
            piece.copyInto(out, i * 441)
        }
        return out
    }

    @Test fun scratchingFollowsTheHandAndLetsGoInTime() {
        val v = DjVinyl(rate, 1)
        v.remember(tone(rate), rate)
        assertFalse(v.busy())
        v.grab()
        val held = play(v, rate, 0.5)
        assertTrue("a record that is held is silent", rms(held, held.size / 2) < 0.01)
        // Pulled back at normal speed: the tone, backwards.
        val back = play(v, rate * 3 / 2, 0.4) { v.move(-it * 441f) }
        assertEquals(440 * 0.4, crossings(back).toDouble(), 25.0)
        assertTrue(rms(back, back.size / 2) > 0.25)
        // Twice as fast is an octave higher.
        val fast = play(v, rate * 2, 0.15) { v.move(-40 * 441f + it * 882f) }
        assertEquals(880 * 0.15, crossings(fast).toDouble(), 25.0)
        v.letGo()
        val from = rate * 2 + (0.15 * rate / 441).toInt() * 441
        play(v, from, 0.05)
        assertFalse(v.busy())
        val after = play(v, from + 5 * 441, 0.1)
        assertEquals("the song where it would have been", 0f, (after.indices).maxOf { abs(after[it] - tone(1, from + 5 * 441 + it)[0]) }, 1e-6f)
    }

    @Test fun holdingARecordForLongStaysQuiet() {
        val v = DjVinyl(rate, 1)
        v.remember(tone(rate), rate)
        v.grab()
        val out = play(v, rate, 14.0)
        assertTrue(rms(out, out.size - rate * 3) < 0.02)
    }

    @Test fun brakeAndBackspinEndInSilenceWithoutClicks() {
        for (spin in listOf(false, true)) {
            val v = DjVinyl(rate, 1)
            v.remember(tone(rate * 7), rate * 7)
            if (spin) v.spinBack() else v.brake()
            val out = play(v, rate * 7, 1.5)
            assertTrue(rms(out, 0, rate / 4) > 0.2)
            assertTrue(rms(out, rate * 13 / 10) < 0.01)
            // Five times as fast is still a smooth tone.
            assertTrue((1 until out.size).maxOf { abs(out[it] - out[it - 1]) } < 0.25f)
        }
    }

    // ---- Tuning ----

    private fun level(x: FloatArray, hz: Double, from: Int = x.size / 2): Double {
        var re = 0.0; var im = 0.0
        for (i in from until x.size) { re += x[i] * sin(2 * PI * hz * i / rate); im += x[i] * sin(2 * PI * hz * i / rate + PI / 2) }
        return 20 * log10(hypot(re, im) * 2 / (x.size - from) + 1e-9)
    }

    private fun through(p: DjFxParams, n: Int = rate * 2, sound: (Double) -> Double): FloatArray {
        val x = FloatArray(n) { sound(it / rate.toDouble()).toFloat() }
        DjDsp(rate, 1).process(x, n, p)
        return x
    }

    @Test fun theBassGetsBiggerAndTheVoiceStays() {
        val song = { t: Double -> 0.18 * sin(2 * PI * 60 * t) + 0.18 * sin(2 * PI * 1000 * t) }
        val flat = through(DjFxParams(), sound = song)
        val boosted = through(DjFxParams(bassBoost = 1f), sound = song)
        assertTrue("bass +${level(boosted, 60.0) - level(flat, 60.0)}", level(boosted, 60.0) - level(flat, 60.0) in 5.0..10.0)
        assertEquals(level(flat, 1000.0), level(boosted, 1000.0), 1.0)
    }

    @Test fun aLoudKickDoesNotPushTheVoiceDown() {
        // The voice between two kicks and during a kick.
        val out = through(DjFxParams(bassBoost = 1f)) { t -> val b = t % 0.5; 0.6 * sin(2 * PI * 55 * b) * exp(-b * 9) + 0.25 * sin(2 * PI * 2000 * t) }
        fun voice(at: Double) = level(out.copyOfRange((at * rate).toInt(), ((at + 0.05) * rate).toInt()), 2000.0, 0)
        val dip = voice(1.44) - voice(1.51)
        assertTrue("voice dips $dip dB", dip < 3.0)
    }

    @Test fun smallSpeakersGetTheOvertonesOfDeepNotes() {
        val note = { t: Double -> 0.3 * sin(2 * PI * 60 * t) }
        val big = through(DjFxParams(bassBoost = 0.8f), sound = note)
        val small = through(DjFxParams(bassBoost = 0.8f, small = true), sound = note)
        assertTrue(level(small, 180.0) > level(big, 180.0) + 5)
        assertTrue("audible: ${level(small, 180.0)} dB", level(small, 180.0) > -32 || level(small, 120.0) > -32)
    }

    @Test fun everyPresetSoundsDifferentAndNeverClips() {
        assertEquals(DjPresets.size, DjPresets.map { it.name }.toSet().size)
        assertEquals(DjPresets.size, DjPresets.map { it.fx }.toSet().size)
        for (p in DjPresets) {
            val out = through(p.fx.copy(trim = 6f), rate) { t -> 0.5 * sin(2 * PI * 50 * t) + 0.3 * sin(2 * PI * 700 * t) + 0.2 * sin(2 * PI * 7000 * t) }
            assertTrue("${p.name} peaks at ${out.maxOf { abs(it) }}", out.maxOf { abs(it) } <= 0.96f)
        }
    }

    @Test fun lessVoiceKeepsDrumsAndSides() {
        val n = rate * 2
        val x = FloatArray(n * 2) { val t = it / 2 / rate.toDouble(); (0.2 * sin(2 * PI * 1000 * t) + 0.2 * sin(2 * PI * 60 * t) + (if (it % 2 == 0) 0.1 else -0.1) * sin(2 * PI * 3000 * t)).toFloat() }
        val before = FloatArray(n) { x[it * 2] }
        DjDsp(rate, 2).process(x, n, DjFxParams(noVoice = true))
        val after = FloatArray(n) { x[it * 2] }
        assertTrue(level(after, 1000.0) < level(before, 1000.0) - 15)
        assertEquals(level(before, 60.0), level(after, 60.0), 1.5)
        assertEquals(level(before, 3000.0), level(after, 3000.0), 1.0)
    }

    @Test fun quickCutsKeepBothSongsFullInTheMiddle() {
        assertEquals(1f to 1f, DjMath.cutGains(0.5f))
        assertEquals(1f to 0f, DjMath.cutGains(0f))
        assertEquals(0f to 1f, DjMath.cutGains(1f))
    }
}
