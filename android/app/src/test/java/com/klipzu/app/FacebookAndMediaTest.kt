package com.klipzu.app

import com.klipzu.app.engine.Engine
import com.klipzu.app.engine.ErrorKind
import com.klipzu.app.engine.Errors
import com.klipzu.app.engine.FacebookUrl
import com.klipzu.app.engine.Media
import com.klipzu.app.engine.Progress
import com.klipzu.app.engine.RequestExtras
import com.klipzu.app.media.MediaVerifier
import com.klipzu.app.ui.Platforms
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FacebookAndMediaTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    @Test
    fun normalizesAllFacebookUrlVariants() {
        val reel = FacebookUrl.normalize("https://m.facebook.com/reel/1234567890/?mibextid=abc&rdid=xyz")
        assertEquals(FacebookUrl.Kind.CANONICAL_REEL, reel.kind)
        assertEquals("https://www.facebook.com/reel/1234567890/", reel.url)
        assertEquals("1234567890", reel.videoId)
        assertFalse(reel.needsRedirectResolution)

        val watch = FacebookUrl.normalize("https://www.facebook.com/watch/?v=987654321&ref=sharing")
        assertEquals(FacebookUrl.Kind.CANONICAL_WATCH, watch.kind)
        assertEquals("https://www.facebook.com/watch/?v=987654321", watch.url)

        val videoPhp = FacebookUrl.normalize("https://mbasic.facebook.com/video.php?v=555666777&fbclid=zzz")
        assertEquals(FacebookUrl.Kind.CANONICAL_VIDEO, videoPhp.kind)
        assertEquals("https://www.facebook.com/watch/?v=555666777", videoPhp.url)

        val userVideos = FacebookUrl.normalize("https://www.facebook.com/somepage/videos/1122334455/")
        assertEquals(FacebookUrl.Kind.CANONICAL_VIDEO, userVideos.kind)
        assertEquals("https://www.facebook.com/watch/?v=1122334455", userVideos.url)

        val shareR = FacebookUrl.normalize("https://www.facebook.com/share/r/1AHXfmQ5Cj/?mibextid=wwXIfr")
        assertEquals(FacebookUrl.Kind.SHARE_REDIRECT, shareR.kind)
        assertTrue(shareR.needsRedirectResolution)
        assertEquals("https://www.facebook.com/share/r/1AHXfmQ5Cj/", shareR.url)

        val shareV = FacebookUrl.normalize("https://m.facebook.com/share/v/abcXYZ123/")
        assertEquals(FacebookUrl.Kind.SHARE_REDIRECT, shareV.kind)
        assertTrue(Platforms.isFacebookShareLink("https://m.facebook.com/share/v/abcXYZ123/"))

        val shareP = FacebookUrl.normalize("https://facebook.com/share/p/postToken99/")
        assertEquals(FacebookUrl.Kind.SHARE_REDIRECT, shareP.kind)
        assertTrue(Platforms.isFacebookShareLink("https://facebook.com/share/p/postToken99/"))

        val fbWatch = FacebookUrl.normalize("https://fb.watch/abc123XYZ/")
        assertEquals(FacebookUrl.Kind.SHARE_REDIRECT, fbWatch.kind)
        assertTrue(Platforms.isFacebookShareLink("https://fb.watch/abc123XYZ/"))

        val post = FacebookUrl.normalize("https://m.facebook.com/someuser/posts/pfbid0123456789?mibextid=abc")
        assertEquals(FacebookUrl.Kind.CANONICAL_POST, post.kind)
        assertFalse(post.url.contains("mibextid"))

        val login = FacebookUrl.normalize("https://www.facebook.com/login/?next=https%3A%2F%2Fwww.facebook.com%2Freel%2F445566%2F")
        assertEquals(FacebookUrl.Kind.LOGIN_WALL, login.kind)
        assertEquals("445566", login.videoId)
    }

    @Test
    fun extractsCanonicalUrlFromFacebookHtml() {
        val html = """<html><head><meta property="og:url" content="https://www.facebook.com/reel/9988776655/?mibextid=abc"/></head></html>"""
        assertEquals("https://www.facebook.com/reel/9988776655/", FacebookUrl.extractCanonicalFromHtml(html))
    }

    @Test
    fun detectsSignedCdnExpiryTimestamps() {
        // Hex 67000000 = 1728053248 (Oct 2024)
        val fbCdn = "https://video-mnl1-1.xx.fbcdn.net/v/t42.1790-2/vid.mp4?oh=abc&oe=67000000"
        assertEquals(0x67000000L, FacebookUrl.extractSignedExpiryEpochSec(fbCdn))
        assertTrue(FacebookUrl.isExpiredSignedUrl(fbCdn, nowSec = 0x67000010L))
        assertFalse(FacebookUrl.isExpiredSignedUrl(fbCdn, nowSec = 0x66000000L))
        assertTrue(FacebookUrl.hasSignedUrlParams(fbCdn))

        val generic = "https://cdn.example.com/v.mp4?expires=1900000000&sig=xyz"
        assertEquals(1_900_000_000L, FacebookUrl.extractSignedExpiryEpochSec(generic))
        assertFalse(FacebookUrl.isExpiredSignedUrl(generic, nowSec = 1_800_000_000L))
        assertTrue(FacebookUrl.isExpiredSignedUrl(generic, nowSec = 1_900_000_000L))
    }

    @Test
    fun disablesTurboForFacebookBrowserAndSignedUrls() {
        assertFalse(Engine.shouldUseTurbo("https://www.facebook.com/reel/123/", true, Engine.Dns.FALLBACK, null))
        assertFalse(Engine.shouldUseTurbo("https://video.xx.fbcdn.net/v/clip.mp4", true, Engine.Dns.FALLBACK, null))
        assertFalse(Engine.shouldUseTurbo("https://example.com/video.mp4", true, Engine.Dns.FALLBACK, RequestExtras(cookiesFile = "/tmp/c")))
        assertFalse(Engine.shouldUseTurbo("https://cdn.site.com/master.m3u8", true, Engine.Dns.FALLBACK, null))
        assertFalse(Engine.shouldUseTurbo("https://cdn.site.com/v.mp4?sig=abc&expires=1900000000", true, Engine.Dns.FALLBACK, null))
        assertTrue(Engine.shouldUseTurbo("https://test-videos.co.uk/vids/bunny.mp4", true, Engine.Dns.FALLBACK, null))
        assertTrue(Engine.infoTtlFor("https://www.facebook.com/reel/123/") < Engine.infoTtlFor("https://www.youtube.com/watch?v=abc"))
    }

    @Test
    fun verifierRejectsHtmlJsonManifestAndTinyCorruptOutputs() {
        val html = "<!DOCTYPE html><html><head><title>Log into Facebook</title></head><body>error</body></html>".repeat(40).toByteArray()
        val htmlRes = MediaVerifier.inspectBytes(html, html.size.toLong(), "mp4", Media.Kind.VIDEO)
        assertFalse(htmlRes.isValid)
        assertEquals(ErrorKind.INVALID_MEDIA, (htmlRes as MediaVerifier.Result.Invalid).errorKind)

        val fbJson = """for (;;);{"error":1357004,"message":"Session expired"}""".repeat(30).toByteArray()
        assertFalse(MediaVerifier.inspectBytes(fbJson, fbJson.size.toLong(), "mp4", Media.Kind.VIDEO).isValid)

        val hls = "#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-STREAM-INF:BANDWIDTH=1280000\nchunk.m3u8\n".repeat(40).toByteArray()
        assertFalse(MediaVerifier.inspectBytes(hls, hls.size.toLong(), "mp4", Media.Kind.VIDEO).isValid)

        val dash = "<?xml version=\"1.0\"?><MPD xmlns=\"urn:mpeg:dash:schema:mpd:2011\"></MPD>".repeat(40).toByteArray()
        assertFalse(MediaVerifier.inspectBytes(dash, dash.size.toLong(), "mp4", Media.Kind.VIDEO).isValid)

        // 1 KB fake MP4 must fail size check
        val tinyMp4 = byteArrayOf(0, 0, 0, 24, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte()) + ByteArray(1016)
        val tinyRes = MediaVerifier.inspectBytes(tinyMp4, 1024L, "mp4", Media.Kind.VIDEO)
        assertFalse(tinyRes.isValid)
        assertEquals(ErrorKind.VERIFICATION_FAILED, (tinyRes as MediaVerifier.Result.Invalid).errorKind)

        // JPEG saved as .mp4 must fail for VIDEO
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + ByteArray(8192)
        assertFalse(MediaVerifier.inspectBytes(jpeg, jpeg.size.toLong(), "mp4", Media.Kind.VIDEO).isValid)
        assertTrue(MediaVerifier.inspectBytes(jpeg, jpeg.size.toLong(), "jpg", Media.Kind.PHOTOS).isValid)
    }

    @Test
    fun verifierAcceptsValidVideoAndAudioContainers() {
        val mp4File = File(temp.root, "valid.mp4").apply {
            val bytes = ByteArray(16_384)
            bytes[4] = 'f'.code.toByte(); bytes[5] = 't'.code.toByte(); bytes[6] = 'y'.code.toByte(); bytes[7] = 'p'.code.toByte()
            writeBytes(bytes)
        }
        val mp4Res = MediaVerifier.verifyFile(mp4File, Media.Kind.VIDEO)
        assertTrue(mp4Res.isValid)
        assertEquals("mp4", (mp4Res as MediaVerifier.Result.Valid).detectedFormat)

        val webmFile = File(temp.root, "valid.webm").apply {
            val bytes = ByteArray(16_384)
            bytes[0] = 0x1A; bytes[1] = 0x45; bytes[2] = 0xDF.toByte(); bytes[3] = 0xA3.toByte()
            writeBytes(bytes)
        }
        assertTrue(MediaVerifier.verifyFile(webmFile, Media.Kind.VIDEO).isValid)

        val mp3File = File(temp.root, "valid.mp3").apply {
            val bytes = ByteArray(4_096)
            bytes[0] = 'I'.code.toByte(); bytes[1] = 'D'.code.toByte(); bytes[2] = '3'.code.toByte()
            writeBytes(bytes)
        }
        assertTrue(MediaVerifier.verifyFile(mp3File, Media.Kind.AUDIO).isValid)
    }

    @Test
    fun parsesRichVideoAndAudioOptionsTruthfullyWithoutFabricatingMetadata() {
        val sample = """
        {
          "id": "yt123",
          "title": "Manila Sunset Timelapse",
          "uploader": "Creator PH",
          "duration": 120.0,
          "extractor_key": "Youtube",
          "thumbnail": "https://i.ytimg.com/vi/yt123/maxresdefault.jpg",
          "formats": [
            {"format_id": "137", "ext": "mp4", "width": 1920, "height": 1080, "fps": 30, "vcodec": "avc1.640028", "acodec": "none", "filesize": 80000000, "tbr": 5300},
            {"format_id": "22", "ext": "mp4", "width": 1280, "height": 720, "fps": 30, "vcodec": "avc1.64001F", "acodec": "mp4a.40.2", "filesize_approx": 42000000, "tbr": 2800},
            {"format_id": "18", "ext": "mp4", "width": 640, "height": 360, "fps": 30, "vcodec": "avc1.42001E", "acodec": "mp4a.40.2", "filesize": 15000000, "tbr": 1000},
            {"format_id": "140", "ext": "m4a", "vcodec": "none", "acodec": "mp4a.40.2", "filesize": 2000000, "abr": 128}
          ]
        }
        """.trimIndent()

        val media = Media.fromJson("https://www.youtube.com/watch?v=yt123", json.parseToJsonElement(sample).jsonObject)
        assertEquals("Manila Sunset Timelapse", media.title)
        assertEquals("Creator PH", media.uploader)
        assertEquals(3, media.qualities.size)

        val q1080 = media.qualities[0]
        assertEquals("1080p", q1080.label)
        assertEquals("MP4", q1080.container)
        assertEquals("H.264", q1080.videoCodec)
        assertTrue(q1080.needsMerge)
        assertEquals(82_000_000L, q1080.sizeBytes)
        assertFalse(q1080.sizeIsEstimate) // both video and audio had exact filesize

        val q720 = media.qualities[1]
        assertEquals("720p", q720.label)
        assertFalse(q720.needsMerge)
        assertTrue(q720.sizeIsEstimate) // filesize_approx

        val q360 = media.qualities[2]
        assertEquals("360p", q360.label)
        assertFalse(q360.sizeIsEstimate) // exact filesize on combined stream

        // Audio options
        assertTrue(media.audioOptions.any { it.format == "mp3" && it.qualityArg == "320K" && it.sizeIsEstimate && (it.sizeBytes ?: 0L) > 0L })
        val orig = media.audioOptions.first { it.format == "original" }
        assertEquals(2_000_000L, orig.sizeBytes)
        assertFalse(orig.sizeIsEstimate)

        // When duration and filesize are missing, sizes stay null (never fabricated!)
        val noMeta = """{"id": "x1", "title": "Minimal", "formats": [{"format_id": "0", "ext": "mp4", "width": 720, "height": 1280, "vcodec": "avc1", "acodec": "mp4a"}]}"""
        val minMedia = Media.fromJson("https://www.tiktok.com/@a/video/1", json.parseToJsonElement(noMeta).jsonObject)
        assertNull(minMedia.qualities.first().sizeBytes)
        assertNull(minMedia.audioOptions.first { it.format == "mp3" }.sizeBytes)
    }

    @Test
    fun parsesProgressStagesAndSupportedAutoAnalyzeUrls() {
        assertEquals(Progress.Stage.MERGING, Progress.parse("[Merger] Merging formats into \"klipzu_dl.mp4\"")?.stage)
        assertEquals(Progress.Stage.CONVERTING, Progress.parse("[ExtractAudio] Destination: klipzu_dl.mp3")?.stage)
        assertEquals(Progress.Stage.POST_PROCESSING, Progress.parse("[Metadata] Adding metadata")?.stage)

        assertTrue(Platforms.isSupportedAutoAnalyzeUrl("https://www.facebook.com/share/r/1AHXfmQ5Cj/"))
        assertTrue(Platforms.isSupportedAutoAnalyzeUrl("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertTrue(Platforms.isSupportedAutoAnalyzeUrl("https://vt.tiktok.com/ZS2abcd/"))
        assertTrue(Platforms.isSupportedAutoAnalyzeUrl("https://www.instagram.com/reel/abc123/"))
        assertTrue(Platforms.isSupportedAutoAnalyzeUrl("https://x.com/user/status/123456"))
        assertTrue(Platforms.isSupportedAutoAnalyzeUrl("https://www.bilibili.com/video/BV1xx"))
        assertTrue(Platforms.isSupportedAutoAnalyzeUrl("https://cdn.example.org/video.mp4"))
        assertFalse(Platforms.isSupportedAutoAnalyzeUrl("https://www.google.com/search?q=weather"))
        assertFalse(Platforms.isSupportedAutoAnalyzeUrl("https://www.netflix.com/watch/12345"))
    }

    @Test
    fun facebookExtractorParsesHtmlProgressiveUrlsAndDashManifest() {
        val sampleHtml = """
            <html><head>
            <meta property="og:title" content="5 ways to never get hit | Facebook"/>
            <meta property="og:image" content="https://scontent.xx.fbcdn.net/v/thumb.jpg"/>
            </head><body>
            <script type="application/json" data-sjs>
            {
              "video_id": "1130066219853409",
              "playable_duration_in_ms": 18500,
              "owner": {"name": "flex motion"},
              "browser_native_hd_url": "https:\/\/video-mnl1-1.xx.fbcdn.net\/v\/hd_720p.mp4?oh=abc&oe=7F000000",
              "browser_native_sd_url": "https:\/\/video-mnl1-1.xx.fbcdn.net\/v\/sd_480p.mp4?oh=def&oe=7F000000",
              "dash_manifest": "<MPD><Period><AdaptationSet><Representation mimeType=\"video/mp4\" codecs=\"avc1.640028\" width=\"1080\" height=\"1920\" bandwidth=\"2400000\" FBQualityLabel=\"1080p\"><BaseURL>https://video.xx.fbcdn.net/v/dash_1080.mp4?oe=7F000000&amp;oh=1</BaseURL></Representation><Representation mimeType=\"audio/mp4\" codecs=\"mp4a.40.2\" bandwidth=\"128000\"><BaseURL>https://video.xx.fbcdn.net/v/dash_audio.m4a?oe=7F000000&amp;oh=2</BaseURL></Representation></AdaptationSet></Period></MPD>"
            }
            </script></body></html>
        """.trimIndent()

        val parsed = com.klipzu.app.engine.FacebookExtractor.parseHtml(
            sampleHtml,
            "https://www.facebook.com/reel/1130066219853409/",
            "1130066219853409",
        )
        assertEquals("1130066219853409", parsed.videoId)
        assertEquals("5 ways to never get hit", parsed.title)
        assertEquals("flex motion", parsed.uploader)
        assertEquals("https://scontent.xx.fbcdn.net/v/thumb.jpg", parsed.thumbnail)
        assertEquals(18.5, parsed.durationSec ?: 0.0, 0.01)
        assertTrue(parsed.tracks.any { !it.isAudio && it.hasAudio && it.url.contains("hd_720p.mp4") })
        assertTrue(parsed.tracks.any { !it.isAudio && it.hasAudio && it.url.contains("sd_480p.mp4") })
        assertTrue(parsed.tracks.any { !it.isAudio && !it.hasAudio && it.label == "1080p" && it.url.contains("dash_1080.mp4") })
        assertTrue(parsed.tracks.any { it.isAudio && it.url.contains("dash_audio.m4a") })
    }

    @Test
    fun facebookCdnInspectorStripsByteRangeAndDecodesEfgMetadata() {
        // {"vencode_tag":"dash_v2_720p_h264","xpv_asset_id":1130066219853409}
        val videoEfg = java.util.Base64.getUrlEncoder().withoutPadding()
            .encodeToString("""{"vencode_tag":"dash_v2_720p_h264","xpv_asset_id":1130066219853409}""".toByteArray())
        val rawVideo = "https://video-mnl1-1.xx.fbcdn.net/v/t42.1790-2/reel.mp4?efg=$videoEfg&oh=abc&oe=7F000000&bytestart=0&byteend=65535"

        val vMeta = com.klipzu.app.engine.FacebookExtractor.inspectFbCdnStream(rawVideo)
        assertNotNull(vMeta)
        assertFalse(vMeta!!.isAudio)
        assertEquals(720, vMeta.height)
        assertEquals("H.264", vMeta.codec)
        assertEquals("1130066219853409", vMeta.assetId)
        assertFalse(vMeta.cleanUrl.contains("bytestart"))
        assertFalse(vMeta.cleanUrl.contains("byteend"))
        assertTrue(vMeta.cleanUrl.contains("oe=7F000000"))

        val audioEfg = java.util.Base64.getUrlEncoder().withoutPadding()
            .encodeToString("""{"vencode_tag":"dash_heaac_vbr1_audio","xpv_asset_id":1130066219853409}""".toByteArray())
        val rawAudio = "https://video-mnl1-1.xx.fbcdn.net/v/t42.1790-2/audio.mp4?efg=$audioEfg&oe=7F000000&bytestart=0&byteend=16383"
        val aMeta = com.klipzu.app.engine.FacebookExtractor.inspectFbCdnStream(rawAudio)
        assertNotNull(aMeta)
        assertTrue(aMeta!!.isAudio)
        assertFalse(aMeta.cleanUrl.contains("bytestart"))

        val impRaw = "ERROR: [facebook] 1130066219853409: The extractor is attempting impersonation, but none of these impersonate targets are available"
        assertTrue(Errors.isImpersonationError(impRaw))
        assertTrue(Errors.browserMayHelp(impRaw))
        assertFalse(Errors.friendly(impRaw).contains("impersonat", ignoreCase = true))
    }
}
