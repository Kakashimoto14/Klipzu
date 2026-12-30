package com.klipzu.app.editor

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID
import kotlin.math.roundToLong

/** Transition applied between clip `i` and clip `i + 1`. */
@Serializable
enum class ClipTransition(val xfadeName: String, val label: String) {
    NONE("none", "None"),
    CROSSFADE("fade", "Crossfade"),
    SLIDE_LEFT("slideleft", "Slide Left"),
    ZOOM_WHIP("smoothleft", "Zoom Whip"),
    FLASH_WHITE("fadewhite", "Flash White"),
    DIP_BLACK("fadeblack", "Dip Black"),
    WIPE("wipeleft", "Wipe"),
}

/** Output frame aspect ratio. */
@Serializable
enum class AspectRatio(val label: String, val ratioW: Int, val ratioH: Int) {
    PORTRAIT_9_16("9:16", 9, 16),
    LANDSCAPE_16_9("16:9", 16, 9),
    SQUARE_1_1("1:1", 1, 1),
    FEED_4_5("4:5", 4, 5);

    /** Returns even `(width, height)` pixel dimensions for a target short-side/height spec (720 or 1080). */
    fun dimensions(heightPx: Int): Pair<Int, Int> {
        val base = if (heightPx >= 1000) 1080 else 720
        val (w, h) = when (this) {
            PORTRAIT_9_16 -> base to (base * 16 / 9)
            LANDSCAPE_16_9 -> (base * 16 / 9) to base
            SQUARE_1_1 -> base to base
            FEED_4_5 -> base to (base * 5 / 4)
        }
        return even(w) to even(h)
    }

    val aspectFloat: Float get() = ratioW.toFloat() / ratioH.toFloat()

    private fun even(v: Int): Int = (v - (v and 1)).coerceAtLeast(2)
}

/** How source media fits inside the target [AspectRatio] canvas. */
@Serializable
enum class CanvasFit(val label: String) {
    CROP_FILL("Crop Fill"),
    FIT_BLUR("Fit Blur"),
    FIT_BLACK("Fit Black"),
}

/** Entrance/display animation for a timed [TextOverlay]. */
@Serializable
enum class TextAnimation(val label: String) {
    NONE("None"),
    FADE("Fade"),
    POP("Pop"),
    SLIDE_UP("Slide Up"),
}

/** Built-in color grading looks. */
@Serializable
enum class ColorPreset(
    val label: String,
    val baseBrightness: Float,
    val baseContrast: Float,
    val baseSaturation: Float,
) {
    ORIGINAL("Original", 0f, 1f, 1f),
    CINEMATIC("Cinematic", -0.03f, 1.16f, 0.88f),
    WARM("Warm", 0.03f, 1.06f, 1.18f),
    CYBER_DARK("Cyber Dark", -0.06f, 1.24f, 1.22f),
    VIBRANT("Vibrant", 0.02f, 1.12f, 1.38f),
    BW("B&W", 0f, 1.18f, 0f),
}

/** Color preset combined with fine-grained manual brightness/contrast/saturation adjustments. */
@Serializable
data class ColorGrade(
    val preset: ColorPreset = ColorPreset.ORIGINAL,
    val brightness: Float = 0f,
    val contrast: Float = 1f,
    val saturation: Float = 1f,
) {
    val effectiveBrightness: Float
        get() = (preset.baseBrightness + brightness).coerceIn(-0.4f, 0.4f)

    val effectiveContrast: Float
        get() = (preset.baseContrast * contrast).coerceIn(0.4f, 2.0f)

    val effectiveSaturation: Float
        get() = if (preset == ColorPreset.BW) 0f else (preset.baseSaturation * saturation).coerceIn(0f, 2.5f)

    val isIdentity: Boolean
        get() = preset == ColorPreset.ORIGINAL &&
            kotlin.math.abs(brightness) < 0.005f &&
            kotlin.math.abs(contrast - 1f) < 0.005f &&
            kotlin.math.abs(saturation - 1f) < 0.005f
}

/** Export encoding configuration. */
@Serializable
data class ExportConfig(
    val heightPx: Int = 1080,
    val fps: Int = 30,
    val highQuality: Boolean = true,
) {
    val safeHeightPx: Int get() = if (heightPx >= 1000) 1080 else 720
    val safeFps: Int get() = if (fps >= 50) 60 else 30
}

/** A single video or photo clip on the main timeline. */
@Serializable
data class EditorClip(
    val id: String = newEditorId(),
    val uri: String,
    val displayName: String = "",
    val isPhoto: Boolean = false,
    val sourceDurationMs: Long = DEFAULT_PHOTO_MS,
    val trimStartMs: Long = 0L,
    val trimEndMs: Long = sourceDurationMs,
    val speed: Float = 1f,
    val volume: Float = 1f,
    val muted: Boolean = false,
    /** Transition from this clip into the next clip on the timeline. */
    val transition: ClipTransition = ClipTransition.NONE,
    val transitionMs: Long = DEFAULT_TRANSITION_MS,
    val hasAudio: Boolean = !isPhoto,
    val width: Int = 0,
    val height: Int = 0,
) {
    val clampedSpeed: Float get() = speed.coerceIn(MIN_SPEED, MAX_SPEED)

    /** Source span in milliseconds before speed adjustment. */
    val sourceSpanMs: Long get() = (trimEndMs - trimStartMs).coerceAtLeast(MIN_CLIP_MS)

    /** Playback duration on the output timeline in milliseconds (before transition overlap). */
    val effectiveDurationMs: Long
        get() = (sourceSpanMs / clampedSpeed.toDouble()).roundToLong().coerceAtLeast(MIN_CLIP_MS)

    companion object {
        const val MIN_CLIP_MS = 200L
        const val DEFAULT_PHOTO_MS = 3_000L
        const val MAX_PHOTO_MS = 15_000L
        const val DEFAULT_TRANSITION_MS = 400L
        const val MIN_TRANSITION_MS = 200L
        const val MAX_TRANSITION_MS = 1_000L
        const val MIN_SPEED = 0.25f
        const val MAX_SPEED = 4.0f
    }
}

/** Background music track with optional beat/drop analysis from [com.klipzu.app.dj.TrackAnalyzer]. */
@Serializable
data class AudioTrack(
    val uri: String,
    val title: String = "",
    val startOffsetMs: Long = 0L,
    val volume: Float = 0.85f,
    val fadeInMs: Long = 300L,
    val fadeOutMs: Long = 600L,
    val bpm: Float = 0f,
    val beatMs: Float = 0f,
    val dropMs: Long = 0L,
    val beatsMs: List<Long> = emptyList(),
)

/** Timed text overlay positioned in normalized canvas coordinates `(0f..1f)`. */
@Serializable
data class TextOverlay(
    val id: String = newEditorId(),
    val text: String,
    val startMs: Long,
    val endMs: Long,
    val x: Float = 0.5f,
    val y: Float = 0.80f,
    val colorHex: String = "#FFFFFF",
    val bgPill: Boolean = true,
    val shadow: Boolean = true,
    val animation: TextAnimation = TextAnimation.FADE,
) {
    val normalizedX: Float get() = x.coerceIn(0.08f, 0.92f)
    val normalizedY: Float get() = y.coerceIn(0.08f, 0.92f)
}

/** Complete immutable state of a video editor project. */
@Serializable
data class EditorProject(
    val id: String = newEditorId(),
    val title: String = "Klipzu Edit",
    val clips: List<EditorClip> = emptyList(),
    val aspectRatio: AspectRatio = AspectRatio.PORTRAIT_9_16,
    val canvasFit: CanvasFit = CanvasFit.CROP_FILL,
    val audioTrack: AudioTrack? = null,
    val textOverlays: List<TextOverlay> = emptyList(),
    val colorGrade: ColorGrade = ColorGrade(),
    val exportConfig: ExportConfig = ExportConfig(),
    val updatedAtMs: Long = System.currentTimeMillis(),
) {
    val totalDurationMs: Long get() = EditorTimeline.totalDurationMs(clips)

    fun clipTimelineStartMs(index: Int): Long = EditorTimeline.clipTimelineStartMs(clips, index)

    fun effectiveTransitionMs(index: Int): Long = EditorTimeline.effectiveTransitionMs(clips, index)
}

fun newEditorId(): String = UUID.randomUUID().toString().replace("-", "").take(12)

/** Pure timeline math and immutable editing operations (100% JVM unit-testable). */
object EditorTimeline {
    /**
     * Effective overlap duration between clip [index] and clip `index + 1`.
     * Clamped to `200..1000 ms` and never exceeding 40% of either adjacent clip's effective duration.
     */
    fun effectiveTransitionMs(clips: List<EditorClip>, index: Int): Long {
        if (index !in 0 until clips.lastIndex) return 0L
        val curr = clips[index]
        if (curr.transition == ClipTransition.NONE) return 0L
        val next = clips[index + 1]
        val maxAllowed = minOf(
            (curr.effectiveDurationMs * 40L) / 100L,
            (next.effectiveDurationMs * 40L) / 100L,
        )
        if (maxAllowed < 100L) return 0L
        val clamped = curr.transitionMs.coerceIn(EditorClip.MIN_TRANSITION_MS, EditorClip.MAX_TRANSITION_MS)
        return minOf(clamped, maxAllowed)
    }

    /** Exact timeline start timestamp of clip [index], accounting for all prior `xfade` overlaps. */
    fun clipTimelineStartMs(clips: List<EditorClip>, index: Int): Long {
        if (clips.isEmpty() || index <= 0) return 0L
        val limit = index.coerceAtMost(clips.lastIndex)
        var t = 0L
        for (i in 0 until limit) {
            t += clips[i].effectiveDurationMs - effectiveTransitionMs(clips, i)
        }
        return t.coerceAtLeast(0L)
    }

    /** Total output duration of the timeline in milliseconds, accounting for all `xfade` overlaps. */
    fun totalDurationMs(clips: List<EditorClip>): Long {
        if (clips.isEmpty()) return 0L
        return clipTimelineStartMs(clips, clips.lastIndex) + clips.last().effectiveDurationMs
    }

    /** Finds the clip index and local playback offset (in timeline ms) at [playheadMs]. */
    fun clipAtPlayhead(clips: List<EditorClip>, playheadMs: Long): Pair<Int, Long>? {
        if (clips.isEmpty()) return null
        val clamped = playheadMs.coerceIn(0L, totalDurationMs(clips))
        for (i in clips.indices) {
            val start = clipTimelineStartMs(clips, i)
            val nextStart = if (i < clips.lastIndex) clipTimelineStartMs(clips, i + 1) else start + clips[i].effectiveDurationMs
            if (clamped < nextStart || i == clips.lastIndex) {
                return i to (clamped - start).coerceIn(0L, clips[i].effectiveDurationMs)
            }
        }
        return clips.lastIndex to clips.last().effectiveDurationMs
    }

    /** Splits the clip under [playheadMs] into two contiguous clips, preserving timing and outgoing transition. */
    fun splitAtPlayhead(
        project: EditorProject,
        playheadMs: Long,
        idFactory: () -> String = ::newEditorId,
    ): EditorProject {
        val hit = clipAtPlayhead(project.clips, playheadMs) ?: return project
        val (index, localTimelineMs) = hit
        val clip = project.clips[index]
        val rightTimelineMs = clip.effectiveDurationMs - localTimelineMs
        if (localTimelineMs < EditorClip.MIN_CLIP_MS || rightTimelineMs < EditorClip.MIN_CLIP_MS) {
            return project
        }
        val splitSourceMs = (clip.trimStartMs + (localTimelineMs * clip.clampedSpeed).roundToLong())
            .coerceIn(clip.trimStartMs + EditorClip.MIN_CLIP_MS, clip.trimEndMs - EditorClip.MIN_CLIP_MS)
        if (splitSourceMs - clip.trimStartMs < EditorClip.MIN_CLIP_MS ||
            clip.trimEndMs - splitSourceMs < EditorClip.MIN_CLIP_MS
        ) {
            return project
        }
        val first = clip.copy(
            trimEndMs = splitSourceMs,
            transition = ClipTransition.NONE,
        )
        val second = clip.copy(
            id = idFactory(),
            trimStartMs = splitSourceMs,
        )
        val updated = project.clips.toMutableList().apply {
            set(index, first)
            add(index + 1, second)
        }
        return project.copy(clips = updated, updatedAtMs = System.currentTimeMillis())
    }

    /** Moves clip at [fromIndex] to [toIndex]. */
    fun reorder(project: EditorProject, fromIndex: Int, toIndex: Int): EditorProject {
        if (fromIndex !in project.clips.indices || toIndex !in project.clips.indices || fromIndex == toIndex) {
            return project
        }
        val updated = project.clips.toMutableList()
        val moved = updated.removeAt(fromIndex)
        updated.add(toIndex, moved)
        return project.copy(clips = updated, updatedAtMs = System.currentTimeMillis())
    }

    /** Trims clip [clipId] safely within its source bounds while enforcing [EditorClip.MIN_CLIP_MS]. */
    fun trim(project: EditorProject, clipId: String, newStartMs: Long, newEndMs: Long): EditorProject {
        val idx = project.clips.indexOfFirst { it.id == clipId }
        if (idx < 0) return project
        val clip = project.clips[idx]
        val maxEnd = if (clip.isPhoto) maxOf(clip.sourceDurationMs, EditorClip.MAX_PHOTO_MS) else clip.sourceDurationMs.coerceAtLeast(EditorClip.MIN_CLIP_MS)
        val safeStart = newStartMs.coerceIn(0L, (maxEnd - EditorClip.MIN_CLIP_MS).coerceAtLeast(0L))
        val safeEnd = newEndMs.coerceIn(safeStart + EditorClip.MIN_CLIP_MS, maxEnd)
        val updatedClip = clip.copy(
            trimStartMs = safeStart,
            trimEndMs = safeEnd,
            sourceDurationMs = if (clip.isPhoto) maxOf(clip.sourceDurationMs, safeEnd) else clip.sourceDurationMs,
        )
        val updated = project.clips.toMutableList().apply { set(idx, updatedClip) }
        return project.copy(clips = updated, updatedAtMs = System.currentTimeMillis())
    }

    /** Duplicates clip [clipId] immediately after the original. */
    fun duplicate(
        project: EditorProject,
        clipId: String,
        idFactory: () -> String = ::newEditorId,
    ): EditorProject {
        val idx = project.clips.indexOfFirst { it.id == clipId }
        if (idx < 0) return project
        val copy = project.clips[idx].copy(id = idFactory())
        val updated = project.clips.toMutableList().apply { add(idx + 1, copy) }
        return project.copy(clips = updated, updatedAtMs = System.currentTimeMillis())
    }

    /** Deletes clip [clipId] from the timeline. */
    fun delete(project: EditorProject, clipId: String): EditorProject {
        val updated = project.clips.filterNot { it.id == clipId }
        if (updated.size == project.clips.size) return project
        return project.copy(clips = updated, updatedAtMs = System.currentTimeMillis())
    }
}

/** Immutable Undo/Redo history stack for [EditorProject]. */
data class EditorHistory(
    val current: EditorProject,
    val undoStack: List<EditorProject> = emptyList(),
    val redoStack: List<EditorProject> = emptyList(),
    val maxSteps: Int = 50,
) {
    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    fun push(next: EditorProject): EditorHistory {
        if (next == current) return this
        val nextUndo = (undoStack + current).takeLast(maxSteps.coerceAtLeast(1))
        return copy(current = next, undoStack = nextUndo, redoStack = emptyList())
    }

    fun undo(): EditorHistory {
        if (!canUndo) return this
        val previous = undoStack.last()
        return copy(
            current = previous,
            undoStack = undoStack.dropLast(1),
            redoStack = redoStack + current,
        )
    }

    fun redo(): EditorHistory {
        if (!canRedo) return this
        val restored = redoStack.last()
        return copy(
            current = restored,
            undoStack = (undoStack + current).takeLast(maxSteps.coerceAtLeast(1)),
            redoStack = redoStack.dropLast(1),
        )
    }
}

/**
 * Pure-Kotlin atomic draft persistence under `<baseDir>/editor/drafts/`.
 * Uses `kotlinx.serialization` (zero Android `org.json` dependency) so it works identically
 * in JVM unit tests and on Android devices.
 */
class EditorDraftStore(private val baseDir: File) {
    private val draftsDir: File get() = File(baseDir, "editor/drafts")

    private val json = Json {
        prettyPrint = false
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private fun safeId(id: String): String =
        id.filter { it.isLetterOrDigit() || it == '_' || it == '-' }.ifBlank { "draft" }

    private fun draftFile(projectId: String): File = File(draftsDir, "${safeId(projectId)}.json")

    /** Atomically writes [project] to disk via a `.tmp` file + rename. */
    fun save(project: EditorProject): File {
        draftsDir.mkdirs()
        val target = draftFile(project.id)
        val tmp = File(draftsDir, "${target.name}.tmp")
        val payload = json.encodeToString(project)
        tmp.writeText(payload, Charsets.UTF_8)
        if (!tmp.renameTo(target)) {
            target.writeText(payload, Charsets.UTF_8)
            tmp.delete()
        }
        return target
    }

    /** Loads a saved draft by [projectId], or returns null if missing or corrupt. */
    fun load(projectId: String): EditorProject? {
        val file = draftFile(projectId)
        if (!file.exists() || !file.isFile) return null
        return runCatching {
            json.decodeFromString<EditorProject>(file.readText(Charsets.UTF_8))
        }.getOrNull()
    }

    /** Lists all valid saved drafts sorted newest-first. */
    fun listAll(): List<EditorProject> {
        val files = draftsDir.listFiles { f -> f.isFile && f.extension == "json" } ?: return emptyList()
        return files.mapNotNull { file ->
            runCatching { json.decodeFromString<EditorProject>(file.readText(Charsets.UTF_8)) }.getOrNull()
        }.sortedByDescending { it.updatedAtMs }
    }

    /** Deletes a saved draft by [projectId]. */
    fun delete(projectId: String): Boolean = draftFile(projectId).delete()
}
