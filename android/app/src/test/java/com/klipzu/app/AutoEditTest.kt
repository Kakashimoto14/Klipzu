package com.klipzu.app

import com.klipzu.app.dj.SongParts
import com.klipzu.app.dj.TrackAnalyzer
import com.klipzu.app.dj.TrackInfo
import com.klipzu.app.editor.AutoEditEngine
import com.klipzu.app.editor.AutoEditLength
import com.klipzu.app.editor.AutoEditPreset
import com.klipzu.app.editor.ClipHighlightAnalyzer
import com.klipzu.app.editor.ClipTransition
import com.klipzu.app.editor.EditorClip
import com.klipzu.app.editor.EditorProject
import com.klipzu.app.editor.EditorTimeline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class AutoEditTest {

    /**
     * Synthesizes a clean PCM beat track at [bpm] with a clear energy+bass drop at [dropSec]
     * and feeds it through Stage-1 [TrackAnalyzer] to produce a real [TrackInfo].
     */
    private fun analyzedSyntheticTrack(bpm: Float = 120f, dropSec: Int = 20, totalSec: Int = 60): TrackInfo {
        val sampleRate = 22_050
        val analyzer = TrackAnalyzer(sampleRate)
        val beatSamples = (sampleRate * 60.0 / bpm).toInt()
        val totalSamples = sampleRate * totalSec
        val dropSample = sampleRate * dropSec
        val chunk = FloatArray(4096)
        var pos = 0
        while (pos < totalSamples) {
            val n = minOf(chunk.size, totalSamples - pos)
            for (i in 0 until n) {
                val s = pos + i
                val inBeat = s % beatSamples
                val afterDrop = s >= dropSample
                val amp = if (afterDrop) 0.92f else 0.35f
                // Punchy 65Hz kick drum on every beat
                val kick = if (inBeat < sampleRate / 12) {
                    val env = 1f - (inBeat.toFloat() / (sampleRate / 12))
                    amp * env * sin(2.0 * PI * 65.0 * inBeat / sampleRate).toFloat()
                } else {
                    0f
                }
                val pad = (if (afterDrop) 0.25f else 0.08f) * sin(2.0 * PI * 440.0 * s / sampleRate).toFloat()
                chunk[i] = (kick + pad).coerceIn(-1f, 1f)
            }
            analyzer.feed(chunk, n)
            pos += n
        }
        return analyzer.finish()
    }

    private fun syntheticTrackInfo(bpm: Float = 128f, dropSec: Int = 24, totalSec: Int = 80): TrackInfo {
        val periodMs = 60_000f / bpm
        fun drum(i: Int) = (i * 20f - 100f).mod(periodMs) < 60f
        return TrackInfo(
            bpm = bpm,
            beatMs = 100f,
            peaks = ByteArray(totalSec * 50) { ((if (it < dropSec * 50) 70 else 185) + if (drum(it)) 55 else 0).coerceAtMost(255).toByte() },
            bass = ByteArray(totalSec * 50) { ((if (it < dropSec * 50) 15 else 145) + if (drum(it)) 80 else 0).coerceAtMost(255).toByte() },
        )
    }

    @Test
    fun autoEditSnapsEveryCutWithin30MsOfBeatsEvenWithNonZeroXfadeTransitions() {
        val info = analyzedSyntheticTrack(bpm = 120f, dropSec = 20, totalSec = 60)
        assertTrue("TrackAnalyzer should lock near 120 BPM (got ${info.bpm})", abs(info.bpm - 120f) < 3f)
        val parts = SongParts.of(info)
        val grid = AutoEditEngine.extractBeatGrid(info, parts)

        // Mix of videos + photos
        val sources = listOf(
            EditorClip(id = "v1", uri = "file:///v1.mp4", sourceDurationMs = 8_000L),
            EditorClip(id = "p1", uri = "file:///p1.jpg", isPhoto = true, sourceDurationMs = 3_000L),
            EditorClip(id = "v2", uri = "file:///v2.mp4", sourceDurationMs = 10_000L),
            EditorClip(id = "p2", uri = "file:///p2.jpg", isPhoto = true, sourceDurationMs = 3_000L),
            EditorClip(id = "v3", uri = "file:///v3.mp4", sourceDurationMs = 7_000L),
        )

        val built = AutoEditEngine.build(
            baseProject = EditorProject(id = "auto_mix"),
            sourceClips = sources,
            audioUri = "file:///song.mp3",
            audioTitle = "Test Beat",
            trackInfo = info,
            songParts = parts,
            preset = AutoEditPreset.HYPE_BEAT_DROP,
            length = AutoEditLength.SEC_30,
        )

        assertTrue("Expected multi-clip beat-synced timeline", built.clips.size >= 8)
        val hasXfade = built.clips.dropLast(1).any { it.transition != ClipTransition.NONE }
        assertTrue("HYPE_BEAT_DROP must include non-zero xfade transitions", hasXfade)

        val audioOffset = built.audioTrack!!.startOffsetMs
        // Verify EVERY single cut (clip 1 .. clip N-1) lands within <= 30ms of a detected beat (zero drift!)
        for (i in 1 until built.clips.size) {
            val cutTimelineMs = EditorTimeline.clipTimelineStartMs(built.clips, i)
            val cutSongMs = audioOffset + cutTimelineMs
            val nearestBeat = grid.beatsMs.minBy { abs(it - cutSongMs) }
            val errorMs = abs(cutSongMs - nearestBeat)
            assertTrue(
                "Clip $i cut at song=${cutSongMs}ms drifted ${errorMs}ms from nearest beat ${nearestBeat}ms (must be <= 30ms)",
                errorMs <= 30L,
            )
        }
    }

    @Test
    fun autoEditTightensPacingOnVerifiedDrop() {
        val info = syntheticTrackInfo(bpm = 128f, dropSec = 24, totalSec = 80)
        val parts = SongParts.of(info)

        val sources = (1..6).map { i ->
            EditorClip(id = "clip_$i", uri = "file:///c$i.mp4", sourceDurationMs = 9_000L)
        }

        val built = AutoEditEngine.build(
            baseProject = EditorProject(id = "drop_test"),
            sourceClips = sources,
            audioUri = "file:///edm.mp3",
            audioTitle = "EDM Drop",
            trackInfo = info,
            songParts = parts,
            preset = AutoEditPreset.HYPE_BEAT_DROP,
            length = AutoEditLength.SEC_30,
        )

        val dropTimelineMs = built.audioTrack!!.dropMs
        assertTrue("Drop should fall inside the 30s edit (was $dropTimelineMs)", dropTimelineMs in 2_000L..26_000L)

        // Verify a cut lands directly on the verified drop (<= 30ms)
        val cutStarts = built.clips.indices.map { EditorTimeline.clipTimelineStartMs(built.clips, it) }
        val nearestCutToDrop = cutStarts.minBy { abs(it - dropTimelineMs) }
        assertTrue(
            "Expected a cut right on the verified drop ($dropTimelineMs ms), nearest was $nearestCutToDrop ms",
            abs(nearestCutToDrop - dropTimelineMs) <= 30L,
        )

        // Verify post-drop average cut interval is strictly tighter (shorter) than pre-drop average
        val preIntervals = mutableListOf<Long>()
        val postIntervals = mutableListOf<Long>()
        for (i in 0 until cutStarts.lastIndex) {
            val interval = cutStarts[i + 1] - cutStarts[i]
            if (cutStarts[i + 1] <= dropTimelineMs + 30L) preIntervals += interval
            else postIntervals += interval
        }
        assertTrue("Expected pre-drop and post-drop cuts", preIntervals.isNotEmpty() && postIntervals.isNotEmpty())
        assertTrue(
            "Post-drop pacing (${postIntervals.average()}ms) must be tighter than pre-drop (${preIntervals.average()}ms)",
            postIntervals.average() < preIntervals.average(),
        )
    }

    @Test
    fun autoEditAutoSlicesSingleLongVideoAcrossHighlights() {
        val info = syntheticTrackInfo(bpm = 120f, dropSec = 18, totalSec = 60)
        val parts = SongParts.of(info)
        val singleLong = EditorClip(id = "long1", uri = "file:///vlog.mp4", sourceDurationMs = 90_000L)

        val built = AutoEditEngine.build(
            baseProject = EditorProject(id = "single_long"),
            sourceClips = listOf(singleLong),
            audioUri = "file:///track.mp3",
            audioTitle = "Vlog Beat",
            trackInfo = info,
            songParts = parts,
            preset = AutoEditPreset.SMOOTH_VLOG,
            length = AutoEditLength.SEC_15,
        )

        assertTrue("Single long video should be auto-sliced into multiple clips", built.clips.size >= 4)
        // Trimmed windows should span different parts of the 90s source video (not all starting at 0)
        val distinctStarts = built.clips.map { it.trimStartMs }.distinct()
        assertTrue("Expected distinct highlight start points across the long video", distinctStarts.size >= 3)
        // Every clip must stay inside [0, 90_000]
        assertTrue(built.clips.all { it.trimStartMs >= 0L && it.trimEndMs <= 90_000L && it.trimEndMs > it.trimStartMs })
    }

    @Test
    fun clipHighlightAnalyzerTrimsDeadBlackIntroAndPicksHighMotionWindow() {
        val w = 8
        val h = 6
        val frames = ArrayList<ClipHighlightAnalyzer.FrameSample>()
        // 0..4000ms: dead black intro
        for (t in 0L..3_500L step 500L) {
            frames += ClipHighlightAnalyzer.FrameSample(t, FloatArray(w * h) { 0.01f }, w, h)
        }
        // 4000..9000ms: high-contrast moving checkerboard action
        var toggle = false
        for (t in 4_000L..9_000L step 500L) {
            toggle = !toggle
            val grid = FloatArray(w * h) { idx ->
                val x = idx % w
                val y = idx / w
                if (((x + y) % 2 == 0) xor toggle) 0.78f else 0.22f
            }
            frames += ClipHighlightAnalyzer.FrameSample(t, grid, w, h)
        }

        val scores = ClipHighlightAnalyzer.scoreFrames(frames)
        assertEquals(frames.size, scores.size)
        assertTrue("Action frames should score much higher than dead black intro", scores.last() > scores.first() + 0.4f)

        val best = ClipHighlightAnalyzer.bestWindow(frames, totalDurationMs = 9_500L, targetWindowMs = 3_000L)
        assertTrue("Best window should skip dead black intro (started at ${best.startMs}ms)", best.startMs >= 3_500L)

        val slices = ClipHighlightAnalyzer.sliceHighlights(frames, totalDurationMs = 9_500L, sliceCount = 3, targetSliceMs = 2_000L)
        assertEquals(3, slices.size)
        assertTrue("Slices must be sorted chronologically without overlap", slices[0].endMs <= slices[1].startMs && slices[1].endMs <= slices[2].startMs)
    }
}
