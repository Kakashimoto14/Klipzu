package com.klipzu.app

import com.klipzu.app.engine.EngineException
import com.klipzu.app.engine.Errors
import com.klipzu.app.engine.Media
import com.klipzu.app.engine.SearchSuggest
import com.klipzu.app.engine.YouTubeQuick
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeQuickTest {
    private val id = "abcdefghijk"
    private val url = "https://youtube.com/shorts/$id?si=x"
    private val good = "CgtHT09E0123456789abcd%3D%3D"
    private val bad = "CgtCQUQx0123456789abcd%3D%3D"
    private val bot = """{"playabilityStatus":{"status":"LOGIN_REQUIRED","reason":"Sign in to confirm you’re not a bot"}}"""

    private val server = MockWebServer()
    private val asked = java.util.Collections.synchronizedList(mutableListOf<String>())
    private val visits = object : YouTubeQuick.Visits { override var visitor: String? = null; override var manifests = false }
    private var offered = ArrayDeque<String>()
    /** What the player answers for a visitor id; streams of [bad] visits are refused. */
    private var answer: (String?) -> String = { ok(it) }

    private fun ok(visitor: String?) = answerJson(server.url("/stream?v=${visitor ?: "none"}").toString())

    private fun answerJson(stream: String) = """{
      "playabilityStatus":{"status":"OK"},"responseContext":{"visitorData":"$good"},
      "videoDetails":{"videoId":"$id","title":"A clip","author":"Someone","lengthSeconds":"95","viewCount":"12",
        "shortDescription":"Hi\n0:00 Start\n0:30 - Middle\n1:10 End","thumbnail":{"thumbnails":[{"url":"https://i/1.jpg","width":120},{"url":"https://i/2.jpg","width":640}]}},
      "captions":{"playerCaptionsTracklistRenderer":{"captionTracks":[
        {"baseUrl":"https://www.youtube.com/api/timedtext?v=1","languageCode":"en","name":{"simpleText":"English"}},
        {"baseUrl":"https://www.youtube.com/api/timedtext?v=2","languageCode":"fil","kind":"asr","name":{"runs":[{"text":"Filipino"}]}}]}},
      "streamingData":{"formats":[{"itag":18,"url":"$stream&i=18","mimeType":"video/mp4; codecs=\"avc1.42001E, mp4a.40.2\"","width":360,"height":640,"fps":30,"quality":"medium","qualityLabel":"360p","bitrate":500000}],
       "adaptiveFormats":[
        {"itag":137,"url":"$stream&i=137","mimeType":"video/mp4; codecs=\"avc1.640028\"","width":1080,"height":1920,"fps":30,"quality":"hd1080","qualityLabel":"1080p","contentLength":"9000000","averageBitrate":2000000},
        {"itag":399,"url":"$stream&i=399&n=slow","mimeType":"video/mp4; codecs=\"av01.0.08M.08\"","width":1080,"height":1920,"quality":"hd1080"},
        {"itag":140,"url":"$stream&i=140a","mimeType":"audio/mp4; codecs=\"mp4a.40.2\"","quality":"tiny","audioQuality":"AUDIO_QUALITY_MEDIUM","contentLength":"1500000","averageBitrate":129000,"audioTrack":{"id":"es.3","displayName":"Spanish"}},
        {"itag":140,"url":"$stream&i=140b","mimeType":"audio/mp4; codecs=\"mp4a.40.2\"","quality":"tiny","audioQuality":"AUDIO_QUALITY_MEDIUM","contentLength":"1500001","averageBitrate":129000,"audioTrack":{"id":"en.4","displayName":"English original","audioIsDefault":true}},
        {"itag":251,"url":"$stream&i=251","mimeType":"audio/webm; codecs=\"opus\"","quality":"tiny","audioQuality":"AUDIO_QUALITY_MEDIUM","contentLength":"1400000","averageBitrate":120000}]}}"""

    private fun quick(now: () -> Long = { 0L }): YouTubeQuick {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                asked += path.substringBefore('?')
                return when {
                    path.startsWith("/sw.js_data") -> MockResponse().setBody(")]}'\n[[\"yt.sw.adr\",null,[[[\"en\",\"PH\",\"${offered.removeFirstOrNull() ?: ""}\"]]]]]")
                    path.startsWith("/hls/") -> MockResponse().setBody(manifest)
                    path.startsWith("/youtubei/") -> MockResponse().setBody(answer(request.getHeader("X-Goog-Visitor-Id")))
                    path.contains(bad) -> MockResponse().setResponseCode(403)
                    else -> MockResponse().setResponseCode(206).setBody("ab")
                }
            }
        }
        return YouTubeQuick(visits, server.url("/").toString().trimEnd('/'), server.url("/m").toString(), now = now)
    }

    @After fun stop() = server.shutdown()

    @Test fun keepsTheVisitThatWorked() {
        offered += good
        val q = quick()
        assertNotNull(q.lookup(url))
        assertEquals(good, visits.visitor)
        asked.clear()
        assertNotNull(q.lookup(url))
        assertEquals("one request and a peek at a stream", listOf("/youtubei/v1/player", "/stream"), asked)
    }

    @Test fun beginsAnotherVisitWhenTurnedDown() {
        visits.visitor = bad
        offered += good
        answer = { if (it == bad) bot else ok(it) }
        assertNotNull(quick().lookup(url))
        assertEquals(good, visits.visitor)
    }

    @Test fun refusedStreamsCountAsTurnedDown() {
        visits.visitor = bad
        offered += good
        val q = quick()
        assertNotNull("a visit that worked before answers at once", q.lookup(url))
        assertNull("the check afterwards drops it", visits.visitor)
        assertNotNull(q.lookup(url))
        assertEquals(good, visits.visitor)
    }

    @Test fun aNewVisitIsCheckedBeforeItCounts() {
        offered += listOf(bad, good)
        assertNotNull(quick().lookup(url))
        assertEquals(good, visits.visitor)
    }

    @Test fun takesTheVisitorFromTheAnswerWhenThePageHasNone() {
        answer = { if (it == null) bot.dropLast(1) + ""","responseContext":{"visitorData":"$good"}}""" else ok(it) }
        assertNotNull(quick().lookup(url))
        assertEquals(good, visits.visitor)
    }

    @Test fun givesUpPolitelyAndSaysWhy() {
        var time = 0L
        offered += listOf(bad, bad, bad, bad)
        answer = { bot }
        val q = quick { time }
        assertNull(q.lookup(url))
        assertEquals(3, asked.count { it.startsWith("/youtubei") })
        assertTrue(Errors.isBotCheck(q.reason(url)))
        asked.clear()
        assertNull(q.lookup(url))
        assertTrue("no more asking for a while", asked.isEmpty())
        time = 11 * 60_000L
        answer = { ok(good) }
        assertNotNull(q.lookup(url))
    }

    private val manifest get() = """
        #EXTM3U
        #EXT-X-MEDIA:URI="${server.url("/pl/itag/233/file/index.m3u8")}",TYPE=AUDIO,GROUP-ID="233",NAME="Default",DEFAULT=YES,AUTOSELECT=YES
        #EXT-X-MEDIA:URI="${server.url("/pl/itag/234/file/index.m3u8")}",TYPE=AUDIO,GROUP-ID="234",NAME="Default",DEFAULT=YES,AUTOSELECT=YES
        #EXT-X-STREAM-INF:BANDWIDTH=1155310,CODECS="avc1.4D401F,mp4a.40.5",RESOLUTION=720x1280,FRAME-RATE=60,VIDEO-RANGE=SDR,AUDIO="233",CLOSED-CAPTIONS=NONE
        ${server.url("/pl/itag/311/file/index.m3u8")}
        #EXT-X-STREAM-INF:BANDWIDTH=1255310,CODECS="avc1.4D401F,mp4a.40.2",RESOLUTION=720x1280,FRAME-RATE=60,VIDEO-RANGE=SDR,AUDIO="234",CLOSED-CAPTIONS=NONE
        ${server.url("/pl/itag/311/file/index.m3u8")}
        #EXT-X-STREAM-INF:BANDWIDTH=9888310,AVERAGE-BANDWIDTH=8000000,CODECS="vp09.00.50.08,mp4a.40.2",RESOLUTION=1440x2560,FRAME-RATE=60,VIDEO-RANGE=SDR,AUDIO="234",CLOSED-CAPTIONS=NONE
        ${server.url("/pl/itag/623/file/index.m3u8")}
    """.trimIndent()

    @Test fun readsTheManifestWhenThereAreNoPlainFiles() {
        offered += good
        answer = {
            """{"playabilityStatus":{"status":"OK"},"videoDetails":{"title":"A clip","author":"Someone","lengthSeconds":"171"},
               "streamingData":{"hlsManifestUrl":"${server.url("/hls/index.m3u8")}","adaptiveFormats":[{"itag":137,"mimeType":"video/mp4; codecs=\"avc1.640028\""}]}}"""
        }
        val q = quick()
        val info = q.lookup(url)!!
        assertEquals(listOf("233", "234", "311", "623"), (info["formats"] as JsonArray).map { it.jsonObject["format_id"]!!.jsonPrimitive.content })
        val media = Media.fromJson(url, info)
        assertEquals(listOf("1440p60", "720p60"), media.qualities.map { it.label })
        assertTrue(media.qualities.all { it.needsMerge && (it.sizeBytes ?: 0) > 0 })
        assertTrue(visits.manifests)
        asked.clear()
        q.warmUp()
        repeat(50) { if (asked.size < 2) Thread.sleep(20) }
        assertEquals("both servers", 2, asked.count { it.endsWith("generate_204") })
        q.warmUp()
        answer = { """{"playabilityStatus":{"status":"OK"},"videoDetails":{"lengthSeconds":"9"},"streamingData":{"hlsManifestUrl":"https://x/n/abc/index.m3u8"}}""" }
        assertNull(q.lookup(url))
        assertTrue(q.reason(url)!!.contains("manifest: true"))
    }

    @Test fun nothingIsContactedOnOpeningBeforeYouTubeWasUsed() {
        quick().warmUp()
        Thread.sleep(100)
        assertTrue(asked.isEmpty())
    }

    @Test fun leavesOtherAnswersToYtDlp() {
        visits.visitor = good
        val q = quick()
        for (status in listOf("""{"status":"LOGIN_REQUIRED","reason":"This video is private"}""", """{"status":"ERROR","reason":"Video unavailable"}""")) {
            asked.clear()
            answer = { """{"playabilityStatus":$status}""" }
            assertNull(q.lookup(url))
            assertEquals("asked once", 1, asked.size)
        }
        answer = { ok(it).replace("\"title\"", "\"isLive\":true,\"title\"") }
        assertNull(q.lookup(url))
        answer = { "not json" }
        assertNull(q.lookup(url))
        assertEquals("the visit itself was fine", good, visits.visitor)
    }

    @Test fun findsTheVideoInALink() {
        listOf("https://youtu.be/$id?t=3", "https://m.youtube.com/watch?app=m&v=$id&list=PL1", "https://music.youtube.com/watch?v=$id", url)
            .forEach { assertEquals(it, id, YouTubeQuick.videoId(it)) }
        listOf("https://www.youtube.com/playlist?list=PL1", "https://www.youtube.com/@someone", "https://www.youtube.com/live/$id", "https://vimeo.com/$id", "ytsearch5:cats", "https://youtu.be/short")
            .forEach { assertNull(it, YouTubeQuick.videoId(it)) }
    }

    @Test fun answerReadsLikeYtDlps() {
        val info = YouTubeQuick.toInfo(id, Json.parseToJsonElement(answerJson("https://x.googlevideo.com/videoplayback?a=1")) as JsonObject)!!
        val ids = (info["formats"] as JsonArray).map { it.jsonObject["format_id"]!!.jsonPrimitive.content }
        assertEquals("slowed-down stream left out, original sound first", listOf("140-0", "18", "137", "140-1", "251"), ids)
        val media = Media.fromJson(url, info)
        assertEquals("A clip", media.title)
        assertEquals("Someone", media.uploader)
        assertEquals(95.0, media.durationSec)
        assertEquals(listOf("en"), media.subtitleLangs)
        assertEquals(listOf("fil"), media.autoCaptionLangs)
        assertEquals(listOf("Start", "Middle", "End"), media.chapters.map { it.title })
        assertEquals("137", media.qualities.first().formatId)
        assertTrue(media.hasAudio)
        val watch = SearchSuggest.parseWatchStreams(url, info)
        assertTrue(watch.streams.first().audioUrl!!.endsWith("140b"))
        assertEquals(YouTubeQuick.UA, watch.streams.first().headers["User-Agent"])
    }

    @Test fun detailsShowTheRealReason() {
        val raw = "WARNING: [youtube] $id: Sign in to confirm you’re not a bot. Use --cookies\nWARNING: Requested format is not available"
        val e = EngineException("x", raw, note = "streams refused (403)")
        assertEquals("WARNING: [youtube] $id: Sign in to confirm you’re not a bot. Use --cookies\nQuick lookup: streams refused (403)", Errors.detail(e.raw, e.note))
    }
}
