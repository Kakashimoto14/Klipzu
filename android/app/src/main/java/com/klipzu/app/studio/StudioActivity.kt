package com.klipzu.app.studio

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.os.StatFs
import android.provider.OpenableColumns
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material.icons.rounded.ZoomOut
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.klipzu.app.R
import com.klipzu.app.data.AppSettings
import com.klipzu.app.data.Diagnostics
import com.klipzu.app.data.DuplicateMode
import com.klipzu.app.data.SavedFile
import com.klipzu.app.data.Settings
import com.klipzu.app.data.ThemeMode
import com.klipzu.app.download.MediaSaver
import com.klipzu.app.media.Ffmpeg
import com.klipzu.app.ui.Format
import com.klipzu.app.ui.Open
import com.klipzu.app.ui.theme.KlipzuTheme
import com.klipzu.app.ui.theme.Space
import com.klipzu.app.ui.theme.StudioColors
import com.klipzu.app.ui.theme.tabular
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

/**
 * Watermark Studio: change a mark that is yours (or that you may change) on your own photo or
 * video, and save the result as a NEW file. Everything runs on the phone; nothing is uploaded.
 *
 * It never looks for marks by itself: you choose the area, and Remove only works out the mark's shape
 * inside it. It remembers the areas you used, not whose marks they were, and it can't touch invisible provenance data
 * (SynthID, C2PA): it only changes the pixels in the area you choose.
 */
class StudioActivity : ComponentActivity() {
    companion object {
        private const val EXTRA_MIME = "mime"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_SITE = "site"

        /** Opens the studio on [uri], or with the file picker when [uri] is null. */
        fun start(context: Context, uri: Uri? = null, mime: String? = null, title: String? = null, site: String? = null) {
            context.startActivity(
                Intent(context, StudioActivity::class.java).apply {
                    uri?.let { setData(it); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                    putExtra(EXTRA_MIME, mime); putExtra(EXTRA_TITLE, title); putExtra(EXTRA_SITE, site)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
        }
    }

    private enum class Phase { PICK, PREPARING, EDIT, WORKING, DONE }

    private class Source(
        val uri: Uri, val localFile: File, val mime: String, val title: String?, val site: String?, val size: Long,
        val width: Int, val height: Int, val durationMs: Long, val hasAudio: Boolean, val ext: String,
    ) { val isVideo get() = mime.startsWith("video/") }

    private var phase by mutableStateOf(Phase.PICK)
    private var source by mutableStateOf<Source?>(null)
    private var before by mutableStateOf<ImageBitmap?>(null)
    private var after by mutableStateOf<ImageBitmap?>(null)
    private var showAfter by mutableStateOf(false)
    private var op by mutableStateOf(StudioOp.SMOOTH)
    /** Remove: refill the whole area rather than only the mark's shape. */
    private var wholeArea by mutableStateOf(false)
    /** Remove looked for the mark's shape but couldn't make one out. */
    private var noShape by mutableStateOf(false)
    private var spots by mutableStateOf<List<StudioSpot>>(emptyList())
    /** The mark's shape found in the current video, for the area it was found in (null: none found). */
    private var foundMark: Pair<PixelRect, File?>? = null
    private val settings by lazy { Settings(applicationContext) }
    private var region by mutableStateOf(Region.BOTTOM_RIGHT)
    private var undoRegion by mutableStateOf<Region?>(null)
    private var pickerZoom by mutableStateOf(false)
    private var blurStrength by mutableIntStateOf(20)
    private var cover by mutableStateOf(0x000000)
    private var overlayUri by mutableStateOf<Uri?>(null)
    private var confirmed by mutableStateOf(false)
    private var progress by mutableStateOf(0f)
    private var error by mutableStateOf<String?>(null)
    private var note by mutableStateOf<String?>(null)
    private var exportQuality by mutableStateOf(ExportQuality.HIGH)
    private var exportSummary by mutableStateOf<String?>(null)
    private var saved by mutableStateOf<SavedFile?>(null)
    private var smoothAvailable by mutableStateOf(true)
    private var shapeAvailable by mutableStateOf(true)
    private var previewing by mutableStateOf(false)
    private var job: Job? = null
    private var handle: Ffmpeg.Handle? = null
    private var previewJob: Job? = null
    private var previewHandle: Ffmpeg.Handle? = null
    private var previewGen = 0
    private var previewBitmap: Bitmap? = null
    private var afterBitmap: Bitmap? = null
    private val dir by lazy { File(cacheDir, "studio") }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        lifecycleScope.launch { settings.studioSpots.collect { spots = StudioSpots.parse(it) } }
        intent.data?.let { load(it, intent.getStringExtra(EXTRA_MIME), intent.getStringExtra(EXTRA_TITLE), intent.getStringExtra(EXTRA_SITE)) }
        lifecycleScope.launch(Dispatchers.IO) {
            val filters = Ffmpeg.filters(this@StudioActivity)
            val hasDelogo = "delogo" in filters
            val hasRemovelogo = "removelogo" in filters
            withContext(Dispatchers.Main) {
                smoothAvailable = hasDelogo
                shapeAvailable = hasRemovelogo
            }
        }
        setContent {
            val s by settings.flow.collectAsState(initial = AppSettings())
            KlipzuTheme(ThemeMode.DARK, dynamic = false, accent = s.accent) {
                BackHandler(phase == Phase.WORKING) { cancel() }
                Surface(Modifier.fillMaxSize(), color = StudioColors.canvas) { Screen(s) }
            }
        }
    }

    override fun onDestroy() {
        cancelPreview()
        handle?.cancel()
        job?.cancel()
        before = null
        after = null
        previewBitmap?.let { if (!it.isRecycled) it.recycle() }
        previewBitmap = null
        afterBitmap?.let { if (!it.isRecycled) it.recycle() }
        afterBitmap = null
        if (isFinishing) dir.deleteRecursively()
        super.onDestroy()
    }

    private fun scheduleRecycle(old: Bitmap?, keep: Bitmap? = null) {
        if (old == null || old === keep || old.isRecycled) return
        lifecycleScope.launch {
            delay(200)
            if (!old.isRecycled) old.recycle()
        }
    }

    private fun cancelPreview() {
        previewGen++
        previewHandle?.cancel()
        previewHandle = null
        previewJob?.cancel()
        previewJob = null
        previewing = false
    }

    private fun name(uri: Uri): String? = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')

    private fun size(uri: Uri): Long = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c -> if (c.moveToFirst()) c.getLong(0) else -1L }
    }.getOrNull() ?: -1L

    /** Copies the chosen file once to local cache so OEM gallery/document URIs never fail or expire, then decodes preview. */
    private fun load(uri: Uri, givenMime: String?, givenTitle: String?, site: String?) {
        cancelPreview()
        handle?.cancel()
        handle = null
        job?.cancel()
        phase = Phase.PREPARING
        error = null; after = null; showAfter = false; saved = null; confirmed = false; note = null
        foundMark = null; noShape = false; undoRegion = null; pickerZoom = false
        val oldAfter = afterBitmap; afterBitmap = null; scheduleRecycle(oldAfter)
        job = lifecycleScope.launch {
            try {
                val display = name(uri)
                val title = givenTitle ?: display?.substringBeforeLast('.')
                val rawExt = display?.substringAfterLast('.', "")?.lowercase()?.takeIf { it.length in 2..5 && it.all(Char::isLetterOrDigit) }
                val bytes = size(uri)
                val (src, decodedPreview) = withContext(Dispatchers.IO) {
                    dir.deleteRecursively(); dir.mkdirs()
                    val prelimMime = ImageOps.detectMime(this@StudioActivity, uri, givenMime, display, null)
                    val initialExt = rawExt ?: if (prelimMime.startsWith("video/")) "mp4" else "img"
                    val localInput = File(dir, "in.$initialExt")
                    if (prelimMime.startsWith("video/")) checkSpace(bytes)
                    val copied = ImageOps.copyUriToFile(this@StudioActivity, uri, localInput)
                    if (!copied) throw Ffmpeg.Failed(getString(R.string.studio_err_read))

                    val mime = ImageOps.detectMime(this@StudioActivity, uri, givenMime, display, localInput)
                    val ext = rawExt ?: when {
                        mime == "image/png" -> "png"
                        mime == "image/webp" -> "webp"
                        mime == "image/heic" || mime == "image/heif" -> "heic"
                        mime == "image/avif" -> "avif"
                        mime == "image/gif" -> "gif"
                        mime.startsWith("video/") -> "mp4"
                        else -> "jpg"
                    }
                    if (!mime.startsWith("video/") && !mime.startsWith("image/")) {
                        throw Ffmpeg.Failed(getString(R.string.studio_err_type))
                    }

                    val actualSize = bytes.takeIf { it > 0 } ?: localInput.length()
                    if (mime.startsWith("image/")) {
                        val decoded = ImageOps.decode(this@StudioActivity, localInput, 1600)
                            ?: throw Ffmpeg.Failed(getString(R.string.studio_err_read))
                        val (w, h) = ImageOps.displaySize(this@StudioActivity, localInput)
                            ?: (decoded.width to decoded.height)
                        Source(uri, localInput, mime, title, site, actualSize, w, h, 0, false, ext) to decoded
                    } else {
                        checkSpace(actualSize)
                        val mmr = MediaMetadataRetriever()
                        val (dur, audio) = try {
                            mmr.setDataSource(localInput.absolutePath)
                            (mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) to
                                (mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes")
                        } catch (ignored: Exception) { 0L to true } finally { runCatching { mmr.release() } }
                        // A frame taken by ffmpeg itself, so the area you mark is where the edit will land.
                        val frame = File(dir, "frame.jpg")
                        Ffmpeg.run(this@StudioActivity, StudioOps.frameArgs(localInput.absolutePath, frame.absolutePath, minOf(1.0, dur / 2000.0)), 120)
                        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeFile(frame.absolutePath, o)
                        if (o.outWidth < 8 || o.outHeight < 8) throw Ffmpeg.Failed(getString(R.string.studio_err_read))
                        val bmp = decodeScaled(frame, 1600)
                        Source(uri, localInput, mime, title, site, actualSize, o.outWidth, o.outHeight, dur, audio, ext) to bmp
                    }
                }
                val oldPreview = previewBitmap
                previewBitmap = decodedPreview
                source = src
                before = decodedPreview?.asImageBitmap()
                scheduleRecycle(oldPreview, decodedPreview)
                // Start on the area you usually change on a picture of this shape (skip REPLACE which needs an image).
                val known = StudioSpots.parse(settings.studioSpots.first())
                StudioSpots.suggest(known, StudioSpots.shapeOf(src.width, src.height))
                    .firstOrNull { it.op != StudioOp.REPLACE }
                    ?.let(::use)
                phase = Phase.EDIT
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Diagnostics.log("studio", e.message ?: e.javaClass.simpleName)
                error = e.message ?: getString(R.string.studio_err_read)
                phase = if (source == null) Phase.PICK else Phase.EDIT
            }
        }
    }

    private fun decodeScaled(file: File, maxSide: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, o)
        var sample = 1
        while (maxOf(o.outWidth, o.outHeight) / (sample * 2) >= maxSide) sample *= 2
        return BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private fun checkSpace(bytes: Long) {
        if (bytes <= 0) return
        val free = runCatching { StatFs(cacheDir.absolutePath).availableBytes }.getOrDefault(Long.MAX_VALUE)
        val need = StudioOps.bytesNeeded(bytes)
        if (free < need) throw Ffmpeg.Failed(getString(R.string.studio_err_space, (Format.size(need) ?: "")))
    }

    /** Copies your replacement image next to the video, for ffmpeg. */
    private fun overlayFile(): File? = overlayUri?.let { u ->
        File(dir, "mark.png").also { f ->
            if (!f.exists()) {
                val bmp = ImageOps.decode(this, u, 2048) ?: return null
                try {
                    f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                } finally {
                    bmp.recycle()
                }
            }
        }
    }

    private fun clearPreview() {
        cancelPreview()
        val old = afterBitmap
        afterBitmap = null
        after = null
        showAfter = false
        noShape = false
        scheduleRecycle(old)
    }

    private fun use(spot: StudioSpot) {
        undoRegion = region
        region = spot.region.clamped()
        op = spot.op; cover = spot.coverRgb; wholeArea = spot.wholeArea
        clearPreview()
    }

    /** Keeps the area for next time. A crop is a framing choice, not a mark's place, so it isn't kept. */
    private suspend fun rememberSpot(src: Source) {
        if (op == StudioOp.CROP) return
        val r = region
        val spot = StudioSpot(r.x, r.y, r.w, r.h, StudioSpots.shapeOf(src.width, src.height), op, cover, wholeArea, lastUsed = System.currentTimeMillis())
        settings.updateStudioSpots { StudioSpots.format(StudioSpots.remember(StudioSpots.parse(it), spot)) }
    }

    private fun forget(spot: StudioSpot) {
        lifecycleScope.launch { settings.updateStudioSpots { StudioSpots.format(StudioSpots.forget(StudioSpots.parse(it), spot)) } }
    }

    /**
     * For Remove on a video: a picture of the mark's shape, found by comparing frames from the whole
     * video (the scene changes, the mark doesn't). Extracts up to 9 sample frames in a SINGLE
     * ffmpeg pass, falling back to multi-seek only if duration is tiny/0 or single-pass returns < 2 frames.
     */
    private fun markFile(src: Source, rect: PixelRect, handle: Ffmpeg.Handle? = null): File? {
        if (op != StudioOp.SMOOTH || wholeArea || !shapeAvailable) return null
        foundMark?.let { (at, file) ->
            if (at == rect) {
                runOnUiThread { noShape = file == null }
                return file
            }
        }
        val area = MarkFinder.withSurroundings(rect, src.width, src.height)
        val scale = StudioOps.sampleScale(area)
        val sw = area.w / scale
        val sh = area.h / scale
        val frameBytes = 3 * sw * sh
        if (frameBytes <= 0) return null
        val raw = File(dir, "sample.rgb")
        val durationSec = src.durationMs / 1000.0
        val frames = ArrayList<IntArray>(9)
        try {
            if (durationSec >= 0.5) {
                raw.delete()
                val singleOk = try {
                    Ffmpeg.run(this, StudioOps.batchSampleArgs(src.localFile.absolutePath, raw.absolutePath, durationSec, area, scale, 9), 60, handle)
                    true
                } catch (e: Ffmpeg.Failed) {
                    if (handle?.cancelled == true) throw e
                    false
                }
                if (singleOk && raw.exists() && raw.length() >= frameBytes) {
                    val count = (raw.length() / frameBytes).toInt().coerceAtMost(9)
                    raw.inputStream().use { inp ->
                        val buf = ByteArray(frameBytes)
                        repeat(count) {
                            var off = 0
                            while (off < frameBytes) {
                                val r = inp.read(buf, off, frameBytes - off)
                                if (r <= 0) break
                                off += r
                            }
                            if (off == frameBytes) frames += MarkFinder.fromRgb24(buf)
                        }
                    }
                }
            }
            if (frames.size < 2 && handle?.cancelled != true) {
                frames.clear()
                for (sec in StudioOps.sampleTimes(durationSec)) {
                    raw.delete()
                    try {
                        Ffmpeg.run(this, StudioOps.sampleArgs(src.localFile.absolutePath, raw.absolutePath, sec, area, scale), 60, handle)
                    } catch (e: Ffmpeg.Failed) {
                        if (handle?.cancelled == true) throw e
                        continue
                    }
                    // A moment past the last frame gives an empty file.
                    if (raw.length() == frameBytes.toLong()) {
                        frames += MarkFinder.fromRgb24(raw.readBytes())
                    }
                }
            }
        } finally {
            raw.delete()
        }
        val mark = MarkFinder.findScaled(frames, area, rect, scale)
        val file = mark?.let { m -> File(dir, "mark.pgm").apply { writeBytes(MarkFinder.pgm(src.width, src.height, m, area)) } }
        foundMark = rect to file
        runOnUiThread { noShape = file == null }
        return file
    }

    private fun preview() {
        val src = source ?: return
        cancelPreview()
        val gen = ++previewGen
        val h = Ffmpeg.Handle().also { previewHandle = it }
        previewing = true
        error = null
        val curOp = op
        val curRegion = region
        val curCover = cover
        val curBlur = blurStrength
        val curWhole = wholeArea
        val curOverlay = overlayUri
        previewJob = lifecycleScope.launch {
            try {
                val bmp = withContext(Dispatchers.IO) {
                    val ctx = currentCoroutineContext()
                    val isCancelled = { !ctx.isActive }
                    if (!src.isVideo) {
                        val base = previewBitmap ?: return@withContext null
                        val mark = curOverlay?.let { ImageOps.decode(this@StudioActivity, it, 1024) }
                        try {
                            ImageOps.apply(
                                base, curOp, curRegion, curCover, mark,
                                blurStrength = curBlur,
                                wholeArea = curWhole,
                                onNoShape = { runOnUiThread { if (gen == previewGen) noShape = true } },
                                cancelled = isCancelled,
                            )
                        } finally {
                            mark?.recycle()
                        }
                    } else {
                        val frame = File(dir, "frame.jpg")
                        val out = File(dir, "after.jpg").apply { delete() }
                        val rect = StudioOps.pixels(curRegion, src.width, src.height, curOp)
                        Ffmpeg.run(
                            this@StudioActivity,
                            StudioOps.previewArgs(
                                frame.absolutePath, out.absolutePath, curOp, rect,
                                overlayFile()?.absolutePath, curCover, blurStrength = curBlur,
                                markFile = markFile(src, rect, h)?.absolutePath,
                            ),
                            60, h,
                        )
                        decodeScaled(out, 1600)
                    }
                }
                if (gen != previewGen) {
                    bmp?.recycle()
                    return@launch
                }
                val oldAfter = afterBitmap
                afterBitmap = bmp
                after = bmp?.asImageBitmap()
                showAfter = bmp != null
                scheduleRecycle(oldAfter, bmp)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!h.cancelled && gen == previewGen) error = e.message
            } finally {
                if (gen == previewGen) {
                    previewHandle = null
                    previewing = false
                }
            }
        }
    }

    private fun export(settings: AppSettings) {
        val src = source ?: return
        cancelPreview()
        handle?.cancel()
        job?.cancel()
        phase = Phase.WORKING
        progress = 0f
        error = null
        note = null
        exportSummary = null
        val chosenQuality = exportQuality
        val chosenOp = op
        val chosenRegion = region
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val h = Ffmpeg.Handle().also { handle = it }
        job = lifecycleScope.launch {
            try {
                val (out, outBytes) = withContext(Dispatchers.IO) {
                    val ctx = currentCoroutineContext()
                    val cancelled = { !ctx.isActive }
                    val file = if (src.isVideo) {
                        val f = File(dir, "out.mp4").apply { delete() }
                        exportVideo(src, f, h, chosenQuality)
                        f
                    } else {
                        exportImage(src, cancelled)
                    }.also { f ->
                        if (!f.exists() || f.length() == 0L) throw Ffmpeg.Failed(getString(R.string.err_empty_output))
                    }
                    file to file.length()
                }
                val name = StudioOps.outputName(src.title, out.extension, getString(R.string.studio_suffix))
                val result = withContext(Dispatchers.IO) {
                    MediaSaver.save(this@StudioActivity, out, name, MediaSaver.Options.from(settings).copy(duplicate = DuplicateMode.KEEP_BOTH))
                }
                saved = result.file
                val outRect = if (chosenOp == StudioOp.CROP) StudioOps.pixels(chosenRegion, src.width, src.height, chosenOp) else null
                exportSummary = StudioOps.formatExportSummary(
                    beforeBytes = src.size,
                    afterBytes = outBytes,
                    width = outRect?.w ?: src.width,
                    height = outRect?.h ?: src.height,
                    isVideo = src.isVideo,
                    cropped = chosenOp == StudioOp.CROP,
                )
                rememberSpot(src)
                note = listOfNotNull(note, result.note).joinToString(" ").ifBlank { null }
                phase = Phase.DONE
            } catch (e: CancellationException) {
                phase = Phase.EDIT
                throw e
            } catch (e: Exception) {
                if (h.cancelled) { phase = Phase.EDIT; return@launch }
                Diagnostics.log("studio", e.message ?: e.javaClass.simpleName)
                error = e.message ?: getString(R.string.studio_failed)
                phase = Phase.EDIT
            } finally {
                handle = null
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                withContext(NonCancellable + Dispatchers.IO) {
                    File(dir, "out.mp4").delete()
                    File(dir, "out.jpg").delete()
                    File(dir, "out.png").delete()
                    File(dir, "out.tmp").delete()
                }
            }
        }
    }

    private fun exportVideo(src: Source, out: File, h: Ffmpeg.Handle, quality: ExportQuality) {
        val input = src.localFile
        if (!input.exists()) throw Ffmpeg.Failed(getString(R.string.studio_err_read))
        checkSpace(src.size)
        val rect = StudioOps.pixels(region, src.width, src.height, op)
        val overlay = if (op == StudioOp.REPLACE) overlayFile()?.absolutePath ?: throw Ffmpeg.Failed(getString(R.string.studio_pick_image_first)) else null
        val mark = markFile(src, rect, h)?.absolutePath
        val total = (src.durationMs / 1000.0).coerceAtLeast(0.1)
        val onProgress: (Double) -> Unit = { sec ->
            val p = (sec / total).toFloat().coerceIn(0f, 1f)
            runOnUiThread { progress = p }
        }
        // Copy the sound as it is; only if this container can't hold it, re-encode it as AAC.
        for (reencode in listOf(false, true)) {
            try {
                Ffmpeg.encode(this, 3600, h, onProgress) { codec ->
                    StudioOps.videoArgs(
                        input.absolutePath, out.absolutePath, op, rect, codec,
                        overlay, cover, blurStrength = blurStrength,
                        reencodeAudio = reencode, markFile = mark, quality = quality,
                    )
                }
                if (reencode) {
                    val msg = getString(R.string.studio_audio_reencoded)
                    runOnUiThread { note = msg }
                }
                return
            } catch (e: Ffmpeg.Failed) {
                if (h.cancelled || reencode || !src.hasAudio) throw e
                out.delete()
            }
        }
    }

    private fun exportImage(src: Source, cancelled: () -> Boolean): File {
        var maxSide = 8192
        val full = try {
            ImageOps.decode(this, src.localFile, maxSide)
        } catch (ignored: OutOfMemoryError) {
            maxSide = 4096
            val msg = getString(R.string.studio_photo_downscaled, maxSide)
            runOnUiThread { note = msg }
            ImageOps.decode(this, src.localFile, maxSide)
        } ?: throw Ffmpeg.Failed(getString(R.string.studio_err_read))
        if (cancelled()) {
            full.recycle()
            throw CancellationException("Cancelled")
        }
        val mark = overlayUri?.let { ImageOps.decode(this, it, 2048) }
        var edited: Bitmap? = null
        return try {
            if (op == StudioOp.REPLACE && mark == null) throw Ffmpeg.Failed(getString(R.string.studio_pick_image_first))
            edited = ImageOps.apply(
                full, op, region, cover, mark,
                blurStrength = blurStrength,
                wholeArea = wholeArea,
                inPlace = true,
                cancelled = cancelled,
            )
            if (cancelled()) throw CancellationException("Cancelled")
            val usePng = src.mime == "image/png" || edited.hasAlpha()
            val out = File(dir, if (usePng) "out.png" else "out.jpg").apply { delete() }
            out.outputStream().use { s ->
                if (usePng) edited.compress(Bitmap.CompressFormat.PNG, 100, s)
                else edited.compress(Bitmap.CompressFormat.JPEG, 95, s)
            }
            out
        } finally {
            if (edited != null && edited !== full && !edited.isRecycled) edited.recycle()
            if (!full.isRecycled) full.recycle()
            mark?.let { if (!it.isRecycled) it.recycle() }
        }
    }

    private fun cancel() {
        cancelPreview()
        handle?.cancel()
        job?.cancel()
        phase = if (source != null) Phase.EDIT else Phase.PICK
    }

    // ---------- Screen ----------

    @Composable
    private fun Screen(settings: AppSettings) {
        val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
        val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                source = null; before = null; load(uri, null, null, null)
            }
        }
        val pickMark = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                overlayUri = uri; File(dir, "mark.png").delete(); clearPreview()
            }
        }
        val saveCopy = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(saved?.mime ?: "*/*")) { target ->
            val file = saved ?: return@rememberLauncherForActivityResult
            if (target != null) lifecycleScope.launch(Dispatchers.IO) {
                val ok = runCatching {
                    contentResolver.openInputStream(Uri.parse(file.uri))!!.use { i -> contentResolver.openOutputStream(target)!!.use { i.copyTo(it) } }
                }.isSuccess
                val msg = getString(if (ok) R.string.studio_copy_saved else R.string.studio_copy_failed)
                withContext(Dispatchers.Main) { note = msg }
            }
        }

        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { if (phase == Phase.WORKING) cancel() else finish() }) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.back))
                }
                Text(stringResource(R.string.studio_title), style = MaterialTheme.typography.titleLarge)
            }

            if (landscape && phase == Phase.EDIT) {
                val src = source
                if (src != null) {
                    Row(
                        Modifier.fillMaxSize().padding(horizontal = Space.screen, vertical = Space.xs),
                        horizontalArrangement = Arrangement.spacedBy(Space.l),
                    ) {
                        Column(
                            Modifier.weight(1.05f).fillMaxHeight(),
                            verticalArrangement = Arrangement.spacedBy(Space.s),
                        ) {
                            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                RegionPicker(src, maxHeightFraction = true)
                            }
                            PreviewToggleRow()
                        }
                        Column(
                            Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(Space.m),
                        ) {
                            EditorControls(
                                src = src,
                                settings = settings,
                                onPickAnother = { pick.launch(arrayOf("image/*", "video/*")) },
                                onPickMark = { pickMark.launch(arrayOf("image/*")) },
                            )
                            ErrorBanner()
                            Spacer(Modifier.height(Space.l))
                        }
                    }
                    return@Column
                }
            }

            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = Space.screen),
                verticalArrangement = Arrangement.spacedBy(Space.m),
            ) {
                when (phase) {
                    Phase.PICK -> Intro { pick.launch(arrayOf("image/*", "video/*")) }
                    Phase.PREPARING -> {
                        Text(stringResource(R.string.studio_preparing), style = MaterialTheme.typography.titleMedium)
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    Phase.EDIT -> Editor(
                        settings,
                        onPickAnother = { pick.launch(arrayOf("image/*", "video/*")) },
                        onPickMark = { pickMark.launch(arrayOf("image/*")) },
                    )
                    Phase.WORKING -> Working()
                    Phase.DONE -> Done(
                        onSaveCopy = { saved?.let { saveCopy.launch(it.name) } },
                        onAnother = { pick.launch(arrayOf("image/*", "video/*")) },
                    )
                }
                ErrorBanner()
                Spacer(Modifier.height(Space.xl))
            }
        }
    }

    @Composable
    private fun ErrorBanner() {
        error?.let { msg ->
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                Text(msg, Modifier.padding(Space.l), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
            }
        }
    }

    @Composable
    private fun PreviewToggleRow() {
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(Space.s),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterChip(selected = !showAfter, onClick = { showAfter = false }, label = { Text(stringResource(R.string.studio_before)) })
            FilterChip(selected = showAfter, enabled = after != null, onClick = { showAfter = true }, label = { Text(stringResource(R.string.studio_after)) })
            if (!showAfter) {
                FilterChip(
                    selected = pickerZoom,
                    onClick = { pickerZoom = !pickerZoom },
                    label = { Text(if (pickerZoom) "2×" else "1×") },
                    leadingIcon = {
                        Icon(
                            if (pickerZoom) Icons.Rounded.ZoomOut else Icons.Rounded.ZoomIn,
                            contentDescription = stringResource(R.string.zoom),
                            modifier = Modifier.size(16.dp),
                        )
                    },
                )
                undoRegion?.let { prev ->
                    IconButton(onClick = {
                        region = prev
                        undoRegion = null
                        clearPreview()
                    }) {
                        Icon(Icons.AutoMirrored.Rounded.Undo, contentDescription = stringResource(R.string.set_reset))
                    }
                }
            }
            TextButton(onClick = ::preview, enabled = !previewing && (op != StudioOp.REPLACE || overlayUri != null)) {
                Text(stringResource(if (previewing) R.string.studio_previewing else R.string.studio_preview))
            }
        }
    }

    @Composable
    private fun Boundaries() {
        Card {
            Column(Modifier.padding(Space.l), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                Text(stringResource(R.string.studio_rules_title), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.studio_rules_body), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(stringResource(R.string.studio_rules_invisible), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(stringResource(R.string.studio_rules_ai), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }

    @Composable
    private fun Intro(onPick: () -> Unit) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 640.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.m)) {
                Text(stringResource(R.string.studio_intro), style = MaterialTheme.typography.bodyMedium)
                Boundaries()
                Button(onClick = onPick, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(stringResource(R.string.studio_pick)) }
                Text(stringResource(R.string.studio_on_device), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }

    @Composable
    private fun Editor(settings: AppSettings, onPickAnother: () -> Unit, onPickMark: () -> Unit) {
        val src = source ?: return
        RegionPicker(src, maxHeightFraction = false)
        PreviewToggleRow()
        EditorControls(src, settings, onPickAnother, onPickMark)
    }

    @Composable
    private fun EditorControls(src: Source, settings: AppSettings, onPickAnother: () -> Unit, onPickMark: () -> Unit) {
        var showFineTune by remember { mutableStateOf(false) }

        Text(src.title.orEmpty(), style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(
            listOfNotNull(
                "${src.width}×${src.height}",
                src.durationMs.takeIf { it > 0 }?.let { Format.durationMs(it) },
                src.size.takeIf { it > 0 }?.let { Format.size(it) },
                if (src.isVideo) stringResource(if (src.hasAudio) R.string.studio_has_audio else R.string.studio_no_audio) else null,
            ).joinToString(" · "),
            style = MaterialTheme.typography.bodySmall.tabular(), color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        src.site?.let {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                Text(stringResource(R.string.studio_from_site, it), Modifier.padding(Space.l), style = MaterialTheme.typography.bodySmall)
            }
        }

        YourSpots(StudioSpots.suggest(spots, StudioSpots.shapeOf(src.width, src.height)))

        Heading(stringResource(R.string.studio_area))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
            listOf(
                R.string.studio_pos_tl to Region.TOP_LEFT, R.string.studio_pos_tr to Region.TOP_RIGHT,
                R.string.studio_pos_bl to Region.BOTTOM_LEFT, R.string.studio_pos_br to Region.BOTTOM_RIGHT,
                R.string.studio_pos_center to Region.CENTER,
            ).forEach { (label, r) ->
                FilterChip(
                    selected = region == r,
                    onClick = { undoRegion = region; region = r; clearPreview() },
                    label = { Text(stringResource(label)) },
                )
            }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clip(MaterialTheme.shapes.small)
                .clickable { showFineTune = !showFineTune }
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.studio_fine_tune),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Icon(
                if (showFineTune) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (showFineTune) {
            val pct = { v: Float -> "${(v * 100).roundToInt()}%" }
            AreaSlider(stringResource(R.string.studio_x), region.x, pct(region.x)) { region = region.copy(x = it).clamped() }
            AreaSlider(stringResource(R.string.studio_y), region.y, pct(region.y)) { region = region.copy(y = it).clamped() }
            AreaSlider(stringResource(R.string.studio_w), region.w, pct(region.w)) { region = region.copy(w = it).clamped() }
            AreaSlider(stringResource(R.string.studio_h), region.h, pct(region.h)) { region = region.copy(h = it).clamped() }
        }

        Heading(stringResource(R.string.studio_action))
        val ops = buildList {
            if (!src.isVideo || smoothAvailable) add(StudioOp.SMOOTH)
            add(StudioOp.BLUR); add(StudioOp.COVER); add(StudioOp.REPLACE); add(StudioOp.CROP)
        }
        LaunchedEffect(ops, op) { if (op !in ops) op = StudioOp.BLUR }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
            ops.forEach { o ->
                FilterChip(selected = op == o, onClick = { op = o; clearPreview() }, label = { Text(stringResource(opLabel(o))) })
            }
        }
        Text(stringResource(opAbout(op)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (op == StudioOp.BLUR) {
            val blurLabel = stringResource(R.string.studio_op_blur)
            val blurText = "$blurStrength"
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(blurLabel, Modifier.padding(end = Space.s), style = MaterialTheme.typography.bodyMedium)
                Slider(
                    value = blurStrength.toFloat(),
                    onValueChange = { blurStrength = it.roundToInt().coerceIn(4, 60); clearPreview() },
                    valueRange = 4f..60f,
                    modifier = Modifier.weight(1f).semantics { contentDescription = blurLabel; stateDescription = blurText },
                )
                Text(blurText, style = MaterialTheme.typography.labelLarge.tabular())
            }
        }
        if (op == StudioOp.SMOOTH && (!src.isVideo || shapeAvailable)) {
            Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                listOf(false to R.string.studio_fill_mark, true to R.string.studio_fill_area).forEach { (whole, label) ->
                    FilterChip(selected = wholeArea == whole, onClick = { wholeArea = whole; clearPreview() }, label = { Text(stringResource(label)) })
                }
            }
            Text(
                stringResource(if (noShape) R.string.studio_no_shape else if (wholeArea) R.string.studio_about_fill_area else R.string.studio_about_fill_mark),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (op == StudioOp.COVER) {
            Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                listOf(0x000000 to R.string.studio_black, 0xFFFFFF to R.string.studio_white, 0x808080 to R.string.studio_grey).forEach { (rgb, label) ->
                    FilterChip(selected = cover == rgb, onClick = { cover = rgb; clearPreview() }, label = { Text(stringResource(label)) },
                        leadingIcon = { Box(Modifier.size(14.dp).background(Color(0xFF000000 or rgb.toLong()), CircleShape)) })
                }
            }
        }
        if (op == StudioOp.REPLACE) {
            OutlinedButton(onClick = onPickMark, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(if (overlayUri == null) R.string.studio_pick_image else R.string.studio_change_image))
            }
        }

        if (src.isVideo) {
            Heading(stringResource(R.string.studio_export_quality))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                ExportQuality.entries.forEach { q ->
                    FilterChip(
                        selected = exportQuality == q,
                        onClick = { exportQuality = q },
                        label = { Text(q.label, maxLines = 1) },
                    )
                }
            }
            Text(
                exportQuality.detail,
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clip(MaterialTheme.shapes.small)
                .clickable(role = Role.Checkbox) { confirmed = !confirmed }
                .semantics { toggleableState = ToggleableState(confirmed) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = confirmed, onCheckedChange = null)
            Text(stringResource(R.string.studio_confirm), Modifier.padding(start = Space.s), style = MaterialTheme.typography.bodyMedium)
        }
        Button(
            onClick = { export(settings) },
            enabled = confirmed && (op != StudioOp.REPLACE || overlayUri != null),
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        ) {
            Icon(Icons.Rounded.AutoFixHigh, null)
            Text(stringResource(R.string.studio_save), Modifier.padding(start = Space.s))
        }
        Text(
            stringResource(if (src.isVideo) R.string.studio_estimate_video else R.string.studio_estimate_photo),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(onClick = onPickAnother, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.studio_pick_other)) }
    }

    /** The areas you changed before on pictures of this shape: tap to use one again. */
    @Composable
    private fun YourSpots(mine: List<StudioSpot>) {
        Heading(stringResource(R.string.studio_spots))
        if (mine.isEmpty()) {
            Text(stringResource(R.string.studio_spots_empty), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            return
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
            mine.forEach { spot ->
                val label = "${stringResource(placeLabel(StudioSpots.place(spot.region)))} · ${stringResource(opLabel(spot.op))}"
                val used = spot.region.clamped() == region && spot.op == op
                InputChip(
                    selected = used, onClick = { use(spot) }, label = { Text(label) },
                    trailingIcon = {
                        IconButton(onClick = { forget(spot) }, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Rounded.Close, stringResource(R.string.studio_forget_spot, label), Modifier.size(18.dp))
                        }
                    },
                )
            }
        }
    }

    private fun placeLabel(p: SpotPlace) = when (p) {
        SpotPlace.TOP_LEFT -> R.string.studio_pos_tl; SpotPlace.TOP -> R.string.studio_pos_top; SpotPlace.TOP_RIGHT -> R.string.studio_pos_tr
        SpotPlace.LEFT -> R.string.studio_pos_left; SpotPlace.CENTER -> R.string.studio_pos_center; SpotPlace.RIGHT -> R.string.studio_pos_right
        SpotPlace.BOTTOM_LEFT -> R.string.studio_pos_bl; SpotPlace.BOTTOM -> R.string.studio_pos_bottom; SpotPlace.BOTTOM_RIGHT -> R.string.studio_pos_br
    }

    @Composable
    private fun Heading(text: String) {
        Text(text, Modifier.padding(top = Space.m).semantics { heading() }, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    }

    private fun opLabel(o: StudioOp) = when (o) {
        StudioOp.BLUR -> R.string.studio_op_blur; StudioOp.COVER -> R.string.studio_op_cover; StudioOp.REPLACE -> R.string.studio_op_replace
        StudioOp.SMOOTH -> R.string.studio_op_smooth; StudioOp.CROP -> R.string.studio_op_crop
    }

    private fun opAbout(o: StudioOp) = when (o) {
        StudioOp.BLUR -> R.string.studio_about_blur; StudioOp.COVER -> R.string.studio_about_cover; StudioOp.REPLACE -> R.string.studio_about_replace
        StudioOp.SMOOTH -> R.string.studio_about_smooth; StudioOp.CROP -> R.string.studio_about_crop
    }

    @Composable
    private fun AreaSlider(label: String, value: Float, text: String, onChange: (Float) -> Unit) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.padding(end = Space.s), style = MaterialTheme.typography.bodyMedium)
            Slider(
                value = value, onValueChange = { onChange(it); clearPreview() }, valueRange = 0f..1f,
                modifier = Modifier.weight(1f).semantics { contentDescription = label; stateDescription = text },
            )
            Text(text, style = MaterialTheme.typography.labelLarge.tabular())
        }
    }

    /** The picture with the area drawn on it: drag inside to move it, drag any of the 4 corner handles to resize. */
    @Composable
    private fun RegionPicker(src: Source, maxHeightFraction: Boolean = false) {
        val image = if (showAfter) after ?: before else before
        // After a crop the result has its own shape.
        val aspect = image?.takeIf { showAfter }?.let { it.width.toFloat() / it.height.coerceAtLeast(1) }
            ?: (src.width.toFloat() / src.height.coerceAtLeast(1))
        var box by remember { mutableStateOf(IntSize.Zero) }
        val accent = MaterialTheme.colorScheme.primary
        val scrimColor = remember { Color.Black.copy(alpha = 0.25f) }
        val description = stringResource(R.string.studio_area_desc)
        val zoom = if (pickerZoom && !showAfter) 2f else 1f
        val zoomFocus = remember(pickerZoom) {
            val r = region
            Offset(
                (r.x + r.w / 2f).coerceIn(0.25f, 0.75f),
                (r.y + r.h / 2f).coerceIn(0.25f, 0.75f),
            )
        }
        val pickerMod = if (maxHeightFraction) {
            Modifier.aspectRatio(aspect, matchHeightConstraintsFirst = aspect < 1.3f)
        } else {
            Modifier.heightIn(max = 420.dp).aspectRatio(aspect, matchHeightConstraintsFirst = aspect < 1f)
        }
        // Centred at its own size: stretched to the full width, a tall picture ran into the buttons below it.
        Box(if (maxHeightFraction) Modifier else Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Box(
                pickerMod
                    .clipToBounds()
                    .onSizeChanged { box = it }
                    .semantics { contentDescription = description },
            ) {
                val tx = if (zoom > 1f) -zoom * (zoomFocus.x - 0.5f) * box.width else 0f
                val ty = if (zoom > 1f) -zoom * (zoomFocus.y - 0.5f) * box.height else 0f
                Box(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer(scaleX = zoom, scaleY = zoom, translationX = tx, translationY = ty),
                ) {
                    val splitCompare = showAfter && before != null && after != null && op != StudioOp.CROP
                    var splitFrac by remember(after) { mutableStateOf(0.55f) }
                    if (splitCompare) {
                        // Interactive Before / After split-screen wipe slider
                        Image(before!!, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                        Box(
                            Modifier
                                .fillMaxSize()
                                .drawWithContent {
                                    clipRect(right = size.width * splitFrac) {
                                        this@drawWithContent.drawContent()
                                    }
                                },
                        ) {
                            Image(after!!, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                        }
                        Canvas(
                            Modifier
                                .fillMaxSize()
                                .pointerInput(box) {
                                    detectHorizontalDragGestures { change, dragAmount ->
                                        change.consume()
                                        val wPx = box.width.coerceAtLeast(1).toFloat()
                                        splitFrac = (splitFrac + dragAmount / wPx).coerceIn(0.05f, 0.95f)
                                    }
                                },
                        ) {
                            val x = size.width * splitFrac
                            drawLine(Color.White, Offset(x, 0f), Offset(x, size.height), strokeWidth = 2.5.dp.toPx())
                            drawCircle(Color.White, radius = 14.dp.toPx(), center = Offset(x, size.height / 2f))
                            drawCircle(accent, radius = 11.dp.toPx(), center = Offset(x, size.height / 2f))
                        }
                    } else {
                        image?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
                    }
                    if (!showAfter) {
                        val density = androidx.compose.ui.platform.LocalDensity.current
                        val borderStroke = remember(density, zoom) { Stroke(width = with(density) { 2.dp.toPx() } / zoom) }
                        Canvas(
                            Modifier.fillMaxSize().pointerInput(box, zoom) {
                                val hitRadius = 28.dp.toPx() / zoom
                                val pad = 8.dp.toPx() / zoom
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    val wPx = box.width.coerceAtLeast(1).toFloat()
                                    val hPx = box.height.coerceAtLeast(1).toFloat()
                                    val r0 = region
                                    val leftPx = r0.x * wPx
                                    val topPx = r0.y * hPx
                                    val rightPx = (r0.x + r0.w) * wPx
                                    val bottomPx = (r0.y + r0.h) * hPx
                                    val corners = listOf(
                                        1 to Offset(leftPx, topPx),     // TL
                                        2 to Offset(rightPx, topPx),    // TR
                                        3 to Offset(leftPx, bottomPx),  // BL
                                        4 to Offset(rightPx, bottomPx), // BR
                                    )
                                    val nearest = corners.minBy { (_, pt) -> (down.position - pt).getDistance() }
                                    val mode = when {
                                        (down.position - nearest.second).getDistance() <= hitRadius -> nearest.first
                                        down.position.x in (leftPx - pad)..(rightPx + pad) &&
                                            down.position.y in (topPx - pad)..(bottomPx + pad) -> 5 // MOVE
                                        else -> 0 // Outside box: let parent verticalScroll handle it!
                                    }
                                    if (mode == 0) return@awaitEachGesture
                                    down.consume()
                                    undoRegion = r0
                                    drag(down.id) { change ->
                                        val delta = change.positionChange()
                                        change.consume()
                                        val dx = delta.x / wPx
                                        val dy = delta.y / hPx
                                        val cur = region
                                        region = when (mode) {
                                            1 -> { // TL: anchor BR
                                                val right = cur.x + cur.w
                                                val bottom = cur.y + cur.h
                                                val nx = (cur.x + dx).coerceIn(0f, (right - Region.MIN).coerceAtLeast(0f))
                                                val ny = (cur.y + dy).coerceIn(0f, (bottom - Region.MIN).coerceAtLeast(0f))
                                                Region(nx, ny, right - nx, bottom - ny)
                                            }
                                            2 -> { // TR: anchor BL
                                                val bottom = cur.y + cur.h
                                                val nr = (cur.x + cur.w + dx).coerceIn((cur.x + Region.MIN).coerceAtMost(1f), 1f)
                                                val ny = (cur.y + dy).coerceIn(0f, (bottom - Region.MIN).coerceAtLeast(0f))
                                                Region(cur.x, ny, nr - cur.x, bottom - ny)
                                            }
                                            3 -> { // BL: anchor TR
                                                val right = cur.x + cur.w
                                                val nx = (cur.x + dx).coerceIn(0f, (right - Region.MIN).coerceAtLeast(0f))
                                                val nb = (cur.y + cur.h + dy).coerceIn((cur.y + Region.MIN).coerceAtMost(1f), 1f)
                                                Region(nx, cur.y, right - nx, nb - cur.y)
                                            }
                                            4 -> { // BR: anchor TL
                                                val nr = (cur.x + cur.w + dx).coerceIn((cur.x + Region.MIN).coerceAtMost(1f), 1f)
                                                val nb = (cur.y + cur.h + dy).coerceIn((cur.y + Region.MIN).coerceAtMost(1f), 1f)
                                                Region(cur.x, cur.y, nr - cur.x, nb - cur.y)
                                            }
                                            else -> { // MOVE
                                                Region(
                                                    (cur.x + dx).coerceIn(0f, (1f - cur.w).coerceAtLeast(0f)),
                                                    (cur.y + dy).coerceIn(0f, (1f - cur.h).coerceAtLeast(0f)),
                                                    cur.w,
                                                    cur.h,
                                                )
                                            }
                                        }
                                        clearPreview()
                                    }
                                }
                            },
                        ) {
                            val r = region
                            val tlX = r.x * size.width
                            val tlY = r.y * size.height
                            val w = r.w * size.width
                            val h = r.h * size.height
                            val tl = Offset(tlX, tlY)
                            val sz = Size(w, h)
                            val strokeW = borderStroke.width
                            val handleR = 7.dp.toPx() / zoom
                            val outerR = handleR + strokeW * 0.7f
                            drawRect(scrimColor, tl, sz)
                            drawRect(accent, tl, sz, style = borderStroke)
                            val tr = Offset(tlX + w, tlY)
                            val bl = Offset(tlX, tlY + h)
                            val br = Offset(tlX + w, tlY + h)
                            drawCircle(Color.White, radius = outerR, center = tl)
                            drawCircle(accent, radius = handleR, center = tl)
                            drawCircle(Color.White, radius = outerR, center = tr)
                            drawCircle(accent, radius = handleR, center = tr)
                            drawCircle(Color.White, radius = outerR, center = bl)
                            drawCircle(accent, radius = handleR, center = bl)
                            drawCircle(Color.White, radius = outerR, center = br)
                            drawCircle(accent, radius = handleR, center = br)
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun Working() {
        Text(stringResource(R.string.studio_working), style = MaterialTheme.typography.titleMedium)
        if (source?.isVideo == true) LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
        else LinearProgressIndicator(Modifier.fillMaxWidth())
        Text(stringResource(R.string.studio_keep_open), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(onClick = ::cancel, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.cancel)) }
    }

    @Composable
    private fun Done(onSaveCopy: () -> Unit, onAnother: () -> Unit) {
        val file = saved ?: return
        Text(stringResource(R.string.studio_saved, file.name), style = MaterialTheme.typography.titleMedium)
        exportSummary?.let { summary ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
            ) {
                Text(
                    summary,
                    Modifier.padding(Space.l),
                    style = MaterialTheme.typography.bodyMedium.tabular(),
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
        }
        Text(stringResource(R.string.studio_original_kept), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
            Button(onClick = { Open.media(this@StudioActivity, Uri.parse(file.uri), file.mime, file.name) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.open)) }
            OutlinedButton(onClick = { Open.share(this@StudioActivity, listOf(Uri.parse(file.uri)), listOf(file.mime)) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.share)) }
        }
        OutlinedButton(onClick = onSaveCopy, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.studio_save_copy)) }
        TextButton(onClick = { phase = Phase.EDIT; saved = null; note = null; exportSummary = null }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.studio_edit_again)) }
        TextButton(onClick = onAnother, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.studio_pick_other)) }
    }
}
