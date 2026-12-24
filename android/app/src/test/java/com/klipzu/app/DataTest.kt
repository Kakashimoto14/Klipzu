package com.klipzu.app

import com.klipzu.app.data.CookieEntry
import com.klipzu.app.data.LegacyHistory
import com.klipzu.app.data.Netscape
import com.klipzu.app.data.Status
import com.klipzu.app.engine.Collections
import com.klipzu.app.engine.MediaCollection
import com.klipzu.app.update.UpdateCheck
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DataTest {
    @Test fun legacyHistoryMigrates() {
        val text = """[
            {"id":"a","url":"https://t.co/1","title":"One","kind":"VIDEO","status":"DONE","files":[{"uri":"content://x/1","name":"One.mp4","mime":"video/mp4","size":10}]},
            {"id":"b","url":"https://t.co/2","title":"Two","kind":"AUDIO","status":"RUNNING","progress":0.4},
            {"id":"a","url":"https://t.co/1","title":"One again","kind":"VIDEO","status":"DONE"},
            {"id":"c","url":"https://t.co/3","title":"Three","kind":"VIDEO","status":"QUEUED","someFutureField":true}
        ]"""
        val r = LegacyHistory.parse(text)
        assertFalse(r.corrupt)
        assertEquals(listOf("a", "b", "c"), r.items.map { it.id })
        assertEquals(Status.DONE, r.items[0].status)
        assertEquals(Status.FAILED, r.items[1].status)
        assertEquals(Status.FAILED, r.items[2].status)
        assertEquals(1, r.items[0].files.size)
    }

    @Test fun brokenHistoryIsReportedNotThrown() {
        assertTrue(LegacyHistory.parse("{not json").corrupt)
        assertFalse(LegacyHistory.parse("").corrupt)
        assertTrue(LegacyHistory.parse("").items.isEmpty())
    }

    @Test fun cookiesRoundTrip() {
        val cookies = listOf(
            CookieEntry(".site.com", true, "/", true, 1900000000, "sid", "a=b", httpOnly = true),
            CookieEntry("site.com", false, "/x", false, 0, "pref", "1"),
        )
        val text = Netscape.render(cookies)
        assertTrue(text.startsWith("# Netscape HTTP Cookie File"))
        assertEquals(cookies, Netscape.parse(text))
    }

    @Test fun cookiesFromWebViewAreSecureAndScoped() {
        val c = Netscape.fromHeader("site.com", "a=1; b=x=y; junk", now = 1_000_000L, days = 1)
        assertEquals(2, c.size)
        assertTrue(c.all { it.secure && it.includeSubdomains && it.domain == ".site.com" })
        assertEquals("x=y", c[1].value)
        assertEquals(1000L + 86400, c[0].expiry)
    }

    @Test fun updateVersionsAndChecksums() {
        assertTrue(UpdateCheck.isNewer("1.1.0", "1.0.9"))
        assertTrue(UpdateCheck.isNewer("v1.10.0", "1.9.9"))
        assertFalse(UpdateCheck.isNewer("1.1.0", "1.1.0"))
        assertFalse(UpdateCheck.isNewer("1.0.9", "1.1"))
        assertEquals(1, UpdateCheck.newest(listOf("1.5.0", "1.5.1", "1.4.0")))
        assertEquals(0, UpdateCheck.newest(listOf("1.5.1", "1.5.1")))
        assertNull(UpdateCheck.newest(emptyList()))
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", UpdateCheck.sha256("abc".toByteArray()))
        val hex = "a".repeat(64)
        assertEquals(hex, UpdateCheck.digestField("sha256:$hex"))
        assertNull(UpdateCheck.digestField("md5:abc"))
        assertEquals(hex, UpdateCheck.fromSums("$hex  klipzu-1.1.0-arm64-v8a.apk\n${"b".repeat(64)}  other.apk", "klipzu-1.1.0-arm64-v8a.apk"))
        assertNull(UpdateCheck.fromSums("$hex  other.apk", "klipzu.apk"))
        assertTrue(UpdateCheck.sameSigner(setOf("k1"), setOf("k0", "k1")))
        assertFalse(UpdateCheck.sameSigner(setOf("k1"), setOf("evil")))
        assertFalse(UpdateCheck.sameSigner(emptySet(), setOf("k1")))
    }

    @Test fun updaterPicksThisPhonesApkExactly() {
        val names = listOf("klipzu-1.2.0-armeabi-v7a.apk", "klipzu-1.2.0-arm64-v8a.apk", "klipzu-1.2.0-x86_64.apk", "SHA256SUMS.txt")
        assertEquals("klipzu-1.2.0-arm64-v8a.apk", UpdateCheck.pickAsset(names, listOf("arm64-v8a", "armeabi-v7a", "armeabi")))
        assertEquals("klipzu-1.2.0-armeabi-v7a.apk", UpdateCheck.pickAsset(names, listOf("armeabi-v7a", "armeabi")))
        // A 32-bit x86 device must not get the x86_64 build.
        assertNull(UpdateCheck.pickAsset(names, listOf("x86")))
        assertEquals("klipzu-1.2.0-universal.apk", UpdateCheck.pickAsset(names + "klipzu-1.2.0-universal.apk", listOf("x86")))
        assertNull(UpdateCheck.pickAsset(listOf("SHA256SUMS.txt"), listOf("arm64-v8a")))
    }

    @Test fun updaterRequiresAgreeingChecksums() {
        val a = "a".repeat(64); val b = "b".repeat(64)
        assertEquals(a, UpdateCheck.expectedChecksum(a, a))
        assertEquals(a, UpdateCheck.expectedChecksum(null, a))
        assertEquals(b, UpdateCheck.expectedChecksum(b, null))
        assertTrue(runCatching { UpdateCheck.expectedChecksum(a, b) }.isFailure)
        assertTrue(runCatching { UpdateCheck.expectedChecksum(null, null) }.isFailure)
    }

    private fun json(s: String) = Json.parseToJsonElement(s) as JsonObject

    @Test fun parsesFlatPlaylist() {
        val root = json("""{"_type":"playlist","id":"PL1","title":"Mix","uploader":"Me","playlist_count":3,"extractor_key":"YoutubeTab",
            "entries":[
              {"_type":"url","id":"v1","url":"https://www.youtube.com/watch?v=v1","title":"First","duration":61},
              {"_type":"url","id":"v2","url":"https://www.youtube.com/watch?v=v2","title":"[Private video]"},
              {"_type":"url","id":"v3","url":"https://www.youtube.com/watch?v=v3","title":"Third","duration":10}
            ]}""")
        val c = Collections.parse("https://www.youtube.com/playlist?list=PL1", root, limit = 200)
        assertNotNull(c)
        assertEquals(3, c!!.entries.size)
        assertEquals(listOf(1, 2, 3), c.entries.map { it.index })
        assertFalse(c.entries[1].available)
        assertEquals(2, Collections.selectable(c).size)
        assertEquals("https://www.youtube.com/watch?v=v1", c.entries[0].url)
        assertFalse(c.hasMore)
    }

    @Test fun multiVideoPostUsesPlaylistIndex() {
        val root = json("""{"_type":"playlist","id":"p","title":"Post","extractor_key":"Instagram",
            "entries":[{"id":"a","title":"a","formats":[]},{"id":"b","title":"b","formats":[]}]}""")
        val c = Collections.parse("https://www.instagram.com/p/xyz/", root)!!
        assertEquals(MediaCollection.Kind.POST, c.kind)
        assertEquals(listOf(1, 2), c.entries.map { it.playlistIndex })
        assertTrue(c.entries.all { it.url == "https://www.instagram.com/p/xyz/" })
    }

    @Test fun notAPlaylist() {
        assertNull(Collections.parse("https://x", json("""{"_type":"video","id":"1"}""")))
    }
}
