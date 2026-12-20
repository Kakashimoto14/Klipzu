package com.klipzu.app

import com.klipzu.app.ui.browser.AdBlockEngine
import com.klipzu.app.ui.browser.MediaCandidateEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class BrowserAdBlockAndCandidateTest {

    private fun bundledEngine(): AdBlockEngine {
        val candidates = listOf(
            File("src/main/assets/adblock/rules.txt"),
            File("app/src/main/assets/adblock/rules.txt"),
            File("android/app/src/main/assets/adblock/rules.txt"),
        )
        val file = candidates.firstOrNull { it.exists() }
        assertNotNull("Bundled adblock/rules.txt must exist", file)
        return AdBlockEngine.parse(file!!.readText())
    }

    @Test
    fun blocksAdAndTrackerDomainsWhileProtectingVideoCdnsAndFacebookPlayback() {
        val blocker = bundledEngine()
        assertTrue("Expected substantial ruleset", blocker.ruleCount >= 50)

        val fbPage = "https://www.facebook.com/reel/123456789/"

        // Ads & trackers MUST be blocked
        assertTrue(blocker.shouldBlock("https://googleads.g.doubleclick.net/pagead/ads?id=1", fbPage))
        assertTrue(blocker.shouldBlock("https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js", fbPage))
        assertTrue(blocker.shouldBlock("https://cdn.taboola.com/libtrc/feed.js", fbPage))
        assertTrue(blocker.shouldBlock("https://static.criteo.net/js/ld/ld.js", fbPage))
        assertTrue(blocker.shouldBlock("https://www.google-analytics.com/g/collect?v=2", fbPage))
        assertTrue(blocker.shouldBlock("https://an.facebook.com/v2/placement", fbPage))
        assertTrue(blocker.shouldBlock("https://pixel.facebook.com/tr/?id=123", fbPage))
        assertTrue(blocker.shouldBlock("https://cdn.popads.net/pop.js", fbPage))
        assertTrue(blocker.shouldBlock("https://thirdparty-ads.example/vast.xml?adunit=1", fbPage))

        // Legitimate video CDNs & Facebook playback/auth MUST NEVER be blocked
        assertFalse(blocker.shouldBlock("https://video-mnl1-1.xx.fbcdn.net/v/t42.1790-2/reel.mp4?oe=70000000", fbPage))
        assertFalse(blocker.shouldBlock("https://scontent.xx.fbcdn.net/v/t39/thumb.jpg", fbPage))
        assertFalse(blocker.shouldBlock("https://www.facebook.com/login/", fbPage))
        assertFalse(blocker.shouldBlock("https://m.facebook.com/reel/123456789/", fbPage))
        assertFalse(blocker.shouldBlock("https://rr1---sn-abc.googlevideo.com/videoplayback?id=1", "https://www.youtube.com/watch?v=1"))
        assertFalse(blocker.shouldBlock("https://v16-webapp.tiktokcdn.com/video/tos/clip.mp4", "https://www.tiktok.com/@a/video/1"))
        assertFalse(blocker.shouldBlock("https://scontent.cdninstagram.com/v/reel.mp4", "https://www.instagram.com/reel/1/"))

        // Main-frame navigation and disabled state MUST NEVER be blocked
        assertFalse(blocker.shouldBlock("https://doubleclick.net/landing", fbPage, isMainFrame = true))
        assertFalse(blocker.shouldBlock("https://doubleclick.net/ad.js", fbPage, isMainFrame = false, enabled = false))
    }

    @Test
    fun candidateEngineFiltersAdsAndFragmentsWhileRecoveringFacebookStreamsAndOtherVideos() {
        val blocker = bundledEngine()
        val engine = MediaCandidateEngine(blocker)
        val page = "https://www.facebook.com/reel/1130066219853409/"
        val now = 1_750_000_000_000L

        // Ads, non-Facebook byte-range fragments, init segments, thumbnails, tiny files, HTML MUST be rejected
        assertNull(engine.observe("https://googleads.g.doubleclick.net/video/ad.mp4", page, nowMs = now))
        assertNull(engine.observe("https://cdn.other-site.com/v/reel.mp4?bytestart=0&byteend=65536", page, nowMs = now))
        assertNull(engine.observe("https://video.xx.fbcdn.net/v/init.mp4", page, nowMs = now))
        assertNull(engine.observe("https://cdn.example.com/hls/seg-12.m4s", page, nowMs = now))
        assertNull(engine.observe("https://cdn.example.com/thumb/preview.mp4", page, nowMs = now))
        assertNull(engine.observe("https://cdn.example.com/tiny.mp4", page, estimatedSizeBytes = 12_000L, nowMs = now))
        assertNull(engine.observe("https://cdn.example.com/page.mp4", page, mimeType = "text/html", nowMs = now))

        // Expired signed Facebook URL must be rejected
        assertNull(engine.observe("https://video.xx.fbcdn.net/v/old.mp4?oe=65000000", page, nowMs = now))
        assertFalse(engine.hasPlayableVideo(nowMs = now))

        // Facebook MSE range stream MUST be unwrapped (bytestart/byteend stripped) and light up Download!
        val efg = java.util.Base64.getUrlEncoder().withoutPadding()
            .encodeToString("""{"vencode_tag":"dash_v2_720p_h264","xpv_asset_id":1130066219853409}""".toByteArray())
        val fbUnwrapped = engine.observe(
            "https://video-mnl1-1.xx.fbcdn.net/v/t42/reel.mp4?efg=$efg&oe=7F000000&bytestart=0&byteend=65535",
            page,
            nowMs = now,
        )
        assertNotNull(fbUnwrapped)
        assertFalse(fbUnwrapped!!.url.contains("bytestart"))
        assertEquals("720p", fbUnwrapped.qualityHint)
        assertTrue(engine.hasPlayableVideo(nowMs = now))

        // Valid streams (including an unfamiliar CDN domain!) MUST be accepted
        val cUnfamiliar = engine.observe(
            "https://media-node-42.independent-cdn.org/streams/clip_720p.mp4",
            page,
            source = MediaCandidateEngine.Source.NETWORK_REQUEST,
            mimeType = "video/mp4",
            estimatedSizeBytes = 12_000_000L,
            nowMs = now,
        )
        assertNotNull(cUnfamiliar)

        val cHls = engine.observe(
            "https://video.xx.fbcdn.net/v/master_1080p.m3u8?oe=7F000000",
            page,
            source = MediaCandidateEngine.Source.HTML5_VIDEO_DOM,
            mimeType = "application/vnd.apple.mpegurl",
            nowMs = now,
        )
        assertNotNull(cHls)

        // Deduplication: same URL with volatile tracking query param must not create a duplicate
        engine.observe(
            "https://video.xx.fbcdn.net/v/master_1080p.m3u8?oe=7F000000&fbclid=TRACK123&_=999",
            page,
            source = MediaCandidateEngine.Source.NETWORK_REQUEST,
            nowMs = now,
        )

        val ranked = engine.ranked(nowMs = now)
        assertEquals(3, ranked.size)
        assertEquals(MediaCandidateEngine.Kind.HLS, ranked.first().kind)
        assertEquals("1080p", ranked.first().qualityHint)

        // Expiration after staleMs removes stale candidates cleanly
        assertTrue(engine.ranked(nowMs = now + 10 * 60 * 1000L).isEmpty())
    }

    @Test
    fun resolvesBrowserSearchQueriesAndDirectDomains() {
        assertEquals("https://facebook.com", MediaCandidateEngine.resolveBrowserInput("facebook.com"))
        assertEquals("https://m.youtube.com/watch?v=1", MediaCandidateEngine.resolveBrowserInput("https://m.youtube.com/watch?v=1"))
        val search = MediaCandidateEngine.resolveBrowserInput("boxing high guard reel")
        assertTrue(search.startsWith("https://www.google.com/search?q="))
        assertTrue(search.contains("boxing"))
    }
}
