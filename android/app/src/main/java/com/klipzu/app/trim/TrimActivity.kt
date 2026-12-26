package com.klipzu.app.trim

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.StatFs
import android.provider.OpenableColumns
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.klipzu.app.R
import com.klipzu.app.data.AppSettings
import com.klipzu.app.data.Diagnostics
import com.klipzu.app.data.DuplicateMode
import com.klipzu.app.data.SavedFile
import com.klipzu.app.data.Settings
import com.klipzu.app.download.MediaSaver
import com.klipzu.app.media.Ffmpeg
import com.klipzu.app.studio.ImageOps
import com.klipzu.app.studio.StudioOps
import com.klipzu.app.ui.Format
import com.klipzu.app.ui.Open
import com.klipzu.app.ui.theme.KlipzuTheme
import com.klipzu.app.ui.theme.Space
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Cuts a part out of a video or song and saves it as a NEW file (the original is never changed).
 * Fast mode copies the streams (instant, but starts on the nearest keyframe);
 * precise mode re-encodes so the cut lands exactly where you set it.
 */
@androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])
class TrimActivity : ComponentActivity() {
    companion object {
        private const val EXTRA_MIME = "mime"
        private const val EXTRA_TITLE = "title"

        fun start(context: Context, uri: Uri, mime: String, title: String?) {
            context.startActivity(
                Intent(context, TrimActivity::class.java).setData(uri)
                    .putExtra(EXTRA_MIME, mime).putExtra(EXTRA_TITLE, title)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }

        /** Output container extension matched to the encoder so muxing never fails in precise mode. */
        fun outputExtension(srcExt: String, precise: Boolean, audioOnly: Boolean): String {
            val e = srcExt.lowercase()
            if (!precise) return e
            if (!audioOnly) {
                return if (e in setOf("webm", "mkv", "3gp", "avi", "flv", "ts")) "mp4" else e
            }
            return when (e) {
                "mp3", "opus", "ogg", "webm", "flac", "wav" -> e
                else -> "m4a"
            }
        }

        /** ffmpeg arguments for one cut. Pure, so it can be unit tested. */
        fun args(input: String, output: String, startSec: Double, endSec: Double, precise: Boolean, audioOnly: Boolean, ext: String): List<String> {
            val dur = (endSec - startSec).coerceAtLeast(0.1)
            val seek = listOf("-ss", "%.3f".format(java.util.Locale.US, startSec), "-i", input, "-t", "%.3f".format(java.util.Locale.US, dur))
            val maps = if (audioOnly) listOf("-map", "0:a:0") else listOf("-map", "0:v:0?", "-map", "0:a?")
            val faststart = if (ext.lowercase() in setOf("mp4", "m4a", "mov", "m4v")) listOf("-movflags", "+faststart") else emptyList()
            val meta = listOf("-map_metadata", "0")
            if (!precise) return seek + maps + listOf("-c", "copy", "-avoid_negative_ts", "make_zero") + meta + faststart + listOf(output)
            val audio = when (ext.lowercase()) {
                "mp3" -> listOf("-c:a", "libmp3lame", "-q:a", "2")
                "opus", "ogg", "webm" -> listOf("-c:a", "libopus", "-b:a", "160k")
                "flac" -> listOf("-c:a", "flac")
                "wav" -> listOf("-c:a", "pcm_s16le")
                else -> listOf("-c:a", "aac", "-b:a", "192k")
            }
            return seek + maps + audio + meta + faststart + listOf(output)
        }
    }

    private enum class Phase { EDIT, WORKING, DONE, FAILED }

    private var phase by mutableStateOf(Phase.EDIT)
    private var progress by mutableStateOf(0f)
    private var message by mutableStateOf<String?>(null)
    private var saved by mutableStateOf<SavedFile?>(null)
    private var durationMs by mutableStateOf(0L)
    private var range by mutableStateOf(0f..1f)
    private var precise by mutableStateOf(false)
    private var extractAudio by mutableStateOf(false)
    private var job: Job? = null
    private var handle: Ffmpeg.Handle? = null
    private lateinit var player: ExoPlayer
    private lateinit var source: Uri
    private var mime = "video/mp4"
    private var title: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        source = intent.data ?: run { finish(); return }
        mime = intent.getStringExtra(EXTRA_MIME) ?: contentResolver.getType(source) ?: "video/mp4"
        title = intent.getStringExtra(EXTRA_TITLE) ?: displayName()?.substringBeforeLast('.')
        player = ExoPlayer.Builder(this).build().apply {
            setMediaItem(MediaItem.fromUri(source))
            prepare()
            addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_READY && durationMs == 0L) {
                        durationMs = duration.coerceAtLeast(0)
                    }
                }
                override fun onPlayerError(error: PlaybackException) {
                    Diagnostics.log("trim", "player: ${error.errorCodeName}")
                    message = getString(R.string.player_err_generic, error.errorCodeName)
                    if (phase == Phase.EDIT) phase = Phase.FAILED
                }
            })
        }
        val settings = Settings(applicationContext)
        setContent {
            val s by settings.flow.collectAsState(initial = AppSettings())
            KlipzuTheme(s.theme, s.dynamicColor, s.accent) {
                BackHandler(phase == Phase.WORKING) { cancel() }
                Screen(s)
            }
        }
    }

    private fun displayName(): String? = runCatching {
        contentResolver.query(source, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    private fun sourceSize(): Long = runCatching {
        contentResolver.query(source, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else -1L
        }
    }.getOrNull() ?: -1L

    private val audioOnly get() = mime.startsWith("audio/")

    private fun extension(): String {
        val fromName = displayName()?.substringAfterLast('.', "")?.lowercase().orEmpty()
        if (fromName.isNotEmpty() && fromName.length <= 4 && fromName.all(Char::isLetterOrDigit)) return fromName
        return when (mime) {
            "video/webm" -> "webm"; "video/x-matroska" -> "mkv"; "audio/mpeg" -> "mp3"; "audio/mp4", "audio/x-m4a" -> "m4a"
            "audio/ogg", "audio/opus" -> "opus"; "audio/webm" -> "webm"; "audio/flac" -> "flac"; "audio/wav", "audio/x-wav" -> "wav"
            else -> if (audioOnly) "m4a" else "mp4"
        }
    }

    private fun checkSpace(bytes: Long) {
        if (bytes <= 0L) return
        val free = runCatching { StatFs(cacheDir.absolutePath).availableBytes }.getOrDefault(Long.MAX_VALUE)
        val need = StudioOps.bytesNeeded(bytes)
        if (free < need) throw Ffmpeg.Failed(getString(R.string.studio_err_space, Format.size(need) ?: ""))
    }

    private fun start(settings: AppSettings) {
        val startSec = range.start * durationMs / 1000.0
        val endSec = range.endInclusive * durationMs / 1000.0
        val ripAudio = extractAudio && !audioOnly
        phase = Phase.WORKING
        progress = 0f
        message = null
        player.pause()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val h = Ffmpeg.Handle().also { handle = it }
        job = lifecycleScope.launch {
            val dir = File(cacheDir, "trim")
            try {
                val srcExt = extension()
                val outExt = if (ripAudio) "m4a" else outputExtension(srcExt, precise, audioOnly)
                val input = File(dir, "in.$srcExt")
                val output = File(dir, "out.$outExt")
                val total = (endSec - startSec).coerceAtLeast(0.1)
                withContext(Dispatchers.IO) {
                    dir.deleteRecursively(); dir.mkdirs()
                    checkSpace(sourceSize())
                    if (!ImageOps.copyUriToFile(this@TrimActivity, source, input)) {
                        throw Ffmpeg.Failed(getString(R.string.studio_err_read))
                    }
                    checkSpace(input.length())
                    val onProgress: (Double) -> Unit = { sec ->
                        val p = (sec / total).toFloat().coerceIn(0f, 1f)
                        runOnUiThread { progress = p }
                    }
                    if (ripAudio) {
                        val ripArgs = args(input.absolutePath, output.absolutePath, startSec, endSec, precise = true, audioOnly = true, ext = "m4a")
                        Ffmpeg.run(this@TrimActivity, ripArgs, 1800, h, onProgress)
                    } else if (precise && !audioOnly) {
                        Ffmpeg.encode(this@TrimActivity, handle = h, onProgressSec = onProgress) { codec ->
                            val base = args(input.absolutePath, output.absolutePath, startSec, endSec, true, false, outExt)
                            base.dropLast(1) + codec + listOf(output.absolutePath)
                        }
                    } else {
                        Ffmpeg.run(this@TrimActivity, args(input.absolutePath, output.absolutePath, startSec, endSec, precise, audioOnly, outExt), 1800, h, onProgress)
                    }
                    if (!output.exists() || output.length() == 0L) throw Ffmpeg.Failed(getString(R.string.err_empty_output))
                }
                val suffix = if (ripAudio) "audio" else getString(R.string.trim_suffix)
                val name = StudioOps.outputName(title, outExt, suffix)
                val result = withContext(Dispatchers.IO) {
                    MediaSaver.save(this@TrimActivity, output, name, MediaSaver.Options.from(settings).copy(duplicate = DuplicateMode.KEEP_BOTH))
                }
                saved = result.file
                message = result.note
                phase = Phase.DONE
            } catch (e: CancellationException) {
                phase = Phase.EDIT
                throw e
            } catch (e: Exception) {
                if (h.cancelled) { phase = Phase.EDIT; return@launch }
                Diagnostics.log("trim", e.message ?: e.javaClass.simpleName)
                message = e.message
                phase = Phase.FAILED
            } finally {
                handle = null
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                withContext(NonCancellable + Dispatchers.IO) { dir.deleteRecursively() }
            }
        }
    }

    private fun cancel() {
        handle?.cancel()
        job?.cancel()
        phase = Phase.EDIT
    }

    override fun onStop() {
        super.onStop()
        if (::player.isInitialized) player.pause()
    }

    override fun onDestroy() {
        handle?.cancel()
        job?.cancel()
        if (::player.isInitialized) player.release()
        super.onDestroy()
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun Screen(settings: AppSettings) {
        val isLandscape = androidx.compose.ui.platform.LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        // Stop the preview at the end of the selection.
        LaunchedEffect(range, durationMs) {
            while (isActive) {
                if (durationMs > 0 && player.isPlaying && player.currentPosition >= range.endInclusive * durationMs) {
                    player.pause(); player.seekTo((range.start * durationMs).toLong())
                }
                delay(150)
            }
        }
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { if (phase == Phase.WORKING) cancel() else finish() }) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.back))
                    }
                    Text(stringResource(R.string.trim_title), style = MaterialTheme.typography.titleLarge)
                }
                if (isLandscape) {
                    Row(
                        Modifier.fillMaxSize().padding(horizontal = Space.screen, vertical = Space.xs),
                        horizontalArrangement = Arrangement.spacedBy(Space.l),
                    ) {
                        Column(Modifier.weight(1.05f), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                            Text(
                                title.orEmpty(),
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                            AndroidView(
                                factory = { ctx ->
                                    PlayerView(ctx).apply {
                                        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                                        player = this@TrimActivity.player
                                        setShowNextButton(false); setShowPreviousButton(false)
                                    }
                                },
                                onRelease = { it.player = null },
                                modifier = Modifier.fillMaxWidth().weight(1f),
                            )
                        }
                        Column(
                            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = Space.l),
                            verticalArrangement = Arrangement.spacedBy(Space.m),
                        ) {
                            when (phase) {
                                Phase.EDIT, Phase.FAILED -> Editor(settings)
                                Phase.WORKING -> Working()
                                Phase.DONE -> Done()
                            }
                        }
                    }
                } else {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        Text(
                            title.orEmpty(), Modifier.padding(horizontal = Space.screen),
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(Space.m))
                        AndroidView(
                            factory = { ctx ->
                                PlayerView(ctx).apply {
                                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                                    player = this@TrimActivity.player
                                    setShowNextButton(false); setShowPreviousButton(false)
                                }
                            },
                            onRelease = { it.player = null },
                            modifier = Modifier.fillMaxWidth().aspectRatio(if (audioOnly) 3f else 16f / 9f),
                        )
                        Column(Modifier.padding(Space.screen), verticalArrangement = Arrangement.spacedBy(Space.m)) {
                            when (phase) {
                                Phase.EDIT, Phase.FAILED -> Editor(settings)
                                Phase.WORKING -> Working()
                                Phase.DONE -> Done()
                            }
                        }
                    }
                }
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun Editor(settings: AppSettings) {
        val startMs = (range.start * durationMs).toLong()
        val endMs = (range.endInclusive * durationMs).toLong()
        val label = stringResource(R.string.trim_range_desc, Format.durationMs(startMs), Format.durationMs(endMs))
        RangeSlider(
            value = range,
            onValueChange = { new ->
                val moved = if (new.start != range.start) new.start else new.endInclusive
                range = new
                if (durationMs > 0) player.seekTo((moved * durationMs).toLong())
            },
            enabled = durationMs > 0,
            modifier = Modifier.semantics { contentDescription = label },
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(Format.durationMs(startMs), style = MaterialTheme.typography.labelLarge)
            Text(stringResource(R.string.trim_length, Format.durationMs(endMs - startMs)), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Text(Format.durationMs(endMs), style = MaterialTheme.typography.labelLarge)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
            OutlinedButton(
                onClick = {
                    val maxStart = (range.endInclusive - 0.001f).coerceAtLeast(0f)
                    val s = (player.currentPosition.toFloat() / durationMs.coerceAtLeast(1)).coerceIn(0f, maxStart)
                    range = s..range.endInclusive.coerceAtLeast(s)
                },
                enabled = durationMs > 0,
            ) {
                Text(stringResource(R.string.trim_set_start))
            }
            OutlinedButton(
                onClick = {
                    val minEnd = (range.start + 0.001f).coerceAtMost(1f)
                    val e = (player.currentPosition.toFloat() / durationMs.coerceAtLeast(1)).coerceIn(minEnd, 1f)
                    range = range.start.coerceAtMost(e)..e
                },
                enabled = durationMs > 0,
            ) {
                Text(stringResource(R.string.trim_set_end))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
            FilterChip(selected = !precise && !extractAudio, onClick = { precise = false; extractAudio = false }, label = { Text(stringResource(R.string.trim_fast)) })
            FilterChip(selected = precise && !extractAudio, onClick = { precise = true; extractAudio = false }, label = { Text(stringResource(R.string.trim_precise)) })
            if (!audioOnly) {
                FilterChip(selected = extractAudio, onClick = { extractAudio = !extractAudio }, label = { Text("Audio (M4A)") })
            }
        }
        Text(
            stringResource(if (precise) R.string.trim_precise_desc else R.string.trim_fast_desc),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (phase == Phase.FAILED) {
            Card {
                Column(Modifier.padding(Space.l)) {
                    Text(stringResource(R.string.trim_failed), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.error)
                    message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    if (!precise) Text(stringResource(R.string.trim_try_precise), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        Button(
            onClick = { start(settings) },
            enabled = durationMs > 0 && endMs - startMs >= 500,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(Icons.Rounded.ContentCut, null)
            Spacer(Modifier.padding(Space.xs))
            Text(stringResource(R.string.trim_save))
        }
        Text(stringResource(R.string.trim_keeps_original), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

    @Composable
    private fun Working() {
        Text(stringResource(R.string.trim_working), style = MaterialTheme.typography.titleMedium)
        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
        TextButton(onClick = ::cancel) { Text(stringResource(R.string.cancel)) }
    }

    @Composable
    private fun Done() {
        val file = saved ?: return
        Text(stringResource(R.string.trim_saved, file.name), style = MaterialTheme.typography.titleMedium)
        message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
            Button(onClick = { Open.media(this@TrimActivity, Uri.parse(file.uri), file.mime, file.name) }) { Text(stringResource(R.string.open)) }
            OutlinedButton(onClick = { Open.share(this@TrimActivity, listOf(Uri.parse(file.uri)), listOf(file.mime)) }) { Text(stringResource(R.string.share)) }
            TextButton(onClick = { phase = Phase.EDIT; saved = null }) { Text(stringResource(R.string.trim_another)) }
        }
    }
}
