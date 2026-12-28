package com.klipzu.app

import com.klipzu.app.editor.AspectRatio
import com.klipzu.app.editor.AudioTrack
import com.klipzu.app.editor.CanvasFit
import com.klipzu.app.editor.ClipTransition
import com.klipzu.app.editor.ColorGrade
import com.klipzu.app.editor.ColorPreset
import com.klipzu.app.editor.EditorClip
import com.klipzu.app.editor.EditorDraftStore
import com.klipzu.app.editor.EditorFfmpeg
import com.klipzu.app.editor.EditorHistory
import com.klipzu.app.editor.EditorProject
import com.klipzu.app.editor.EditorTimeline
import com.klipzu.app.editor.ExportConfig
import com.klipzu.app.editor.TextAnimation
import com.klipzu.app.editor.TextOverlay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class VideoEditorTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun sampleClip(
        id: String,
        durMs: Long = 4_000L,
        isPhoto: Boolean = false,
        speed: Float = 1f,
        transition: ClipTransition = ClipTransition.NONE,
        transitionMs: Long = 400L,
        hasAudio: Boolean = !isPhoto,
        muted: Boolean = false,
    ) = EditorClip(
        id = id,
        uri = "file:///tmp/$id.${if (isPhoto) "jpg" else "mp4"}",
        displayName = id,
        isPhoto = isPhoto,
        sourceDurationMs = durMs,
        trimStartMs = 0L,
        trimEndMs = durMs,
        speed = speed,
        transition = transition,
        transitionMs = transitionMs,
        hasAudio = hasAudio,
        muted = muted,
    )

    @Test
    fun undoRedoHistoryTracksChangesAndClearsRedoOnNewPush() {
        val p0 = EditorProject(id = "p1", title = "V0", clips = listOf(sampleClip("c1")))
        val p1 = p0.copy(title = "V1")
        val p2 = p0.copy(title = "V2")
        val p3 = p0.copy(title = "V3")

        var h = EditorHistory(p0)
        assertFalse(h.canUndo)
        assertFalse(h.canRedo)

        h = h.push(p1).push(p2)
        assertTrue(h.canUndo)
        assertFalse(h.canRedo)
        assertEquals("V2", h.current.title)

        h = h.undo()
        assertEquals("V1", h.current.title)
        assertTrue(h.canUndo)
        assertTrue(h.canRedo)

        h = h.redo()
        assertEquals("V2", h.current.title)
        assertFalse(h.canRedo)

        // Pushing after undo clears redo branch
        h = h.undo().push(p3)
        assertEquals("V3", h.current.title)
        assertFalse(h.canRedo)
        assertEquals("V1", h.undo().current.title)
    }

    @Test
    fun splitAtPlayheadRespectsSpeedAndXfadeOverlap() {
        val c1 = sampleClip("c1", durMs = 4_000L, transition = ClipTransition.CROSSFADE, transitionMs = 500L)
        val c2 = sampleClip("c2", durMs = 6_000L, speed = 2.0f) // effective 3_000ms
        val proj = EditorProject(id = "split", clips = listOf(c1, c2))

        // c1 starts at 0, c2 starts at 4000 - 500 = 3500, ends at 6500
        assertEquals(0L, proj.clipTimelineStartMs(0))
        assertEquals(3_500L, proj.clipTimelineStartMs(1))
        assertEquals(6_500L, proj.totalDurationMs)

        // Split c2 at timeline 5000ms -> 1500ms into c2 -> 3000ms in source at 2x speed
        val split = EditorTimeline.splitAtPlayhead(proj, 5_000L) { "c2_part2" }
        assertEquals(3, split.clips.size)
        assertEquals(0L, split.clips[1].trimStartMs)
        assertEquals(3_000L, split.clips[1].trimEndMs)
        assertEquals(3_000L, split.clips[2].trimStartMs)
        assertEquals(6_000L, split.clips[2].trimEndMs)
        assertEquals(ClipTransition.NONE, split.clips[1].transition)
        assertEquals(6_500L, split.totalDurationMs)
    }

    @Test
    fun reorderTrimDuplicateDeleteRespectBounds() {
        val c1 = sampleClip("c1", durMs = 5_000L)
        val c2 = sampleClip("c2", durMs = 3_000L)
        var proj = EditorProject(id = "ops", clips = listOf(c1, c2))

        proj = EditorTimeline.reorder(proj, 0, 1)
        assertEquals(listOf("c2", "c1"), proj.clips.map { it.id })

        // Trim out-of-range gets safely clamped
        proj = EditorTimeline.trim(proj, "c1", -500L, 99_000L)
        val trimmed = proj.clips.first { it.id == "c1" }
        assertEquals(0L, trimmed.trimStartMs)
        assertEquals(5_000L, trimmed.trimEndMs)

        // Duplicate inserts immediately after original
        proj = EditorTimeline.duplicate(proj, "c2") { "c2_dup" }
        assertEquals(listOf("c2", "c2_dup", "c1"), proj.clips.map { it.id })

        // Delete removes exact clip
        proj = EditorTimeline.delete(proj, "c2_dup")
        assertEquals(listOf("c2", "c1"), proj.clips.map { it.id })
    }

    @Test
    fun draftStoreAtomicRoundTripInPureJvm() {
        val store = EditorDraftStore(tmp.root)
        val original = EditorProject(
            id = "draft_42",
            title = "Weekend Montage",
            clips = listOf(
                sampleClip("v1", durMs = 6_000L, speed = 1.5f, transition = ClipTransition.ZOOM_WHIP, transitionMs = 350L),
                sampleClip("p1", durMs = 2_500L, isPhoto = true),
            ),
            aspectRatio = AspectRatio.FEED_4_5,
            canvasFit = CanvasFit.FIT_BLUR,
            audioTrack = AudioTrack(
                uri = "content://media/audio/99",
                title = "Summer Drop",
                startOffsetMs = 12_000L,
                volume = 0.8f,
                fadeInMs = 300L,
                fadeOutMs = 600L,
                bpm = 128f,
                beatMs = 120f,
                dropMs = 24_000L,
                beatsMs = listOf(0L, 469L, 938L),
            ),
            textOverlays = listOf(
                TextOverlay(
                    id = "t1",
                    text = "LET'S GO",
                    startMs = 500L,
                    endMs = 2_500L,
                    x = 0.5f,
                    y = 0.78f,
                    colorHex = "#C6FF4A",
                    bgPill = true,
                    shadow = true,
                    animation = TextAnimation.POP,
                ),
            ),
            colorGrade = ColorGrade(ColorPreset.CINEMATIC, brightness = 0.05f, contrast = 1.1f, saturation = 1.05f),
            exportConfig = ExportConfig(heightPx = 1080, fps = 60, highQuality = true),
        )

        val savedFile = store.save(original)
        assertTrue(savedFile.exists())
        assertTrue(savedFile.parentFile!!.path.endsWith("editor${File.separator}drafts"))

        val loaded = store.load("draft_42")
        assertNotNull(loaded)
        assertEquals(original, loaded)
        assertEquals(1, store.listAll().size)

        assertTrue(store.delete("draft_42"))
        assertNull(store.load("draft_42"))
    }

    @Test
    fun mixedSourceFfmpegArgsNormalizeAudioPreScaleZoompanAndApplyXfadeAndOverlays() {
        val videoWithAudio = sampleClip(
            id = "vid1",
            durMs = 4_000L,
            speed = 0.25f, // tests chained atempo=0.5,atempo=0.5 -> 16_000ms eff? Let's use 1_000ms -> 4_000ms eff!
            transition = ClipTransition.CROSSFADE,
            transitionMs = 500L,
        ).copy(sourceDurationMs = 1_000L, trimEndMs = 1_000L) // effective 4_000ms

        val photoClip = sampleClip(
            id = "img1",
            durMs = 3_000L,
            isPhoto = true,
            transition = ClipTransition.FLASH_WHITE,
            transitionMs = 400L,
        )

        val fastMutedVideo = sampleClip(
            id = "vid2",
            durMs = 8_000L,
            speed = 4.0f, // effective 2_000ms
            muted = true,
        )

        val project = EditorProject(
            id = "mix_test",
            clips = listOf(videoWithAudio, photoClip, fastMutedVideo),
            aspectRatio = AspectRatio.PORTRAIT_9_16,
            canvasFit = CanvasFit.CROP_FILL,
            audioTrack = AudioTrack(
                uri = "file:///tmp/bgm.mp3",
                title = "BGM",
                startOffsetMs = 2_000L,
                volume = 0.85f,
                fadeInMs = 300L,
                fadeOutMs = 500L,
            ),
            textOverlays = listOf(
                TextOverlay(id = "ov1", text = "HELLO", startMs = 500L, endMs = 2_500L),
            ),
            colorGrade = ColorGrade(ColorPreset.VIBRANT, brightness = 0.04f, contrast = 1.05f, saturation = 1.1f),
            exportConfig = ExportConfig(heightPx = 1080, fps = 30, highQuality = true),
        )

        val args = EditorFfmpeg.buildArgs(
            project = project,
            clips = listOf(
                EditorFfmpeg.ResolvedClip(videoWithAudio, "/tmp/vid1.mp4"),
                EditorFfmpeg.ResolvedClip(photoClip, "/tmp/img1.jpg"),
                EditorFfmpeg.ResolvedClip(fastMutedVideo, "/tmp/vid2.mp4"),
            ),
            outputPath = "/tmp/out.mp4",
            videoCodec = listOf("-c:v", "libx264", "-preset", "veryfast", "-crf", "20", "-pix_fmt", "yuv420p"),
            audio = EditorFfmpeg.ResolvedAudio(project.audioTrack!!, "/tmp/bgm.mp3"),
            textOverlays = listOf(EditorFfmpeg.ResolvedTextOverlay(project.textOverlays.first(), "/tmp/text_0.png")),
        )

        val fcIndex = args.indexOf("-filter_complex")
        assertTrue("Expected -filter_complex flag", fcIndex >= 0)
        val fc = args[fcIndex + 1]

        // 1. Strict mixed-audio normalization on every clip + BGM
        val normPattern = "aresample=48000,aformat=sample_fmts=fltp:channel_layouts=stereo"
        val normOccurrences = Regex(Regex.escape(normPattern)).findAll(fc).count()
        assertEquals("Every clip (3) + BGM (1) must normalize audio", 4, normOccurrences)
        assertTrue("Expected atrim=0: on audio chains", fc.contains("atrim=0:4.000"))
        assertTrue("Expected anullsrc for photo/muted clips", fc.contains("anullsrc=r=48000:cl=stereo"))

        // 2. Chained atempo for 0.25x
        assertTrue("Expected chained atempo=0.5,atempo=0.5 for 0.25x", fc.contains("atempo=0.5,atempo=0.5"))
        assertEquals(listOf("atempo=2.0", "atempo=2"), EditorFfmpeg.atempoStages(4.0f))

        // 3. OOM-safe photo pre-scale (~1.18x of 1080x1920 = 1274x2266) BEFORE zoompan + explicit s=...:fps=...:d=...
        assertTrue("Expected pre-scale before zoompan", fc.contains("scale=1274:2266:force_original_aspect_ratio=increase,crop=1274:2266"))
        assertTrue("Expected explicit zoompan s/fps/d", fc.contains("zoompan=") && fc.contains(":d=90:s=1080x1920:fps=30"))

        // 4. Exact xfade + acrossfade offsets:
        // clip0=4.0s, trans0=0.5s -> offset0 = 3.500s; combined = 3.5 + 3.0 = 6.5s
        // trans1=0.4s -> offset1 = 6.100s
        assertTrue("Expected first xfade at offset=3.500", fc.contains("xfade=transition=fade:duration=0.500:offset=3.500"))
        assertTrue("Expected second xfade at offset=6.100", fc.contains("xfade=transition=fadewhite:duration=0.400:offset=6.100"))
        assertTrue("Expected acrossfade matching xfade", fc.contains("acrossfade=d=0.500") && fc.contains("acrossfade=d=0.400"))

        // 5. Color grade + universal PNG text overlay + BGM amix/alimiter
        assertTrue("Expected eq color grade", fc.contains("eq=brightness="))
        assertTrue("Expected PNG overlay=0:0:enable='between(t,0.500,2.500)'", fc.contains("overlay=0:0:enable='between(t,0.500,2.500)'"))
        assertTrue("Expected BGM amix + alimiter", fc.contains("amix=inputs=2") && fc.contains("alimiter=limit=0.95"))

        // Optional CI dump hook for real ffmpeg smoke verification
        val dumpDir = System.getenv("EDITOR_ARGS_DIR")?.takeIf { it.isNotBlank() }
        if (dumpDir != null) {
            val outDir = File(dumpDir).apply { mkdirs() }
            File(outDir, "mixed_args.txt").writeText(args.joinToString("\n"))
        }
    }
}
