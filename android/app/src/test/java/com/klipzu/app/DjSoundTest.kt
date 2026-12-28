package com.klipzu.app

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessingPipeline
import androidx.media3.common.audio.AudioProcessor
import com.google.common.collect.ImmutableList
import com.klipzu.app.dj.DeckAudioChain
import com.klipzu.app.dj.DeckFeed
import com.klipzu.app.dj.DjAudioProcessor
import com.klipzu.app.dj.DjFxParams
import com.klipzu.app.dj.DjDsp
import com.klipzu.app.dj.DjLooper
import com.klipzu.app.dj.DjMath
import com.klipzu.app.dj.DjVoice
import com.klipzu.app.dj.MicStyle
import com.klipzu.app.dj.MixRecorder
import com.klipzu.app.dj.MixTimeline
import com.klipzu.app.dj.PcmTap
import com.klipzu.app.dj.TrackAnalyzer
import com.klipzu.app.dj.TrackInfo
import com.klipzu.app.dj.TrackStore
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

class DjSoundTest {
    private fun note(hz: Double, seconds: Double, loud: Float = 0.3f) = FloatArray((48_000 * seconds).toInt()) { (loud * kotlin.math.sin(2 * Math.PI * hz * it / 48_000)).toFloat() }
    private fun power(x: FloatArray, hz: Double): Double {
        var a = 0.0; var b = 0.0
        x.forEachIndexed { i, v -> a += v * kotlin.math.cos(2 * Math.PI * hz * i / 48_000); b += v * kotlin.math.sin(2 * Math.PI * hz * i / 48_000) }
        return kotlin.math.hypot(a, b) / x.size
    }
    /** A changed voice is put together from short pieces, which moves a pure tone by a few Hz. */
    private fun near(x: FloatArray, hz: Double) = (-6..6).maxOf { power(x, hz + it) }

    @Test fun everyVoiceIsHeardAndNeverTooLoud() {
        for (s in MicStyle.entries) {
            val voice = DjVoice(48_000)
            for (loud in listOf(0.1f, 2.5f)) {
                val out = note(700.0, 0.6, loud).map { voice.next(it, s, s.echo, s.hall, 480f) }
                assertTrue("$s at $loud: ${out.max()}", out.all { it.isFinite() && kotlin.math.abs(it) <= 0.93f } && out.drop(9_600).max() > 0.03f)
            }
        }
    }

    @Test fun deepAndHighVoicesMoveTheTone() {
        fun out(s: MicStyle): FloatArray { val v = DjVoice(48_000); return note(440.0, 1.2).map { v.next(it, s, 0f, 0f, 0f) }.drop(9_600).toFloatArray() }
        val deep = out(MicStyle.DEEP); val high = out(MicStyle.CHIPMUNK); val clear = out(MicStyle.CLEAR)
        assertTrue(near(clear, 440.0) > 20 * near(clear, 311.1))
        assertTrue("half an octave down", near(deep, 311.1) > 3 * near(deep, 440.0))
        assertTrue("up", near(high, 698.5) > 3 * near(high, 440.0))
    }

    @Test fun theSlidersChangePitchAndSizeByThemselves() {
        fun out(pitch: Float, size: Float): FloatArray { val v = DjVoice(48_000); return note(440.0, 1.2).map { v.next(it, MicStyle.CLEAR, 0f, 0f, 0f, pitch, size) }.drop(9_600).toFloatArray() }
        assertTrue(out(-12f, 0f).let { near(it, 220.0) > 3 * near(it, 440.0) })
        assertTrue(out(7f, 0f).let { near(it, 659.3) > 3 * near(it, 440.0) })
        assertTrue("a bigger voice under your own", out(0f, 1f).let { near(it, 440.0) > near(it, 311.1) && near(it, 311.1) > 0.2 * near(it, 440.0) })
        assertTrue("a smaller one over it", out(0f, -1f).let { near(it, 622.2) > 0.2 * near(it, 440.0) })
    }

    @Test fun theEchoOfAVoiceFollowsTheBeatAndDiesAway() {
        val v = DjVoice(48_000)
        repeat(96_000) { v.next(0f, MicStyle.ECHO, 0.6f, 0f, 400f) } // the time glides to 300 ms
        val out = FloatArray(48_000 * 3) { v.next(if (it < 960) (0.4 * kotlin.math.sin(it * 0.1)).toFloat() else 0f, MicStyle.ECHO, 0.6f, 0f, 400f) }
        fun loud(ms: Int) = (ms * 48 until (ms + 30) * 48).maxOf { kotlin.math.abs(out[it]) }
        assertTrue(loud(300) > 5 * loud(200)); assertTrue(loud(600) < loud(300)); assertTrue(loud(2_900) < 0.01f)
    }


    private val rate = 44_100

    /** A simple dance track: kick on every beat, hi-hat between them, a bass line and a held chord. */
    private fun song(bpm: Double, firstBeatMs: Double, seconds: Int = 60, sr: Int = rate): FloatArray {
        val rnd = Random(7)
        val beat = 60.0 / bpm
        return FloatArray(sr * seconds) { i ->
            val t = i.toDouble() / sr
            val since = (t - firstBeatMs / 1000).mod(beat)
            val sinceHat = (t - firstBeatMs / 1000 - beat / 2).mod(beat)
            val kick = sin(2 * PI * 55 * since) * exp(-18 * since) * 0.7
            val hat = (rnd.nextDouble() * 2 - 1) * exp(-60 * sinceHat) * 0.25
            val chord = (sin(2 * PI * 330 * t) + sin(2 * PI * 415 * t)) * 0.06
            (kick + hat + chord + (rnd.nextDouble() * 2 - 1) * 0.01).toFloat()
        }
    }

    @Test fun findsTheTempoAndTheBeat() {
        for ((bpm, first) in listOf(128.0 to 120.0, 100.0 to 310.0, 92.5 to 40.0, 140.0 to 200.0, 160.0 to 90.0, 84.0 to 500.0)) {
            val info = TrackAnalyzer(rate).apply { feed(song(bpm, first)) }.finish()
            assertEquals("tempo of $bpm", bpm, info.bpm.toDouble(), 0.05)
            val period = 60_000 / bpm
            val off = (info.beatMs - first).mod(period).let { if (it > period / 2) it - period else it }
            assertEquals("beat of $bpm", 0.0, off, 12.0)
            assertEquals(60f * TrackInfo.PEAKS_PER_SECOND, info.peaks.size.toFloat(), 2f)
        }
    }

    @Test fun noTempoForNoiseOrSilence() {
        val rnd = Random(1)
        assertEquals(0f, TrackAnalyzer(rate).apply { feed(FloatArray(rate * 30) { rnd.nextFloat() - 0.5f }) }.finish().bpm)
        assertEquals(0f, TrackAnalyzer(rate).apply { feed(FloatArray(rate * 30)) }.finish().bpm)
    }

    @Test fun syncUsesTheSmallestSpeedChange() {
        assertEquals(1.024f, DjMath.syncSpeed(128f, 125f), 0.001f)
        assertEquals(1f, DjMath.syncSpeed(140f, 70f), 0.001f)
        assertEquals(1f, DjMath.syncSpeed(70f, 140f), 0.001f)
        assertEquals(1f, DjMath.syncSpeed(0f, 120f), 0.001f)
    }

    @Test fun beatErrorIsTheShortestWayToTheBeat() {
        // Both at 120 (a beat every 500 ms). B is 40 ms behind.
        assertEquals(40f, DjMath.beatError(1040, 0f, 1f, 120f, 5000, 0f, 1f, 120f), 0.01f)
        assertEquals(-40f, DjMath.beatError(1000, 0f, 1f, 120f, 5040, 0f, 1f, 120f), 0.01f)
        // B is really a 100 song, sped up to 120.
        assertEquals(0f, DjMath.beatError(2000, 0f, 1f, 120f, 1230, 30f, 1.2f, 120f), 0.01f)
        // Every beat at 70 falls on a beat at 140.
        assertEquals(0f, DjMath.beatError(300_000, 0f, 1f, 140f, 60_000, 0f, 1f, 70f), 0.5f)
    }

    @Test fun loopRepeatsExactlyAndLetsGoInTime() {
        // Two channels, each frame its own number, so any slip shows.
        val total = 40_000
        val input = FloatArray(total * 2) { (it / 2) / total.toFloat() }
        val out = input.copyOf()
        val loop = DjLooper()
        fun run(from: Int, to: Int) {
            val part = out.copyOfRange(from * 2, to * 2)
            if (loop.busy()) loop.process(part, to - from, 2)
            part.copyInto(out, from * 2)
        }
        run(0, 1_000)
        loop.start(4_000, 2)
        for (f in 1_000 until 20_000 step 500) run(f, f + 500)
        loop.stop()
        for (f in 20_000 until total step 500) run(f, f + 500)

        for (f in 0 until 5_000) assertEquals(input[f * 2], out[f * 2], 0f)
        for (f in 5_000 until 20_000) if ((f - 1_000) % 4_000 >= 256) {
            assertEquals("frame $f", input[(1_000 + (f - 1_000) % 4_000) * 2 + 1], out[f * 2 + 1], 0f)
        }
        // The seam is smooth: it starts from what would have come next.
        assertEquals(input[5_000 * 2], out[5_000 * 2], 1e-3f)
        for (f in 20_256 until total) assertEquals(input[f * 2], out[f * 2], 0f)
    }

    @Test fun aLoopStartedInALoopRepeatsWhatIsHeard() {
        val buf = FloatArray(30_000) { it.toFloat() }
        val loop = DjLooper()
        fun run(from: Int, to: Int) { val p = buf.copyOfRange(from, to); loop.process(p, to - from, 1); p.copyInto(buf, from) }
        loop.start(4_000, 1); run(0, 10_000)
        loop.start(1_000, 1); run(10_000, 30_000)
        assertEquals(buf[10_500], buf[11_500], 0f)
        assertEquals(buf[10_500], buf[28_500], 0f)
        assertEquals(2_500f, buf[10_500], 0f)
    }

    @Test fun timelineAddsSourcesAtTheRightTimeAndRate() {
        val t = MixTimeline(48_000)
        val a = MixTimeline.Source(); val b = MixTimeline.Source()
        // 1 s of each in small pieces, delivered as it plays: A at 48 kHz stereo, B at 24 kHz mono.
        for (k in 0 until 100) {
            t.write(a, FloatArray(480 * 2) { 0.25f }, 480, 2, 48_000, 1f, k * 480L)
            t.write(b, FloatArray(240) { 0.5f }, 240, 1, 24_000, 0.5f, k * 480L)
        }
        val out = t.take(96_000)
        assertEquals(96_000 * 2, out.size)
        assertEquals(0, out[4_700 * 2].toInt())
        // Both start 0.1 s in and last 1 s, with no hole.
        for (f in 4_810 until 52_790) assertEquals("frame $f", 0.5f * 32767, out[f * 2].toFloat(), 40f)
        assertEquals(0, out[52_900 * 2].toInt())
    }

    @Test fun timelineStartsAgainAfterAPause() {
        val t = MixTimeline(48_000)
        val a = MixTimeline.Source()
        t.write(a, FloatArray(4_800) { 0.5f }, 4_800, 1, 48_000, 1f, 0)
        t.write(a, FloatArray(4_800) { 0.5f }, 4_800, 1, 48_000, 1f, 48_000)
        val out = t.take(60_000)
        assertTrue(out[5_000 * 2] > 10_000)
        assertEquals(0, out[30_000 * 2].toInt())
        assertTrue(out[53_000 * 2] > 10_000)
    }

    /**
     * A recording of 1 s of silence, then a deck that sounds [latency] ms after its first piece. Its song is a
     * click every 100 ms. The phone breaks off for 60 ms at [breakAt]. Returns where the clicks are, in ms.
     */
    private fun recordDeck(latency: Int, breakAt: Int = -1, speed: Float = 1f): List<Int> {
        var now = 0L
        val timeline = MixTimeline(48_000)
        val run = MixRecorder.Run(timeline) { now }
        val feed = DeckFeed { run }
        val startUs = 1_000_000_000_000L
        feed.onSpeed(speed)
        feed.onJump()
        feed.onPlay()
        val out = ArrayList<Short>()
        var made = 0 // ms of sound given to the phone
        var late = latency
        for (ms in 0 until 4_000 step 10) {
            now = ms * 48L
            if (ms == breakAt) late += 60
            // The phone's buffer takes 80 ms.
            while (ms >= 1_000 && made < ms - 1_000 + 80 - (late - latency)) {
                feed.onPcm(FloatArray(480) { if (made % 100 == 0 && it < 24) 0.5f else 0f }, 480, 1, 48_000, 1f)
                feed.onSong(startUs)
                made += 10
            }
            if (ms >= 1_000 + late) feed.onHeard(startUs + ((ms - 1_000 - late) * 1_000 * speed).toLong())
            out += timeline.take(now - 72_000).toList()
        }
        out += timeline.take(now).toList()
        val on = (0 until out.size / 2).filter { out[it * 2] > 8_000 }
        return on.filterIndexed { i, f -> i == 0 || f - on[i - 1] > 480 }.map { it / 48 }
    }

    @Test fun theRecordingHasADeckWhereYouHearIt() {
        for (latency in listOf(30, 100, 260)) for (speed in listOf(1f, 1.25f)) {
            val clicks = recordDeck(latency, speed = speed)
            assertEquals("latency $latency", 1_000f + latency, clicks.first().toFloat(), 3f)
            assertEquals(1_000f + latency + 100 * (clicks.size - 1), clicks.last().toFloat(), 3f)
        }
    }

    @Test fun aBreakInTheSoundIsAlsoInTheRecording() {
        val clicks = recordDeck(100, breakAt = 2_500)
        assertEquals(1_100f, clicks.first().toFloat(), 3f)
        assertEquals(60f, (clicks.last() % 100).toFloat(), 3f)
    }

    /** The player empties the sound path and fills it again on every speed change: no sound may get lost. */
    @Test fun aSpeedChangeKeepsAllSoundInTheRecording() {
        var frames = 0
        val tap = PcmTap { _, n, _, _ -> frames += n }
        val chain = AudioProcessingPipeline(ImmutableList.copyOf(DeckAudioChain(DjAudioProcessor(), tap).audioProcessors))
        fun play() {
            chain.queueInput(ByteBuffer.allocateDirect(4_410 * 4).order(ByteOrder.nativeOrder()))
            while (chain.output.hasRemaining()) chain.output.run { position(limit()) }
        }
        chain.configure(AudioProcessor.AudioFormat(rate, 2, C.ENCODING_PCM_16BIT))
        chain.flush()
        play()
        chain.queueEndOfStream()
        while (!chain.isEnded) chain.output.run { position(limit()) }
        chain.flush()
        play()
        assertEquals(8_820, frames)
    }

    @Test fun bassOutRemovesTheBass() {
        fun level(p: DjFxParams): Float {
            val b = FloatArray(8_192) { (0.4 * sin(2 * PI * 60 * it / rate)).toFloat() }
            DjDsp(rate, 1).process(b, b.size, p)
            return b.drop(4_096).maxOf { abs(it) }
        }
        assertTrue(level(DjFxParams(bassOut = 1f)) < 0.2f * level(DjFxParams(mid = 0.02f)))
    }

    @Test fun storeRemembersSongsAndCues() {
        val dir = Files.createTempDirectory("dj").toFile()
        val store = TrackStore(dir)
        assertNull(store.load("content://a"))
        store.save("content://a", TrackStore.Saved(TrackInfo(128f, 12.5f, byteArrayOf(1, 2, 3), byteArrayOf(4, 5, 6)), listOf(null, 1500L, null, 9000L)))
        val back = TrackStore(dir).load("content://a")!!
        assertEquals(128f, back.info!!.bpm)
        assertArrayEquals(byteArrayOf(4, 5, 6), back.info!!.bass)
        assertEquals(listOf(null, 1500L, null, 9000L), back.cues)
        dir.deleteRecursively()
    }

    // ---- Your own sounds ----

    private class Fake(private val pcm: FloatArray, override val channels: Int, override val rate: Int = 44_100) : com.klipzu.app.dj.SoundSource {
        private var at = 0
        override fun next() = if (at >= pcm.size) null else pcm.copyOfRange(at, minOf(at + 1_000, pcm.size)).also { at += it.size }
        override fun rewind() { at = 0 }
        override fun close() {}
    }

    @Test fun anImportedSoundLosesItsSilenceAndGetsAsLoudAsTheOthers() {
        val rate = 44_100
        // A second of nothing, a second of a quiet tone, and half a second of nothing, in stereo.
        val quiet = FloatArray(rate * 5) { i -> val f = i / 2; if (f in rate until 2 * rate) 0.05f * kotlin.math.sin(f * 0.1f) else 0f }
        val file = java.io.File.createTempFile("sound", ".wav")
        val ms = com.klipzu.app.dj.MySounds.copy(Fake(quiet, 2), file)
        assertEquals(1_055.0, ms.toDouble(), 10.0)
        val b = java.nio.ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals("the header tells its size", file.length().toInt() - 44, b.getInt(40))
        assertEquals(2, b.getShort(22).toInt())
        assertEquals(rate, b.getInt(24))
        val pcm = FloatArray((b.capacity() - 44) / 2) { b.getShort(44 + it * 2) / 32768f }
        assertEquals("as loud as the rest", 0.224, kotlin.math.sqrt(pcm.take(rate).map { it * it }.average()), 0.02)
        assertEquals("nothing to hear, nothing to keep", 0L, com.klipzu.app.dj.MySounds.copy(Fake(FloatArray(rate), 1), file))
        com.klipzu.app.dj.MySounds.copy(Fake(FloatArray(rate) { if (it % 100 == 0) 0.9f else 0.001f }, 1), file)
        assertTrue("never too loud", java.nio.ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN).let { x -> (22 until x.capacity() / 2).all { abs(x.getShort(it * 2).toInt()) < 31_500 } })
        file.delete()
    }

    @Test fun aSoundBegunInOneRecordingIsHeardInTheNext() {
        val voice = MixTimeline.Source()
        val first = MixTimeline(48_000)
        first.write(voice, FloatArray(48_000) { 0.5f }, 48_000, 1, 48_000, 1f, 480_000)
        val second = MixTimeline(48_000)
        second.write(voice, FloatArray(4_800) { 0.5f }, 4_800, 1, 48_000, 1f, 0)
        assertTrue(second.take(24_000).any { it > 10_000 })
    }

    @Test fun everyProDjFxUnitIsFiniteAndCleanWhenSwitched() {
        val dsp = DjDsp(48_000, 2)
        val units = com.klipzu.app.dj.DjUnit.entries
        for (u in units) {
            val buf = FloatArray(4_096 * 2) { i -> (0.35 * sin(2 * PI * 440.0 * (i / 2) / 48_000)).toFloat() }
            dsp.process(buf, 4_096, DjFxParams(unit = u, unitAmount = 0.75f, bpm = 128, beat = 468.75f))
            assertTrue("$u produced non-finite sample", buf.all { it.isFinite() && abs(it) <= 1.0f })
        }
        // Switching directly into NOISE from another unit (previously caused NaN via unreset count).
        val noiseBuf = FloatArray(4_096 * 2) { i -> (0.35 * sin(2 * PI * 220.0 * (i / 2) / 48_000)).toFloat() }
        dsp.process(noiseBuf, 4_096, DjFxParams(unit = com.klipzu.app.dj.DjUnit.NOISE, unitAmount = 0.85f, bpm = 128, beat = 468.75f))
        assertTrue("NOISE after switch must be finite", noiseBuf.all { it.isFinite() && abs(it) <= 1.0f })
    }

    @Test fun camelotCompatibilityScoresExactAdjacentAndEnergyBoost() {
        assertEquals(0, com.klipzu.app.dj.DjKey.compatibility(0, 0))
        assertEquals(1, com.klipzu.app.dj.DjKey.compatibility(0, 7)) // 8B -> 9B (+1 Camelot)
        assertEquals(2, com.klipzu.app.dj.DjKey.compatibility(0, 2)) // 8B -> 10B (+2 energy boost)
        assertEquals(3, com.klipzu.app.dj.DjKey.compatibility(0, 1)) // clash
        assertEquals(-1, com.klipzu.app.dj.DjKey.bestShift(1, 0, 1))
    }

    @Test fun djBrainLearnsMixAndTrickPreferences() {
        val brain = com.klipzu.app.dj.DjBrain(Random(42))
        brain.learnMix(com.klipzu.app.dj.Mix.DROP_SWAP, 1.5f)
        brain.learnMix(com.klipzu.app.dj.Mix.BLEND, -0.6f)
        assertTrue(brain.mixWeight(com.klipzu.app.dj.Mix.DROP_SWAP) > brain.mixWeight(com.klipzu.app.dj.Mix.BLEND))
        brain.learnTrick(com.klipzu.app.dj.Trick.FILTER_ROLL, 1.2f)
        assertTrue(brain.trickWeight(com.klipzu.app.dj.Trick.FILTER_ROLL) > 2.0f)
    }

    @Test fun genreDrumKitAndScratchProduceValidPatternsForEveryStyle() {
        val kit = com.klipzu.app.dj.DrumKit.synth()
        val voice = com.klipzu.app.dj.DrumKit.scratchVoice()
        assertTrue(kit.kick.isNotEmpty() && kit.clap.isNotEmpty() && kit.hat.isNotEmpty() && voice.isNotEmpty())
        for (style in com.klipzu.app.dj.DjStyle.entries) {
            val hits = kit.pattern(0f, 468.75f, 16, style)
            assertTrue("$style drum pattern should have hits", hits.isNotEmpty())
            assertTrue("$style drum hits in range", hits.all { it.at >= 0f && it.gain in 0f..1f })
            val solo = com.klipzu.app.dj.DjScratch.solo(468.75f, 500f, Random(1), style = style)
            assertTrue("$style solo duration positive", solo.ms > 0f)
            val songScratch = com.klipzu.app.dj.DjScratch.song(468.75f, Random(1), style = style)
            assertTrue("$style song scratch duration positive", songScratch.ms > 0f)
        }
    }

    @Test fun stemIsolatorAndSplitCueWorkCleanly() {
        val sr = 44_100
        val frames = 2_048
        // Stereo test signal: 90 Hz bass + 1000 Hz centered vocal + 2000 Hz stereo side music
        fun makeSignal(): FloatArray = FloatArray(frames * 2) { i ->
            val f = i / 2
            val t = f.toDouble() / sr
            val bass = 0.35 * sin(2.0 * PI * 90.0 * t)
            val vocal = 0.35 * sin(2.0 * PI * 1000.0 * t)
            val side = 0.25 * sin(2.0 * PI * 2000.0 * t)
            val v = if (i % 2 == 0) bass + vocal + side else bass + vocal - side
            v.toFloat()
        }
        val unity = makeSignal()
        val dsp = DjDsp(sr, 2)
        val pUnity = DjFxParams(stemVocal = 1f, stemDrum = 1f, stemMusic = 1f)
        assertTrue(pUnity.isBypass)
        dsp.process(unity, frames, pUnity)
        assertTrue(unity.all { it.isFinite() })

        val noVocals = makeSignal()
        val dspStem = DjDsp(sr, 2)
        dspStem.process(noVocals, frames, DjFxParams(stemVocal = 0f, stemDrum = 1f, stemMusic = 1f))
        assertTrue(noVocals.all { it.isFinite() && abs(it) <= 1.05f })
        val rmsUnity = kotlin.math.sqrt(unity.drop(1024).map { (it * it).toDouble() }.average())
        val rmsNoVocals = kotlin.math.sqrt(noVocals.drop(1024).map { (it * it).toDouble() }.average())
        assertTrue("muting vocals should reduce center energy ($rmsNoVocals < $rmsUnity)", rmsNoVocals < rmsUnity * 0.92)

        val splitL = makeSignal()
        val dspL = DjDsp(sr, 2)
        dspL.process(splitL, frames, DjFxParams(cueChannel = 1))
        var maxR = 0f; var maxL = 0f
        for (f in 512 until frames) {
            maxL = maxOf(maxL, abs(splitL[f * 2]))
            maxR = maxOf(maxR, abs(splitL[f * 2 + 1]))
        }
        assertTrue("Split-cue Master (1) must route to Left only", maxL > 0.1f && maxR < 1e-6f)

        val splitR = makeSignal()
        val dspR = DjDsp(sr, 2)
        dspR.process(splitR, frames, DjFxParams(cueChannel = 2))
        maxL = 0f; maxR = 0f
        for (f in 512 until frames) {
            maxL = maxOf(maxL, abs(splitR[f * 2]))
            maxR = maxOf(maxR, abs(splitR[f * 2 + 1]))
        }
        assertTrue("Split-cue PFL (2) must route to Right only", maxR > 0.1f && maxL < 1e-6f)
    }

    @Test fun halfDoubleTimeBeatErrorLocksToStrongBeatAndNeverOffBeat() {
        // 126 BPM fast deck vs 63 BPM slow R&B deck (beat periods 476.19 ms vs 952.38 ms).
        val fastPeriod = 60_000f / 126f
        // When both are on Beat 1 (0 ms), error is 0.
        assertEquals(0f, DjMath.beatError(0L, 0f, 1f, 126f, 0L, 0f, 1f, 63f), 0.5f)
        // When fast deck is on Beat 2 (476 ms, off-beat of slow deck) and slow deck is on Beat 1 (0 ms),
        // beatError must report ~476 ms offset instead of 0 ms!
        val offBeatErr = abs(DjMath.beatError(fastPeriod.toLong(), 0f, 1f, 126f, 0L, 0f, 1f, 63f))
        assertTrue("half-time lock must not snap to off-beat ($offBeatErr ms)", offBeatErr > 400f)
    }

    @Test fun camelotCompatibilityAndDistancePenalizeHarshKeyJumps() {
        // 8A (A minor), 9A (E minor, ±1), 10A (B minor, +2 energy boost), 3A (Bb minor, harsh clash dist=5).
        val k8A = (0..23).first { com.klipzu.app.dj.DjKey.name(it) == "8A" }
        val k9A = (0..23).first { com.klipzu.app.dj.DjKey.name(it) == "9A" }
        val k10A = (0..23).first { com.klipzu.app.dj.DjKey.name(it) == "10A" }
        val k3A = (0..23).first { com.klipzu.app.dj.DjKey.name(it) == "3A" }
        assertEquals(1, com.klipzu.app.dj.DjKey.compatibility(k8A, k9A))
        assertEquals(2, com.klipzu.app.dj.DjKey.compatibility(k8A, k10A)) // +2 energy boost
        assertEquals(3, com.klipzu.app.dj.DjKey.compatibility(k8A, k3A)) // harsh 8A -> 3A clash
        assertEquals(5, com.klipzu.app.dj.DjKey.camelotDistance(k8A, k3A))
        assertEquals(1, com.klipzu.app.dj.DjKey.camelotDistance(k8A, k9A))
    }

    @Test fun trackStoreV4PreservesCuesAndHighsMidsNonBlockingly() {
        val dir = kotlin.io.path.createTempDirectory("klipzu-dj-store").toFile()
        try {
            val store = com.klipzu.app.dj.TrackStore(dir)
            val peaks = ByteArray(100) { (it * 2).toByte() }
            val bass = ByteArray(100) { (it).toByte() }
            val highs = ByteArray(100) { (255 - it).toByte() }
            val mids = ByteArray(100) { (120).toByte() }
            val cues = listOf(1_000L, null, 8_500L, null)
            val info = TrackInfo(126f, 120f, peaks, bass, 21, -9.5f, -4.2f, highs, mids)
            store.save("content://test/v4", com.klipzu.app.dj.TrackStore.Saved(info, cues))
            val loaded = store.load("content://test/v4")
            org.junit.Assert.assertNotNull(loaded)
            assertEquals(cues, loaded!!.cues)
            org.junit.Assert.assertNotNull(loaded.info)
            assertEquals(126f, loaded.info!!.bpm, 0.01f)
            assertEquals(100, loaded.info!!.highs.size)
            assertEquals(100, loaded.info!!.mids.size)
            assertEquals(120, loaded.info!!.mids[0].toInt() and 0xFF)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun stemIsolatorDuckingIsSmoothWithoutStepClicks() {
        val sr = 44_100
        val iso = com.klipzu.app.dj.StemIsolator(sr)
        // Warm up at unity on a steady 1 kHz centered vocal tone
        var prevL = 0f
        var maxJump = 0f
        for (i in 0 until 2000) {
            val s = (0.5 * sin(2.0 * PI * 1000.0 * i / sr)).toFloat()
            val targetVocal = if (i < 500) 1f else 0.28f
            iso.next(s, s, targetVocal, 1f, 1f)
            if (i >= 500) {
                val jump = abs(iso.l - prevL)
                if (jump > maxJump) maxJump = jump
            }
            prevL = iso.l
        }
        // Max single-sample delta of a 0.5-amp 1 kHz sine at 44.1 kHz is ~0.071; a hard step click would exceed 0.25.
        assertTrue("Stem ducking must ramp smoothly without click (maxJump=$maxJump)", maxJump < 0.14f)
    }

    @Test fun peakBeatOneSlamStaysCleanlyBoundedUnderPeakLimiter() {
        val sr = 44_100
        val frames = 4_096
        val dsp = DjDsp(sr, 2)
        // Hot stereo track + hot DrumKit kick + crash + SUB_DROP slam overlay
        val buf = FloatArray(frames * 2) { i ->
            val t = (i / 2).toDouble() / sr
            (0.85 * sin(2.0 * PI * 60.0 * t) + 0.45 * sin(2.0 * PI * 1_000.0 * t)).toFloat()
        }
        val kit = com.klipzu.app.dj.DrumKit.synth()
        val extra = FloatArray(frames) { i ->
            val k = if (i < kit.kick.size) kit.kick[i] * 0.94f else 0f
            val c = if (i < kit.crash.size) kit.crash[i] * 0.38f else 0f
            val sub = (0.55 * sin(2.0 * PI * 50.0 * i / sr)).toFloat()
            k + c + sub
        }
        // First half: Acapella Flash; second half: Beat-1 slam back to unity with full overlay!
        val flashRide = com.klipzu.app.dj.Trick.ACAPELLA_FLASH.ride(30.5f, aggressive = true)
        dsp.process(buf, frames / 2, flashRide.on(DjFxParams(bassBoost = 0.6f)), null)
        val slamSlice = buf.copyOfRange(frames, frames * 2)
        dsp.process(slamSlice, frames / 2, DjFxParams(bassBoost = 0.6f), extra.copyOfRange(0, frames / 2))
        assertTrue("All Beat-1 slam samples must be finite", slamSlice.all { it.isFinite() })
        val peak = slamSlice.maxOf { abs(it) }
        assertTrue("PeakLimiter must bound Beat-1 slam cleanly (peak=$peak)", peak <= 1.0f && peak > 0.3f)
    }

    @Test fun stereoFeedProtectsWideDoubleTrackedChorusAsMidVocal() {
        val sr = 44_100
        val seconds = 12
        val frames = sr * seconds
        val interleaved = FloatArray(frames * 2)
        // First 6s: bass + hi-hat instrumental only (no 300-3000 Hz vocals).
        // Last 6s: wide double-tracked stereo vocal chorus (1 kHz + 1.4 kHz panned wide L/R with phase offset).
        for (f in 0 until frames) {
            val t = f.toDouble() / sr
            val kick = (sin(2.0 * PI * 60.0 * t) * exp(-16.0 * (t.mod(0.5))) * 0.45).toFloat()
            val vL = if (f >= frames / 2) (0.45 * sin(2.0 * PI * 1000.0 * t) + 0.30 * sin(2.0 * PI * 1400.0 * t + 1.2)).toFloat() else 0f
            val vR = if (f >= frames / 2) (0.45 * sin(2.0 * PI * 1000.0 * t + 2.4) + 0.30 * sin(2.0 * PI * 1400.0 * t - 1.1)).toFloat() else 0f
            interleaved[f * 2] = kick + vL
            interleaved[f * 2 + 1] = kick + vR
        }
        val info = TrackAnalyzer(sr).apply { feedStereo(interleaved, frames, 2) }.finish()
        assertTrue("mids profile must be populated", info.mids.size >= seconds * TrackInfo.PEAKS_PER_SECOND - 4)
        val instMid = info.mids.take(info.mids.size / 2).map { it.toInt() and 0xFF }.average()
        val chorusMid = info.mids.drop(info.mids.size / 2 + 10).map { it.toInt() and 0xFF }.average()
        assertTrue("Wide double-tracked stereo chorus must stay clearly above instrumental mids ($chorusMid vs $instMid)", chorusMid > instMid * 2.5 && chorusMid > 40.0)

        // Mono track path (channels = 1) also detects vocal mids cleanly.
        val mono = FloatArray(frames) { f ->
            val t = f.toDouble() / sr
            val kick = (sin(2.0 * PI * 60.0 * t) * exp(-16.0 * (t.mod(0.5))) * 0.45).toFloat()
            val v = if (f >= frames / 2) (0.45 * sin(2.0 * PI * 1000.0 * t)).toFloat() else 0f
            kick + v
        }
        val monoInfo = TrackAnalyzer(sr).apply { feedStereo(mono, frames, 1) }.finish()
        val monoChorusMid = monoInfo.mids.drop(monoInfo.mids.size / 2 + 10).map { it.toInt() and 0xFF }.average()
        assertTrue("Mono vocal chorus must remain protected ($monoChorusMid)", monoChorusMid > 40.0)
    }

    @Test fun beatSureSeparatesRealisticSwungReverberantBeatFromDriftingAmbient() {
        val sr = 44_100
        val seconds = 40
        val frames = sr * seconds
        val rnd = Random(31)
        val bpm = 94.0
        val beatSec = 60.0 / bpm
        // Realistic swung/reverberant R&B-HipHop beat: humanized micro-timing, kick/snare/hat + lush reverb tail + warm pad.
        val swung = FloatArray(frames)
        var rev = 0.0
        for (i in 0 until frames) {
            val t = i.toDouble() / sr
            val beatIdx = (t / beatSec).toInt()
            // Realistic subtle groove swing (±10 ms on offbeats)
            val swingSec = if (beatIdx % 2 == 1) 0.010 else 0.0
            val sinceBeat = (t - swingSec).mod(beatSec)
            val sinceHalf = (t - beatSec * 0.54).mod(beatSec)
            val kick = sin(2.0 * PI * (55.0 + 45.0 * exp(-25.0 * sinceBeat)) * sinceBeat) * exp(-14.0 * sinceBeat) * 0.65
            val snare = if (beatIdx % 2 == 1) ((rnd.nextDouble() * 2 - 1) * 0.35 + sin(2.0 * PI * 180.0 * sinceBeat) * 0.25) * exp(-22.0 * sinceBeat) else 0.0
            val hat = (rnd.nextDouble() * 2 - 1) * exp(-55.0 * sinceHalf) * 0.14
            val pad = (sin(2.0 * PI * 220.0 * t) + sin(2.0 * PI * 330.0 * t)) * 0.12
            val dry = kick + snare + hat + pad
            rev = rev * 0.996 + dry * 0.08
            swung[i] = (dry + rev).toFloat().coerceIn(-1f, 1f)
        }
        val swungInfo = TrackAnalyzer(sr).apply { feed(swung) }.finish()
        assertTrue("Realistic swung/reverberant track must pass beatSure gate (${swungInfo.beatSure})", swungInfo.beatSure >= 0.65f)

        // Drifting/beatless ambient wash: slow LFO chord swells with no periodic drum grid.
        val ambient = FloatArray(frames) { i ->
            val t = i.toDouble() / sr
            val swell = 0.5 + 0.45 * sin(2.0 * PI * 0.11 * t) * sin(2.0 * PI * 0.07 * t)
            val chord = sin(2.0 * PI * 196.0 * t) * 0.35 + sin(2.0 * PI * 246.9 * t) * 0.30 + sin(2.0 * PI * 293.7 * t) * 0.25
            (chord * swell + (rnd.nextDouble() * 2 - 1) * 0.02).toFloat()
        }
        val ambientInfo = TrackAnalyzer(sr).apply { feed(ambient) }.finish()
        assertTrue("Drifting/beatless ambient audio must fail beatSure gate (${ambientInfo.beatSure})", ambientInfo.beatSure < 0.45f)
    }

    @Test fun trackStoreV5PersistsBeatSureAndFlagsLegacyV4CachesForUpgrade() {
        val dir = kotlin.io.path.createTempDirectory("klipzu-dj-store-v5").toFile()
        try {
            val store = TrackStore(dir)
            val peaks = ByteArray(80) { (it * 2).toByte() }
            val bass = ByteArray(80) { it.toByte() }
            val highs = ByteArray(80) { (200 - it).toByte() }
            val mids = ByteArray(80) { 90.toByte() }
            val cues = listOf(1_200L, null, 9_500L, null)
            val info = TrackInfo(124f, 80f, peaks, bass, 12, -10.5f, -3.5f, highs, mids, beatSure = 0.78f)
            store.save("content://test/v5", TrackStore.Saved(info, cues))
            val loadedV5 = store.load("content://test/v5")!!
            assertEquals(cues, loadedV5.cues)
            assertEquals(0.78f, loadedV5.info!!.beatSure, 0.001f)
            assertTrue("v5 cache does not need upgrade", !loadedV5.needsUpgrade)

            // Write a synthetic legacy v4 entry in its own dir so file lookup is 100% deterministic.
            val v4Dir = kotlin.io.path.createTempDirectory("klipzu-dj-store-v4").toFile()
            try {
                val v4Store = TrackStore(v4Dir)
                val v4Key = "content://test/v4legacy"
                v4Store.save(v4Key, TrackStore.Saved(info, cues))
                // Patch version int to 4 and strip trailing beatSure float to match exact v4 binary format.
                val v4File = v4Dir.listFiles()!!.single()
                val v5Bytes = v4File.readBytes()
                val v4Bytes = v5Bytes.copyOf(v5Bytes.size - 4)
                v4Bytes[0] = 0; v4Bytes[1] = 0; v4Bytes[2] = 0; v4Bytes[3] = 4
                v4File.writeBytes(v4Bytes)

                val loadedV4 = v4Store.load(v4Key)!!
                assertEquals("v4 cues preserved", cues, loadedV4.cues)
                assertEquals("v4 bpm loaded non-blockingly", 124f, loadedV4.info!!.bpm, 0.01f)
                assertTrue("v4 cache must be flagged for background upgrade", loadedV4.needsUpgrade)
            } finally {
                v4Dir.deleteRecursively()
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun twoWayOctaveCheckKeepsDense154BpmFullTempoAndHalvesSparse63BpmBallad() {
        val sr = 44_100
        val seconds = 36
        val frames = sr * seconds
        val rnd = Random(154)

        // 1. Dense 153.6 BPM party/rock track (Pump It model): kick on 1 & 3, punchy snare on 2 & 4, driving 8th-note hats/guitars.
        val fastBpm = 153.6
        val fastBeat = 60.0 / fastBpm
        val denseParty = FloatArray(frames) { i ->
            val t = i.toDouble() / sr
            val beatIdx = (t / fastBeat).toInt()
            val sinceBeat = t.mod(fastBeat)
            val sinceEighth = t.mod(fastBeat * 0.5)
            val kick = if (beatIdx % 2 == 0) sin(2.0 * PI * 60.0 * sinceBeat) * exp(-18.0 * sinceBeat) * 0.72 else 0.0
            val snare = if (beatIdx % 2 == 1) ((rnd.nextDouble() * 2 - 1) * 0.45 + sin(2.0 * PI * 210.0 * sinceBeat) * 0.35) * exp(-20.0 * sinceBeat) else 0.0
            val hatGuitar = ((rnd.nextDouble() * 2 - 1) * 0.25 + sin(2.0 * PI * 1400.0 * t) * 0.20) * exp(-28.0 * sinceEighth)
            (kick + snare + hatGuitar).toFloat().coerceIn(-1f, 1f)
        }
        val partyInfo = TrackAnalyzer(sr).apply { feed(denseParty) }.finish()
        assertTrue("Dense 153.6 BPM party track must stay at ~154 BPM, not 76.8 (got ${partyInfo.bpm})", partyInfo.bpm in 151f..156f)

        // 2. Sparse 63 BPM slow R&B ballad (SWV Weak model): deep kick on Beat 1, soft rim on Beat 3, minimal subdivisions.
        val slowBpm = 63.0
        val slowBeat = 60.0 / slowBpm
        val sparseRnb = FloatArray(frames) { i ->
            val t = i.toDouble() / sr
            val sinceBeat = t.mod(slowBeat)
            val kick = sin(2.0 * PI * 54.0 * sinceBeat) * exp(-12.0 * sinceBeat) * 0.75
            val pad = (sin(2.0 * PI * 261.6 * t) + sin(2.0 * PI * 329.6 * t)) * 0.10
            (kick + pad).toFloat().coerceIn(-1f, 1f)
        }
        val rnbInfo = TrackAnalyzer(sr).apply { feed(sparseRnb) }.finish()
        assertTrue("Sparse 63 BPM R&B ballad must resolve to ~63 BPM, not 126 (got ${rnbInfo.bpm})", rnbInfo.bpm in 61f..65f)
    }

    @Test fun autoGainReplayGainMatchesLoudnessAcrossTransitionWithin25Db() {
        val sr = 44_100
        val seconds = 12
        val frames = sr * seconds
        // Track A: quiet -14 dBFS RMS (~0.28 peak sine); Track B: hot -6 dBFS RMS (~0.71 peak sine).
        val quietTrack = FloatArray(frames) { i -> (0.28 * sin(2.0 * PI * 220.0 * i / sr)).toFloat() }
        val hotTrack = FloatArray(frames) { i -> (0.71 * sin(2.0 * PI * 220.0 * i / sr)).toFloat() }
        val infoA = TrackAnalyzer(sr).apply { feed(quietTrack) }.finish()
        val infoB = TrackAnalyzer(sr).apply { feed(hotTrack) }.finish()
        assertTrue("Quiet track gets positive replayGainDb (${infoA.replayGainDb})", infoA.replayGainDb > 1.5f)
        assertTrue("Hot track gets negative replayGainDb (${infoB.replayGainDb})", infoB.replayGainDb < -1.5f)

        // Render both through DjDsp with their replayGainDb trims and compare steady-state RMS.
        val dspA = DjDsp(sr, 1)
        val dspB = DjDsp(sr, 1)
        val outA = quietTrack.copyOf()
        val outB = hotTrack.copyOf()
        dspA.process(outA, frames, DjFxParams(trim = infoA.replayGainDb))
        dspB.process(outB, frames, DjFxParams(trim = infoB.replayGainDb))
        assertTrue("All Auto-Gain samples finite and bounded", outA.all { it.isFinite() && abs(it) <= 1.0f } && outB.all { it.isFinite() && abs(it) <= 1.0f })
        fun rmsDb(x: FloatArray): Double {
            var s = 0.0
            val start = sr * 3
            for (i in start until x.size) s += x[i] * x[i]
            return 10.0 * kotlin.math.log10(s / (x.size - start) + 1e-9)
        }
        val diffDb = abs(rmsDb(outA) - rmsDb(outB))
        assertTrue("Auto-Gain must match -14 dBFS and -6 dBFS tracks within <= 2.5 dB (diff=$diffDb dB)", diffDb <= 2.5)
    }

    @Test fun mixTimelinePeakLimiterStaysFiniteAndClipFreeUnderHotDualDeckAndPads() {
        val sr = 48_000
        val timeline = com.klipzu.app.dj.MixTimeline(sr)
        val deckA = com.klipzu.app.dj.MixTimeline.Source()
        val deckB = com.klipzu.app.dj.MixTimeline.Source()
        val pad = com.klipzu.app.dj.MixTimeline.Source()
        val frames = sr / 2 // 0.5s stereo burst
        val hotA = FloatArray(frames * 2) { i -> (0.95 * sin(2.0 * PI * 60.0 * (i / 2) / sr)).toFloat() }
        val hotB = FloatArray(frames * 2) { i -> (0.95 * sin(2.0 * PI * 110.0 * (i / 2) / sr)).toFloat() }
        val impact = FloatArray(frames * 2) { i -> (0.90 * sin(2.0 * PI * 45.0 * (i / 2) / sr)).toFloat() }

        timeline.place(deckA, 0L)
        timeline.place(deckB, 0L)
        timeline.place(pad, 0L)
        timeline.write(deckA, hotA, frames, 2, sr, 1f, 0L)
        timeline.write(deckB, hotB, frames, 2, sr, 1f, 0L)
        timeline.write(pad, impact, frames, 2, sr, 1f, 0L)

        val mixed = timeline.take(frames.toLong())
        assertEquals(frames * 2, mixed.size)
        val peak = mixed.maxOf { abs(it.toInt()) }
        assertTrue("MixTimeline must produce strong audible signal (peak=$peak)", peak > 20_000)
        assertTrue("MixTimeline must stay bounded within 16-bit PCM without wraparound (peak=$peak)", peak <= 32_767)
        // Verify steady-state tail is cleanly peak-limited below hard full-scale clipping.
        val tailClipped = (sr / 4 until frames).count { f -> abs(mixed[f * 2].toInt()) >= 32_767 }
        assertTrue("PeakLimiter must prevent sustained hard clipping (clipped=$tailClipped)", tailClipped < 32)
    }

    @Test fun kickVsSnarePolarityLocksOntoSubKickWithin15MsAndCalibratesSwungRnbBeatSure() {
        val sr = 44_100
        val seconds = 32
        val frames = sr * seconds
        val rnd = Random(7984)

        // 1. Kick-vs-snare polarity test at 84 BPM: Beat 0/2 has < 120 Hz sub-kick (55 Hz), Beat 1/3 has loud 200Hz-3kHz snare.
        // Start track with snare on beat 0 (t=0.05s) and sub-kick on beat 1 (t=0.05s + beat) to force a polarity flip!
        val bpm84 = 84.0
        val beat84 = 60.0 / bpm84
        val kickOffsetMs = 50.0 + beat84 * 1000.0
        val polarityTrack = FloatArray(frames) { i ->
            val t = i.toDouble() / sr - 0.05
            if (t < 0.0) return@FloatArray 0f
            val beatIdx = (t / beat84).toInt()
            val dt = t - beatIdx * beat84
            val isKick = (beatIdx % 2 == 1)
            val sample = if (isKick) {
                sin(2.0 * PI * 56.0 * dt) * exp(-13.0 * dt) * 0.80
            } else {
                // Loud snare/clap in 200 Hz - 3 kHz with zero < 120 Hz sub-kick
                ((rnd.nextDouble() * 2.0 - 1.0) * 0.55 + sin(2.0 * PI * 240.0 * dt) * 0.45) * exp(-18.0 * dt)
            }
            sample.toFloat().coerceIn(-1f, 1f)
        }
        val info84 = TrackAnalyzer(sr).apply { feed(polarityTrack) }.finish()
        assertTrue("84 BPM track must detect ~84 BPM (got ${info84.bpm})", info84.bpm in 82f..86f)
        assertTrue("Swung/R&B 84 BPM track must pass calibrated beatSure >= 0.62 (got ${info84.beatSure})", info84.beatSure >= 0.62f)
        val period2 = (2.0 * beat84 * 1000.0)
        val errRaw = ((info84.beatMs - kickOffsetMs) % period2 + period2) % period2
        val kickErrMs = minOf(errRaw, period2 - errRaw)
        assertTrue("Beat 1 must lock onto <120Hz sub-kick (<= 15ms, not inverted onto snare; err=${"%.1f".format(kickErrMs)}ms)", kickErrMs <= 15.0)

        // 2. Warm/swung 79 BPM 90s R&B groove (Always Be My Baby model): micro-timing swing + warm keys.
        val bpm79 = 79.0
        val beat79 = 60.0 / bpm79
        val swung79 = FloatArray(frames) { i ->
            val t = i.toDouble() / sr
            val beatIdx = (t / beat79).toInt()
            val swing = if (beatIdx % 2 == 1) 0.012 else 0.0
            val dt = (t - (beatIdx * beat79 + swing)).coerceAtLeast(0.0)
            val drum = if (beatIdx % 2 == 0) {
                sin(2.0 * PI * 58.0 * dt) * exp(-12.0 * dt) * 0.72
            } else {
                ((rnd.nextDouble() * 2.0 - 1.0) * 0.35 + sin(2.0 * PI * 220.0 * dt) * 0.25) * exp(-16.0 * dt)
            }
            val rhodes = (sin(2.0 * PI * 293.7 * t) + 0.6 * sin(2.0 * PI * 440.0 * t)) * 0.14
            (drum + rhodes).toFloat().coerceIn(-1f, 1f)
        }
        val info79 = TrackAnalyzer(sr).apply { feed(swung79) }.finish()
        assertTrue("Swung 79 BPM R&B must resolve to ~79 BPM (got ${info79.bpm})", info79.bpm in 77f..81f)
        assertTrue("Swung 79 BPM R&B must pass calibrated beatSure >= 0.62 (got ${info79.beatSure})", info79.beatSure >= 0.62f)
    }

    @Test fun djHallDottedEchoTimingAndThreeBandEqCarvingAreExactAndClickFree() {
        val sr = 48_000
        val hall = com.klipzu.app.dj.DjHall(sr)
        val beatMs = 500f // 120 BPM -> 3/4 dotted = 375 ms = 18,000 samples
        assertEquals(18_000, hall.dottedDelaySamples(beatMs))
        // Impulse enters at sample 0 and should emerge at sample 18,000.
        hall.dottedNext(1f, 0.5f, beatMs, wet = 0.8f, feedback = 0.5f)
        var peakAt = -1
        var peakVal = 0f
        for (i in 1..20_000) {
            hall.dottedNext(0f, 0f, beatMs, wet = 0.8f, feedback = 0.5f)
            if (abs(hall.l) > peakVal) { peakVal = abs(hall.l); peakAt = i }
        }
        assertTrue("3/4-beat dotted echo impulse must arrive at 18,000 samples (got $peakAt)", abs(peakAt - 18_000) <= 2)
        assertTrue("3/4-beat dotted echo must produce audible tail ($peakVal)", peakVal > 0.3f)

        // 3-band EQ carving via midCutDb/highCutDb must stay finite and click-free.
        val dsp = DjDsp(sr, 2)
        val buf = FloatArray(sr / 2) { i -> (0.5 * sin(2.0 * PI * 1100.0 * (i / 2) / sr)).toFloat() }
        dsp.process(buf, sr / 4, DjFxParams(midCutDb = -4f, highCutDb = -5f, bassOut = 1f))
        assertTrue("3-band EQ carved output must be finite and bounded", buf.all { it.isFinite() && abs(it) <= 1.0f })
    }
}


