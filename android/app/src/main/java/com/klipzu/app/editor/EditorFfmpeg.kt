package com.klipzu.app.editor

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure FFmpeg command & `filter_complex` builder for [EditorProject].
 * Produces deterministic, mixed-source-safe arguments for photos + videos + transitions +
 * color grading + pre-rendered transparent PNG text overlays + background music.
 */
object EditorFfmpeg {

    /** A clip paired with its staged local filesystem path. */
    data class ResolvedClip(
        val clip: EditorClip,
        val filePath: String,
    )

    /** A background music track paired with its staged local filesystem path. */
    data class ResolvedAudio(
        val track: AudioTrack,
        val filePath: String,
    )

    /** A timed text overlay paired with its pre-rendered transparent full-canvas PNG path. */
    data class ResolvedTextOverlay(
        val overlay: TextOverlay,
        val pngPath: String,
    )

    /**
     * Builds the full FFmpeg argument list (excluding the `ffmpeg` binary and `-y`/`-loglevel` flags
     * prepended by [com.klipzu.app.media.Ffmpeg]).
     */
    fun buildArgs(
        project: EditorProject,
        clips: List<ResolvedClip>,
        outputPath: String,
        videoCodec: List<String>,
        audio: ResolvedAudio? = null,
        textOverlays: List<ResolvedTextOverlay> = emptyList(),
    ): List<String> {
        require(clips.isNotEmpty()) { "At least one clip is required to export." }

        val (w, h) = project.aspectRatio.dimensions(project.exportConfig.safeHeightPx)
        val fps = project.exportConfig.safeFps
        val preW = even((w * 1.18).roundToInt())
        val preH = even((h * 1.18).roundToInt())

        val args = mutableListOf<String>()
        val filters = mutableListOf<String>()

        // 1. Input declarations: clips first (0 .. clips.lastIndex)
        for (resolved in clips) {
            val clip = resolved.clip
            if (clip.isPhoto) {
                // Single-frame image input: zoompan expands 1 frame into d=<frames> frames at fps=<fps>.
                args += listOf("-i", resolved.filePath)
            } else {
                val startSec = clip.trimStartMs.coerceAtLeast(0L) / 1000.0
                val rawDurSec = clip.sourceSpanMs / 1000.0
                if (startSec > 0.001) {
                    args += listOf("-ss", fmtSec(startSec))
                }
                args += listOf("-t", fmtSec(rawDurSec), "-i", resolved.filePath)
            }
        }

        // 2. Background music input (if present)
        val musicInputIdx = if (audio != null) {
            val idx = clips.size
            val offsetSec = audio.track.startOffsetMs.coerceAtLeast(0L) / 1000.0
            args += listOf("-stream_loop", "-1")
            if (offsetSec > 0.001) {
                args += listOf("-ss", fmtSec(offsetSec))
            }
            args += listOf("-i", audio.filePath)
            idx
        } else {
            -1
        }

        // 3. Pre-rendered transparent PNG text overlay inputs
        val textInputStart = clips.size + if (audio != null) 1 else 0
        for (item in textOverlays) {
            args += listOf("-i", item.pngPath)
        }

        // 4. Per-clip video & audio normalization chains
        val modelClips = clips.map { it.clip }
        for (i in clips.indices) {
            val clip = clips[i].clip
            val effDurSec = clip.effectiveDurationMs / 1000.0
            val frames = (effDurSec * fps).roundToInt().coerceAtLeast(1)

            // Video chain -> [v$i]
            if (clip.isPhoto) {
                val zoomExpr = "zoompan=z='min(zoom+0.0012,1.15)':x='iw/2-(iw/zoom/2)':y='ih/2-(ih/zoom/2)':d=$frames:s=${w}x${h}:fps=$fps"
                when (project.canvasFit) {
                    CanvasFit.CROP_FILL -> {
                        filters += "[$i:v]scale=$preW:$preH:force_original_aspect_ratio=increase,crop=$preW:$preH,setsar=1,$zoomExpr,setsar=1,fps=$fps,format=yuv420p[v$i]"
                    }
                    CanvasFit.FIT_BLACK -> {
                        filters += "[$i:v]scale=$preW:$preH:force_original_aspect_ratio=decrease,pad=$preW:$preH:(ow-iw)/2:(oh-ih)/2:color=black,setsar=1,$zoomExpr,setsar=1,fps=$fps,format=yuv420p[v$i]"
                    }
                    CanvasFit.FIT_BLUR -> {
                        filters += "[$i:v]split[pbg$i][pfg$i]"
                        filters += "[pbg$i]scale=$preW:$preH:force_original_aspect_ratio=increase,crop=$preW:$preH,boxblur=18:2:9:2[pblur$i]"
                        filters += "[pfg$i]scale=$preW:$preH:force_original_aspect_ratio=decrease[pfit$i]"
                        filters += "[pblur$i][pfit$i]overlay=(W-w)/2:(H-h)/2,setsar=1,$zoomExpr,setsar=1,fps=$fps,format=yuv420p[v$i]"
                    }
                }
            } else {
                val speed = clip.clampedSpeed
                val ptsStage = if (abs(speed - 1f) > 0.005f) {
                    "setpts=PTS-STARTPTS,setpts=PTS/${fmtNum(speed.toDouble())}"
                } else {
                    "setpts=PTS-STARTPTS"
                }
                val trimTail = "trim=duration=${fmtSec(effDurSec)},setpts=PTS-STARTPTS,setsar=1,fps=$fps,format=yuv420p"
                when (project.canvasFit) {
                    CanvasFit.CROP_FILL -> {
                        filters += "[$i:v]$ptsStage,scale=$w:$h:force_original_aspect_ratio=increase,crop=$w:$h,$trimTail[v$i]"
                    }
                    CanvasFit.FIT_BLACK -> {
                        filters += "[$i:v]$ptsStage,scale=$w:$h:force_original_aspect_ratio=decrease,pad=$w:$h:(ow-iw)/2:(oh-ih)/2:color=black,$trimTail[v$i]"
                    }
                    CanvasFit.FIT_BLUR -> {
                        filters += "[$i:v]$ptsStage,split[bg$i][fg$i]"
                        filters += "[bg$i]scale=$w:$h:force_original_aspect_ratio=increase,crop=$w:$h,boxblur=20:2:10:2[blur$i]"
                        filters += "[fg$i]scale=$w:$h:force_original_aspect_ratio=decrease[fit$i]"
                        filters += "[blur$i][fit$i]overlay=(W-w)/2:(H-h)/2,$trimTail[v$i]"
                    }
                }
            }

            // Audio chain -> [a$i] (strictly normalized to 48kHz stereo fltp before acrossfade/amix)
            val useOriginalAudio = !clip.isPhoto && clip.hasAudio && !clip.muted && clip.volume > 0.001f
            if (useOriginalAudio) {
                val stages = mutableListOf<String>()
                stages += atempoStages(clip.clampedSpeed)
                if (abs(clip.volume - 1f) > 0.005f) {
                    stages += "volume=${fmtNum(clip.volume.coerceIn(0f, 2f).toDouble())}"
                }
                stages += "aresample=48000"
                stages += "aformat=sample_fmts=fltp:channel_layouts=stereo"
                stages += "apad"
                stages += "atrim=0:${fmtSec(effDurSec)}"
                stages += "asetpts=PTS-STARTPTS"
                filters += "[$i:a]${stages.joinToString(",")}[a$i]"
            } else {
                filters += "anullsrc=r=48000:cl=stereo,aresample=48000,aformat=sample_fmts=fltp:channel_layouts=stereo,atrim=0:${fmtSec(effDurSec)},asetpts=PTS-STARTPTS[a$i]"
            }
        }

        // 5. Stitch clips with xfade + acrossfade (or concat for NONE transitions)
        var curV = "v0"
        var curA = "a0"
        var cumDurMs = modelClips[0].effectiveDurationMs

        for (k in 1 until modelClips.size) {
            val transMs = EditorTimeline.effectiveTransitionMs(modelClips, k - 1)
            if (transMs > 0L) {
                val offsetSec = (cumDurMs - transMs).coerceAtLeast(0L) / 1000.0
                val transSec = transMs / 1000.0
                val xfadeType = modelClips[k - 1].transition.xfadeName
                filters += "[$curV][v$k]xfade=transition=$xfadeType:duration=${fmtSec(transSec)}:offset=${fmtSec(offsetSec)}[xv$k]"
                filters += "[$curA][a$k]acrossfade=d=${fmtSec(transSec)}:c1=tri:c2=tri[xa$k]"
                curV = "xv$k"
                curA = "xa$k"
                cumDurMs = (cumDurMs - transMs) + modelClips[k].effectiveDurationMs
            } else {
                filters += "[$curV][v$k]concat=n=2:v=1:a=0[cv$k]"
                filters += "[$curA][a$k]concat=n=2:v=0:a=1[ca$k]"
                curV = "cv$k"
                curA = "ca$k"
                cumDurMs += modelClips[k].effectiveDurationMs
            }
        }

        val totalSec = cumDurMs.coerceAtLeast(EditorClip.MIN_CLIP_MS) / 1000.0

        // 6. Color grading
        if (!project.colorGrade.isIdentity) {
            val eq = buildColorFilter(project.colorGrade)
            filters += "[$curV]$eq[vgrade]"
            curV = "vgrade"
        }

        // 7. Universal pre-rendered transparent PNG text overlays
        for (idx in textOverlays.indices) {
            val ov = textOverlays[idx].overlay
            val startSec = (ov.startMs.coerceIn(0L, cumDurMs)) / 1000.0
            val endSec = (ov.endMs.coerceIn(ov.startMs + 50L, cumDurMs)) / 1000.0
            val inputIdx = textInputStart + idx
            filters += "[$curV][$inputIdx:v]overlay=0:0:enable='between(t,${fmtSec(startSec)},${fmtSec(endSec)})'[vt$idx]"
            curV = "vt$idx"
        }

        // 8. Background music layer + amix + alimiter
        if (audio != null && musicInputIdx >= 0) {
            val track = audio.track
            val bgmStages = mutableListOf(
                "aresample=48000",
                "aformat=sample_fmts=fltp:channel_layouts=stereo",
                "atrim=0:${fmtSec(totalSec)}",
                "asetpts=PTS-STARTPTS",
                "volume=${fmtNum(track.volume.coerceIn(0f, 2f).toDouble())}",
            )
            val fadeInSec = (track.fadeInMs.coerceAtLeast(0L) / 1000.0).coerceAtMost(totalSec * 0.4)
            if (fadeInSec > 0.01) {
                bgmStages += "afade=t=in:st=0:d=${fmtSec(fadeInSec)}"
            }
            val fadeOutSec = (track.fadeOutMs.coerceAtLeast(0L) / 1000.0).coerceAtMost(totalSec * 0.4)
            if (fadeOutSec > 0.01 && totalSec > fadeOutSec) {
                bgmStages += "afade=t=out:st=${fmtSec(totalSec - fadeOutSec)}:d=${fmtSec(fadeOutSec)}"
            }
            filters += "[$musicInputIdx:a]${bgmStages.joinToString(",")}[bgm]"
            filters += "[$curA][bgm]amix=inputs=2:duration=first:dropout_transition=0:normalize=0,alimiter=limit=0.95[amixed]"
            curA = "amixed"
        }

        // 9. Assemble filter_complex, maps, codecs, faststart, and output path
        args += listOf("-filter_complex", filters.joinToString(";"))
        args += listOf("-map", "[$curV]", "-map", "[$curA]")
        args += adjustVideoCodec(videoCodec, project.exportConfig.highQuality)
        args += listOf("-c:a", "aac", "-b:a", "192k", "-ar", "48000", "-ac", "2")
        args += listOf("-t", fmtSec(totalSec), "-movflags", "+faststart", outputPath)
        return args
    }

    /**
     * Decomposes any playback [speed] in `0.25..4.0` into valid FFmpeg `atempo` stages (`0.5..2.0`).
     * Returns an empty list for `1.0x`.
     */
    fun atempoStages(speed: Float): List<String> {
        var remaining = speed.coerceIn(EditorClip.MIN_SPEED, EditorClip.MAX_SPEED).toDouble()
        if (abs(remaining - 1.0) < 0.005) return emptyList()
        val stages = mutableListOf<String>()
        while (remaining > 2.0001) {
            stages += "atempo=2.0"
            remaining /= 2.0
        }
        while (remaining < 0.4999) {
            stages += "atempo=0.5"
            remaining /= 0.5
        }
        if (abs(remaining - 1.0) >= 0.005) {
            stages += "atempo=${fmtNum(remaining)}"
        }
        return stages
    }

    /** Builds the FFmpeg color grading filter expression for [grade]. */
    fun buildColorFilter(grade: ColorGrade): String {
        val b = fmtNum(grade.effectiveBrightness.toDouble())
        val c = fmtNum(grade.effectiveContrast.toDouble())
        val s = fmtNum(grade.effectiveSaturation.toDouble())
        val eq = "eq=brightness=$b:contrast=$c:saturation=$s"
        val tint = when (grade.preset) {
            ColorPreset.CINEMATIC -> ",colorbalance=rs=-0.03:gs=0.0:bs=0.05:rh=0.04:gh=0.01:bh=-0.03"
            ColorPreset.WARM -> ",colorbalance=rs=0.05:gs=0.02:bs=-0.05:rh=0.06:gh=0.02:bh=-0.04"
            ColorPreset.CYBER_DARK -> ",colorbalance=rs=-0.04:gs=0.02:bs=0.08:rh=0.05:gh=-0.02:bh=0.06"
            else -> ""
        }
        return eq + tint
    }

    private fun adjustVideoCodec(codec: List<String>, highQuality: Boolean): List<String> {
        val crfIdx = codec.indexOf("-crf")
        if (crfIdx < 0 || crfIdx + 1 >= codec.size) return codec
        val targetCrf = if (highQuality) "19" else "23"
        return codec.toMutableList().apply { set(crfIdx + 1, targetCrf) }
    }

    private fun even(v: Int): Int = (v - (v and 1)).coerceAtLeast(2)

    private fun fmtSec(sec: Double): String = String.format(Locale.US, "%.3f", sec.coerceAtLeast(0.0))

    private fun fmtNum(v: Double): String = String.format(Locale.US, "%.4f", v)
        .trimEnd('0')
        .trimEnd('.')
        .ifBlank { "0" }
}
