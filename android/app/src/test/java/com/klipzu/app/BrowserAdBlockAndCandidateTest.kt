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

    @Test
    fun braveShieldsBlocksPopupsRedirectsAggressiveSubdomainsAndGeneratesSiteCosmetics() {
        val blocker = bundledEngine()
        assertTrue("Expected v2+ Shields rules", blocker.rulesVersion >= 2)
        assertTrue("Expected rich network ruleset", blocker.networkRuleCount >= 250)
        assertTrue("Expected cosmetic ruleset", blocker.cosmeticRuleCount >= 50)

        val streamPage = "https://watch-free-clips.example/video/42"

        // Aggressive mode blocks unlisted ad/popunder/telemetry subdomains on third-party hosts
        assertTrue(blocker.shouldBlock("https://ads.unlisted-network.xyz/loader.js", streamPage, aggressive = true))
        assertTrue(blocker.shouldBlock("https://popunder.shady-cdn.top/p.js", streamPage, aggressive = true))
        assertTrue(blocker.shouldBlock("https://telemetry.watch-free-clips.example/ping", streamPage, aggressive = true))
        assertTrue(blocker.shouldBlock("https://pl234.effectivegatecpm.com/invoke.js", streamPage, aggressive = true))

        // Never heuristically blocks real .mp4 / .m3u8 media streams on unlisted non-ad hosts
        assertFalse(blocker.shouldBlock("https://media-node-4.watch-free-clips.example/ads/clip_720p.mp4", streamPage, aggressive = true))
        assertFalse(blocker.shouldBlock("https://edge01.independent-video-cdn.org/hls/master.m3u8", streamPage, aggressive = true))

        // Popup & redirect hijack blocking protects streaming sites while preserving same-site & OAuth
        assertTrue(blocker.evaluateNavigation("https://www.popads.net/click?id=9", streamPage).blocked)
        assertTrue(blocker.evaluateNavigation("https://effectivegatecpm.com/lander/1", streamPage).blocked)
        assertTrue(blocker.evaluateNavigation("https://shady-offer.xyz/afu.php?zone=1", streamPage).blocked)
        assertFalse(blocker.evaluateNavigation("https://watch-free-clips.example/video/43", streamPage).blocked)
        assertFalse(blocker.evaluateNavigation("https://accounts.google.com/o/oauth2/auth", streamPage).blocked)

        assertTrue(blocker.evaluatePopup("about:blank", streamPage).blocked)
        assertTrue(blocker.evaluatePopup("https://random-gambling-popup.xyz/promo", streamPage).blocked)
        assertFalse(blocker.evaluatePopup("https://accounts.google.com/signin", streamPage).blocked)

        // VAST video pre-roll detection
        assertTrue(blocker.isVastXmlRequest("https://pubads.g.doubleclick.net/gampad/ads?iu=/123/vast"))
        assertFalse(blocker.isVastXmlRequest("https://cdn.example.com/script.js"))

        // Cosmetic CSS: includes global + site-specific YouTube rules without leaking to unrelated sites
        val ytCss = blocker.cosmeticCssFor("https://m.youtube.com/watch?v=abc", aggressive = true)
        assertTrue(ytCss.contains("ins.adsbygoogle"))
        assertTrue(ytCss.contains("ytm-promoted-sparkles-web-renderer"))
        assertTrue(ytCss.contains("ad-slot-renderer"))

        val genericCss = blocker.cosmeticCssFor("https://example.org/article", aggressive = true)
        assertTrue(genericCss.contains("ins.adsbygoogle"))
        assertFalse(genericCss.contains("ytm-promoted-sparkles-web-renderer"))

        // Cosmetic exception (#@#) works cleanly
        val custom = AdBlockEngine.parse("##.banner-ad\nsafe.example#@#.banner-ad\n")
        assertTrue(custom.cosmeticCssFor("https://other.example/", aggressive = false).contains(".banner-ad"))
        assertFalse(custom.cosmeticCssFor("https://safe.example/", aggressive = false).contains(".banner-ad"))

        // Brave-style tracking parameter stripping keeps video IDs intact
        val stripped = AdBlockEngine.stripTrackingParams(
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ&utm_source=share&fbclid=IwAR123&t=42"
        )
        assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=42", stripped)
        assertEquals(
            "https://www.facebook.com/reel/1130066219853409/",
            AdBlockEngine.stripTrackingParams("https://www.facebook.com/reel/1130066219853409/?fbclid=XYZ&utm_medium=social"),
        )
    }

    @Test
    fun shieldsV3BlocksInVideoAdsYoutubeStreamsAndUpgradesHttps() {
        val blocker = bundledEngine()
        assertTrue("Expected Shields v3+", blocker.rulesVersion >= 3)
        assertTrue("Expected 400+ network rules", blocker.networkRuleCount >= 400)

        val ytPage = "https://m.youtube.com/watch?v=abc123"
        val streamPage = "https://movies-stream.example/watch/99"

        // YouTube video-ad playback streams & ad endpoints MUST be blocked while real videos play!
        assertTrue(blocker.shouldBlock("https://rr2---sn-abc.googlevideo.com/videoplayback?expire=1&oad=1&ctier=L", ytPage))
        assertTrue(blocker.shouldBlock("https://m.youtube.com/api/stats/ads?adunit=1", ytPage))
        assertTrue(blocker.shouldBlock("https://m.youtube.com/ptracking?video_id=1", ytPage))
        assertFalse(blocker.shouldBlock("https://rr2---sn-abc.googlevideo.com/videoplayback?expire=1&itag=18&mime=video/mp4", ytPage))

        // Rotating streaming-site video-ad .mp4/.m3u8 payloads MUST be blocked, while real movies play!
        assertTrue(blocker.shouldBlock("https://cdn-random-9.unlisted.xyz/preroll/casino_ad.mp4", streamPage))
        assertTrue(blocker.shouldBlock("https://cdn-random-9.unlisted.xyz/vast/video_ad_720p.m3u8", streamPage))
        assertTrue(blocker.shouldBlock("https://pl99887766.profitablecpmrate.com/a/b/invoke.js", streamPage))
        assertTrue(blocker.shouldBlock("https://vast.yomeno.xyz/vast.xml", streamPage))
        assertFalse(blocker.shouldBlock("https://edge-video-01.independent-host.net/movies/episode_01_1080p.mp4", streamPage))

        // Brave HTTPS upgrade upgrades public HTTP links while keeping localhost untouched
        assertEquals("https://example.com/watch?v=1", AdBlockEngine.upgradeToHttps("http://example.com/watch?v=1"))
        assertEquals("http://localhost:8080/test", AdBlockEngine.upgradeToHttps("http://localhost:8080/test"))
        assertEquals("http://192.168.1.5/video.mp4", AdBlockEngine.upgradeToHttps("http://192.168.1.5/video.mp4"))

        // BraveShieldsJs scriptlet payload includes YouTube JSON ad pruner, VAST fetch/XHR intercept, & google.ima surrogate
        val script = com.klipzu.app.ui.browser.BraveShieldsJs.buildInjectScript("ins.adsbygoogle{display:none}", aggressive = true, blockPopups = true)
        assertTrue(script.contains("pruneYoutubeAds"))
        assertTrue(script.contains("adPlacements"))
        assertTrue(script.contains("window.google.ima"))
        assertTrue(script.contains("EMPTY_VAST"))
    }

    @Test
    fun browserMediaHelperExtractsSmartTitlesThumbnailsAndSizes() {
        val shortsUrl = "https://m.youtube.com/shorts/dQw4w9WgXcQ?feature=share"
        assertEquals("dQw4w9WgXcQ", com.klipzu.app.ui.browser.BrowserMediaHelper.extractYouTubeVideoId(shortsUrl))
        assertEquals(
            "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg",
            com.klipzu.app.ui.browser.BrowserMediaHelper.resolveThumbnail(listOf(null, ""), shortsUrl),
        )

        // Never returns generic "YouTube" when a real title or author/id exists
        assertEquals(
            "Oh bae look at this wig",
            com.klipzu.app.ui.browser.BrowserMediaHelper.smartTitle(
                listOf("YouTube", "(2) Oh bae look at this wig - YouTube"),
                shortsUrl,
            ),
        )
        assertEquals(
            "CreatorName · YouTube",
            com.klipzu.app.ui.browser.BrowserMediaHelper.smartTitle(
                listOf("YouTube", "m.youtube.com"),
                shortsUrl,
                uploader = "CreatorName",
            ),
        )

        // Audio options include accurate duration-based size estimates (~1.4 MB for 59s @ 192kbps)
        val audioOpts = com.klipzu.app.ui.browser.BrowserMediaHelper.buildDirectAudioOptions(
            "https://cdn.example.com/clip.mp4",
            emptyMap(),
            durationSec = 59.0,
        )
        assertEquals(4, audioOpts.size)
        val mp3192 = audioOpts.first()
        assertNotNull(mp3192.sizeBytes)
        assertTrue(mp3192.sizeBytes!! in 1_300_000L..1_500_000L)
        assertEquals("720p", com.klipzu.app.ui.browser.BrowserMediaHelper.resolutionLabel(720))
        assertEquals("1080p", com.klipzu.app.ui.browser.BrowserMediaHelper.resolutionLabel(1080))
    }

    @Test
    fun youtubeVideoplaybackAudioAndBufferDeduplication() {
        val blocker = bundledEngine()
        val engine = MediaCandidateEngine(blocker)
        val ytPage = "https://m.youtube.com/shorts/dQw4w9WgXcQ"
        val now = 1_750_000_000_000L

        val audio1 = engine.observe(
            "https://rr1---sn-abc.googlevideo.com/videoplayback?expire=1900000000&id=1&itag=140&mime=audio%2Fmp4&rn=1&rbuf=0&ump=1&srfvp=1",
            ytPage,
            nowMs = now,
        )
        assertNotNull(audio1)
        assertEquals(MediaCandidateEngine.Kind.AUDIO, audio1!!.kind)

        // Same stream with rotating YouTube buffer params (rn, rbuf, cpn, pot) MUST deduplicate
        engine.observe(
            "https://rr1---sn-abc.googlevideo.com/videoplayback?expire=1900000000&id=1&itag=140&mime=audio%2Fmp4&rn=9&rbuf=12400&cpn=xyz&pot=abc",
            ytPage,
            nowMs = now + 500L,
        )
        assertEquals(1, engine.ranked(nowMs = now + 500L).size)
    }

    @Test
    fun shieldsV4BlocksErrorMonitorsAndBannerFlashAds() {
        val blocker = bundledEngine()
        assertTrue("Expected Shields v4+", blocker.rulesVersion >= 4)

        val testerPage = "https://adblock-tester.com/"
        // Error Monitoring (Sentry & Bugsnag incl. CloudFront CDN override!)
        assertTrue(blocker.shouldBlock("https://browser.sentry-cdn.com/7.60.0/bundle.min.js", testerPage))
        assertTrue(blocker.shouldBlock("https://d2wy8f7a9ursnm.cloudfront.net/v7/bugsnag.min.js", testerPage))
        assertTrue(blocker.shouldBlock("https://notify.bugsnag.com/", testerPage))

        // Analytics & Contextual
        assertTrue(blocker.shouldBlock("https://static.hotjar.com/c/hotjar-12345.js", testerPage))
        assertTrue(blocker.shouldBlock("https://mc.yandex.ru/metrika/tag.js", testerPage))
        assertTrue(blocker.shouldBlock("https://an.yandex.ru/system/context.js", testerPage))

        // First-party Banner GIF, Static Image, and Flash SWF banners
        assertTrue(blocker.shouldBlock("https://adblock-tester.com/banners/banner.gif", testerPage))
        assertTrue(blocker.shouldBlock("https://adblock-tester.com/images/advmaker_468x60.png", testerPage))
        assertTrue(blocker.shouldBlock("https://adblock-tester.com/flash/banner.swf", testerPage))

        // Cosmetic CSS hides banner & Flash elements
        val css = blocker.cosmeticCssFor(testerPage, aggressive = true)
        assertTrue(css.contains("advmaker"))
        assertTrue(css.contains(".swf"))

        // Real CloudFront non-ad video & regular video CDNs remain unblocked
        assertFalse(blocker.shouldBlock("https://d111111abcdef8.cloudfront.net/videos/clip.mp4", testerPage))
        assertFalse(blocker.shouldBlock("https://media-node-4.watch-free-clips.example/ads/clip_720p.mp4", testerPage))
    }

    @Test
    fun djMathCrossfaderAndBpmAccuracy() {
        val (a0, b0) = com.klipzu.app.dj.DjMath.equalPowerGains(0f)
        assertEquals(1f, a0, 0.001f)
        assertEquals(0f, b0, 0.001f)

        val (aMid, bMid) = com.klipzu.app.dj.DjMath.equalPowerGains(0.5f)
        assertEquals(1f, aMid * aMid + bMid * bMid, 0.001f)

        val (a1, b1) = com.klipzu.app.dj.DjMath.equalPowerGains(1f)
        assertEquals(0f, a1, 0.001f)
        assertEquals(1f, b1, 0.001f)

        // 500ms between taps = exact 120 BPM
        assertEquals(120, com.klipzu.app.dj.DjMath.bpmFromTaps(listOf(1000L, 1500L, 2000L, 2500L)))
    }
}
