package com.klipzu.app

import com.klipzu.app.audio.MixerDsp
import com.klipzu.app.audio.MixerParams
import com.klipzu.app.audio.MixerState
import com.klipzu.app.audio.MixerStore
import com.klipzu.app.audio.PresetCategory
import com.klipzu.app.audio.Presets
import com.klipzu.app.dj.ChopPattern
import com.klipzu.app.dj.DjBrain
import com.klipzu.app.dj.DjDsp
import com.klipzu.app.dj.DjEnergy
import com.klipzu.app.dj.DjFxParams
import com.klipzu.app.dj.DjPersona
import com.klipzu.app.dj.DjStyle
import com.klipzu.app.dj.GenreFlip
import com.klipzu.app.dj.LiveRemixDsp
import com.klipzu.app.dj.SongParts
import com.klipzu.app.dj.TrackInfo
import com.klipzu.app.dj.Trick
import com.klipzu.app.media.Ffmpeg
import com.klipzu.app.studio.ExportQuality
import com.klipzu.app.studio.PixelRect
import com.klipzu.app.studio.StudioOp
import com.klipzu.app.studio.StudioOps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

class V222AudioWatermarkTest {

    @Test
    fun allFiveGenreFlipsProduceClubLoudDrumBedRmsAndStayPeakLimited() {
        val sr = 44100
        val beatMs = 60_000f / 128f
        val barFrames = (beatMs * 4f / 1000f * sr).toInt() // 1 full 4-beat bar

        for (flip in GenreFlip.entries.filter { it != GenreFlip.OFF }) {
            // 1. Standalone synthesized drum-bed RMS (silence in -> pure club drum bed out)
            val remix = LiveRemixDsp(sr)
            remix.syncPlayback(0L, 1f)
            val out = FloatArray(2)
            var sumSq = 0.0
            var rawPeak = 0f
            for (f in 0 until barFrames) {
                remix.processSample(0f, 0f, flip, ChopPattern.OFF, false, 0f, beatMs, 1f, out)
                assertTrue("Non-finite sample in $flip", out[0].isFinite() && out[1].isFinite())
                sumSq += out[0] * out[0].toDouble()
                val a = abs(out[0])
                if (a > rawPeak) rawPeak = a
            }
            val rms = sqrt(sumSq / barFrames)
            assertTrue("Expected club-loud drum RMS > 0.14 for $flip, got $rms", rms > 0.14)
            assertTrue("Expected punchy drum peak > 0.55 for $flip, got $rawPeak", rawPeak > 0.55f)

            // 2. Full DjDsp pipeline with hot music input + Genre Flip -> PeakLimiter guarantees <= 1.0f, finite
            val dsp = DjDsp(sr, 2)
            dsp.syncRemixPlayback(0L, 1f)
            val buf = FloatArray(barFrames * 2) { i ->
                val t = (i / 2).toDouble() / sr
                (sin(2.0 * PI * 80.0 * t) * 0.55 + sin(2.0 * PI * 440.0 * t) * 0.35).toFloat()
            }
            val params = DjFxParams(
                bpm = 128,
                beat = beatMs,
                beatAt = 0f,
                genreFlip = flip,
                deckSpeed = 1f,
            )
            dsp.process(buf, barFrames, params, songMs = 0.0)
            var peak = 0f
            var outSq = 0.0
            for (s in buf) {
                assertTrue("Non-finite DjDsp sample in $flip", s.isFinite())
                val a = abs(s)
                if (a > peak) peak = a
                outSq += s * s.toDouble()
            }
            val outRms = sqrt(outSq / buf.size)
            assertTrue("Expected punchy mixed RMS > 0.18 for $flip, got $outRms", outRms > 0.18)
            assertTrue("PeakLimiter must keep peak <= 1.0f for $flip, got $peak", peak <= 1.0f)
        }
    }

    @Test
    fun midTrackRemixMomentsScheduleOnRemixModeAndRespectCalmTracks() {
        val bpm = 128f
        val beatMs = 60_000f / bpm
        val seconds = 120
        val n = seconds * TrackInfo.PEAKS_PER_SECOND
        val peaks = ByteArray(n) { i ->
            val t = i.toFloat() / TrackInfo.PEAKS_PER_SECOND
            val phrase = (t / (beatMs * 32f / 1000f)).toInt()
            val onBeat = (i * 20f).mod(beatMs) < 60f
            val base = if (phrase % 2 == 1) 190 else 120
            (base + if (onBeat) 45 else 0).coerceAtMost(255).toByte()
        }
        val bass = ByteArray(n) { i ->
            val t = i.toFloat() / TrackInfo.PEAKS_PER_SECOND
            val phrase = (t / (beatMs * 32f / 1000f)).toInt()
            (if (phrase % 2 == 1) 190 else 95).toByte()
        }
        val info = TrackInfo(bpm = bpm, beatMs = 0f, peaks = peaks, bass = bass, beatSure = 0.92f)
        val parts = SongParts.of(info)

        val brain = DjBrain(Random(42)).apply {
            energy = DjEnergy.AGGRESSIVE
            persona = DjPersona.PINOY_FIESTA
        }
        val script = brain.buildScript(parts, DjStyle.PARTY, mixInMs = 8_000f, mixOutMs = 100_000f, mode = DjEnergy.AGGRESSIVE, remixMode = true)
        assertTrue("Expected active mid-track remix moves, got ${script.moves.size}", script.moves.size >= 2)
        assertEquals(GenreFlip.BUDOTS, brain.autoGenreFlipFor(DjStyle.PARTY, DjPersona.PINOY_FIESTA, remixMode = true))
        assertEquals(GenreFlip.OFF, brain.autoGenreFlipFor(DjStyle.ACOUSTIC, DjPersona.PINOY_FIESTA, remixMode = true))

        // Verify 1-beat pre-drop mute on Trick.BASS_DROP in aggressive mode
        val preDropMuteRide = Trick.BASS_DROP.ride(31.5f, aggressive = true)
        assertTrue("Expected deep 1-beat pre-drop mute cut >= 0.90, got ${preDropMuteRide.cut}", preDropMuteRide.cut >= 0.90f)
        assertTrue("Expected ringOut = true on pre-drop mute", preDropMuteRide.ringOut)
    }

    @Test
    fun twentyFourPlusEqPresetsAreNonTinCanCompensatedAndSupportCustomPersistence() {
        assertTrue("Expected at least 24 curated presets, got ${Presets.catalog.size}", Presets.catalog.size >= 24)
        assertEquals("Preset IDs must be unique", Presets.catalog.size, Presets.catalog.map { it.id }.toSet().size)

        // Category chip groupings all populated
        assertTrue(Presets.byCategory(PresetCategory.CLUB_BASS).size >= 5)
        assertTrue(Presets.byCategory(PresetCategory.GENRES).size >= 14)
        assertTrue(Presets.byCategory(PresetCategory.DEVICES_UTILITY).size >= 6)
        assertEquals(Presets.catalog.size, Presets.byCategory(PresetCategory.ALL).size)

        for (preset in Presets.catalog) {
            assertEquals("Preset ${preset.id} must have 10 bands", 10, preset.bands.size)
            assertTrue("Preset ${preset.id} bands out of -6..6 dB", preset.bands.all { it in -6f..6f })
            // Non-"tin can": zero boxy 1 kHz / 2 kHz spikes (> 1.5 dB)
            assertTrue("Preset ${preset.id} 1kHz too harsh: ${preset.bands[5]}", preset.bands[5] <= 1.5f)
            assertTrue("Preset ${preset.id} 2kHz too harsh: ${preset.bands[6]}", preset.bands[6] <= 1.5f)
            assertTrue("Preset ${preset.id} peakBoostDb too high", MixerDsp.peakBoostDb(preset.applyTo(MixerParams())) <= 8.5)

            val preamp = MixerDsp.recommendedPreampDb(preset.bands)
            assertTrue("Preamp must be <= 0 dB for ${preset.id}", preamp <= 0f)

            val dsp = MixerDsp(48000, 2).apply { configure(preset.applyTo(MixerParams(enabled = true, autoLevel = true))) }
            val buf = FloatArray(2048 * 2) { i -> (sin(2.0 * PI * 90.0 * (i / 2) / 48000.0) * 0.85).toFloat() }
            dsp.process(buf, 2048)
            var peak = 0f
            for (s in buf) {
                assertTrue("Non-finite sample in ${preset.id}", s.isFinite())
                if (abs(s) > peak) peak = abs(s)
            }
            assertTrue("Preset ${preset.id} clipped: peak=$peak", peak <= 1.0f)
        }

        // Custom user preset save, JSON round-trip load, select, and delete
        MixerStore.resetForTest(MixerState())
        val customBands = listOf(4.0f, 3.0f, 1.5f, -1.0f, 0f, 0f, 0.5f, 1.5f, 2.0f, 1.5f)
        MixerStore.setParams(MixerParams(enabled = true, bands = customBands, bassDb = 2.0f))
        val saved = MixerStore.saveAs("My Fiesta IEM")
        assertEquals("My Fiesta IEM", saved.name)
        assertFalse(saved.builtIn)
        assertEquals(saved.id, MixerStore.state.value.selected?.id)

        val encoded = MixerStore.encode(MixerStore.state.value)
        val decoded = MixerStore.decode(encoded)
        assertNotNull(decoded)
        assertEquals(1, decoded!!.custom.size)
        assertEquals("My Fiesta IEM", decoded.custom.first().name)
        assertEquals(customBands, decoded.custom.first().bands)

        MixerStore.delete(saved.id)
        assertTrue(MixerStore.state.value.custom.isEmpty())
        assertNull(MixerStore.state.value.selected)
    }

    @Test
    fun watermarkExportQualityBuildsCrf18HighVsCrf22BalancedAndClearSummary() {
        val rect = PixelRect(100, 100, 200, 80)

        val highArgs = StudioOps.videoArgs(
            input = "/in.mp4",
            output = "/out_high.mp4",
            op = StudioOp.SMOOTH,
            rect = rect,
            videoCodec = Ffmpeg.H264,
            quality = ExportQuality.HIGH,
        )
        assertTrue("High quality must use CRF 18", highArgs.windowed(2).any { it == listOf("-crf", "18") })
        assertTrue("High quality must use -preset fast", highArgs.windowed(2).any { it == listOf("-preset", "fast") })
        assertTrue("High quality must preserve audio with -c:a copy", highArgs.windowed(2).any { it == listOf("-c:a", "copy") })

        val balancedArgs = StudioOps.videoArgs(
            input = "/in.mp4",
            output = "/out_bal.mp4",
            op = StudioOp.SMOOTH,
            rect = rect,
            videoCodec = Ffmpeg.H264,
            quality = ExportQuality.BALANCED,
        )
        assertTrue("Balanced quality must use CRF 22", balancedArgs.windowed(2).any { it == listOf("-crf", "22") })
        assertTrue("Balanced quality must preserve audio with -c:a copy", balancedArgs.windowed(2).any { it == listOf("-c:a", "copy") })

        val summary = StudioOps.formatExportSummary(
            beforeBytes = (10.2 * 1024 * 1024).toLong(),
            afterBytes = (5.4 * 1024 * 1024).toLong(),
            width = 1920,
            height = 1080,
            isVideo = true,
        )
        assertEquals("Saved! 10.2 MB -> 5.4 MB • Same 1080p resolution • High-efficiency H.264", summary)
    }
}
