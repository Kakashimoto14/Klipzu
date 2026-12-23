package com.klipzu.app

import com.klipzu.app.data.DownloadItem
import com.klipzu.app.data.History
import com.klipzu.app.download.DirectDownloader
import com.klipzu.app.engine.EngineException
import com.klipzu.app.engine.ErrorKind
import com.klipzu.app.engine.Errors
import com.klipzu.app.engine.OwnSiteCookies
import com.klipzu.app.engine.OwnSiteCookies.Companion.mediaHeaders
import com.klipzu.app.engine.Partials
import com.klipzu.app.engine.Photo
import com.klipzu.app.engine.SecureDnsMemory
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/** Sign-in cookies only reach their own site and are never written down; interrupted downloads carry on. */
class CookieAndResumeTest {
    @get:Rule val tmp = TemporaryFolder()
    private val server = MockWebServer()

    @Before fun start() = server.start()
    @After fun stop() = server.shutdown()

    // --- cookies

    @Test fun eachHopOnlyGetsItsOwnCookies() {
        // "localhost" and "127.0.0.1" are the same server under two names: a site and someone else's CDN.
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "http://127.0.0.1:${server.port}/video"))
        server.enqueue(MockResponse().setBody("ok"))
        val client = OkHttpClient.Builder()
            .addNetworkInterceptor(OwnSiteCookies { if (it.host == "localhost") "session=secret" else null }).build()
        client.newCall(Request.Builder().url("http://localhost:${server.port}/start").build()).execute().close()
        assertEquals("session=secret", server.takeRequest().getHeader("Cookie"))
        assertNull(server.takeRequest().getHeader("Cookie"))
    }

    @Test fun aCookieHeaderSetByHandIsNeverSent() {
        server.enqueue(MockResponse())
        val client = OkHttpClient.Builder().addNetworkInterceptor(OwnSiteCookies { null }).build()
        val url = server.url("/").toString()
        client.newCall(Request.Builder().url(url).header("Cookie", "session=secret").build()).execute().close()
        assertNull(server.takeRequest().getHeader("Cookie"))
        val req = Request.Builder().url(url).mediaHeaders(url, mapOf("cookie" to "a=1", "Referer" to "https://x/")).build()
        assertNull(req.header("Cookie"))
        assertEquals("https://x/", req.header("Referer"))
    }

    @Test fun savedItemsCarryNoCookies() {
        val secret = mapOf("Cookie" to "session=secret", "User-Agent" to "UA")
        val item = DownloadItem(
            id = "1", url = "https://site.example/v", title = "t", kind = "VIDEO", directHeaders = secret,
            photoItems = listOf(Photo("https://site.example/p.jpg", 1, 1, headers = secret, motionHeaders = secret)),
        )
        val payload = History.entity(item).payload
        assertFalse(payload.contains("secret"))
        assertTrue(payload.contains("\"User-Agent\":\"UA\""))
        assertEquals(item.withoutCookies(), History.json.decodeFromString<DownloadItem>(payload))
    }

    // --- resuming direct downloads

    private val media = ByteArray(300_000) { (it * 31 % 251).toByte() }

    /** Serves [media] with ranges, cutting the first answer off half-way. */
    private fun serve(etag: () -> String = { "\"v1\"" }, ranges: Boolean = true) {
        server.dispatcher = object : Dispatcher() {
            var first = true
            override fun dispatch(request: RecordedRequest): MockResponse {
                val from = request.getHeader("Range")?.takeIf { ranges }?.removePrefix("bytes=")?.removeSuffix("-")?.toInt()
                val body = media.copyOfRange(from ?: 0, media.size)
                val r = MockResponse().setHeader("Content-Type", "video/mp4").setHeader("ETag", etag()).setBody(Buffer().write(body))
                if (from != null) r.setResponseCode(206).setHeader("Content-Range", "bytes $from-${media.size - 1}/${media.size}")
                if (first) { first = false; r.socketPolicy = SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY }
                return r
            }
        }
    }

    private fun fetch(dest: File, query: String = "") = runBlocking {
        DirectDownloader.fetchStream(server.url("/v/clip.mp4$query").toString(), emptyMap(), dest, OkHttpClient()) { _, _, _ -> }
    }

    private fun failsWithNetworkError(block: () -> Unit) {
        try { block() } catch (_: IOException) { return }
        throw AssertionError("expected the connection to drop")
    }

    @Test fun aDroppedDownloadContinuesWhereItStopped() {
        serve()
        val dest = File(tmp.root, "v.mp4")
        failsWithNetworkError { fetch(dest) }
        val have = File(tmp.root, "v.mp4.part").length()
        assertTrue("kept $have bytes", have > 0)
        assertFalse(dest.exists())
        // The signed part of the link may have been renewed in between.
        fetch(dest, "?sig=new")
        server.takeRequest()
        assertEquals("bytes=$have-", server.takeRequest().getHeader("Range"))
        assertArrayEquals(media, dest.readBytes())
        // Already complete: nothing is asked again.
        fetch(dest)
        assertEquals(2, server.requestCount)
    }

    @Test fun aChangedFileStartsOver() {
        var tag = "\"v1\""
        serve(etag = { tag })
        val dest = File(tmp.root, "v.mp4")
        failsWithNetworkError { fetch(dest) }
        tag = "\"v2\""
        failsWithNetworkError { fetch(dest) }
        fetch(dest)
        assertArrayEquals(media, dest.readBytes())
    }

    @Test fun aServerWithoutRangesSendsItAllAgain() {
        serve(ranges = false)
        val dest = File(tmp.root, "v.mp4")
        failsWithNetworkError { fetch(dest) }
        fetch(dest)
        assertArrayEquals(media, dest.readBytes())
    }

    // --- resuming yt-dlp and Turbo downloads

    @Test fun partialsSurviveOnlyNetworkErrors() {
        val dir = tmp.newFolder()
        val drop = EngineException("x", "ERROR: [download] Got error: 1000 bytes read, 2000 more expected. Giving up after 3 retries")
        assertEquals(ErrorKind.NETWORK, Errors.classify(drop.raw))
        assertEquals(ErrorKind.NETWORK, Errors.classify("ERROR: aria2c exited with code 6"))
        assertFalse("nothing arrived: another way may work", Partials.keep(dir, drop, online = true))
        File(dir, "klipzu_dl.f137.mp4.part").writeText("data")
        assertTrue(Partials.keep(dir, drop, online = true))
        val refused = EngineException("x", "ERROR: HTTP Error 403: Forbidden")
        assertFalse(Partials.keep(dir, refused, online = true))
        assertTrue("offline explains any error", Partials.keep(dir, EngineException("x", "ERROR: aria2c exited with code 1"), online = false))
    }

    @Test fun turboLeftoversAreNotContinuedByAPlainDownload() {
        val dir = tmp.newFolder()
        listOf("klipzu_dl.f137.mp4.part", "klipzu_dl.f137.mp4.part.aria2", "klipzu_dl.f140.m4a").forEach { File(dir, it).writeText("x") }
        Partials.dropTurbo(dir)
        assertEquals(listOf("klipzu_dl.f140.m4a"), dir.list()!!.toList())
        assertTrue(Partials.isHalf("klipzu_dl.f140.m4a"))
        assertFalse(Partials.isHalf("klipzu_dl.mp4"))
    }

    // --- Turbo and secure DNS

    @Test fun oneBadConnectionTurnsTurboOffOnlyForAWhile() {
        var now = 1_000_000L
        val file = File(tmp.root, "hosts.txt")
        val m = SecureDnsMemory(file) { now }
        m.remember("site.com")
        assertTrue(m.needsIt("site.com"))
        now += SecureDnsMemory.TRIAL_MS + 1
        assertFalse(m.needsIt("site.com"))
        // It needs help again: really blocked, so it's remembered longer, also after a restart.
        m.remember("site.com")
        now += SecureDnsMemory.TRIAL_MS + 1
        assertTrue(SecureDnsMemory(file) { now }.needsIt("site.com"))
        now += SecureDnsMemory.KEEP_MS
        assertFalse(m.needsIt("site.com"))
    }

    @Test fun sitesStuckWithoutTurboFromOlderVersionsAreFreed() {
        val file = File(tmp.root, "hosts.txt").apply { writeText("tiktok.com\nblocked.net") }
        val m = SecureDnsMemory(file) { 5_000_000L }
        assertFalse(m.needsIt("tiktok.com"))
        m.remember("blocked.net")
        assertTrue(SecureDnsMemory(file) { 5_000_000L + SecureDnsMemory.TRIAL_MS * 2 }.needsIt("blocked.net"))
    }
}
