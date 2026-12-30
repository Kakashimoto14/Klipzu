package com.klipzu.app.dj

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.klipzu.app.data.DuplicateMode
import com.klipzu.app.data.Settings
import com.klipzu.app.download.MediaSaver
import com.klipzu.app.engine.Media
import com.klipzu.app.media.Ffmpeg
import com.klipzu.app.media.MediaVerifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/** Metadata for a single track played during a recorded DJ mix. */
data class TrackChapter(
    val title: String,
    val artist: String?,
    val startedAtMs: Long,
    val bpm: Float = 0f,
    val key: String = "",
)

/** Formats DJ mix tracklists into YouTube-ready timestamped chapter descriptions. */
object YouTubeChapters {
    fun format(chapters: List<TrackChapter>): String {
        val deduped = deduplicate(chapters)
        if (deduped.isEmpty()) return ""
        val useHours = deduped.any { it.startedAtMs >= 3_600_000L }
        return deduped.joinToString("\n") { chapter ->
            val ts = formatTimestamp(chapter.startedAtMs.coerceAtLeast(0L), useHours)
            val title = chapter.title.trim().ifBlank { "Untitled Track" }
            val artist = chapter.artist?.trim().orEmpty()
            val label = if (artist.isNotEmpty()) "$artist - $title" else title
            "$ts $label"
        }
    }

    internal fun deduplicate(chapters: List<TrackChapter>): List<TrackChapter> {
        if (chapters.isEmpty()) return emptyList()
        val sorted = chapters.sortedBy { it.startedAtMs.coerceAtLeast(0L) }
        val result = ArrayList<TrackChapter>(sorted.size)
        for (ch in sorted) {
            val prev = result.lastOrNull()
            if (prev != null &&
                prev.title.trim().equals(ch.title.trim(), ignoreCase = true) &&
                prev.artist.orEmpty().trim().equals(ch.artist.orEmpty().trim(), ignoreCase = true)
            ) {
                continue
            }
            result += ch
        }
        return result
    }

    private fun formatTimestamp(ms: Long, forceHours: Boolean): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val hours = totalSec / 3600L
        val mins = (totalSec % 3600L) / 60L
        val secs = totalSec % 60L
        return if (forceHours || hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, mins, secs)
        } else {
            String.format(Locale.US, "%02d:%02d", mins, secs)
        }
    }
}

/**
 * Exports recorded DJ mixes as shareable 9:16 (Reels/TikTok/Shorts) or 16:9 (YouTube)
 * studio visualizer videos with timed "Now Playing" track cards.
 */
object DjVideoExporter {

    /**
     * Pure FFmpeg argument builder for the DJ visualizer video export (JVM unit-testable).
     *
     * @param overlayPngs list of `(pngPath, startSec, endSec)` transparent full-canvas track cards.
     * @param hasShowFreqs true when `showfreqs` filter is available; falls back cleanly to `showwaves`.
     */
    fun buildVisualizerArgs(
        audioPath: String,
        outputPath: String,
        durationSec: Double,
        aspect9x16: Boolean,
        chapters: List<TrackChapter>,
        overlayPngs: List<Triple<String, Double, Double>>,
        hasShowFreqs: Boolean,
        videoCodec: List<String>,
    ): List<String> {
        val w = if (aspect9x16) 1080 else 1920
        val h = if (aspect9x16) 1920 else 1080
        val visW = if (aspect9x16) 960 else 1680
        val visH = if (aspect9x16) 420 else 380
        val safeDur = durationSec.coerceAtLeast(0.5)

        val args = mutableListOf<String>()
        val filters = mutableListOf<String>()

        // Input 0: recorded mix audio
        args += listOf("-i", audioPath)
        // Inputs 1..N: timed transparent PNG "Now Playing" cards
        for ((pngPath, _, _) in overlayPngs) {
            args += listOf("-i", pngPath)
        }

        // Dark minimalist studio background canvas
        filters += "color=c=0x0B0E14:s=${w}x${h}:r=30:d=${fmtSec(safeDur)}[bg]"

        // Audio-reactive visualizer (showfreqs with automatic showwaves fallback)
        if (hasShowFreqs) {
            filters += "[0:a]showfreqs=s=${visW}x${visH}:mode=bar:ascale=log:fscale=log:colors=0x35D7FF|0xC6FF00,format=rgba[vis]"
        } else {
            filters += "[0:a]showwaves=s=${visW}x${visH}:mode=cline:rate=30:colors=0x35D7FF|0xC6FF00,format=rgba[vis]"
        }

        // Composite visualizer centered on dark studio canvas
        filters += "[bg][vis]overlay=(W-w)/2:(H-h)/2:shortest=1[v0]"
        var curV = "v0"

        // Overlay timed transparent PNG "Now Playing" track cards
        for (idx in overlayPngs.indices) {
            val (_, rawStart, rawEnd) = overlayPngs[idx]
            val start = rawStart.coerceIn(0.0, safeDur)
            val end = rawEnd.coerceIn(start + 0.05, safeDur)
            val inputIdx = 1 + idx
            filters += "[$curV][$inputIdx:v]overlay=0:0:enable='between(t,${fmtSec(start)},${fmtSec(end)})'[vc$idx]"
            curV = "vc$idx"
        }

        filters += "[$curV]format=yuv420p[vout]"

        args += listOf("-filter_complex", filters.joinToString(";"))
        args += listOf("-map", "[vout]", "-map", "0:a")
        args += videoCodec
        args += listOf("-c:a", "aac", "-b:a", "192k", "-ar", "48000", "-ac", "2")
        args += listOf("-shortest", "-movflags", "+faststart", outputPath)
        return args
    }

    /**
     * Stages [audioUri], renders crisp transparent PNG "Now Playing" cards, encodes the visualizer
     * video via [Ffmpeg.encode], verifies with [MediaVerifier], saves via [MediaSaver], and always
     * cleans up temporary files.
     */
    suspend fun exportMixVideo(
        context: Context,
        audioUri: Uri,
        chapters: List<TrackChapter>,
        aspect9x16: Boolean,
        handle: Ffmpeg.Handle? = null,
        onProgress: (Float) -> Unit = {},
    ): MediaSaver.Saved? = withContext(Dispatchers.IO) {
        val tempDir = File(context.cacheDir, "dj_video_export_${System.currentTimeMillis()}")
        try {
            tempDir.mkdirs()
            if (handle?.cancelled == true) return@withContext null
            onProgress(0.04f)

            val audioPath = stageAudioUri(context, audioUri, tempDir) ?: return@withContext null
            val durationSec = probeDurationSec(audioPath, chapters)
            val w = if (aspect9x16) 1080 else 1920
            val h = if (aspect9x16) 1920 else 1080

            // Render transparent PNG "Now Playing" cards for each deduplicated chapter
            val deduped = YouTubeChapters.deduplicate(chapters)
            val overlayPngs = mutableListOf<Triple<String, Double, Double>>()
            for (i in deduped.indices) {
                if (handle?.cancelled == true) return@withContext null
                val ch = deduped[i]
                val startSec = (ch.startedAtMs.coerceAtLeast(0L) / 1000.0).coerceAtMost(durationSec)
                val endSec = if (i + 1 < deduped.size) {
                    (deduped[i + 1].startedAtMs.coerceAtLeast(ch.startedAtMs + 500L) / 1000.0).coerceAtMost(durationSec)
                } else {
                    durationSec
                }
                if (endSec <= startSec + 0.05) continue
                val pngFile = File(tempDir, "card_$i.png")
                renderNowPlayingCardPng(ch, w, h, aspect9x16, pngFile)
                overlayPngs += Triple(pngFile.absolutePath, startSec, endSec)
            }

            if (handle?.cancelled == true) return@withContext null
            onProgress(0.12f)

            val hasShowFreqs = "showfreqs" in Ffmpeg.filters(context)
            val outFile = File(tempDir, "dj_mix_export.mp4")

            Ffmpeg.encode(
                context = context,
                timeoutSec = 1800,
                handle = handle,
                onProgressSec = { sec ->
                    val frac = (0.12f + 0.78f * (sec / durationSec).toFloat().coerceIn(0f, 1f)).coerceIn(0.12f, 0.90f)
                    onProgress(frac)
                },
            ) { videoCodec ->
                buildVisualizerArgs(
                    audioPath = audioPath,
                    outputPath = outFile.absolutePath,
                    durationSec = durationSec,
                    aspect9x16 = aspect9x16,
                    chapters = deduped,
                    overlayPngs = overlayPngs,
                    hasShowFreqs = hasShowFreqs,
                    videoCodec = videoCodec,
                )
            }

            if (handle?.cancelled == true) return@withContext null
            onProgress(0.93f)

            val verified = MediaVerifier.verifyDownload(context, outFile, Media.Kind.VIDEO)
            if (verified is MediaVerifier.Result.Invalid) return@withContext null

            val options = runCatching {
                val settings = Settings(context.applicationContext).flow.first()
                MediaSaver.Options.from(settings).copy(duplicate = DuplicateMode.KEEP_BOTH)
            }.getOrDefault(MediaSaver.Options(duplicate = DuplicateMode.KEEP_BOTH))

            val aspectTag = if (aspect9x16) "9x16" else "16x9"
            val saved = MediaSaver.save(
                context = context,
                file = outFile,
                displayName = "Klipzu_DJ_Mix_${aspectTag}_${System.currentTimeMillis()}.mp4",
                options = options,
            )
            onProgress(1.0f)
            saved
        } finally {
            runCatching { tempDir.deleteRecursively() }
        }
    }

    private fun stageAudioUri(context: Context, uri: Uri, tempDir: File): String? {
        if (uri.scheme.equals("file", ignoreCase = true)) {
            val local = uri.path?.let(::File)
            if (local != null && local.exists() && local.isFile && local.canRead() && local.length() > 0L) {
                return local.absolutePath
            }
        }
        val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull().orEmpty()
        val ext = when {
            mime.contains("wav") -> "wav"
            mime.contains("mpeg") || mime.contains("mp3") -> "mp3"
            mime.contains("ogg") || mime.contains("opus") -> "ogg"
            mime.contains("flac") -> "flac"
            else -> "m4a"
        }
        val dest = File(tempDir, "mix_audio.$ext")
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                dest.outputStream().use { output -> input.copyTo(output, 256 * 1024) }
            } ?: return null
            if (dest.length() > 0L) dest.absolutePath else null
        }.getOrNull()
    }

    private fun probeDurationSec(audioPath: String, chapters: List<TrackChapter>): Double {
        val probedMs = runCatching {
            val mmr = MediaMetadataRetriever()
            try {
                mmr.setDataSource(audioPath)
                mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            } finally {
                runCatching { mmr.release() }
            }
        }.getOrNull()
        if (probedMs != null && probedMs > 0L) {
            return (probedMs / 1000.0).coerceAtLeast(1.0)
        }
        val maxChapterMs = chapters.maxOfOrNull { it.startedAtMs } ?: 0L
        return ((maxChapterMs / 1000.0) + 30.0).coerceAtLeast(10.0)
    }

    private fun renderNowPlayingCardPng(
        chapter: TrackChapter,
        width: Int,
        height: Int,
        aspect9x16: Boolean,
        outFile: File,
    ) {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bmp)
            val marginX = if (aspect9x16) width * 0.06f else width * 0.05f
            val cardW = if (aspect9x16) width - marginX * 2f else width * 0.46f
            val cardH = if (aspect9x16) 210f else 176f
            val left = marginX
            val top = if (aspect9x16) height - cardH - 180f else height - cardH - 84f
            val rect = RectF(left, top, left + cardW, top + cardH)

            // Frosted dark glass card backdrop
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(215, 16, 21, 30)
                style = Paint.Style.FILL
            }
            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(120, 53, 215, 255)
                style = Paint.Style.STROKE
                strokeWidth = 3f
            }
            canvas.drawRoundRect(rect, 28f, 28f, bgPaint)
            canvas.drawRoundRect(rect, 28f, 28f, borderPaint)

            val padX = 34f
            val tagPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(53, 215, 255)
                textSize = 24f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                letterSpacing = 0.12f
            }
            val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = if (aspect9x16) 40f else 36f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(200, 198, 210, 226)
                textSize = if (aspect9x16) 28f else 26f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
            }

            val metaParts = buildList {
                if (chapter.bpm > 0f) add(String.format(Locale.US, "%.0f BPM", chapter.bpm))
                if (chapter.key.isNotBlank()) add(chapter.key.trim())
            }
            val header = if (metaParts.isNotEmpty()) {
                "NOW PLAYING  •  ${metaParts.joinToString("  •  ")}"
            } else {
                "NOW PLAYING"
            }

            val maxTextW = cardW - padX * 2f
            val titleText = ellipsize(chapter.title.trim().ifBlank { "Untitled Track" }, titlePaint, maxTextW)
            val artistText = ellipsize(chapter.artist?.trim().orEmpty(), subPaint, maxTextW)

            canvas.drawText(header, left + padX, top + 52f, tagPaint)
            canvas.drawText(titleText, left + padX, top + 112f, titlePaint)
            if (artistText.isNotEmpty()) {
                canvas.drawText(artistText, left + padX, top + 158f, subPaint)
            }

            outFile.outputStream().use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
        } finally {
            bmp.recycle()
        }
    }

    private fun ellipsize(text: String, paint: Paint, maxWidth: Float): String {
        if (text.isEmpty() || paint.measureText(text) <= maxWidth) return text
        var end = text.length
        while (end > 1 && paint.measureText(text, 0, end) + paint.measureText("…") > maxWidth) {
            end--
        }
        return text.substring(0, end).trimEnd() + "…"
    }

    private fun fmtSec(sec: Double): String = String.format(Locale.US, "%.3f", sec.coerceAtLeast(0.0))
}
