package com.klipzu.app

import com.klipzu.app.data.AppSettings
import com.klipzu.app.data.MediaFile
import com.klipzu.app.data.Profile
import com.klipzu.app.data.Profiles
import com.klipzu.app.trim.TrimActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FilesTest {
    private val values = mapOf("platform" to "TikTok", "creator" to "some/user", "title" to "My: video?", "id" to "123", "date" to "2026-12-17", "quality" to "1080p")

    @Test fun templateFillsAndCleans() {
        assertEquals("some user - My video.mp4", MediaFile.fromTemplate("{creator} - {title}", values, "mp4"))
        assertEquals("TikTok_123.mp4", MediaFile.fromTemplate("{platform}_{id}", values, "MP4"))
    }

    @Test fun unknownFieldsAndEmptyValuesAreDropped() {
        assertEquals("My video.mp3", MediaFile.fromTemplate("{nope}{title}", values, "mp3"))
        assertEquals("My video.mp3", MediaFile.fromTemplate("{creator} - {title}", values + ("creator" to ""), "mp3"))
        assertEquals("My video.mp3", MediaFile.fromTemplate("", values, "mp3"))
    }

    @Test fun templateCannotEscapeTheFolder() {
        val name = MediaFile.fromTemplate("../../{title}", values + ("title" to "../../etc/passwd"), "mp4")
        assertFalse(name.contains("/"))
        assertFalse(name.contains(".."))
    }

    @Test fun nameIsNeverEmptyOrHuge() {
        assertEquals("Klipzu.mp4", MediaFile.fromTemplate("{title}", mapOf("title" to "???"), "mp4"))
        assertTrue(MediaFile.fromTemplate("{title}", mapOf("title" to "a".repeat(500)), "mp4").length <= 130)
    }

    @Test fun numberedCopies() {
        assertEquals("clip (2).mp4", MediaFile.numbered("clip.mp4", 2))
        assertEquals("clip (3)", MediaFile.numbered("clip", 3))
    }

    @Test fun cleanRemovesLinksHashtagsAndBadCharacters() {
        assertEquals("Look at this", MediaFile.clean("Look at this #fyp https://t.co/x"))
        assertEquals("a b", MediaFile.clean("a<>|b"))
    }

    @Test fun profilesMeanRealSettings() {
        val s = AppSettings(maxHeight = 720)
        assertEquals(480, Profiles.resolve(Profile.DATA_SAVER, s).maxHeight)
        assertEquals(true, Profiles.resolve(Profile.DATA_SAVER, s).h264)
        assertEquals("AUDIO", Profiles.resolve(Profile.AUDIO_ONLY, s).kind)
        assertEquals(1080, Profiles.resolve(Profile.COMPATIBLE, s).maxHeight)
        assertEquals(true, Profiles.resolve(Profile.SUBTITLES, s).subs)
        assertEquals(720, Profiles.resolve(Profile.BEST, s).maxHeight)
        assertTrue(Profiles.resolve(Profile.CUSTOM, s).useExactFormat)
    }

    @Test fun trimArguments() {
        val fast = TrimActivity.args("in.mp4", "out.mp4", 1.5, 4.0, precise = false, audioOnly = false, ext = "mp4")
        assertEquals(listOf("-ss", "1.500", "-i", "in.mp4", "-t", "2.500"), fast.take(6))
        assertTrue(fast.containsAll(listOf("-c", "copy")))
        assertEquals("out.mp4", fast.last())
        val precise = TrimActivity.args("in.mp3", "out.mp3", 0.0, 10.0, precise = true, audioOnly = true, ext = "mp3")
        assertTrue(precise.contains("libmp3lame"))
        assertFalse(precise.contains("copy"))
        assertEquals("out.mp3", precise.last())
    }
}
