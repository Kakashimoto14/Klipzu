package com.klipzu.app.engine

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UniversalLinkResolverTest {
    @Test
    fun tier1ClassifiesDirectMediaUrlsCleanly() {
        assertEquals(UniversalLinkResolver.DirectKind.VIDEO, UniversalLinkResolver.classifyDirectUrl("https://cdn.example.com/clip.mp4?token=1"))
        assertEquals(UniversalLinkResolver.DirectKind.VIDEO, UniversalLinkResolver.classifyDirectUrl("https://cdn.example.com/movie.webm"))
        assertEquals(UniversalLinkResolver.DirectKind.HLS, UniversalLinkResolver.classifyDirectUrl("https://cdn.example.com/master.m3u8?exp=123"))
        assertEquals(UniversalLinkResolver.DirectKind.HLS, UniversalLinkResolver.classifyDirectUrl("https://cdn.example.com/manifest.mpd"))
        assertEquals(UniversalLinkResolver.DirectKind.AUDIO, UniversalLinkResolver.classifyDirectUrl("https://cdn.example.com/track.mp3"))
        assertEquals(UniversalLinkResolver.DirectKind.AUDIO, UniversalLinkResolver.classifyDirectUrl("https://cdn.example.com/song.m4a"))
        assertNull(UniversalLinkResolver.classifyDirectUrl("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertNull(UniversalLinkResolver.classifyDirectUrl("https://example.com/article/news-story"))
    }

    @Test
    fun tier3HeadlessFilterRejectsAdsChunksAndTinyClips() {
        assertTrue(HeadlessMediaSniffer.Filter.isAdOrTracker("https://pubads.g.doubleclick.net/video.mp4"))
        assertTrue(HeadlessMediaSniffer.Filter.isAdOrTracker("https://cdn.site.com/preroll/ad.mp4"))
        assertFalse(HeadlessMediaSniffer.Filter.isCandidateMediaUrl("https://doubleclick.net/ad.mp4"))
        assertFalse(HeadlessMediaSniffer.Filter.isCandidateMediaUrl("https://cdn.site.com/seg_001.ts"))
        assertFalse(HeadlessMediaSniffer.Filter.isCandidateMediaUrl("https://cdn.site.com/chunk-12.m4s"))

        assertTrue(HeadlessMediaSniffer.Filter.isCandidateMediaUrl("https://cdn.site.com/videos/1080p.mp4"))
        assertTrue(HeadlessMediaSniffer.Filter.isCandidateMediaUrl("https://cdn.site.com/live/master.m3u8"))

        // Size guard: reject < 200 KB clips, accept >= 200 KB and HLS manifests
        assertFalse(HeadlessMediaSniffer.Filter.passesSizeGuard("https://cdn.site.com/promo.mp4", 95_000L))
        assertTrue(HeadlessMediaSniffer.Filter.passesSizeGuard("https://cdn.site.com/video.mp4", 500_000L))
        assertTrue(HeadlessMediaSniffer.Filter.passesSizeGuard("https://cdn.site.com/master.m3u8", 4_000L))
    }

    @Test
    fun tier4RequiresVisibleBrowserOnlyOnAuthOrLoginWalls() {
        assertTrue(UniversalLinkResolver.requiresVisibleBrowser(ErrorKind.AUTH, "HTTP Error 401"))
        assertTrue(UniversalLinkResolver.requiresVisibleBrowser(ErrorKind.PRIVATE, "This post is private"))
        assertTrue(UniversalLinkResolver.requiresVisibleBrowser(ErrorKind.UNKNOWN, "LOGIN_REQUIRED"))
        assertFalse(UniversalLinkResolver.requiresVisibleBrowser(ErrorKind.UNSUPPORTED, "Unsupported URL"))
        assertFalse(UniversalLinkResolver.requiresVisibleBrowser(ErrorKind.NETWORK, "Connection reset"))
    }

    @Test
    fun songQuickSoundOfAcceptsOpusAndProgressive18Fallbacks() {
        val opusOnly = Json.parseToJsonElement(
            """{"formats":[{"format_id":"251","url":"https://cdn.example/a.webm","ext":"webm","protocol":"https","vcodec":"none","acodec":"opus","abr":128}]}""",
        ).jsonObject
        val opus = SongQuick.soundOf(opusOnly)
        assertNotNull(opus)
        assertEquals("webm", opus?.ext)
        assertFalse(opus!!.pieces)

        val format18Only = Json.parseToJsonElement(
            """{"formats":[{"format_id":"18","url":"https://cdn.example/v18.mp4","ext":"mp4","protocol":"https","vcodec":"avc1.42001E","acodec":"mp4a.40.2","tbr":500}]}""",
        ).jsonObject
        val prog18 = SongQuick.soundOf(format18Only)
        assertNotNull(prog18)
        assertEquals("mp4", prog18?.ext)
        assertFalse(prog18!!.pieces)
    }

    @Test
    fun youtubeQuickHasFourAnonymousCascadeClients() {
        val names = YouTubeQuick.CLIENTS.map { it.name }
        assertEquals(listOf("ANDROID_VR", "IOS", "VISIONOS", "TVHTML5_SIMPLY_EMBEDDED_PLAYER"), names)
    }
}
