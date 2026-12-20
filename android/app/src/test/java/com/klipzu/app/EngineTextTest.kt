package com.klipzu.app

import com.klipzu.app.data.AppSettings
import com.klipzu.app.data.Redact
import com.klipzu.app.engine.ErrorKind
import com.klipzu.app.engine.Errors
import com.klipzu.app.engine.Progress
import com.klipzu.app.ui.Platforms
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineTextTest {
    @Test fun clipboardLinkPreviewIsEnabledByDefaultWithoutAutoDownload() {
        val settings = AppSettings()
        assertTrue(settings.clipboardSuggest)
        assertTrue(settings.clipboardAutoAnalyze)
        assertFalse(settings.clipboardAutoDownload)
    }

    @Test fun classifiesCommonErrors() {
        assertEquals(ErrorKind.PRIVATE, Errors.classify("ERROR: [TikTok] 123: This video is private"))
        assertEquals(ErrorKind.AUTH, Errors.classify("ERROR: [youtube] abc: Sign in to confirm you're not a bot"))
        assertEquals(ErrorKind.RATE_LIMIT, Errors.classify("ERROR: Unable to download: HTTP Error 429: Too Many Requests"))
        assertEquals(ErrorKind.SERVER, Errors.classify("ERROR: HTTP Error 503: Service Unavailable"))
        assertEquals(ErrorKind.UNSUPPORTED, Errors.classify("ERROR: Unsupported URL: https://example.com/"))
        assertEquals(ErrorKind.NO_SPACE, Errors.classify("OSError: [Errno 28] No space left on device"))
        assertEquals(ErrorKind.STORAGE, Errors.classify("OSError: [Errno 36] File name too long"))
        assertEquals(ErrorKind.DRM, Errors.classify("ERROR: This video is DRM protected"))
        assertEquals(ErrorKind.NETWORK, Errors.classify("ERROR: <urlopen error [Errno -2] Name or service not known>"))
        assertEquals(ErrorKind.UNKNOWN, Errors.classify(""))
    }

    @Test fun readsKlipzuProgressLine() {
        val t = Progress.parse("[download]  50.0% of 10.00MiB at 1.00MiB/s ETA 00:05 KLIPZU 5242880 10485760 NA 1048576")
        assertNotNull(t)
        assertEquals(50f, t!!.percent!!, 0.01f)
        assertEquals(5L, t.etaSec)
        assertEquals(5242880L, t.downloaded)
        assertEquals(10485760L, t.total)
        assertEquals(1048576L, t.speedBps)
    }

    @Test fun usesEstimateWhenTotalUnknown() {
        val t = Progress.parse("[download]  25.0% of ~4.00MiB at 1.00MiB/s ETA 00:03 KLIPZU 1048576 NA 4194304.0 NA")!!
        assertEquals(25f, t.percent!!, 0.5f)
        assertEquals(4194304L, t.total)
        assertEquals(0L, t.speedBps)
    }

    @Test fun readsPlainYtDlpAndAria() {
        assertEquals(12.5f, Progress.parse("[download]  12.5% of 3.00MiB at 500KiB/s ETA 01:02")!!.percent!!, 0.01f)
        assertEquals(62L, Progress.parse("[download]  12.5% of 3.00MiB at 500KiB/s ETA 01:02")!!.etaSec)
        val aria = Progress.parse("[#a1b2c3 1.0MiB/4.0MiB(25%) CN:16 DL:2.0MiB ETA:2s]")!!
        assertEquals(25f, aria.percent!!, 0.01f)
        assertEquals(1024L * 1024, aria.downloaded)
        assertEquals(2L * 1024 * 1024, aria.speedBps)
        assertNull(Progress.parse("[info] Writing video metadata"))
    }

    @Test fun redactsSecrets() {
        val raw = "Cookie: sessionid=abc123\n--cookies /data/x/cookies.txt\nAuthorization: Bearer abcdefghijklmnop\n" +
            "https://cdn.site.com/v.mp4?token=SECRET&sig=XYZ"
        val out = Redact.text(raw)
        assertFalse(out.contains("abc123"))
        assertFalse(out.contains("cookies.txt"))
        assertFalse(out.contains("abcdefghijklmnop"))
        assertFalse(out.contains("SECRET"))
        assertTrue(out.contains("cdn.site.com"))
    }

    @Test fun recognisesFacebookShareRedirects() {
        assertTrue(Platforms.isFacebookShareLink("https://www.facebook.com/share/r/1AHXfmQ5Cj/"))
        assertTrue(Platforms.isFacebookShareLink("https://facebook.com/share/r/abc123"))
        assertFalse(Platforms.isFacebookShareLink("https://www.facebook.com/reel/123456"))
        assertFalse(Platforms.isFacebookShareLink("https://example.com/share/r/abc123"))
    }

    @Test fun recognisesDrmServicesAndCollections() {
        assertTrue(Platforms.isDrmService("https://www.netflix.com/watch/123"))
        assertTrue(Platforms.isDrmService("https://www.crunchyroll.com/watch/x"))
        assertFalse(Platforms.isDrmService("https://www.tiktok.com/@a/video/1"))
        assertTrue(Platforms.looksLikeCollection("https://www.youtube.com/playlist?list=PL123"))
    }
}
