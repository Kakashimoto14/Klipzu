package com.klipzu.app

import com.klipzu.app.media.Ffmpeg
import com.klipzu.app.studio.PixelRect
import com.klipzu.app.studio.Region
import com.klipzu.app.studio.StudioOp
import com.klipzu.app.studio.StudioOps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Watermark Studio's arguments. CI also runs the exact argument lists written by
 * [writesFixturesForRealFfmpeg] through a real ffmpeg and checks the files it makes
 * (size, length, sound, sync); see android/scripts/studio_ffmpeg_check.py.
 */
class StudioTest {
    @Test fun regionsBecomeEvenPixelsInsideThePicture() {
        assertEquals(PixelRect(1286, 940, 576, 108), StudioOps.pixels(Region.BOTTOM_RIGHT, 1920, 1080))
        val r = StudioOps.pixels(Region(0.99f, 0.99f, 0.5f, 0.5f), 1081, 721)
        assertTrue(r.x % 2 == 0 && r.y % 2 == 0 && r.w % 2 == 0 && r.h % 2 == 0)
        assertTrue(r.x + r.w <= 1081 && r.y + r.h <= 721)
        val tiny = StudioOps.pixels(Region(0f, 0f, 0f, 0f), 100, 100)
        assertTrue(tiny.w >= 2 && tiny.h >= 2)
        // delogo needs real pixels on every side.
        val s = StudioOps.pixels(Region(0f, 0f, 1f, 1f), 640, 360, StudioOp.SMOOTH)
        assertTrue(s.x >= 2 && s.y >= 2 && s.x + s.w <= 638 && s.y + s.h <= 358)
    }

    @Test fun filtersForEachAction() {
        val rect = PixelRect(10, 20, 100, 40)
        assertEquals("[0:v]drawbox=x=10:y=20:w=100:h=40:color=0xFFFFFF@1:t=fill[v]", StudioOps.filterGraph(StudioOp.COVER, rect, 0xFFFFFF))
        assertEquals("[0:v]crop=100:40:10:20,setsar=1[v]", StudioOps.filterGraph(StudioOp.CROP, rect))
        assertEquals("[0:v]delogo=x=10:y=20:w=100:h=40[v]", StudioOps.filterGraph(StudioOp.SMOOTH, rect))
        assertTrue(StudioOps.filterGraph(StudioOp.REPLACE, rect).startsWith("[1:v]scale=100:40"))
        // The blur radius fits a small area (boxblur refuses a radius bigger than half the area).
        val blur = StudioOps.filterGraph(StudioOp.BLUR, PixelRect(0, 0, 8, 8), blurStrength = 50)
        assertTrue(blur, blur.contains("boxblur=3:2:1:2"))
    }

    @Test fun videoKeepsTheSoundAndNeverWritesOverTheInput() {
        val args = StudioOps.videoArgs("/c/in.mp4", "/c/out.mp4", StudioOp.BLUR, PixelRect(0, 0, 64, 64), Ffmpeg.H264)
        assertEquals("/c/out.mp4", args.last())
        assertFalse(args.dropLast(1).contains("/c/out.mp4"))
        assertTrue(args.windowed(2).any { it == listOf("-c:a", "copy") })
        assertTrue(args.windowed(2).any { it == listOf("-map", "0:a?") })
        val again = StudioOps.videoArgs("/c/in.mp4", "/c/out.mp4", StudioOp.BLUR, PixelRect(0, 0, 64, 64), Ffmpeg.H264, reencodeAudio = true)
        assertTrue(again.windowed(2).any { it == listOf("-c:a", "aac") })
        assertTrue(runCatching { StudioOps.videoArgs("a", "b", StudioOp.REPLACE, PixelRect(0, 0, 4, 4), Ffmpeg.H264) }.isFailure)
    }

    @Test fun newNamesAreSafeAndMarked() {
        assertEquals("My clip (edited).mp4", StudioOps.outputName("My clip", "mp4", "edited"))
        assertEquals("a b (edited).jpg", StudioOps.outputName("a/b", "jpg", "edited"))
        assertEquals("Klipzu (edited).png", StudioOps.outputName("  ", "png", "edited"))
        assertTrue(StudioOps.bytesNeeded(100L shl 20) > 300L shl 20)
    }

    @Test fun readsFfmpegFilterList() {
        val text = """
            Filters:
              T.. = Timeline support
             ... boxblur           V->V       Blur the input.
             T.C delogo            V->V       Remove logo from input video.
             ... overlay           VV->V      Overlay a video source on top of the input.
        """.trimIndent()
        assertEquals(setOf("boxblur", "delogo", "overlay"), Ffmpeg.parseFilters(text))
    }

    /** Writes the real argument lists for CI's ffmpeg check (only when STUDIO_ARGS_DIR is set). */
    @Test fun writesFixturesForRealFfmpeg() {
        val dir = System.getenv("STUDIO_ARGS_DIR")?.let(::File) ?: return
        dir.mkdirs()
        // The sample is 640×360 stored, shown rotated 90° (360×640), 3 s, with sound.
        val w = 360; val h = 640
        val lines = mutableListOf<String>()
        fun case(name: String, op: StudioOp, region: Region, expectW: Int, expectH: Int, reencode: Boolean = false) {
            val rect = StudioOps.pixels(region, w, h, op)
            val args = StudioOps.videoArgs("{IN}", "{OUT}", op, rect, Ffmpeg.H264, overlay = "{MARK}".takeIf { op == StudioOp.REPLACE }, coverRgb = 0x00FF00, reencodeAudio = reencode)
            lines += listOf(name, expectW, expectH, args.joinToString("\u001f")).joinToString("\t")
            val prev = StudioOps.previewArgs("{FRAME}", "{OUT}", op, rect, "{MARK}".takeIf { op == StudioOp.REPLACE }, 0x00FF00)
            lines += listOf("$name-preview", 0, 0, prev.joinToString("\u001f")).joinToString("\t")
        }
        case("blur", StudioOp.BLUR, Region.BOTTOM_RIGHT, w, h)
        case("cover", StudioOp.COVER, Region.TOP_LEFT, w, h)
        case("replace", StudioOp.REPLACE, Region.TOP_RIGHT, w, h)
        case("smooth", StudioOp.SMOOTH, Region.BOTTOM_LEFT, w, h)
        val crop = StudioOps.pixels(Region(0.1f, 0.1f, 0.8f, 0.5f), w, h, StudioOp.CROP)
        case("crop", StudioOp.CROP, Region(0.1f, 0.1f, 0.8f, 0.5f), crop.w, crop.h)
        case("blur-aac", StudioOp.BLUR, Region.CENTER, w, h, reencode = true)
        File(dir, "cases.tsv").writeText(lines.joinToString("\n") + "\n")
        lines += "frame\t0\t0\t" + StudioOps.frameArgs("{IN}", "{OUT}", 1.0).joinToString("\u001f")
        File(dir, "cases.tsv").writeText(lines.joinToString("\n") + "\n")
    }
}
