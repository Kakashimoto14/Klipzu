package com.klipzu.app

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import com.klipzu.app.audio.MixerAudioProcessor
import com.klipzu.app.audio.MixerDsp
import com.klipzu.app.audio.MixerParams
import com.klipzu.app.audio.MixerState
import com.klipzu.app.audio.MixerStore
import com.klipzu.app.audio.Presets
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/** The mixer's sound processing, measured on test tones (no phone needed). */
class MixerTest {
    private val rate = 44100

    /** Plays a 1-second stereo sine at [hz] through [p]; returns output level in dB (second half, after settling). */
    private fun levelDb(p: MixerParams, hz: Double, amp: Double = 0.25): Double {
        val dsp = MixerDsp(rate, 2).apply { configure(p) }
        val frames = rate
        val buf = FloatArray(frames * 2) { i -> (amp * sin(2 * PI * hz * (i / 2) / rate)).toFloat() }
        dsp.process(buf, frames)
        var sum = 0.0
        for (i in frames until frames * 2) sum += buf[i] * buf[i].toDouble()
        val rms = sqrt(sum / frames)
        return 20 * log10(rms / (amp / sqrt(2.0)))
    }

    private val on = MixerParams(enabled = true, autoLevel = false)

    @Test fun flatChangesNothing() {
        assertEquals(0.0, levelDb(on, 1000.0), 0.05)
        assertEquals(0.0, levelDb(on, 60.0), 0.05)
    }

    @Test fun eachBandShapesItsOwnFrequency() {
        val bands = MutableList(10) { 0f }.also { it[5] = 6f } // 1 kHz
        val p = on.copy(bands = bands)
        assertEquals(6.0, levelDb(p, 1000.0), 0.3)
        assertEquals(0.0, levelDb(p, 62.0), 0.5)
        assertEquals(0.0, levelDb(p, 16000.0), 0.5)
    }

    @Test fun bassBoostLiftsLowsNotHighs() {
        val p = on.copy(bassDb = 9f)
        assertTrue(levelDb(p, 40.0) > 7.0)
        assertEquals(0.0, levelDb(p, 5000.0), 0.3)
    }

    @Test fun trebleBoostLiftsHighsNotLows() {
        val p = on.copy(trebleDb = 6f)
        assertTrue(levelDb(p, 14000.0) > 4.5)
        assertEquals(0.0, levelDb(p, 100.0), 0.3)
    }

    @Test fun autoLevelLowersByTheBiggestBoost() {
        val p = MixerParams(enabled = true, bassDb = 9f, autoLevel = true)
        // The boosted lows come out near where they went in; everything else is quieter instead.
        assertTrue(levelDb(p, 40.0) in -1.5..0.5)
        assertTrue(levelDb(p, 5000.0) < -7.0)
        assertTrue(MixerDsp.peakBoostDb(p) in 8.0..9.5)
    }

    @Test fun limiterStopsClippingEvenWithFullBoost() {
        val p = on.copy(preampDb = 12f, bands = List(10) { 12f })
        val dsp = MixerDsp(rate, 2).apply { configure(p) }
        val buf = FloatArray(rate * 2) { i -> (0.9 * sin(2 * PI * 200.0 * (i / 2) / rate)).toFloat() }
        dsp.process(buf, rate)
        val peak = buf.maxOf { abs(it) }
        assertTrue("peak $peak", peak <= MixerDsp.LIMIT + 1e-3f)
        assertTrue(buf.all { it.isFinite() })
    }

    @Test fun balanceMovesSoundBetweenSides() {
        val dsp = MixerDsp(rate, 2).apply { configure(on.copy(balance = -1f)) }
        val buf = FloatArray(2000) { 0.5f }
        dsp.process(buf, 1000)
        for (i in 0 until 1000) { assertEquals(0.5f, buf[2 * i], 1e-4f); assertEquals(0f, buf[2 * i + 1], 1e-6f) }
    }

    @Test fun valuesAreKeptInRange() {
        val p = MixerParams(bands = listOf(99f, Float.NaN), preampDb = -50f, bassDb = -3f, trebleDb = 40f, vocal = 3f, balance = 9f).clamped()
        assertEquals(10, p.bands.size)
        assertEquals(MixerDsp.MAX_BAND_DB, p.bands[0], 0f)
        assertEquals(0f, p.bands[1], 0f)
        assertEquals(-MixerDsp.MAX_PREAMP_DB, p.preampDb, 0f)
        assertEquals(0f, p.bassDb, 0f); assertEquals(MixerDsp.MAX_TONE_DB, p.trebleDb, 0f)
        assertEquals(1f, p.vocal, 0f); assertEquals(1f, p.balance, 0f)
    }

    @Test fun presetsAreSensibleStartingPoints() {
        val ids = Presets.builtIn.map { it.id }
        assertEquals(14, ids.size)
        assertEquals(ids.size, ids.toSet().size)
        assertTrue(Presets.flat().applyTo(MixerParams(enabled = true)).isNeutral)
        Presets.builtIn.forEach { preset ->
            assertEquals(preset.id, 10, preset.bands.size)
            assertTrue(preset.id, preset.bands.all { it in -6f..6f })
            assertTrue(preset.id, MixerDsp.peakBoostDb(preset.applyTo(MixerParams())) <= 9.5)
        }
    }

    // --- The processor inside ExoPlayer's pipeline ---

    private fun pcm16(samples: ShortArray): ByteBuffer =
        ByteBuffer.allocateDirect(samples.size * 2).order(ByteOrder.nativeOrder()).apply { samples.forEach { putShort(it) }; flip() }

    private fun run(p: MixerParams, input: ByteBuffer, encoding: Int = C.ENCODING_PCM_16BIT): ByteBuffer? {
        val proc = MixerAudioProcessor({ p })
        proc.configure(AudioProcessor.AudioFormat(rate, 2, encoding))
        if (!proc.isActive) return null
        proc.flush()
        proc.queueInput(input)
        return proc.output
    }

    private fun tone16(hz: Double, frames: Int = 4410): ShortArray =
        ShortArray(frames * 2) { i -> (8000 * sin(2 * PI * hz * (i / 2) / rate)).toInt().toShort() }

    private fun ByteBuffer.shorts(): ShortArray { val o = order(ByteOrder.nativeOrder()); return ShortArray(remaining() / 2) { o.getShort() } }

    @Test fun offOrFlatPassesAudioThroughUntouched() {
        val tone = tone16(440.0)
        assertArrayEquals(tone, run(MixerParams(enabled = false, bassDb = 9f), pcm16(tone))!!.shorts())
        assertArrayEquals(tone, run(MixerParams(enabled = true), pcm16(tone))!!.shorts())
    }

    @Test fun onChangesWhatIsPlayed() {
        val tone = tone16(60.0)
        val out = run(on.copy(bassDb = 9f), pcm16(tone))!!.shorts()
        assertEquals(tone.size, out.size)
        val inPeak = tone.maxOf { abs(it.toInt()) }; val outPeak = out.drop(out.size / 2).maxOf { abs(it.toInt()) }
        assertTrue("in $inPeak out $outPeak", outPeak > inPeak * 1.8)
    }

    @Test fun floatAudioIsProcessedToo() {
        val frames = 4410
        val buf = ByteBuffer.allocateDirect(frames * 2 * 4).order(ByteOrder.nativeOrder())
        repeat(frames * 2) { i -> buf.putFloat((0.2 * sin(2 * PI * 60.0 * (i / 2) / rate)).toFloat()) }
        buf.flip()
        val out = run(on.copy(bassDb = 9f), buf, C.ENCODING_PCM_FLOAT)!!.order(ByteOrder.nativeOrder())
        assertEquals(frames * 2 * 4, out.remaining())
        var peak = 0f
        while (out.hasRemaining()) peak = maxOf(peak, abs(out.getFloat()))
        assertTrue(peak > 0.35f)
    }

    @Test fun otherEncodingsAreLeftAlone() {
        assertNull(run(on.copy(bassDb = 9f), ByteBuffer.allocateDirect(12), C.ENCODING_PCM_24BIT))
    }

    // --- Saved settings and presets ---

    @Test fun savedMixerIsReadSafely() {
        assertNull(MixerStore.decode("not json"))
        assertNull(MixerStore.decode(null))
        val s = MixerStore.decode("""{"params":{"enabled":true,"bands":[40,0,0],"preampDb":99},"presetId":"x","custom":[{"id":"","name":"bad","bands":[]},{"id":"a","name":"Mine","bands":[1,2,3,4,5,6,7,8,9,10]}]}""")!!
        assertEquals(MixerDsp.MAX_BAND_DB, s.params.bands[0], 0f)
        assertEquals(MixerDsp.MAX_PREAMP_DB, s.params.preampDb, 0f)
        assertEquals(listOf("a"), s.custom.map { it.id })
        assertEquals(10, s.custom[0].bands.size)
    }

    @Test fun presetsCanBeSavedRenamedDuplicatedAndDeleted() {
        MixerStore.resetForTest(MixerState())
        MixerStore.choose(Presets.builtIn.first { it.id == "rock" })
        assertTrue(MixerStore.state.value.params.enabled)
        assertEquals("rock", MixerStore.state.value.selected?.id)
        MixerStore.setParams(MixerStore.state.value.params.copy(trebleDb = 3f))
        assertNull(MixerStore.state.value.selected) // moved away from Rock
        val mine = MixerStore.saveAs("  My car  ")
        assertEquals("My car", mine.name)
        assertEquals(mine.id, MixerStore.state.value.selected?.id)
        MixerStore.rename(mine.id, "Car")
        assertEquals("Car", MixerStore.state.value.custom.single().name)
        MixerStore.duplicate(Presets.builtIn.first { it.id == "jazz" }, "Jazz 2")
        assertEquals(2, MixerStore.state.value.custom.size)
        assertFalse(MixerStore.state.value.custom.any { it.builtIn })
        MixerStore.delete("jazz") // built-in: nothing happens
        assertEquals(14, MixerStore.state.value.all.count { it.builtIn })
        MixerStore.delete(mine.id)
        assertEquals(listOf("Jazz 2"), MixerStore.state.value.custom.map { it.name })
        MixerStore.reset()
        assertTrue(MixerStore.state.value.params.isNeutral)
        assertTrue(MixerStore.live.isNeutral)
    }
}
