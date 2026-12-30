package com.klipzu.app.editor

import com.klipzu.app.dj.SongParts
import com.klipzu.app.dj.TrackInfo
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/** Beat-synced Auto Edit visual & pacing presets. */
enum class AutoEditPreset(
    val label: String,
    val description: String,
    val preDropBeats: Int,
    val postDropBeats: Int,
    val videoSpeed: Float,
    val transition: ClipTransition,
    val transitionMs: Long,
    val colorPreset: ColorPreset,
) {
    HYPE_BEAT_DROP(
        label = "Hype Beat Drop",
        description = "Tight beat-locked cuts that accelerate on the drop",
        preDropBeats = 4,
        postDropBeats = 2,
        videoSpeed = 1.0f,
        transition = ClipTransition.ZOOM_WHIP,
        transitionMs = 300L,
        colorPreset = ColorPreset.VIBRANT,
    ),
    SMOOTH_VLOG(
        label = "Smooth Vlog",
        description = "Relaxed bar-aligned flow with warm crossfades",
        preDropBeats = 8,
        postDropBeats = 4,
        videoSpeed = 1.0f,
        transition = ClipTransition.CROSSFADE,
        transitionMs = 500L,
        colorPreset = ColorPreset.WARM,
    ),
    CINEMATIC_SLOW_MO(
        label = "Cinematic Slow-Mo",
        description = "Dreamy slow motion with moody transitions",
        preDropBeats = 8,
        postDropBeats = 4,
        videoSpeed = 0.75f,
        transition = ClipTransition.DIP_BLACK,
        transitionMs = 550L,
        colorPreset = ColorPreset.CINEMATIC,
    ),
    QUICK_MONTAGE(
        label = "Quick Montage",
        description = "Fast energetic slides and wipes on every bar",
        preDropBeats = 4,
        postDropBeats = 2,
        videoSpeed = 1.0f,
        transition = ClipTransition.SLIDE_LEFT,
        transitionMs = 280L,
        colorPreset = ColorPreset.ORIGINAL,
    ),
}

/** Target export length options for Auto Edit. */
enum class AutoEditLength(val seconds: Int, val label: String) {
    SEC_15(15, "15s"),
    SEC_30(30, "30s"),
    SEC_60(60, "60s");

    val ms: Long get() = seconds * 1_000L
}

/** Beat grid and verified drop extracted from Klipzu's DJ [TrackInfo] + [SongParts]. */
data class BeatGrid(
    val bpm: Float,
    val beatPeriodMs: Float,
    val firstBeatMs: Float,
    val dropMs: Long,
    val beatsMs: List<Long>,
    val barStartsMs: List<Long>,
)

/**
 * Beat-Synced Auto Edit planner.
 * Consumes Klipzu's Stage-1 [TrackInfo] + [SongParts] and builds a zero-drift, xfade-compensated
 * [EditorProject] where every cut lands on a beat/bar kick and pacing tightens on the verified drop.
 */
object AutoEditEngine {

    /**
     * Extracts Beat-1 kicks, all beat timestamps, and the verified drop from [info] + [parts].
     * Falls back cleanly to a 120 BPM grid if [info.bpm] is 0 (non-rhythmic/ambient audio).
     */
    fun extractBeatGrid(
        info: TrackInfo,
        parts: SongParts = SongParts.of(info),
        songDurationMs: Long = 0L,
    ): BeatGrid {
        val inferredDurMs = if (songDurationMs > 0L) {
            songDurationMs
        } else {
            val fromPeaks = (info.peaks.size * 1_000L) / TrackInfo.PEAKS_PER_SECOND
            max(fromPeaks, 60_000L)
        }
        val bpm = if (info.bpm in 40f..220f) info.bpm else 120f
        val period = 60_000f / bpm
        val anchorMs = if (info.bpm > 0f && parts.drop > 0f) {
            parts.drop
        } else if (info.bpm > 0f) {
            info.beatMs.mod(period)
        } else {
            0f
        }
        val dropMs = anchorMs.roundToLong().coerceIn(0L, inferredDurMs)
        val firstBeat = anchorMs.mod(period).coerceAtLeast(0f)

        val minK = ceil((-anchorMs / period).toDouble()).toInt()
        val maxK = floor(((inferredDurMs - anchorMs) / period).toDouble()).toInt()
        val beats = ArrayList<Long>((maxK - minK + 1).coerceAtLeast(0))
        val bars = ArrayList<Long>((maxK - minK + 4).coerceAtLeast(0) / 4 + 1)

        for (k in minK..maxK) {
            val t = (anchorMs + k * period).roundToLong()
            if (t in 0L..inferredDurMs) {
                beats += t
                if (k.mod(4) == 0) bars += t
            }
        }
        if (beats.isEmpty()) {
            var t = 0.0
            while (t <= inferredDurMs) {
                beats += t.roundToLong()
                t += period
            }
        }
        if (bars.isEmpty()) {
            bars += beats.filterIndexed { i, _ -> i % 4 == 0 }
        }
        return BeatGrid(
            bpm = bpm,
            beatPeriodMs = period,
            firstBeatMs = firstBeat,
            dropMs = dropMs,
            beatsMs = beats,
            barStartsMs = bars,
        )
    }

    /**
     * Builds a beat-synced [EditorProject] from 1 long video (auto-sliced into highlights)
     * OR 2..20 mixed video/photo clips.
     *
     * Compensates every `xfade` overlap (`D_k = I_k + T_k`) so every clip cut from clip 1 through clip N
     * lands within `<= 30 ms` of the soundtrack's detected beat/drop timestamps with zero progressive drift.
     */
    fun build(
        baseProject: EditorProject,
        sourceClips: List<EditorClip>,
        audioUri: String,
        audioTitle: String,
        trackInfo: TrackInfo,
        songParts: SongParts = SongParts.of(trackInfo),
        preset: AutoEditPreset = AutoEditPreset.HYPE_BEAT_DROP,
        length: AutoEditLength = AutoEditLength.SEC_30,
        highlightsByClipId: Map<String, ClipHighlightAnalyzer.HighlightWindow> = emptyMap(),
        singleVideoSlices: List<ClipHighlightAnalyzer.HighlightWindow> = emptyList(),
        idFactory: () -> String = ::newEditorId,
    ): EditorProject {
        require(sourceClips.isNotEmpty()) { "At least one source clip is required for Auto Edit." }

        val grid = extractBeatGrid(trackInfo, songParts)
        val targetMs = length.ms
        val audioOffsetMs = chooseAudioStartOffset(grid, targetMs)
        val dropTimelineMs = (grid.dropMs - audioOffsetMs).takeIf { it in 1_000L until (targetMs - 1_000L) } ?: -1L

        // Build exact beat-aligned cut timestamps relative to audioOffsetMs: [0, C_1, C_2, ..., C_N]
        val cutPoints = buildCutPoints(
            grid = grid,
            audioOffsetMs = audioOffsetMs,
            targetMs = targetMs,
            dropTimelineMs = dropTimelineMs,
            preDropBeats = preset.preDropBeats,
            postDropBeats = preset.postDropBeats,
        )
        val cutCount = (cutPoints.size - 1).coerceAtLeast(1)

        // Prepare source pool: either auto-sliced windows of 1 long video, or 2..20 mixed clips
        val singleLongVideo = sourceClips.size == 1 && !sourceClips.first().isPhoto
        val resolvedSlices: List<ClipHighlightAnalyzer.HighlightWindow> = if (singleLongVideo) {
            if (singleVideoSlices.isNotEmpty()) {
                singleVideoSlices
            } else {
                ClipHighlightAnalyzer.sliceHighlights(
                    frames = emptyList(),
                    totalDurationMs = sourceClips.first().sourceDurationMs,
                    sliceCount = cutCount,
                    targetSliceMs = (targetMs / cutCount).coerceIn(1_200L, 4_000L),
                )
            }
        } else {
            emptyList()
        }

        // Order multi-clip pool so the highest-energy highlight lands right on the Drop cut when available.
        val dropCutIdx = if (dropTimelineMs > 0L) {
            cutPoints.indexOfFirst { abs(it - dropTimelineMs) <= 30L }.takeIf { it > 0 } ?: -1
        } else {
            -1
        }
        val clipPool = if (!singleLongVideo && sourceClips.size >= 2 && highlightsByClipId.isNotEmpty() && dropCutIdx > 0) {
            val bestClip = sourceClips.maxByOrNull { highlightsByClipId[it.id]?.score ?: 0.5f }
            if (bestClip != null) {
                val others = sourceClips.filterNot { it.id == bestClip.id }
                val arranged = MutableList(sourceClips.size) { sourceClips[it] }
                val targetSlot = dropCutIdx % sourceClips.size
                var o = 0
                for (i in arranged.indices) {
                    arranged[i] = if (i == targetSlot) bestClip else others[o++]
                }
                arranged
            } else {
                sourceClips
            }
        } else {
            sourceClips
        }

        val builtClips = ArrayList<EditorClip>(cutCount)
        for (k in 0 until cutCount) {
            val intervalMs = (cutPoints[k + 1] - cutPoints[k]).coerceAtLeast(EditorClip.MIN_CLIP_MS)
            val nextIntervalMs = if (k + 1 < cutCount) {
                (cutPoints[k + 2] - cutPoints[k + 1]).coerceAtLeast(EditorClip.MIN_CLIP_MS)
            } else {
                0L
            }

            // Pick transition out of clip k into clip k+1, capped at 35% of both adjacent intervals
            // so EditorTimeline.effectiveTransitionMs NEVER clamps it smaller than our compensation.
            val (trans, transMs) = if (k < cutCount - 1 && preset.transition != ClipTransition.NONE) {
                val maxSafe = minOf(
                    preset.transitionMs,
                    (intervalMs * 35L) / 100L,
                    (nextIntervalMs * 35L) / 100L,
                )
                if (maxSafe >= EditorClip.MIN_TRANSITION_MS) {
                    val isDropCut = dropTimelineMs > 0L && abs(cutPoints[k + 1] - dropTimelineMs) <= 30L
                    val chosen = if (isDropCut) ClipTransition.FLASH_WHITE else preset.transition
                    chosen to maxSafe
                } else {
                    ClipTransition.NONE to 0L
                }
            } else {
                ClipTransition.NONE to 0L
            }

            // CRITICAL: Compensate xfade overlap so clip k+1 starts at exact beat timestamp cutPoints[k+1]!
            val desiredEffDurMs = intervalMs + transMs

            val baseSrc = if (singleLongVideo) sourceClips.first() else clipPool[k % clipPool.size]
            val preferredWindow = if (singleLongVideo) {
                resolvedSlices[k % resolvedSlices.size]
            } else {
                highlightsByClipId[baseSrc.id]
            }

            val placed = fitClipToDuration(
                source = baseSrc,
                desiredEffDurMs = desiredEffDurMs,
                targetSpeed = if (baseSrc.isPhoto) 1.0f else preset.videoSpeed,
                highlight = preferredWindow,
                transition = trans,
                transitionMs = transMs,
                idFactory = idFactory,
            )
            builtClips += placed
        }

        val totalOutMs = EditorTimeline.totalDurationMs(builtClips)
        val relativeBeats = grid.beatsMs
            .map { it - audioOffsetMs }
            .filter { it in 0L..totalOutMs }
        val relativeDrop = (grid.dropMs - audioOffsetMs).coerceIn(0L, totalOutMs)

        val audioTrack = AudioTrack(
            uri = audioUri,
            title = audioTitle,
            startOffsetMs = audioOffsetMs,
            volume = 0.90f,
            fadeInMs = 250L,
            fadeOutMs = 700L,
            bpm = grid.bpm,
            beatMs = grid.firstBeatMs,
            dropMs = relativeDrop,
            beatsMs = relativeBeats,
        )

        return baseProject.copy(
            clips = builtClips,
            audioTrack = audioTrack,
            colorGrade = baseProject.colorGrade.copy(preset = preset.colorPreset),
            updatedAtMs = System.currentTimeMillis(),
        )
    }

    private fun chooseAudioStartOffset(grid: BeatGrid, targetMs: Long): Long {
        if (grid.dropMs <= 0L || grid.barStartsMs.isEmpty()) return 0L
        val desiredLeadMs = (targetMs * 0.32).roundToLong()
        val rawStart = (grid.dropMs - desiredLeadMs).coerceAtLeast(0L)
        // Pick the bar start closest to rawStart that still keeps the drop inside the edit.
        val candidate = grid.barStartsMs
            .filter { it <= grid.dropMs - (grid.beatPeriodMs * 4f).roundToLong() }
            .minByOrNull { abs(it - rawStart) }
        return candidate ?: grid.barStartsMs.firstOrNull { it <= grid.dropMs } ?: 0L
    }

    private fun buildCutPoints(
        grid: BeatGrid,
        audioOffsetMs: Long,
        targetMs: Long,
        dropTimelineMs: Long,
        preDropBeats: Int,
        postDropBeats: Int,
    ): List<Long> {
        val period = grid.beatPeriodMs.toDouble()
        // Collect beat timestamps relative to audioOffsetMs starting at 0.
        val relBeats = grid.beatsMs
            .map { it - audioOffsetMs }
            .filter { it >= 0L && it <= targetMs + period.roundToLong() }
            .distinct()
            .sorted()

        if (relBeats.size < 2) {
            val step = (period * preDropBeats).roundToLong().coerceAtLeast(1_000L)
            val fallback = mutableListOf(0L)
            var t = step
            while (t < targetMs) {
                fallback += t
                t += step
            }
            fallback += targetMs
            return fallback
        }

        // Index of beat closest to 0 (start) and beat closest to dropTimelineMs.
        val startIdx = 0
        val dropIdx = if (dropTimelineMs > 0L) {
            relBeats.indices.minByOrNull { abs(relBeats[it] - dropTimelineMs) } ?: -1
        } else {
            -1
        }

        val cuts = mutableListOf<Long>()
        cuts += 0L

        var idx = startIdx
        val preStep = preDropBeats.coerceAtLeast(2)
        val postStep = postDropBeats.coerceAtLeast(1)

        while (idx < relBeats.lastIndex) {
            val beforeDrop = dropIdx > 0 && idx < dropIdx
            val step = if (beforeDrop) preStep else postStep
            var nextIdx = (idx + step).coerceAtMost(relBeats.lastIndex)

            // Guarantee a cut lands directly on the verified drop beat!
            if (beforeDrop && nextIdx > dropIdx) {
                nextIdx = dropIdx
            }

            val nextTime = relBeats[nextIdx]
            if (nextTime - cuts.last() < EditorClip.MIN_CLIP_MS * 2) {
                if (nextIdx == relBeats.lastIndex) break
                idx = nextIdx
                continue
            }
            if (nextTime >= targetMs - (period * 0.5).roundToLong()) {
                cuts += nextTime
                break
            }
            cuts += nextTime
            idx = nextIdx
        }

        if (cuts.size < 2) {
            cuts += relBeats.last().coerceAtLeast(EditorClip.MIN_CLIP_MS * 2)
        }
        return cuts
    }

    private fun fitClipToDuration(
        source: EditorClip,
        desiredEffDurMs: Long,
        targetSpeed: Float,
        highlight: ClipHighlightAnalyzer.HighlightWindow?,
        transition: ClipTransition,
        transitionMs: Long,
        idFactory: () -> String,
    ): EditorClip {
        val safeEffDur = desiredEffDurMs.coerceAtLeast(EditorClip.MIN_CLIP_MS)
        if (source.isPhoto) {
            return source.copy(
                id = idFactory(),
                isPhoto = true,
                sourceDurationMs = max(source.sourceDurationMs, safeEffDur),
                trimStartMs = 0L,
                trimEndMs = safeEffDur,
                speed = 1.0f,
                muted = true,
                transition = transition,
                transitionMs = transitionMs,
            )
        }

        val srcDur = source.sourceDurationMs.coerceAtLeast(EditorClip.MIN_CLIP_MS)
        var speed = targetSpeed.coerceIn(EditorClip.MIN_SPEED, EditorClip.MAX_SPEED)
        var neededSrc = (safeEffDur * speed.toDouble()).roundToLong().coerceAtLeast(EditorClip.MIN_CLIP_MS)

        // If the source clip is shorter than neededSrc, adjust speed down gently (down to 0.35x)
        // so the clip's effectiveDurationMs STILL hits desiredEffDurMs with zero beat drift!
        if (neededSrc > srcDur) {
            speed = (srcDur.toDouble() / safeEffDur.toDouble()).toFloat().coerceIn(EditorClip.MIN_SPEED, 1.0f)
            neededSrc = (safeEffDur * speed.toDouble()).roundToLong().coerceIn(EditorClip.MIN_CLIP_MS, srcDur)
        }

        val maxStart = (srcDur - neededSrc).coerceAtLeast(0L)
        val trimStart = if (highlight != null) {
            val center = (highlight.startMs + highlight.endMs) / 2L
            (center - neededSrc / 2L).coerceIn(0L, maxStart)
        } else {
            0L
        }
        val trimEnd = (trimStart + neededSrc).coerceAtMost(srcDur)

        return source.copy(
            id = idFactory(),
            trimStartMs = trimStart,
            trimEndMs = trimEnd,
            speed = speed,
            // Lower original clip volume slightly in beat-synced Auto Edit so the music track drives the cut.
            volume = min(source.volume, 0.35f),
            transition = transition,
            transitionMs = transitionMs,
        )
    }
}
