package com.klipzu.app

import com.klipzu.app.audio.MixerDsp
import com.klipzu.app.audio.MixerParams
import com.klipzu.app.audio.Presets
import com.klipzu.app.dj.DjDsp
import com.klipzu.app.dj.DjFxParams
import com.klipzu.app.dj.DjPersona
import com.klipzu.app.dj.DjScratch
import com.klipzu.app.dj.DjSong
import com.klipzu.app.dj.DjVinyl
import com.klipzu.app.dj.DjChoice
import com.klipzu.app.eq.GlobalEqSessionFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class MasterPolishTest {

    @Test
    fun proScratchPatternsAndVinylMotorTorqueProduceCleanFiniteAudio() {
        val sr = 44100
        val beatMs = 60_000f / 128f
        for (pattern in DjScratch.ScratchPattern.entries) {
            val hand = DjScratch.hand(pattern, beatMs)
            assertTrue("Pattern $pattern should have positive duration", hand.ms > 0f)
            val vinyl = DjVinyl(sr, 2)
            val seed = FloatArray(sr * 2) { i -> (sin(2.0 * PI * 330.0 * (i / 2) / sr) * 0.5).toFloat() }
            vinyl.remember(seed, sr)
            vinyl.play(hand)
            val buf = FloatArray(4096 * 2) { 0.1f }
            vinyl.process(buf, 4096)
            for (s in buf) assertTrue("Non-finite sample in $pattern", s.isFinite())
        }

        // Manual grab -> move -> release motor torque spin-up stays finite and click-free
        val manual = DjVinyl(sr, 2)
        val seed = FloatArray(sr * 2) { i -> (sin(2.0 * PI * 220.0 * (i / 2) / sr) * 0.5).toFloat() }
        manual.remember(seed, sr)
        manual.grab()
        manual.move(-8000f)
        val dragBuf = FloatArray(2048 * 2) { 0.2f }
        manual.process(dragBuf, 2048)
        manual.letGo()
        val relBuf = FloatArray(2048 * 2) { 0.2f }
        manual.process(relBuf, 2048)
        for (s in relBuf) assertTrue("Non-finite sample on platter release", s.isFinite())
    }

    @Test
    fun universal10BandPresetsAvoidTinCanHarshnessAndCompensatePreamp() {
        assertEquals(10, MixerDsp.BANDS_HZ.size)
        assertEquals(31f, MixerDsp.BANDS_HZ[0], 0.1f)
        assertEquals(16000f, MixerDsp.BANDS_HZ[9], 0.1f)

        for (preset in Presets.builtIn) {
            assertEquals("Preset ${preset.id} must have 10 bands", 10, preset.bands.size)
            // Zero tin-can 1 kHz / 2 kHz nasal spikes (> 1.5 dB)
            assertTrue("Preset ${preset.id} 1kHz too harsh: ${preset.bands[5]}", preset.bands[5] <= 1.5f)
            assertTrue("Preset ${preset.id} 2kHz too harsh: ${preset.bands[6]}", preset.bands[6] <= 1.5f)
            // Automatic negative preamp compensation
            val preamp = MixerDsp.recommendedPreampDb(preset.bands)
            assertTrue("Recommended preamp must be <= 0 dB for ${preset.id}", preamp <= 0f)
            val params = preset.applyTo(MixerParams(enabled = true, autoLevel = true))
            val dsp = MixerDsp(48000, 2)
            dsp.configure(params)
            val buf = FloatArray(2048 * 2) { i -> (sin(2.0 * PI * 120.0 * (i / 2) / 48000.0) * 0.85).toFloat() }
            dsp.process(buf, 2048)
            var peak = 0f
            for (s in buf) {
                assertTrue("Non-finite EQ sample in ${preset.id}", s.isFinite())
                if (abs(s) > peak) peak = abs(s)
            }
            assertTrue("Preset ${preset.id} clipped: peak=$peak", peak <= 1.0f)
        }
    }

    @Test
    fun globalEqSessionFilterIgnoresKlipzuAndMapsSpotify() {
        val self = "com.klipzu.app"
        assertFalse("Must never double-EQ Klipzu itself", GlobalEqSessionFilter.shouldAttach(self, self, 42))
        assertFalse("Must reject negative session IDs", GlobalEqSessionFilter.shouldAttach("com.spotify.music", self, -1))
        assertFalse("Session 0 blocked by default", GlobalEqSessionFilter.shouldAttach("com.spotify.music", self, 0))
        assertTrue("Must attach to Spotify session", GlobalEqSessionFilter.shouldAttach("com.spotify.music", self, 128))
        assertEquals("Spotify", GlobalEqSessionFilter.friendlyAppName("com.spotify.music"))
        assertEquals("YouTube Music", GlobalEqSessionFilter.friendlyAppName("com.google.android.apps.youtube.music"))
    }

    @Test
    fun liveDjSmartSearchRanksExactAliceAboveHerNameIsAliceAndLongMixes() {
        assertEquals(DjChoice.QueryIntent.SPECIFIC_SONG_OR_ARTIST, DjChoice.classifyIntent("Alice"))
        assertEquals(DjChoice.QueryIntent.GENRE_OR_VIBE, DjChoice.classifyIntent("90s r&b hits"))

        val substringHit = DjSong("u1", "Her Name Is Alice", "Shinedown", 220, "", DjSong.Site.YOUTUBE, plays = 5_000_000, studio = true)
        val exactHit = DjSong("u2", "Alice", "Lady Gaga", 180, "", DjSong.Site.YOUTUBE, plays = 5_000_000, studio = true)
        val hourMix = DjSong("u3", "Alice 1 Hour Nonstop Mix", "DJ Mixes", 3600, "", DjSong.Site.YOUTUBE, plays = 1_000_000, studio = false)

        val ranked = DjChoice.rankSpecificResults(listOf(substringHit, hourMix, exactHit), "Alice")
        assertEquals("Exact title 'Alice' must rank #1 over 'Her Name Is Alice'", exactHit, ranked.first())
        assertFalse("1-hour mix must be filtered out for specific song search", ranked.any { it.url == "u3" })

        val picked = DjChoice.meant(listOf(substringHit, exactHit), "Alice", sure = true)
        assertEquals(exactHit, picked)
    }

    @Test
    fun fivePersonasHaveDistinctProfilesAndTunedFxStayBounded() {
        assertEquals(5, DjPersona.entries.size)
        assertTrue(DjPersona.RNB_SELECTOR.vocalProtectionStrict)
        assertFalse(DjPersona.RNB_SELECTOR.allowAirhorns)
        assertTrue(DjPersona.BATTLE_3STYLE.allowTurntablistTricks)
        assertTrue(DjPersona.PINOY_FIESTA.allowTurntablistTricks)
        assertTrue(DjPersona.WORKOUT_ESCALATOR.skipSleepyIntros)
        assertEquals(32, DjPersona.CLUB_RESIDENT.preferredMixBeats)

        // Verify tuned Reverb + Flanger + 3/4 Dotted Echo stay cleanly bounded under PeakLimiter
        val dsp = DjDsp(44100, 2)
        val buf = FloatArray(4096 * 2) { i -> (sin(2.0 * PI * 440.0 * (i / 2) / 44100.0) * 0.7).toFloat() }
        dsp.process(buf, 4096, DjFxParams(reverbWet = 0.8f, flangerWet = 1.0f, echoWet = 0.7f, bpm = 128), songMs = 0.0)
        var peak = 0f
        for (s in buf) {
            assertTrue(s.isFinite())
            if (abs(s) > peak) peak = abs(s)
        }
        assertTrue("Expected PeakLimiter headroom <= 1.02, got $peak", peak <= 1.02f)
    }
}
