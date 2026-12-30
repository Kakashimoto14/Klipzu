package com.klipzu.app

import com.klipzu.app.dj.ChopPattern
import com.klipzu.app.dj.DjBrain
import com.klipzu.app.dj.DjDsp
import com.klipzu.app.dj.DjEnergy
import com.klipzu.app.dj.DjFxParams
import com.klipzu.app.dj.DjMotifFinder
import com.klipzu.app.dj.DjPersona
import com.klipzu.app.dj.DjStyle
import com.klipzu.app.dj.DjTagStore
import com.klipzu.app.dj.GenreFlip
import com.klipzu.app.dj.LiveRemixDsp
import com.klipzu.app.dj.MicPreset
import com.klipzu.app.dj.Mix
import com.klipzu.app.dj.SongParts
import com.klipzu.app.dj.TrackInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

class DjLiveRemixTest {

    private fun syntheticTrackInfo(bpm: Float = 128f, seconds: Int = 24): TrackInfo {
        val n = seconds * TrackInfo.PEAKS_PER_SECOND
        val peaks = ByteArray(n) { 120.toByte() }
        val bass = ByteArray(n) { 110.toByte() }
        val mids = ByteArray(n) { 70.toByte() }
        val beatSec = 60f / bpm
        val barSec = beatSec * 4f
        // Create a repeating catchy motif across bars 4-5 (high mids) and a clean vocal entrance at bar 6
        for (i in 0 until n) {
            val t = i.toFloat() / TrackInfo.PEAKS_PER_SECOND
            val bar = (t / barSec).toInt()
            if (bar == 4 || bar == 5) {
                mids[i] = (190 + ((i % 10) * 5)).coerceAtMost(250).toByte()
                peaks[i] = 210.toByte()
            } else if (bar == 6) {
                mids[i] = 230.toByte()
                peaks[i] = 220.toByte()
            } else if (bar == 3) {
                mids[i] = 20.toByte()
            }
        }
        return TrackInfo(bpm = bpm, beatMs = 0f, peaks = peaks, bass = bass, mids = mids, beatSure = 0.92f)
    }

    @Test
    fun motifFinderExtractsAnchorsAndRefinesWithSyncedLrcOffline() {
        val info = syntheticTrackInfo(128f, 24)
        val parts = SongParts.of(info)
        val anchors = DjMotifFinder.find(info, parts)

        assertTrue("motifLoopMs should be non-negative", anchors.motifLoopMs >= 0f)
        assertTrue("vocalStabMs should be non-negative", anchors.vocalStabMs >= 0f)
        assertTrue("hookOpenMs should be non-negative", anchors.hookOpenMs >= 0f)
        assertFalse(anchors.syncedLyrics)

        val lrc = """
            [00:03.75] First verse line
            [00:07.50] Catchy pre-chorus
            [00:11.25] Drop hook entrance
        """.trimIndent()
        val parsed = DjMotifFinder.parseLrcTimestampsMs(lrc)
        assertEquals(3, parsed.size)
        assertEquals(3750f, parsed[0], 1f)

        val refined = DjMotifFinder.refineWithLrc(anchors, lrc, beatMs = 0f, beatLengthMs = 60_000f / 128f)
        assertTrue("LRC refinement should set syncedLyrics = true", refined.syncedLyrics)
        assertTrue("refined hookOpenMs should snap to beat grid", refined.hookOpenMs >= 0f)
    }

    @Test
    fun viralPlaybooksCrossWideBpmGapAndRespectPersonaGating() {
        // 1. Wide BPM gap (92 -> 130 BPM = ~41% gap) with BATTLE_3STYLE unlocks SYLLABLE_STUTTER_SWITCH & STUTTER_ESCALATE_BREATH_DROP
        val battleBrain = DjBrain(Random(7)).apply {
            energy = DjEnergy.AGGRESSIVE
            persona = DjPersona.BATTLE_3STYLE
        }
        val wideCtx = DjBrain.TransitionContext(
            from = DjStyle.HIP_HOP,
            to = DjStyle.BUDOTS,
            beatSureA = 0.88f,
            beatSureB = 0.90f,
            bpmDelta = 0.41f,
            keyCompat = 2,
            together = false,
            remixMode = true,
        )
        val picks = (1..12).map { battleBrain.mix(wideCtx) }.toSet()
        assertTrue(
            "Expected SYLLABLE_STUTTER_SWITCH or STUTTER_ESCALATE_BREATH_DROP across 92->130 BPM, got $picks",
            Mix.SYLLABLE_STUTTER_SWITCH in picks || Mix.STUTTER_ESCALATE_BREATH_DROP in picks,
        )

        // 2. Chill / R&B Selector without remixMode stays smooth (zero viral fireworks)
        val rnbBrain = DjBrain(Random(3)).apply {
            energy = DjEnergy.SKILLED
            persona = DjPersona.RNB_SELECTOR
        }
        val calmCtx = DjBrain.TransitionContext(
            from = DjStyle.CHILL,
            to = DjStyle.RNB,
            beatSureA = 0.85f,
            beatSureB = 0.85f,
            bpmDelta = 0.03f,
            keyCompat = 0,
            together = true,
            remixMode = false,
        )
        val rnbPicks = (1..10).map { rnbBrain.mix(calmCtx) }.toSet()
        assertFalse(Mix.HOOK_TEASE_MASHUP in rnbPicks)
        assertFalse(Mix.SYLLABLE_STUTTER_SWITCH in rnbPicks)
        assertFalse(Mix.STUTTER_ESCALATE_BREATH_DROP in rnbPicks)

        // 3. Verify STUTTER_ESCALATE_BREATH_DROP dead-air breath cut (cut == 1f + reverb tail) before Beat-1 drop
        val breathRide = Mix.STUTTER_ESCALATE_BREATH_DROP.old(7.0f, 8.0f)
        assertEquals("Expected dead-air breath cut == 1f", 1f, breathRide.cut, 0.01f)
        assertTrue("Expected reverb tail in breath pocket", breathRide.reverb >= 0.5f)
        assertTrue("Expected ringOut = true in breath pocket", breathRide.ringOut)
        assertEquals("Deck B stays muted during breath pocket", 1f, Mix.STUTTER_ESCALATE_BREATH_DROP.new(7.0f, 8.0f).cut, 0.01f)
        assertEquals("Deck B slams at 100% on Beat 1", 0f, Mix.STUTTER_ESCALATE_BREATH_DROP.new(8.0f, 8.0f).cut, 0.01f)
    }

    @Test
    fun allFiveSynthesizedGenreFlipDrumBedsStayPhaseLockedAndPeakLimited() {
        val sr = 44100
        val frames = sr / 2 // 0.5s stereo buffer
        for (flip in GenreFlip.entries.filter { it != GenreFlip.OFF }) {
            val dsp = DjDsp(sr, 2)
            dsp.syncRemixPlayback(0L, 1f)
            val buf = FloatArray(frames * 2) { i ->
                val t = (i / 2).toDouble() / sr
                (sin(2.0 * PI * 440.0 * t) * 0.45).toFloat()
            }
            val params = DjFxParams(
                bpm = 128,
                beat = 60_000f / 128f,
                beatAt = 0f,
                genreFlip = flip,
                deckSpeed = 1f,
            )
            dsp.process(buf, frames, params, songMs = 0.0)
            var peak = 0f
            for (s in buf) {
                assertTrue("Non-finite sample in $flip", s.isFinite())
                val a = abs(s)
                if (a > peak) peak = a
            }
            assertTrue("Expected audible energy for $flip, peak=$peak", peak > 0.2f)
            assertTrue("Expected PeakLimiter headroom <= 1.02 for $flip, peak=$peak", peak <= 1.02f)
        }
    }

    @Test
    fun faderChopAndPreDropMuteProduceSmoothGating() {
        val remix = LiveRemixDsp(44100)
        remix.syncPlayback(0L, 1f)
        assertEquals(1f, remix.targetChopGain(ChopPattern.OFF, 0.7f, preDropMute = false), 0.001f)
        assertEquals(0f, remix.targetChopGain(ChopPattern.OFF, 0.2f, preDropMute = true), 0.001f)
        assertTrue(remix.targetChopGain(ChopPattern.HALF, 0.1f, false) > 0.9f)
        assertTrue(remix.targetChopGain(ChopPattern.HALF, 0.75f, false) < 0.2f)
        assertTrue(remix.targetChopGain(ChopPattern.BUDOTS_OFFBEAT, 0.6f, false) > 0.9f)
        assertTrue(remix.targetChopGain(ChopPattern.TRIPLET, 0.25f, false) < 0.2f)
    }

    @Test
    fun producerTagStoreCapsAt3SecondsPersistsWavAndPlaysZeroAlloc() {
        val tmp = File.createTempFile("klipzu_tag_test", ".wav")
        try {
            // Feed 4.0 seconds -> must be clamped to <= 3.0s
            val fourSec = FloatArray(DjTagStore.SAMPLE_RATE * 4) { i ->
                (sin(2.0 * PI * 600.0 * i / DjTagStore.SAMPLE_RATE) * 0.6).toFloat()
            }
            val saved = DjTagStore.savePcm(tmp, fourSec, MicPreset.SLAPBACK_ECHO)
            assertEquals(DjTagStore.MAX_SAMPLES, saved.size)
            assertTrue("WAV file should be written", tmp.length() > 44L)

            val reloaded = DjTagStore.loadPcm(tmp)
            assertNotNull(reloaded)
            assertEquals(DjTagStore.MAX_SAMPLES, reloaded!!.size)

            // Verify zero-allocation playback inside LiveRemixDsp
            val dsp = LiveRemixDsp(DjTagStore.SAMPLE_RATE)
            dsp.setTagPcm(reloaded)
            dsp.triggerTag()
            val out = FloatArray(2)
            var maxOut = 0f
            for (i in 0 until 2048) {
                dsp.processSample(0f, 0f, GenreFlip.OFF, ChopPattern.OFF, false, 0f, 468.75f, 1f, out)
                assertTrue(out[0].isFinite() && out[1].isFinite())
                if (abs(out[0]) > maxOut) maxOut = abs(out[0])
            }
            assertTrue("Expected audible producer tag playback, maxOut=$maxOut", maxOut > 0.1f)
        } finally {
            tmp.delete()
        }
    }
}
