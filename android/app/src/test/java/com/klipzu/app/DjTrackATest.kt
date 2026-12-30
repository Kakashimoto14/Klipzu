package com.klipzu.app

import com.klipzu.app.dj.DjBrain
import com.klipzu.app.dj.DjDsp
import com.klipzu.app.dj.DjEnergy
import com.klipzu.app.dj.DjFxParams
import com.klipzu.app.dj.DjKey
import com.klipzu.app.dj.DjPersona
import com.klipzu.app.dj.DjStyle
import com.klipzu.app.dj.DjVideoExporter
import com.klipzu.app.dj.EnergyArc
import com.klipzu.app.dj.FourStemDsp
import com.klipzu.app.dj.MicDuckEnvelope
import com.klipzu.app.dj.MicPreset
import com.klipzu.app.dj.MicPresetDsp
import com.klipzu.app.dj.Mix
import com.klipzu.app.dj.SetlistOptimizer
import com.klipzu.app.dj.StemModelManager
import com.klipzu.app.dj.TrackChapter
import com.klipzu.app.dj.YouTubeChapters
import com.klipzu.app.dj.midi.MidiAction
import com.klipzu.app.dj.midi.MidiControl
import com.klipzu.app.dj.midi.MidiMapper
import com.klipzu.app.dj.midi.MidiParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class DjTrackATest {

    private fun rms(samples: FloatArray, channel: Int, channels: Int = 2, skipFrames: Int = 2000): Float {
        var sum = 0.0
        var count = 0
        val total = samples.size / channels
        for (f in skipFrames until total) {
            val s = samples[f * channels + channel]
            sum += s * s
            count++
        }
        return if (count > 0) sqrt(sum / count).toFloat() else 0f
    }

    private fun stereoTone(freqHz: Double, frames: Int = 9600, rate: Int = 48_000, amp: Float = 0.45f): FloatArray {
        val buf = FloatArray(frames * 2)
        for (f in 0 until frames) {
            val v = (sin(2.0 * PI * freqHz * f / rate) * amp).toFloat()
            buf[f * 2] = v
            buf[f * 2 + 1] = v
        }
        return buf
    }

    @Test
    fun fourStemUnityReconstructionAcrossBands() {
        val rate = 48_000
        for (freq in listOf(80.0, 1000.0, 8000.0)) {
            val dsp = FourStemDsp(rate)
            val dry = stereoTone(freq, frames = 12_000, rate = rate)
            val wet = dry.copyOf()
            // Force active DSP path with slight non-bypass nudge then back to unity 1.0f to exercise filter sum
            val dryRms = rms(dry, 0)
            // First test exact bypass at 1.0f
            assertTrue("All-1.0f stems must be idle/bypass", dsp.isIdle(1f, 1f, 1f, 1f))
            // Now exercise active reconstruction at 0.992f across all 4 stems (forces full 4-band split & sum)
            for (f in 0 until 12_000) {
                dsp.next(wet[f * 2], wet[f * 2 + 1], 0.992f, 0.992f, 0.992f, 0.992f)
                wet[f * 2] = dsp.l
                wet[f * 2 + 1] = dsp.r
            }
            val wetRms = rms(wet, 0)
            val ratio = wetRms / dryRms
            assertTrue("Unity sum at ${freq}Hz drifted: ratio=$ratio", ratio in 0.88f..1.12f)
        }
    }

    @Test
    fun fourStemBassAndVocalKillIsolation() {
        val rate = 48_000
        val dsp = FourStemDsp(rate)
        val bassTone = stereoTone(70.0, frames = 12_000, rate = rate)
        val dryBass = rms(bassTone, 0)
        for (f in 0 until 12_000) {
            dsp.next(bassTone[f * 2], bassTone[f * 2 + 1], 1f, 1f, 0f, 1f)
            bassTone[f * 2] = dsp.l
            bassTone[f * 2 + 1] = dsp.r
        }
        val killedBass = rms(bassTone, 0)
        assertTrue("Killing BAS must strongly attenuate 70 Hz sub-bass (dry=$dryBass, killed=$killedBass)", killedBass < dryBass * 0.55f)

        val dsp2 = FourStemDsp(rate)
        val centerVocal = stereoTone(1000.0, frames = 12_000, rate = rate)
        val dryVoc = rms(centerVocal, 0)
        for (f in 0 until 12_000) {
            dsp2.next(centerVocal[f * 2], centerVocal[f * 2 + 1], 0f, 1f, 1f, 1f)
            centerVocal[f * 2] = dsp2.l
            centerVocal[f * 2 + 1] = dsp2.r
        }
        val killedVoc = rms(centerVocal, 0)
        assertTrue("Killing VOC must strongly attenuate center 1 kHz vocal (dry=$dryVoc, killed=$killedVoc)", killedVoc < dryVoc * 0.30f)
    }

    @Test
    fun truePreFaderSplitCueRoutesMasterLeftAndPflRight() {
        val rate = 48_000
        val dsp = DjDsp(rate, 2)
        val buf = stereoTone(440.0, frames = 12_000, rate = rate, amp = 0.5f)
        // Crossfader is fully on Deck A, so Deck B has splitMasterGain = 0f, yet Deck B's headphone PFL cue is ON (1f).
        val params = DjFxParams(
            splitCue = true,
            splitMasterGain = 0f,
            splitPflGain = 1f,
        )
        dsp.process(buf, 12_000, params)
        val leftRms = rms(buf, 0, skipFrames = 4000)
        val rightRms = rms(buf, 1, skipFrames = 4000)
        assertTrue("Master Left must be silent when splitMasterGain=0f (got $leftRms)", leftRms < 0.005f)
        assertTrue("Pre-Fader Right must carry full cued audio when splitPflGain=1f (got $rightRms)", rightRms > 0.25f)
    }

    @Test
    fun energyArcAndFivePersonasShapeSetlistAndTonePlay() {
        assertEquals(EnergyArc.Stage.WARM_UP, EnergyArc.stage(0, DjPersona.CLUB_RESIDENT))
        assertEquals(EnergyArc.Stage.PEAK_HOUR, EnergyArc.stage(5, DjPersona.CLUB_RESIDENT))
        assertEquals(EnergyArc.Stage.GROOVE_RESET, EnergyArc.stage(7, DjPersona.CLUB_RESIDENT))
        assertEquals(EnergyArc.Stage.FINALE, EnergyArc.stage(8, DjPersona.CLUB_RESIDENT))
        assertEquals(EnergyArc.Stage.BUILD, EnergyArc.stage(0, DjPersona.WORKOUT_ESCALATOR))

        // Workout Escalator prefers upward BPM climb
        val key8A = 21 // A minor (8A)
        val anchor = SetlistOptimizer.Item("A", bpm = 110f, key = key8A, style = DjStyle.PARTY, artist = "Art0", energy = 0.5f)
        val slower = SetlistOptimizer.Item("Slow", bpm = 98f, key = key8A, style = DjStyle.PARTY, artist = "Art1", energy = 0.4f)
        val faster = SetlistOptimizer.Item("Fast", bpm = 116f, key = key8A, style = DjStyle.PARTY, artist = "Art2", energy = 0.7f)
        val ordered = SetlistOptimizer.order(anchor, listOf(slower, faster), emptyList(), 2, persona = DjPersona.WORKOUT_ESCALATOR)
        assertEquals("Workout Escalator should pick upward BPM progression first", "Fast", ordered.first())

        // Tone Play has 2 quantized intro stab loop spans (1 -> 1 then 1/2 -> 1/2) leading into Beat-1 drop
        val loops = Mix.TONE_PLAY.newLoops(16f)
        assertEquals(2, loops.size)
        assertEquals(1f, loops[0].third, 0.001f)
        assertEquals(0.5f, loops[1].third, 0.001f)
        assertEquals(0f, Mix.TONE_PLAY.new(16f, 16f).cut, 0.001f)

        // Battle 3Style persona unlocks TONE_PLAY on beatmatched drops
        val brain = DjBrain().apply {
            energy = DjEnergy.AGGRESSIVE
            persona = DjPersona.BATTLE_3STYLE
        }
        val ctx = DjBrain.TransitionContext(
            from = DjStyle.PARTY,
            to = DjStyle.PARTY,
            beatSureA = 0.85f,
            beatSureB = 0.85f,
            phraseSureA = 0.85f,
            phraseSureB = 0.85f,
            bpmDelta = 0.02f,
            isHalfDouble = false,
            keyCompat = 0,
            deckAVocal = false,
            deckBVocal = false,
            phaseLocked = true,
            together = true,
            keyLock = true,
            deckBDropReady = true,
        )
        val seen = (1..24).map { brain.mix(ctx) }.toSet()
        assertTrue("3Style Battle persona should include TONE_PLAY in rotation (saw $seen)", Mix.TONE_PLAY in seen)
    }

    @Test
    fun micDuckEnvelopeAndPresetsStayBounded() {
        val env = MicDuckEnvelope(48_000)
        var g = 1f
        // ~120 ms of active speech should duck close to -8 dB (0.398f)
        repeat(24) { g = env.stepBlock(speaking = true, frames = 256) }
        assertTrue("Mic Auto-Duck should attenuate music near -8 dB (got $g)", g in 0.38f..0.48f)
        // ~1.5 s of silence should smoothly release back toward 1.0f
        repeat(300) { g = env.stepBlock(speaking = false, frames = 256) }
        assertTrue("Mic Auto-Duck should smoothly release back to unity (got $g)", g > 0.96f)

        val dsp = MicPresetDsp(48_000)
        for (preset in MicPreset.entries) {
            dsp.reset()
            var peak = 0f
            for (i in 0 until 2048) {
                val x = (sin(2.0 * PI * 600.0 * i / 48_000) * 0.6).toFloat()
                val y = dsp.next(x, preset, 500f)
                assertTrue("Output must be finite for $preset", y.isFinite())
                if (abs(y) > peak) peak = abs(y)
            }
            assertTrue("Preset $preset must stay bounded <= 1.0 (peak=$peak)", peak <= 1.0f)
        }
    }

    @Test
    fun midiParserFlx4FourteenBitAndMidiLearnRoundTrip() {
        // Pioneer DDJ-FLX4 14-bit Crossfader MSB (ch6, cc31) + LSB (ch6, cc63)
        val events = MidiParser.parse(byteArrayOf(0xB6.toByte(), 31, 64, 0xB6.toByte(), 63, 0), 0, 6)
        assertEquals(2, events.size)

        val tempDir = Files.createTempDirectory("klipzu-midi-test").toFile()
        try {
            val file = File(tempDir, "midi_map.tsv")
            val mapper = MidiMapper(file)
            val msbAction = mapper.map(events[0])
            assertNotNull("DDJ-FLX4 Crossfader MSB should map", msbAction)
            assertEquals(MidiControl.CROSSFADER, msbAction?.control)
            assertEquals(64f / 127f, msbAction!!.value, 0.01f)
            // LSB pair should refine cleanly without jumping to 0
            val lsbAction = mapper.map(events[1])
            assertNotNull("DDJ-FLX4 Crossfader LSB should combine with MSB", lsbAction)
            assertEquals(MidiControl.CROSSFADER, lsbAction?.control)
            assertEquals(0.5f, lsbAction!!.value, 0.02f)

            // Relative Jog Wheel CW (66 -> +2/64) and CCW (62 -> -2/64)
            val cw = mapper.map(MidiParser.parse(byteArrayOf(0xB0.toByte(), 33, 66), 0, 3).first())
            val ccw = mapper.map(MidiParser.parse(byteArrayOf(0xB0.toByte(), 33, 62), 0, 3).first())
            assertEquals(MidiControl.JOG_A, cw?.control)
            assertEquals(2f / 64f, cw!!.relativeDelta, 0.001f)
            assertEquals(-2f / 64f, ccw!!.relativeDelta, 0.001f)

            // MIDI Learn persists & reloads
            mapper.startLearn(MidiControl.STEM_VOC_A)
            val learned = mapper.map(MidiParser.parse(byteArrayOf(0x90.toByte(), 42, 127), 0, 3).first())
            assertNull("Learning event should bind without firing immediately", learned)
            assertNull("Learning target should auto-clear after binding", mapper.learningControl)

            val reloaded = MidiMapper(file)
            val stemAction = reloaded.map(MidiParser.parse(byteArrayOf(0x90.toByte(), 42, 127), 0, 3).first())
            assertNotNull("Reloaded MIDI Learn mapping should fire", stemAction)
            assertEquals(MidiControl.STEM_VOC_A, stemAction?.control)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun stemModelManagerAndYouTubeChaptersAndVisualizerArgs() {
        val tempDir = Files.createTempDirectory("klipzu-stems-test").toFile()
        try {
            val mgr = StemModelManager(tempDir)
            val bytes = byteArrayOf(1, 2, 3, 4)
            val sha = "9f64a747e1b97f131fabb6b447296c9b6f0201e79fb3c5356e6c77e89b6a806a"
            val spec = com.klipzu.app.dj.StemModelSpec("htdemucs", "1.0", sha, bytes.size.toLong())
            assertFalse(mgr.isInstalled(spec))
            val modelFile = mgr.modelFile(spec).apply {
                parentFile?.mkdirs()
                writeBytes(bytes)
            }
            assertTrue(mgr.verifySha256(modelFile, sha))
            assertTrue(mgr.isInstalled(spec))
        } finally {
            tempDir.deleteRecursively()
        }

        val chapters = listOf(
            TrackChapter("Always Be My Baby", "Mariah Carey", 0L, 79f, "7B"),
            TrackChapter("Dilemma", "Nelly", 102_000L, 84f, "8B"),
        )
        val formatted = YouTubeChapters.format(chapters)
        assertTrue(formatted.contains("00:00 Mariah Carey - Always Be My Baby"))
        assertTrue(formatted.contains("01:42 Nelly - Dilemma"))

        val args = DjVideoExporter.buildVisualizerArgs(
            audioPath = "/tmp/dj_mix.m4a",
            outputPath = "/tmp/dj_vis_out.mp4",
            durationSec = 4.0,
            aspect9x16 = true,
            chapters = chapters,
            overlayPngs = listOf(Triple("/tmp/card_0.png", 0.0, 3.8)),
            hasShowFreqs = false,
            videoCodec = listOf("-c:v", "libx264", "-preset", "veryfast", "-crf", "23"),
        )
        assertTrue(args.contains("-filter_complex"))
        assertTrue(args.any { it.contains("showwaves=") && it.contains("overlay=0:0:enable='between(t,") })

        // Dump real ffmpeg visualizer args when DJ_VIS_ARGS_DIR is set by CI
        System.getenv("DJ_VIS_ARGS_DIR")?.takeIf { it.isNotBlank() }?.let { dir ->
            val outDir = File(dir).apply { mkdirs() }
            File(outDir, "vis_args.txt").writeText(args.joinToString("\n"), Charsets.UTF_8)
        }
    }
}
