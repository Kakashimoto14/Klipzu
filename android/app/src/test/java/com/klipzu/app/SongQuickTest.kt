package com.klipzu.app

import com.klipzu.app.engine.SongQuick
import java.io.File
import java.io.IOException
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class SongQuickTest {
    private val server = MockWebServer()
    private val asked = Collections.synchronizedList(ArrayList<String>())
    private val keys = object : SongQuick.Keys { override var soundcloud: String? = null }
    private var answer: (RecordedRequest) -> MockResponse = { MockResponse().setResponseCode(404) }
    private val file = File.createTempFile("song", ".m4a")
    private val key = "abcdefghijklmnopqrstuvwxyz012345"

    init {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse { asked += request.path.orEmpty(); return answer(request) }
        }
        server.start()
    }

    private val base = server.url("/").toString().removeSuffix("/")
    private val quick = SongQuick(keys, base, base, base, base)

    @After fun close() { server.shutdown(); file.delete() }

    private fun say(text: String) = MockResponse().setBody(text)

    @Test fun findsVideosWithoutLiveOnes() = runBlocking {
        answer = {
            say("""{"contents":{"a":[{"b":{"contents":[
              {"videoRenderer":{"videoId":"aaaaaaaaaaa","title":{"runs":[{"text":"Smooth "},{"text":"Jazz"}]},"lengthText":{"simpleText":"3:25"},"ownerText":{"runs":[{"text":"Trio"}]},"viewCountText":{"simpleText":"1,234 views"}}},
              {"videoRenderer":{"videoId":"bbbbbbbbbbb","title":{"runs":[{"text":"Live now"}]}}},
              {"adSlotRenderer":{}},
              {"videoRenderer":{"videoId":"ccccccccccc","title":{"runs":[{"text":"Long"}]},"lengthText":{"simpleText":"1:02:03"}}}]}}]}}""")
        }
        val found = quick.searchYouTube("smooth jazz", 10)
        assertEquals(listOf("aaaaaaaaaaa", "ccccccccccc"), found.map { it.id })
        found[0].let { assertEquals("Smooth Jazz", it.title); assertEquals("Trio", it.channel); assertEquals(205.0, it.durationSec); assertEquals(1234L, it.viewCount) }
        assertEquals(3723.0, found[1].durationSec)
    }

    @Test fun findsReleasedSongs() = runBlocking {
        fun item(id: String, title: String, about: String) = """{"musicResponsiveListItemRenderer":{"playlistItemData":{"videoId":"$id"},"flexColumns":[
            {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"$title"}]}}},
            {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[${about.split("|").joinToString(",") { """{"text":"$it"}""" }}]}}}]}}"""
        answer = { say("""{"contents":{"x":[{"musicShelfRenderer":{"contents":[${item("aaaaaaaaaaa", "Get Low", "Song| • |DJ Snake| & |Dillon| • |Album| • |3:34")},${item("bbbbbbbbbbb", "No Length", "Someone")}]}}]}}""") }
        val found = quick.searchMusic("party", 10)
        assertEquals(listOf("Get Low", "No Length"), found.map { it.title })
        found[0].let { assertEquals("DJ Snake & Dillon", it.channel); assertEquals(214.0, it.durationSec); assertEquals("https://www.youtube.com/watch?v=aaaaaaaaaaa", it.url) }
        assertNull(found[1].durationSec)
        answer = { say("""{"contents":{}}""") }
        try { quick.searchMusic("x", 10); fail() } catch (_: IOException) { }
    }

    @Test fun knowsWhatPeoplePlayForAMood() = runBlocking {
        fun row(id: String, title: String, type: String = "ATV") = """{"musicResponsiveListItemRenderer":{"playlistItemData":{"videoId":"$id"},"x":{"musicVideoType":"MUSIC_VIDEO_TYPE_$type"},
            "flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"$title"}]}}},{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Someone"}]}}}],
            "fixedColumns":[{"musicResponsiveListItemFixedColumnRenderer":{"text":{"runs":[{"text":"4:44"}]}}}]}}"""
        fun list(id: String) = """{"musicResponsiveListItemRenderer":{"navigationEndpoint":{"browseEndpoint":{"browseId":"$id"}}}}"""
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = request.body.readUtf8()
                return when {
                    "/search" in request.path!! -> say("""{"a":[${list("VLone")},${list("VLtwo")},${list("UCsomebody")}]}""")
                    "VLone" in body -> say("""{"a":[${row("aaaaaaaaaaa", "Only Here")},${row("bbbbbbbbbbb", "Meet Me Halfway")},${row("ddddddddddd", "My phone video", "UGC")}]}""")
                    "VLtwo" in body -> say("""{"a":[${row("ccccccccccc", "Other")},${row("bbbbbbbbbbb", "Meet Me Halfway")}]}""")
                    "RDAMVMbbbbbbbbbbb" in body -> say("""{"a":[{"playlistPanelVideoRenderer":{"videoId":"bbbbbbbbbbb","title":{"runs":[{"text":"Itself"}]}}},
                        {"playlistPanelVideoRenderer":{"videoId":"eeeeeeeeeee","title":{"runs":[{"text":"Next"}]},"longBylineText":{"runs":[{"text":"Band"},{"text":" • "},{"text":"Album"}]},"lengthText":{"runs":[{"text":"3:05"}]}}}]}""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        val found = quick.playlistSongs("sexy dance", 10)
        assertEquals("in both lists, so first", listOf("Meet Me Halfway", "Only Here", "Other"), found.map { it.title })
        assertEquals(284.0, found[0].durationSec)
        quick.songsLike("bbbbbbbbbbb").single().let { assertEquals("Next", it.title); assertEquals("Band", it.channel); assertEquals(185.0, it.durationSec) }
    }

    /** A phone's old connection may be dead: the answer to a second try counts. */
    @Test fun aSearchThatHangsIsAskedAgain() = runBlocking {
        val n = AtomicInteger()
        answer = {
            val good = say("""{"a":{"videoRenderer":{"videoId":"aaaaaaaaaaa","title":{"simpleText":"Meet Me Halfway"},"lengthText":{"simpleText":"4:44"}}}}""")
            if (n.getAndIncrement() == 0) good.setHeadersDelay(4, java.util.concurrent.TimeUnit.SECONDS) else good
        }
        val began = System.nanoTime()
        assertEquals("Meet Me Halfway", quick.searchYouTube("meet me half way", 10).single().title)
        assertTrue("took ${(System.nanoTime() - began) / 1_000_000} ms", System.nanoTime() - began < 3_500_000_000)
        assertEquals(2, asked.size)
    }

    @Test fun anUnknownAnswerIsLeftToYtDlp() = runBlocking {
        answer = { say("""{"contents":{}}""") }
        try { quick.searchYouTube("x", 10); fail() } catch (_: IOException) { }
    }

    private fun track(id: Int, policy: String, vararg streams: String) =
        """{"id":$id,"title":"Song $id","uri":"https://api.soundcloud.com/tracks/$id","duration":200000,"policy":"$policy","user":{"username":"Someone"},"media":{"transcodings":[${streams.joinToString(",")}]}}"""

    private fun stream(preset: String, protocol: String) = """{"url":"$base/media/$preset/$protocol","preset":"$preset","snipped":false,"format":{"protocol":"$protocol"}}"""

    private fun soundcloud(r: RecordedRequest): MockResponse {
        val path = r.path.orEmpty()
        val songs = listOf(
            track(1, "ALLOW", stream("aac_160k", "hls"), stream("mp3_1_0", "progressive")),
            track(2, "SNIP", stream("mp3_1_0", "progressive")),
            track(3, "MONETIZE", stream("aac_160k", "ctr-encrypted-hls")),
        )
        return when {
            path == "/" -> say("""<script crossorigin src="$base/a.js"></script><script crossorigin src="$base/b.js"></script>""")
            path == "/b.js" -> say("nothing here")
            path == "/a.js" -> say("""x({client_id:"$key",y:1})""")
            "client_id=$key" !in path -> MockResponse().setResponseCode(401)
            path.startsWith("/search/tracks") -> say("""{"collection":[${songs.joinToString(",")}]}""")
            path.startsWith("/tracks/1/related") -> say("""{"collection":[${songs.joinToString(",")}]}""")
            path.startsWith("/tracks/1") -> say(songs[0])
            path.startsWith("/media/mp3_1_0/progressive") -> say("""{"url":"$base/file.mp3"}""")
            else -> MockResponse().setResponseCode(404)
        }
    }

    @Test fun findsSongsThatPlayInFullAndRenewsAnOldKey() = runBlocking {
        answer = ::soundcloud
        keys.soundcloud = "old"
        val found = quick.searchSoundCloud("house music", 10)
        assertEquals(listOf("Song 1"), found.map { it.title })
        assertEquals(200.0, found[0].durationSec)
        assertEquals(key, keys.soundcloud)
        asked.clear()
        val sound = quick.soundCloudSound(found[0].url)
        assertEquals("$base/file.mp3", sound.url)
        assertEquals("mp3", sound.ext)
        assertEquals("the key is kept", 2, asked.size)
        assertEquals("Song 1", quick.soundCloudLike(found[0].url).first().title)
    }

    private val song = Random(1).nextBytes(3_300_000)

    private fun ranged(r: RecordedRequest): MockResponse {
        val (from, to) = Regex("bytes=(\\d+)-(\\d+)").find(r.getHeader("Range")!!)!!.destructured.let { (a, b) -> a.toInt() to minOf(b.toInt(), song.size - 1) }
        return MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes $from-$to/${song.size}").setBody(Buffer().write(song, from, to - from + 1))
    }

    @Test fun savesASongInPartsEvenWithABadConnection() = runBlocking {
        val n = AtomicInteger()
        answer = { if (n.incrementAndGet() % 4 == 0) MockResponse().setResponseCode(503) else ranged(it) }
        val steps = Collections.synchronizedList(ArrayList<Int>())
        quick.save(SongQuick.Sound("$base/song", "m4a", false), file) { steps += it }
        assertArrayEquals(song, file.readBytes())
        assertEquals(100, steps.max())
    }

    @Test fun aServerWithoutPartsWorksToo() = runBlocking {
        answer = { MockResponse().setBody(Buffer().write(song)) }
        quick.save(SongQuick.Sound("$base/song", "m4a", false), file) { }
        assertArrayEquals(song, file.readBytes())
        assertEquals(1, asked.size)
    }

    @Test fun aRefusalIsFinal() = runBlocking {
        answer = { MockResponse().setResponseCode(403) }
        try { quick.save(SongQuick.Sound("$base/song", "m4a", false), file) { }; fail() } catch (_: IOException) { }
        assertEquals(1, asked.size)
    }

    @Test fun putsPiecesTogetherInOrder() = runBlocking {
        answer = { r ->
            when (val p = r.path!!) {
                "/list/song.m3u8" -> say("#EXTM3U\n#EXT-X-MAP:URI=\"head.mp4\"\n" + (0 until 20).joinToString("") { "#EXTINF:10,\np$it.m4s\n" } + "#EXT-X-ENDLIST\n")
                "/list/head.mp4" -> say("H")
                else -> say(p.removePrefix("/list/p").removeSuffix(".m4s") + ",").setBodyDelay((p.hashCode() and 31).toLong(), java.util.concurrent.TimeUnit.MILLISECONDS)
            }
        }
        quick.save(SongQuick.Sound("$base/list/song.m3u8", "m4a", true), file) { }
        assertEquals("H" + (0 until 20).joinToString("") { "$it," }, file.readText())
        try { SongQuick.pieces("#EXT-X-KEY:METHOD=AES-128,URI=\"k\"\n#EXTINF:1,\na\n#EXT-X-ENDLIST", base); fail() } catch (_: IOException) { }
    }

    @Test fun cancellingStopsAtOnce() = runBlocking {
        answer = { MockResponse().setBody("x").setBodyDelay(3, java.util.concurrent.TimeUnit.SECONDS) }
        withTimeout(2_000) {
            val job = launch(Dispatchers.IO) { quick.save(SongQuick.Sound("$base/song", "m4a", false), file) { } }
            while (asked.isEmpty()) kotlinx.coroutines.delay(10)
            job.cancel(); job.join()
        }
    }

    @Test fun takesTheOriginalSoundInOneFile() {
        fun f(id: String, more: String) = """{"format_id":"$id","url":"https://x/$id","vcodec":"none","acodec":"mp4a.40.2",$more}"""
        fun pick(vararg f: String) = SongQuick.soundOf(Json.parseToJsonElement("""{"formats":[${f.joinToString(",")}]}""").jsonObject)
        val sound = pick(
            f("dub", """"protocol":"https","abr":130,"language_preference":-1"""),
            f("234", """"protocol":"m3u8_native","abr":200,"language_preference":10"""),
            f("140-drc", """"protocol":"https","abr":130,"language_preference":10"""),
            f("140", """"protocol":"https","abr":129,"language_preference":10,"http_headers":{"User-Agent":"me"}"""),
            """{"format_id":"251","url":"https://x/251","vcodec":"none","acodec":"opus","protocol":"https","abr":160,"language_preference":10}""",
        )!!
        assertEquals("https://x/140", sound.url)
        assertEquals("me", sound.agent)
        assertTrue(pick(f("234", """"protocol":"m3u8_native""""))!!.pieces)
        val fallback18 = pick("""{"format_id":"18","url":"https://x/18","vcodec":"avc1","acodec":"mp4a.40.2","protocol":"https"}""")!!
        assertEquals("https://x/18", fallback18.url)
        assertEquals("mp4", fallback18.ext)
        assertNull(pick("""{"format_id":"137","url":"https://x/137","vcodec":"avc1","acodec":"none","protocol":"https"}"""))
    }
}
