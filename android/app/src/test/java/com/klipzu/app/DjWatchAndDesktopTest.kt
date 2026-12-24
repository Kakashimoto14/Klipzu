package com.klipzu.app

import com.klipzu.app.audio.MixerDsp
import com.klipzu.app.audio.PeakLimiter
import com.klipzu.app.dj.DjDsp
import com.klipzu.app.dj.DjFxParams
import com.klipzu.app.dj.DjMath
import com.klipzu.app.engine.SearchSuggest
import com.klipzu.app.studio.ImageOps
import com.klipzu.app.ui.browser.BrowserMediaHelper
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class DjWatchAndDesktopTest {

    @Test
    fun equalPowerCrossfaderMaintainsConstantPower() {
        val (a0, b0) = DjMath.equalPowerGains(0f)
        assertEquals(1f, a0, 0.001f)
        assertEquals(0f, b0, 0.001f)

        val (ac, bc) = DjMath.equalPowerGains(0.5f)
        assertEquals(1f, ac * ac + bc * bc, 0.001f)
        assertEquals(ac, bc, 0.001f)

        val (a1, b1) = DjMath.equalPowerGains(1f)
        assertEquals(0f, a1, 0.001f)
        assertEquals(1f, b1, 0.001f)
    }

    @Test
    fun bpmFromTapsComputesAccurateTempo() {
        val bpm = DjMath.bpmFromTaps(listOf(1000L, 1500L, 2000L, 2500L))
        assertEquals(120, bpm)
    }

    @Test
    fun djDspProcessesEqKillFilterEchoFlangerReverbWithoutClippingOrNaN() {
        val sr = 44_100
        val frames = 2048
        val dsp = DjDsp(sr, 2)

        fun makeSine(freq: Double): FloatArray {
            val out = FloatArray(frames * 2)
            for (i in 0 until frames) {
                val s = (0.5 * sin(2.0 * PI * freq * i / sr)).toFloat()
                out[i * 2] = s
                out[i * 2 + 1] = s
            }
            return out
        }

        fun rms(buf: FloatArray): Double {
            var sum = 0.0
            for (v in buf) sum += v * v
            return sqrt(sum / buf.size)
        }

        val dry = makeSine(100.0)
        val killed = dry.copyOf()
        dsp.process(killed, frames, DjFxParams(killLow = true))
        assertTrue("LOW kill should strongly attenuate 100 Hz bass", rms(killed) < rms(dry) * 0.35)

        val hpfDsp = DjDsp(sr, 2)
        val hpfBuf = makeSine(100.0)
        hpfDsp.process(hpfBuf, frames, DjFxParams(filterSweep = 0.85f))
        assertTrue("HPF sweep should cut 100 Hz", rms(hpfBuf) < rms(dry) * 0.25)

        val heavyDsp = DjDsp(sr, 2)
        val heavyBuf = makeSine(440.0)
        heavyDsp.process(
            heavyBuf,
            frames,
            DjFxParams(
                low = 0.8f,
                mid = 0.4f,
                high = 0.6f,
                bassBoost = 1f,
                spatialWidth = 1f,
                echoWet = 0.7f,
                flangerWet = 0.6f,
                reverbWet = 0.7f,
                bpm = 128,
            ),
        )
        assertTrue("All samples must be finite and safely limited", heavyBuf.all { it.isFinite() && abs(it) <= 1.0f })
    }

    @Test
    fun desktopSiteUrlRewriterHandlesMajorMobileAndDesktopSites() {
        assertEquals(
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ&app=desktop",
            BrowserMediaHelper.rewriteUrlForDesktopMode("https://m.youtube.com/watch?v=dQw4w9WgXcQ", desktop = true),
        )
        assertEquals(
            "https://m.youtube.com/watch?v=dQw4w9WgXcQ",
            BrowserMediaHelper.rewriteUrlForDesktopMode("https://www.youtube.com/watch?v=dQw4w9WgXcQ&app=desktop", desktop = false),
        )
        assertEquals(
            "https://www.facebook.com/reel/12345",
            BrowserMediaHelper.rewriteUrlForDesktopMode("https://m.facebook.com/reel/12345", desktop = true),
        )
        assertEquals(
            "https://en.wikipedia.org/wiki/Audio",
            BrowserMediaHelper.rewriteUrlForDesktopMode("https://en.m.wikipedia.org/wiki/Audio", desktop = true),
        )
        assertEquals(
            "https://soundcloud.com/artist/track",
            BrowserMediaHelper.rewriteUrlForDesktopMode("https://m.soundcloud.com/artist/track", desktop = true),
        )
        assertEquals(
            "https://x.com/home",
            BrowserMediaHelper.rewriteUrlForDesktopMode("https://mobile.twitter.com/home", desktop = true),
        )
    }

    @Test
    fun searchSuggestParsesFirefoxJsonCleanly() {
        val raw = """["lofi",["lofi hip hop","lofi beats","Lofi Hip Hop","lofi study music"]]"""
        val list = SearchSuggest.parseSuggestionsJson(raw, limit = 8)
        assertEquals(listOf("lofi hip hop", "lofi beats", "lofi study music"), list)
        assertTrue(SearchSuggest.parseSuggestionsJson("invalid json").isEmpty())
    }

    @Test
    fun parseWatchStreamsExtractsProgressiveAdaptiveAndAudioOnly() {
        val sampleJson = """
            {
              "id": "abc12345678",
              "title": "Sample Concert HD",
              "uploader": "LiveStage",
              "description": "Full live concert set",
              "duration": 240,
              "view_count": 125000,
              "thumbnail": "https://i.ytimg.com/vi/abc12345678/hqdefault.jpg",
              "formats": [
                {
                  "format_id": "140",
                  "ext": "m4a",
                  "vcodec": "none",
                  "acodec": "mp4a.40.2",
                  "abr": 128,
                  "url": "https://cdn.example.com/audio140.m4a"
                },
                {
                  "format_id": "18",
                  "ext": "mp4",
                  "height": 360,
                  "vcodec": "avc1.42001E",
                  "acodec": "mp4a.40.2",
                  "url": "https://cdn.example.com/prog360.mp4"
                },
                {
                  "format_id": "137",
                  "ext": "mp4",
                  "height": 1080,
                  "vcodec": "avc1.640028",
                  "acodec": "none",
                  "url": "https://cdn.example.com/video1080.mp4"
                }
              ]
            }
        """.trimIndent()
        val root = Json.parseToJsonElement(sampleJson).jsonObject
        val data = SearchSuggest.parseWatchStreams("https://www.youtube.com/watch?v=abc12345678", root)
        assertEquals("Sample Concert HD", data.title)
        assertEquals("LiveStage", data.channel)

        val hd1080 = data.streams.firstOrNull { it.height == 1080 }
        assertNotNull("Adaptive 1080p stream should be paired with audio", hd1080)
        assertEquals("https://cdn.example.com/video1080.mp4", hd1080!!.videoUrl)
        assertEquals("https://cdn.example.com/audio140.m4a", hd1080.audioUrl)

        val prog360 = data.streams.firstOrNull { it.height == 360 }
        assertNotNull(prog360)
        assertEquals("https://cdn.example.com/prog360.mp4", prog360!!.videoUrl)
        assertEquals(null, prog360.audioUrl)

        val audioOnly = data.streams.firstOrNull { it.isAudioOnly }
        assertNotNull(audioOnly)
        assertEquals("https://cdn.example.com/audio140.m4a", audioOnly!!.audioUrl)
        assertFalse(data.streams.isEmpty())
    }

    @Test
    fun imageOpsDetectsMimeFromMagicBytesEvenWithoutExtension() {
        val tmpPng = File.createTempFile("klipzu_magic", ".bin")
        val tmpHeic = File.createTempFile("klipzu_heic", ".bin")
        try {
            tmpPng.writeBytes(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0, 0, 0, 0, 0))
            assertEquals("image/png", ImageOps.detectMimeFromHints("application/octet-stream", null, "photo", tmpPng))

            tmpHeic.writeBytes(byteArrayOf(0, 0, 0, 24, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(), 'h'.code.toByte(), 'e'.code.toByte(), 'i'.code.toByte(), 'c'.code.toByte(), 0, 0, 0, 0))
            assertEquals("image/heic", ImageOps.detectMimeFromHints(null, null, "IMG_001", tmpHeic))
        } finally {
            tmpPng.delete()
            tmpHeic.delete()
        }
    }

    @Test
    fun limiterKeepsLoudBassUnderTheLimitWithoutBendingIt() {
        val sr = 48_000
        val limiter = PeakLimiter(sr)
        val gains = ArrayList<Float>()
        for (i in 0 until sr) {
            val x = (1.8 * sin(2.0 * PI * 50 * i / sr)).toFloat()
            val g = limiter.next(abs(x))
            assertTrue(abs(x * g) <= MixerDsp.LIMIT + 1e-4f)
            if (i > sr / 2) gains += g
        }
        // A gain that stays put within each wave turns the sound down without adding new tones.
        assertTrue("gain moved ${gains.max() - gains.min()}", gains.max() - gains.min() < 0.01f)
        // Quiet sound comes back to full level.
        repeat(sr) { limiter.next(0.1f) }
        assertEquals(1f, limiter.next(0.1f), 0.01f)
    }
}
