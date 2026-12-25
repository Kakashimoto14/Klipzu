package com.klipzu.app

import com.klipzu.app.engine.BotCheck
import com.klipzu.app.engine.ErrorKind
import com.klipzu.app.engine.Errors
import com.klipzu.app.engine.LookupBackoff
import com.klipzu.app.ui.browser.BrowserMediaHelper
import com.klipzu.app.ui.browser.SavedPages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NoSignInTest {
    private val bot = "ERROR: [youtube] JD: Sign in to confirm you\u2019re not a bot. Use --cookies-from-browser or --cookies for the authentication."
    private val short = "https://youtube.com/shorts/abcdefghijk"

    @Test fun botCheckIsNotASignIn() {
        assertEquals(ErrorKind.BOT_CHECK, Errors.classify(bot))
        assertFalse(Errors.signInMayHelp(bot))
        assertTrue(Errors.browserMayHelp(bot))
        assertFalse(Errors.friendly(bot).contains("sign", ignoreCase = true))
        assertTrue(Errors.isBotCheck("WARNING: [youtube] JD: Sign in to confirm you're not a bot"))
    }

    @Test fun ageAndPrivateStillOfferSignIn() {
        val age = "ERROR: [youtube] JD: Sign in to confirm your age. This video may be inappropriate for some users."
        assertEquals(ErrorKind.AGE, Errors.classify(age))
        assertEquals("This video is age-restricted.", Errors.friendly(age))
        assertTrue(Errors.signInMayHelp(age))
        assertTrue(Errors.signInMayHelp("ERROR: [youtube] JD: Private video"))
    }

    @Test fun youTubeTargets() {
        listOf(short, "https://m.youtube.com/watch?v=a", "https://youtu.be/a", "ytsearch5:cats").forEach { assertTrue(it, BotCheck.isYouTube(it)) }
        listOf("https://www.tiktok.com/@a/video/1", "https://notyoutube.com/", "--no-mtime", "").forEach { assertFalse(it, BotCheck.isYouTube(it)) }
    }

    @Test fun onlyGuestCookiesAreContinued() {
        val guest = BotCheck.guestCookies("VISITOR_INFO1_LIVE=v; YSC=y; other=1", 0)
        assertEquals(listOf("VISITOR_INFO1_LIVE", "YSC"), guest?.map { it.name })
        assertNull(BotCheck.guestCookies(null, 0))
        assertNull(BotCheck.guestCookies("YSC=y", 0))
        assertNull("an account is never used unasked", BotCheck.guestCookies("VISITOR_INFO1_LIVE=v; __Secure-3PAPISID=x", 0))
        assertNull(BotCheck.guestCookies("VISITOR_INFO1_LIVE=v; LOGIN_INFO=x", 0))
    }

    @Test fun automaticLookupsWaitAfterAFailure() {
        val b = LookupBackoff()
        val tiktok = "https://www.tiktok.com/@a/video/1"
        assertFalse(b.shouldWait(short, 0))
        b.failed(short, ErrorKind.BOT_CHECK, 0)
        assertTrue(b.shouldWait(short, 60_000))
        assertTrue("every YouTube link waits", b.shouldWait("https://youtu.be/zzz", 60_000))
        assertFalse(b.shouldWait(tiktok, 60_000))
        assertFalse(b.shouldWait(short, 11 * 60_000))
        b.worked("https://youtu.be/zzz")
        assertFalse(b.shouldWait("https://youtu.be/yyy", 60_000))
        b.failed(tiktok, ErrorKind.OFFLINE, 0)
        assertTrue(b.shouldWait(tiktok, 10_000))
        assertFalse("back online soon", b.shouldWait(tiktok, 31_000))
    }

    @Test fun bookmarksAndRecentPages() {
        var p = SavedPages().visited("https://a.com/", "A site").visited("https://b.com/", "").visited("https://a.com/", "A again").visited("about:blank", "x")
        assertEquals(listOf("A again", "b.com"), p.recent.map { it.title })
        p = p.toggleBookmark("https://b.com/", "Bee")
        assertTrue(p.isBookmarked("https://b.com/"))
        assertEquals(listOf("Bee"), p.matching("bee").map { it.title })
        assertEquals("bookmarks come first, once each", listOf("Bee", "A again"), p.matching("com").map { it.title })
        assertTrue(p.matching("  ").isEmpty())
        assertFalse(p.toggleBookmark("https://b.com/", "Bee").isBookmarked("https://b.com/"))
        repeat(100) { p = p.visited("https://c.com/$it", "c") }
        assertEquals(SavedPages.MAX_RECENT, p.recent.size)
    }

    @Test fun desktopSiteUsesThePhonesChromeVersion() {
        assertEquals(143, BrowserMediaHelper.chromeMajor("Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.0.0 Mobile Safari/537.36"))
        assertNull(BrowserMediaHelper.chromeMajor("something else"))
    }
}
