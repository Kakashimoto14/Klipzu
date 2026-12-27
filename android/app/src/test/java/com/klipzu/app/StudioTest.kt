package com.klipzu.app

import com.klipzu.app.media.Ffmpeg
import com.klipzu.app.studio.MarkFinder
import com.klipzu.app.studio.PhotoFill
import com.klipzu.app.studio.PixelRect
import com.klipzu.app.studio.Region
import com.klipzu.app.studio.SpotPlace
import com.klipzu.app.studio.StudioOp
import com.klipzu.app.studio.StudioOps
import com.klipzu.app.studio.StudioSpot
import com.klipzu.app.studio.StudioSpots
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
        assertEquals("[0:v]removelogo=filename='/c/mark.pgm'[v]", StudioOps.filterGraph(StudioOp.SMOOTH, rect, markFile = "/c/mark.pgm"))
        assertTrue(runCatching { StudioOps.filterGraph(StudioOp.SMOOTH, rect, markFile = "/c/it's.pgm") }.isFailure)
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

    // A 200×80 scene of soft waves that moves with [shift]; the mark is a white "H" at 60..140 × 25..55.
    private fun scene(shift: Int) = IntArray(200 * 80) { i ->
        val v = (110 + 40 * Math.sin((i % 200 + shift) / 23.0) + 20 * Math.cos((i / 200 + shift) / 17.0)).toInt()
        (v shl 16) or (v shl 8) or (v / 2)
    }
    private fun inMark(i: Int): Boolean {
        val x = i % 200; val y = i / 200
        return y in 25..54 && (x in 60..66 || x in 134..140 || (x in 60..140 && y in 37..42))
    }
    private fun marked(px: IntArray) = IntArray(px.size) { if (inMark(it)) 0xF0F0F0 else px[it] }
    private val markBox = PixelRect(50, 18, 100, 44)

    @Test fun findsTheShapeOfAStillMark() {
        val found = MarkFinder.find(List(9) { marked(scene(it * 31)) }, 200, 80, markBox)!!
        assertTrue("part of the mark was missed", found.indices.all { !inMark(it) || found[it] })
        assertTrue("too much was taken: ${found.count { it }} for ${found.indices.count(::inMark)}", found.count { it } < 2 * found.indices.count(::inMark))
        assertTrue("outside the area", found.indices.none { found[it] && (it % 200 !in 50..149 || it / 200 !in 18..61) })
        // Nothing stands out in a plain picture, so there is no shape.
        assertNull(MarkFinder.find(listOf(IntArray(200 * 80) { 0x406080 }), 200, 80, markBox))
    }

    @Test fun findsTheShapeInASmallerSample() {
        val full = IntArray(400 * 160) { i -> marked(scene(0))[i / 400 / 2 * 200 + i % 400 / 2] }
        val area = PixelRect(10, 20, 400, 160)
        val found = MarkFinder.findScaled(listOf(marked(scene(0))), area, PixelRect(110, 56, 200, 88), 2)!!
        assertEquals(full.size, found.size)
        assertTrue(found.indices.all { !inMark(it / 400 / 2 * 200 + it % 400 / 2) || found[it] })
    }

    @Test fun markPictureIsAPgm() {
        val pgm = MarkFinder.pgm(6, 4, BooleanArray(4) { it == 3 }, PixelRect(2, 1, 2, 2))
        val header = "P5\n6 4\n255\n".length
        assertEquals(header + 24, pgm.size)
        assertEquals(listOf(2 * 6 + 3), (0 until 24).filter { pgm[header + it] != 0.toByte() })
    }

    @Test fun refillsOnlyTheHoleAndCloseToTheScene() {
        val clean = scene(0)
        val px = IntArray(clean.size) { marked(clean)[it] or (0x80 shl 24) }
        val before = px.copyOf()
        PhotoFill.fill(px, 200, 80, BooleanArray(px.size, ::inMark))
        for (i in px.indices) {
            if (!inMark(i)) assertEquals(before[i], px[i])
            else assertTrue("pixel $i is off", Math.abs((px[i] and 0xFF) - (clean[i] and 0xFF)) < 12)
            assertEquals(0x80, px[i] ushr 24)
        }
    }

    @Test fun remembersTheUsualSpot() {
        fun spot(r: Region, at: Long, shape: StudioSpot.Shape = StudioSpot.Shape.TALL) = StudioSpot(r.x, r.y, r.w, r.h, shape, StudioOp.SMOOTH, lastUsed = at)
        var spots = emptyList<StudioSpot>()
        spots = StudioSpots.remember(spots, spot(Region.BOTTOM_RIGHT, 1))
        spots = StudioSpots.remember(spots, spot(Region.BOTTOM_RIGHT.copy(x = 0.66f), 2))
        spots = StudioSpots.remember(spots, spot(Region.TOP_LEFT, 3))
        spots = StudioSpots.remember(spots, spot(Region.CENTER, 4, StudioSpot.Shape.WIDE))
        val mine = StudioSpots.suggest(StudioSpots.parse(StudioSpots.format(spots)), StudioSpot.Shape.TALL)
        // Nearly the same place counts as one spot, at its newest position; the most used comes first.
        assertEquals(listOf(2, 1), mine.map { it.uses })
        assertEquals(0.66f, mine[0].x)
        assertEquals(listOf(SpotPlace.BOTTOM_RIGHT, SpotPlace.TOP_LEFT), mine.map { StudioSpots.place(it.region) })
        assertEquals(1, StudioSpots.suggest(StudioSpots.forget(spots, mine[0]), StudioSpot.Shape.TALL).size)
        assertTrue(StudioSpots.parse("not json").isEmpty())
        assertEquals(StudioSpot.Shape.TALL, StudioSpots.shapeOf(1080, 1920))
        assertEquals(StudioSpot.Shape.SQUARE, StudioSpots.shapeOf(1080, 1080))
    }

    /** Writes the real argument lists for CI's ffmpeg check (only when STUDIO_ARGS_DIR is set). */
    @Test fun writesFixturesForRealFfmpeg() {
        val dir = System.getenv("STUDIO_ARGS_DIR")?.let(::File) ?: return
        dir.mkdirs()
        // The sample is 640×360 stored, shown rotated 90° (360×640), 3 s, with sound.
        val w = 360; val h = 640
        val lines = mutableListOf<String>()
        fun case(name: String, op: StudioOp, region: Region, expectW: Int, expectH: Int, reencode: Boolean = false, markFile: String? = null) {
            val rect = StudioOps.pixels(region, w, h, op)
            val args = StudioOps.videoArgs("{IN}", "{OUT}", op, rect, Ffmpeg.H264, overlay = "{MARK}".takeIf { op == StudioOp.REPLACE }, coverRgb = 0x00FF00, reencodeAudio = reencode, markFile = markFile)
            lines += listOf(name, expectW, expectH, args.joinToString("\u001f")).joinToString("\t")
            val prev = StudioOps.previewArgs("{FRAME}", "{OUT}", op, rect, "{MARK}".takeIf { op == StudioOp.REPLACE }, 0x00FF00, markFile = markFile)
            lines += listOf("$name-preview", 0, 0, prev.joinToString("\u001f")).joinToString("\t")
        }
        case("blur", StudioOp.BLUR, Region.BOTTOM_RIGHT, w, h)
        case("cover", StudioOp.COVER, Region.TOP_LEFT, w, h)
        case("replace", StudioOp.REPLACE, Region.TOP_RIGHT, w, h)
        case("smooth", StudioOp.SMOOTH, Region.BOTTOM_LEFT, w, h)
        val at = StudioOps.pixels(Region.BOTTOM_LEFT, w, h, StudioOp.SMOOTH)
        val mark = File(dir, "mark.pgm").apply { writeBytes(MarkFinder.pgm(w, h, BooleanArray(at.w * at.h) { it / at.w % 12 < 4 }, at)) }
        case("remove-mark", StudioOp.SMOOTH, Region.BOTTOM_LEFT, w, h, markFile = mark.absolutePath)
        lines += "sample\t${at.w / 2}\t${at.h / 2}\t" + StudioOps.sampleArgs("{IN}", "{OUT}", 1.5, at, 2).joinToString("\u001f")
        val crop = StudioOps.pixels(Region(0.1f, 0.1f, 0.8f, 0.5f), w, h, StudioOp.CROP)
        case("crop", StudioOp.CROP, Region(0.1f, 0.1f, 0.8f, 0.5f), crop.w, crop.h)
        case("blur-aac", StudioOp.BLUR, Region.CENTER, w, h, reencode = true)
        File(dir, "cases.tsv").writeText(lines.joinToString("\n") + "\n")
        lines += "frame\t0\t0\t" + StudioOps.frameArgs("{IN}", "{OUT}", 1.0).joinToString("\u001f")
        File(dir, "cases.tsv").writeText(lines.joinToString("\n") + "\n")
    }

    @Test fun multiRegionAndSwitchingMarkFilterGraphs() {
        val r1 = StudioOps.pixels(Region.TOP_LEFT, 1080, 1920, StudioOp.SMOOTH)
        val r2 = StudioOps.pixels(Region.BOTTOM_RIGHT, 1080, 1920, StudioOp.SMOOTH)
        val multi = StudioOps.multiRegionFilterGraph(StudioOp.SMOOTH, listOf(r1, r2))
        assertTrue(multi.contains("[0:v]delogo=") && multi.contains("[s1]delogo=") && multi.endsWith("[v]"))

        val multiBlur = StudioOps.multiRegionFilterGraph(StudioOp.BLUR, listOf(r1, r2), blurStrength = 16)
        assertTrue(multiBlur.contains("boxblur=") && multiBlur.contains("[s1]split") && multiBlur.endsWith("[v]"))

        val switching = StudioOps.switchingMarkFilterGraph(r1, r2, 7.5)
        assertTrue(switching.contains("enable='lt(t,7.500)'") && switching.contains("enable='gte(t,7.500)'") && switching.endsWith("[v]"))
    }
}
