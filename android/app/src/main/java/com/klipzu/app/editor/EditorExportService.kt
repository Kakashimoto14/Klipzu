package com.klipzu.app.editor

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.klipzu.app.R
import com.klipzu.app.data.Diagnostics
import com.klipzu.app.data.DuplicateMode
import com.klipzu.app.data.MediaFile
import com.klipzu.app.data.SavedFile
import com.klipzu.app.data.Settings
import com.klipzu.app.download.MediaSaver
import com.klipzu.app.download.Notifications
import com.klipzu.app.engine.Media
import com.klipzu.app.media.Ffmpeg
import com.klipzu.app.media.MediaVerifier
import com.klipzu.app.studio.ImageOps
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicReference

/**
 * Foreground Service (`dataSync`) that stages media, renders transparent PNG text overlays,
 * runs [EditorFfmpeg.buildArgs] via [Ffmpeg.encode], verifies output with [MediaVerifier],
 * saves to Gallery + Klipzu Library via [MediaSaver], and guarantees temp cleanup.
 */
class EditorExportService : Service() {

    sealed interface ExportState {
        data object Idle : ExportState
        data class Running(val progress: Float, val stage: String, val projectTitle: String) : ExportState
        data class Done(val saved: SavedFile, val note: String? = null) : ExportState
        data class Failed(val message: String) : ExportState
        data object Cancelled : ExportState
    }

    companion object {
        private const val TAG = "KlipzuEditorExport"
        private const val ACTION_START = "com.klipzu.app.editor.EXPORT_START"
        private const val ACTION_CANCEL = "com.klipzu.app.editor.EXPORT_CANCEL"
        const val NOTIF_ID_EXPORT = 501
        private const val NOTIF_ID_DONE = 502
        private const val WAKE_LOCK_TIMEOUT_MS = 20 * 60 * 1000L

        private val _state = MutableStateFlow<ExportState>(ExportState.Idle)
        val state: StateFlow<ExportState> = _state.asStateFlow()

        private val pendingProject = AtomicReference<EditorProject?>(null)
        private val activeHandle = AtomicReference<Ffmpeg.Handle?>(null)

        /** Starts exporting [project] in the foreground service. */
        fun start(context: Context, project: EditorProject) {
            pendingProject.set(project)
            _state.value = ExportState.Running(0f, "Preparing", project.title)
            val intent = Intent(context, EditorExportService::class.java).setAction(ACTION_START)
            ContextCompat.startForegroundService(context, intent)
        }

        /** Cancels an active export immediately. */
        fun cancel(context: Context) {
            activeHandle.get()?.cancel()
            val intent = Intent(context, EditorExportService::class.java).setAction(ACTION_CANCEL)
            runCatching { context.startService(intent) }
        }

        /** Resets terminal states ([ExportState.Done], [ExportState.Failed], [ExportState.Cancelled]) to [ExportState.Idle]. */
        fun reset() {
            if (_state.value !is ExportState.Running) {
                _state.value = ExportState.Idle
            }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var exportJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var lastNotifMs = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            cancelActiveExport()
            return START_NOT_STICKY
        }

        val project = pendingProject.getAndSet(null)
        if (project == null || project.clips.isEmpty()) {
            stopSelf()
            return START_NOT_STICKY
        }

        Notifications.createChannels(this)
        val initialNotif = buildProgressNotification(project.title, "Preparing…", 0)
        try {
            ServiceCompat.startForeground(
                this,
                NOTIF_ID_EXPORT,
                initialNotif,
                if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
            )
        } catch (t: Throwable) {
            Log.w(TAG, "Unable to enter foreground", t)
            _state.value = ExportState.Failed("Could not start background export.")
            stopSelf()
            return START_NOT_STICKY
        }

        exportJob?.cancel()
        val handle = Ffmpeg.Handle()
        activeHandle.set(handle)
        acquireWakeLock()

        exportJob = scope.launch {
            val tempDir = File(cacheDir, "editor_export_${System.currentTimeMillis()}")
            try {
                val saved = withContext(Dispatchers.IO) {
                    runExportPipeline(project, tempDir, handle)
                }
                _state.value = ExportState.Done(saved.file, saved.note)
                postCompletionNotification(project.title, saved.file, error = null)
            } catch (e: CancellationException) {
                _state.value = ExportState.Cancelled
                throw e
            } catch (t: Throwable) {
                if (handle.cancelled) {
                    _state.value = ExportState.Cancelled
                } else {
                    val msg = t.message?.takeIf { it.isNotBlank() } ?: "Export failed."
                    Diagnostics.log("editor_export", msg)
                    _state.value = ExportState.Failed(msg)
                    postCompletionNotification(project.title, null, error = msg)
                }
            } finally {
                activeHandle.compareAndSet(handle, null)
                withContext(NonCancellable + Dispatchers.IO) {
                    runCatching { tempDir.deleteRecursively() }
                }
                releaseWakeLock()
                runCatching {
                    ServiceCompat.stopForeground(this@EditorExportService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                }
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun cancelActiveExport() {
        activeHandle.get()?.cancel()
        exportJob?.cancel()
        _state.value = ExportState.Cancelled
        releaseWakeLock()
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    private suspend fun runExportPipeline(
        project: EditorProject,
        tempDir: File,
        handle: Ffmpeg.Handle,
    ): MediaSaver.Saved {
        tempDir.mkdirs()

        // 1. Stage clips (direct local path if already file://, otherwise safe copy into isolated tempDir)
        updateProgress(project.title, 0.04f, "Staging clips…", forceNotif = true)
        val stagedClips = project.clips.mapIndexed { idx, clip ->
            if (handle.cancelled) throw Ffmpeg.Failed("Cancelled")
            val path = stageUri(Uri.parse(clip.uri), tempDir, "clip_$idx", clip.isPhoto)
                ?: throw Ffmpeg.Failed("Could not read clip ${idx + 1}.")
            EditorFfmpeg.ResolvedClip(clip, path)
        }

        // 2. Stage background music if attached
        val stagedAudio = project.audioTrack?.let { track ->
            if (handle.cancelled) throw Ffmpeg.Failed("Cancelled")
            val path = stageUri(Uri.parse(track.uri), tempDir, "bgm", isPhoto = false)
                ?: throw Ffmpeg.Failed("Could not read background music.")
            EditorFfmpeg.ResolvedAudio(track, path)
        }

        // 3. Pre-render transparent PNG overlays matching preview normalized coordinates
        val (canvasW, canvasH) = project.aspectRatio.dimensions(project.exportConfig.safeHeightPx)
        val stagedText = project.textOverlays
            .filter { it.text.isNotBlank() && it.endMs > it.startMs }
            .mapIndexed { idx, overlay ->
                if (handle.cancelled) throw Ffmpeg.Failed("Cancelled")
                val pngFile = File(tempDir, "text_$idx.png")
                renderTextOverlayPng(overlay, canvasW, canvasH, pngFile)
                EditorFfmpeg.ResolvedTextOverlay(overlay, pngFile.absolutePath)
            }

        // 4. Encode via Ffmpeg.encode (H.264 with automatic MPEG-4 fallback)
        updateProgress(project.title, 0.12f, "Rendering video…", forceNotif = true)
        val outFile = File(tempDir, "export.mp4")
        val totalSec = (project.totalDurationMs.coerceAtLeast(EditorClip.MIN_CLIP_MS)) / 1000.0
        Ffmpeg.encode(
            context = this,
            timeoutSec = 1800,
            handle = handle,
            onProgressSec = { sec ->
                val frac = (0.12f + 0.78f * (sec / totalSec).toFloat().coerceIn(0f, 1f)).coerceIn(0.12f, 0.90f)
                updateProgress(project.title, frac, "Rendering ${(frac * 100).toInt()}%", forceNotif = false)
            },
        ) { videoCodec ->
            EditorFfmpeg.buildArgs(
                project = project,
                clips = stagedClips,
                outputPath = outFile.absolutePath,
                videoCodec = videoCodec,
                audio = stagedAudio,
                textOverlays = stagedText,
            )
        }

        if (handle.cancelled) throw Ffmpeg.Failed("Cancelled")

        // 5. Verify output via MediaVerifier before saving
        updateProgress(project.title, 0.92f, "Verifying video…", forceNotif = true)
        val verified = MediaVerifier.verifyDownload(this, outFile, Media.Kind.VIDEO)
        if (verified is MediaVerifier.Result.Invalid) {
            throw Ffmpeg.Failed(verified.reason)
        }

        // 6. Save to Gallery + Klipzu Library via MediaSaver
        updateProgress(project.title, 0.96f, "Saving to Gallery…", forceNotif = true)
        val settings = Settings(applicationContext).flow.first()
        val displayName = MediaFile.niceName(
            title = project.title.ifBlank { "Klipzu Edit" },
            file = outFile,
            suffix = "edit",
        )
        val saved = MediaSaver.save(
            context = this,
            file = outFile,
            displayName = displayName,
            options = MediaSaver.Options.from(settings).copy(duplicate = DuplicateMode.KEEP_BOTH),
        )
        updateProgress(project.title, 1.0f, "Saved", forceNotif = true)
        return saved
    }

    /** Returns direct file path if [uri] is a readable local `file://`, otherwise copies safely into [tempDir]. */
    private fun stageUri(uri: Uri, tempDir: File, prefix: String, isPhoto: Boolean): String? {
        if (uri.scheme.equals("file", ignoreCase = true)) {
            val local = uri.path?.let(::File)
            if (local != null && local.exists() && local.isFile && local.canRead() && local.length() > 0L) {
                return local.absolutePath
            }
        }
        val mime = runCatching { contentResolver.getType(uri) }.getOrNull().orEmpty()
        val ext = when {
            mime.contains("png") -> "png"
            mime.contains("webp") -> "webp"
            mime.contains("jpeg") || mime.contains("jpg") -> "jpg"
            mime.contains("webm") -> "webm"
            mime.contains("matroska") -> "mkv"
            mime.contains("mpeg") -> "mp3"
            mime.contains("wav") -> "wav"
            mime.contains("ogg") || mime.contains("opus") -> "ogg"
            isPhoto -> "jpg"
            else -> "mp4"
        }
        val dest = File(tempDir, "$prefix.$ext")
        return if (ImageOps.copyUriToFile(this, uri, dest)) dest.absolutePath else null
    }

    /** Renders [overlay] to a transparent `width x height` PNG matching the preview's normalized `(x, y)`. */
    private fun renderTextOverlayPng(overlay: TextOverlay, width: Int, height: Int, outFile: File) {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bmp)
            val textColor = runCatching { Color.parseColor(overlay.colorHex) }.getOrDefault(Color.WHITE)
            val textSizePx = (minOf(width, height) * 0.058f).coerceIn(28f, 92f)

            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = textColor
                textSize = textSizePx
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
                if (overlay.shadow) {
                    setShadowLayer(textSizePx * 0.14f, 0f, textSizePx * 0.07f, Color.argb(200, 0, 0, 0))
                }
            }

            val lines = overlay.text.trim().lines().filter { it.isNotBlank() }.ifEmpty { listOf(overlay.text.trim()) }
            val fm = textPaint.fontMetrics
            val lineHeight = (fm.descent - fm.ascent) * 1.15f
            val maxLineWidth = lines.maxOf { textPaint.measureText(it) }
            val totalHeight = lineHeight * lines.size

            val padX = textSizePx * 0.55f
            val padY = textSizePx * 0.30f
            val cx = (overlay.normalizedX * width).coerceIn(maxLineWidth / 2f + padX, (width - maxLineWidth / 2f - padX).coerceAtLeast(width / 2f))
            val cy = (overlay.normalizedY * height).coerceIn(totalHeight / 2f + padY, (height - totalHeight / 2f - padY).coerceAtLeast(height / 2f))

            if (overlay.bgPill) {
                val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.argb(175, 10, 13, 18)
                    style = Paint.Style.FILL
                }
                val rect = RectF(
                    cx - maxLineWidth / 2f - padX,
                    cy - totalHeight / 2f - padY,
                    cx + maxLineWidth / 2f + padX,
                    cy + totalHeight / 2f + padY,
                )
                val radius = textSizePx * 0.38f
                canvas.drawRoundRect(rect, radius, radius, bgPaint)
            }

            val firstBaseline = cy - totalHeight / 2f - fm.ascent + (lineHeight - (fm.descent - fm.ascent)) / 2f
            lines.forEachIndexed { idx, line ->
                canvas.drawText(line, cx, firstBaseline + idx * lineHeight, textPaint)
            }

            outFile.outputStream().use { stream ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, stream)
            }
        } finally {
            bmp.recycle()
        }
    }

    private fun updateProgress(title: String, progress: Float, stage: String, forceNotif: Boolean) {
        _state.value = ExportState.Running(progress, stage, title)
        val now = System.currentTimeMillis()
        if (forceNotif || now - lastNotifMs >= 400L) {
            lastNotifMs = now
            Notifications.post(
                this,
                NOTIF_ID_EXPORT,
                buildProgressNotification(title, stage, (progress * 100).toInt().coerceIn(0, 100)),
            )
        }
    }

    private fun buildProgressNotification(title: String, stage: String, percent: Int): Notification {
        val cancelIntent = PendingIntent.getService(
            this,
            NOTIF_ID_EXPORT,
            Intent(this, EditorExportService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, Notifications.CH_PROGRESS)
            .setSmallIcon(R.drawable.ic_stat_klipzu)
            .setContentTitle("Exporting $title")
            .setContentText(stage)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setProgress(100, percent, percent == 0)
            .addAction(0, "Cancel", cancelIntent)
            .build()
    }

    private fun postCompletionNotification(title: String, saved: SavedFile?, error: String?) {
        val builder = NotificationCompat.Builder(this, Notifications.CH_DONE)
            .setSmallIcon(R.drawable.ic_stat_klipzu)
            .setAutoCancel(true)
        if (saved != null) {
            val viewIntent = PendingIntent.getActivity(
                this,
                NOTIF_ID_DONE,
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(Uri.parse(saved.uri), saved.mime)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder
                .setContentTitle("Video exported")
                .setContentText(saved.name)
                .setContentIntent(viewIntent)
        } else {
            builder
                .setContentTitle("Export failed")
                .setContentText(error ?: title)
        }
        Notifications.post(this, NOTIF_ID_DONE, builder.build())
    }

    private fun acquireWakeLock() {
        runCatching {
            val pm = getSystemService(PowerManager::class.java) ?: return
            val wl = wakeLock ?: pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Klipzu:EditorExportWakeLock")
                .apply { setReferenceCounted(false) }
                .also { wakeLock = it }
            if (!wl.isHeld) wl.acquire(WAKE_LOCK_TIMEOUT_MS)
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            wakeLock?.let { if (it.isHeld) it.release() }
        }
    }

    override fun onDestroy() {
        activeHandle.get()?.cancel()
        exportJob?.cancel()
        releaseWakeLock()
        scope.cancel()
        super.onDestroy()
    }
}
