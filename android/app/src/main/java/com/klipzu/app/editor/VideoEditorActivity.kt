package com.klipzu.app.editor

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.klipzu.app.R
import com.klipzu.app.data.ThemeMode
import com.klipzu.app.dj.SongParts
import com.klipzu.app.dj.TrackInfo
import com.klipzu.app.dj.TrackReader
import com.klipzu.app.library.LocalMedia
import com.klipzu.app.library.MediaRepo
import com.klipzu.app.ui.Open
import com.klipzu.app.ui.theme.Brand
import com.klipzu.app.ui.theme.KlipzuTheme
import com.klipzu.app.ui.theme.StudioColors
import com.klipzu.app.ui.theme.tabular
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * CapCut-style multi-clip Video Editor + Beat-Synced Auto Edit screen.
 * Supports mixed video + photo timelines, transitions, speed, color grading, timed text overlays,
 * background music with beat markers, Undo/Redo, draft persistence, and foreground export.
 */
@androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])
class VideoEditorActivity : ComponentActivity() {

    companion object {
        private const val EXTRA_URIS = "editor_uris"
        private const val EXTRA_MIMES = "editor_mimes"
        private const val EXTRA_TITLES = "editor_titles"
        private const val EXTRA_AUTO_EDIT = "editor_auto_edit"

        /**
         * Launches the video editor with one or more video/photo [uris].
         * Grants read URI permission for every URI in the list via [ClipData] + [Intent.FLAG_GRANT_READ_URI_PERMISSION].
         */
        fun start(
            context: Context,
            uris: List<Uri>,
            mimes: List<String>,
            titles: List<String> = emptyList(),
            autoEdit: Boolean = false,
        ) {
            if (uris.isEmpty()) return
            val intent = Intent(context, VideoEditorActivity::class.java).apply {
                putStringArrayListExtra(EXTRA_URIS, ArrayList(uris.map { it.toString() }))
                putStringArrayListExtra(EXTRA_MIMES, ArrayList(mimes))
                putStringArrayListExtra(EXTRA_TITLES, ArrayList(titles))
                putExtra(EXTRA_AUTO_EDIT, autoEdit)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                val clipData = ClipData.newRawUri("editor_clips", uris.first())
                for (i in 1 until uris.size) {
                    clipData.addItem(ClipData.Item(uris[i]))
                }
                this.clipData = clipData
            }
            context.startActivity(intent)
        }
    }

    private enum class DockTab(val labelRes: Int, val icon: ImageVector) {
        EDIT(R.string.ed_tab_edit, Icons.Rounded.ContentCut),
        AUDIO(R.string.ed_tab_audio, Icons.Rounded.MusicNote),
        TEXT(R.string.ed_tab_text, Icons.Rounded.TextFields),
        FILTERS(R.string.ed_tab_filters, Icons.Rounded.Tune),
        CANVAS(R.string.ed_tab_canvas, Icons.Rounded.AspectRatio),
    }

    private val bgCanvas get() = StudioColors.canvas
    private val bgPanel get() = StudioColors.surface
    private val bgCard get() = StudioColors.control
    private val borderSubtle get() = StudioColors.border
    private val textPrimary get() = StudioColors.text
    private val textSecondary get() = StudioColors.muted

    private lateinit var draftStore: EditorDraftStore
    private lateinit var videoPlayer: ExoPlayer
    private lateinit var audioPlayer: ExoPlayer

    private var history by mutableStateOf(EditorHistory(EditorProject()))
    private val project: EditorProject get() = history.current
    private var dragStartProject: EditorProject? = null

    private var selectedClipId by mutableStateOf<String?>(null)
    private var selectedTextId by mutableStateOf<String?>(null)
    private var activeSheetTab by mutableStateOf<DockTab?>(null)
    private var playheadMs by mutableLongStateOf(0L)
    private var isPlaying by mutableStateOf(false)
    private var isLoadingClips by mutableStateOf(true)

    // Loaded URI tracking to avoid redundant ExoPlayer re-prepares
    private var loadedVideoUri: String? = null
    private var loadedAudioUri: String? = null

    // Modal sheets
    private var transitionEditIndex by mutableStateOf<Int?>(null)
    private var showAutoEditSheet by mutableStateOf(false)
    private var showExportSheet by mutableStateOf(false)
    private var showLibraryMusicSheet by mutableStateOf(false)
    private var showTextEditorDialog by mutableStateOf(false)

    // Auto Edit & audio analysis state
    private var analyzedTrackInfo by mutableStateOf<TrackInfo?>(null)
    private var analyzedSongParts by mutableStateOf<SongParts?>(null)
    private var isAnalyzingAudio by mutableStateOf(false)
    private var isRunningAutoEdit by mutableStateOf(false)
    private var autoEditPreset by mutableStateOf(AutoEditPreset.HYPE_BEAT_DROP)
    private var autoEditLength by mutableStateOf(AutoEditLength.SEC_30)
    private var libraryAudio by mutableStateOf<List<LocalMedia>>(emptyList())
    private var draftSaveJob: Job? = null

    private val pickClipsLauncher = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) {
            lifecycleScope.launch {
                val added = withContext(Dispatchers.IO) {
                    uris.mapNotNull { uri ->
                        runCatching {
                            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        probeClip(uri, contentResolver.getType(uri), null)
                    }
                }
                if (added.isNotEmpty()) {
                    commit(project.copy(clips = project.clips + added))
                    if (selectedClipId == null) selectedClipId = added.first().id
                }
            }
        }
    }

    private val pickAudioLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            runCatching {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val title = queryDisplayName(uri)?.substringBeforeLast('.') ?: "Music Track"
            attachMusicTrack(uri, title)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        draftStore = EditorDraftStore(filesDir)

        val renderers = DefaultRenderersFactory(this)
            .setEnableDecoderFallback(true)
        videoPlayer = ExoPlayer.Builder(this, renderers).build().apply {
            repeatMode = Player.REPEAT_MODE_OFF
        }
        audioPlayer = ExoPlayer.Builder(this, DefaultRenderersFactory(this).setEnableDecoderFallback(true)).build().apply {
            repeatMode = Player.REPEAT_MODE_ONE
        }

        val uris = intent.getStringArrayListExtra(EXTRA_URIS).orEmpty().map(Uri::parse)
        val mimes = intent.getStringArrayListExtra(EXTRA_MIMES).orEmpty()
        val titles = intent.getStringArrayListExtra(EXTRA_TITLES).orEmpty()
        val openAutoEdit = intent.getBooleanExtra(EXTRA_AUTO_EDIT, false)

        if (uris.isEmpty()) {
            finish()
            return
        }

        lifecycleScope.launch {
            val probed = withContext(Dispatchers.IO) {
                uris.mapIndexedNotNull { idx, uri ->
                    probeClip(uri, mimes.getOrNull(idx), titles.getOrNull(idx))
                }
            }
            val firstTitle = probed.firstOrNull()?.displayName?.substringBeforeLast('.')?.ifBlank { null } ?: "Klipzu Edit"
            val initialRatio = inferAspectRatio(probed.firstOrNull())
            val initial = EditorProject(
                title = firstTitle,
                clips = probed,
                aspectRatio = initialRatio,
            )
            history = EditorHistory(initial)
            selectedClipId = probed.firstOrNull()?.id
            isLoadingClips = false
            if (openAutoEdit) showAutoEditSheet = true
        }

        setContent {
            KlipzuTheme(mode = ThemeMode.DARK, dynamic = false) {
                BackHandler(enabled = isPlaying) {
                    pausePlayback()
                }
                EditorScreen()
            }
        }
    }

    override fun onStop() {
        super.onStop()
        pausePlayback()
    }

    override fun onDestroy() {
        draftSaveJob?.cancel()
        if (::videoPlayer.isInitialized) videoPlayer.release()
        if (::audioPlayer.isInitialized) audioPlayer.release()
        super.onDestroy()
    }

    private fun commit(next: EditorProject) {
        dragStartProject = null
        val stamped = next.copy(updatedAtMs = System.currentTimeMillis())
        history = history.push(stamped)
        val total = stamped.totalDurationMs
        if (playheadMs > total) playheadMs = total
        if (selectedClipId != null && stamped.clips.none { it.id == selectedClipId }) {
            selectedClipId = stamped.clips.firstOrNull()?.id
        }
        scheduleDraftSave(stamped)
    }

    /** Live preview update during slider drag without spamming the Undo stack. */
    private fun previewDrag(next: EditorProject) {
        if (dragStartProject == null) dragStartProject = project
        history = history.copy(current = next)
        val total = next.totalDurationMs
        if (playheadMs > total) playheadMs = total
    }

    /** Commits exactly one Undo entry when a slider drag finishes. */
    private fun finishDragCommit() {
        val start = dragStartProject ?: return
        dragStartProject = null
        val end = project
        if (end != start) {
            val stamped = end.copy(updatedAtMs = System.currentTimeMillis())
            history = history.copy(current = start).push(stamped)
            scheduleDraftSave(stamped)
        }
    }

    private fun scheduleDraftSave(proj: EditorProject) {
        draftSaveJob?.cancel()
        draftSaveJob = lifecycleScope.launch(Dispatchers.IO) {
            delay(500)
            runCatching { draftStore.save(proj) }
        }
    }

    private fun attachMusicTrack(uri: Uri, title: String) {
        val track = AudioTrack(uri = uri.toString(), title = title)
        commit(project.copy(audioTrack = track))
        analyzedTrackInfo = null
        analyzedSongParts = null
        isAnalyzingAudio = true

        lifecycleScope.launch(Dispatchers.IO) {
            val info = runCatching {
                TrackReader.analyze(applicationContext, uri, cancelled = { false }, onSoFar = {})
            }.getOrNull()
            val parts = info?.let { SongParts.of(it) }
            val grid = info?.let { AutoEditEngine.extractBeatGrid(it, parts!!) }
            withContext(Dispatchers.Main) {
                isAnalyzingAudio = false
                analyzedTrackInfo = info
                analyzedSongParts = parts
                val currentTrack = project.audioTrack
                if (grid != null && currentTrack != null && currentTrack.uri == uri.toString()) {
                    val updated = currentTrack.copy(
                        bpm = grid.bpm,
                        beatMs = grid.firstBeatMs,
                        dropMs = grid.dropMs,
                        beatsMs = grid.beatsMs,
                    )
                    commit(project.copy(audioTrack = updated))
                }
            }
        }
    }

    private fun runAutoEdit() {
        val track = project.audioTrack
        if (project.clips.isEmpty()) return
        isRunningAutoEdit = true
        pausePlayback()

        lifecycleScope.launch {
            val result = withContext(Dispatchers.Default) {
                val info = analyzedTrackInfo ?: TrackInfo(
                    bpm = track?.bpm?.takeIf { it > 0f } ?: 120f,
                    beatMs = track?.beatMs ?: 0f,
                    peaks = ByteArray(60 * TrackInfo.PEAKS_PER_SECOND) { 120.toByte() },
                    bass = ByteArray(60 * TrackInfo.PEAKS_PER_SECOND) { 100.toByte() },
                )
                val parts = analyzedSongParts ?: SongParts.of(info)

                val sourceClips = project.clips
                val singleLong = sourceClips.size == 1 && !sourceClips.first().isPhoto
                val slices = if (singleLong) {
                    val c = sourceClips.first()
                    ClipHighlightAnalyzer.analyzeLongVideo(
                        context = applicationContext,
                        uri = Uri.parse(c.uri),
                        durationMs = c.sourceDurationMs,
                        sliceCount = (autoEditLength.seconds / 2).coerceIn(6, 20),
                        targetSliceMs = 2_500L,
                    )
                } else {
                    emptyList()
                }
                val highlights = if (!singleLong) {
                    sourceClips.filter { !it.isPhoto }.associate { clip ->
                        clip.id to ClipHighlightAnalyzer.analyzeClip(
                            context = applicationContext,
                            uri = Uri.parse(clip.uri),
                            durationMs = clip.sourceDurationMs,
                            targetWindowMs = 3_000L,
                        )
                    }
                } else {
                    emptyMap()
                }

                AutoEditEngine.build(
                    baseProject = project,
                    sourceClips = sourceClips,
                    audioUri = track?.uri.orEmpty(),
                    audioTitle = track?.title ?: "Beat Grid",
                    trackInfo = info,
                    songParts = parts,
                    preset = autoEditPreset,
                    length = autoEditLength,
                    highlightsByClipId = highlights,
                    singleVideoSlices = slices,
                ).let { built ->
                    if (track == null) built.copy(audioTrack = null) else built
                }
            }
            commit(result)
            playheadMs = 0L
            selectedClipId = result.clips.firstOrNull()?.id
            isRunningAutoEdit = false
            showAutoEditSheet = false
        }
    }

    private fun probeClip(uri: Uri, mimeHint: String?, titleHint: String?): EditorClip? {
        val resolvedMime = mimeHint?.takeIf { it.isNotBlank() } ?: runCatching { contentResolver.getType(uri) }.getOrNull().orEmpty()
        val name = titleHint?.takeIf { it.isNotBlank() } ?: queryDisplayName(uri) ?: "Clip"
        val isPhoto = resolvedMime.startsWith("image/") ||
            name.substringAfterLast('.', "").lowercase() in setOf("jpg", "jpeg", "png", "webp", "heic", "heif")

        if (isPhoto) {
            return EditorClip(
                uri = uri.toString(),
                displayName = name,
                isPhoto = true,
                sourceDurationMs = EditorClip.DEFAULT_PHOTO_MS,
                trimStartMs = 0L,
                trimEndMs = EditorClip.DEFAULT_PHOTO_MS,
                hasAudio = false,
            )
        }

        val retriever = MediaMetadataRetriever()
        var durMs = 5_000L
        var w = 0
        var h = 0
        var hasAudio = true
        runCatching {
            retriever.setDataSource(this, uri)
            durMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.coerceAtLeast(EditorClip.MIN_CLIP_MS) ?: 5_000L
            val rawW = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val rawH = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rot = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (rot == 90 || rot == 270) {
                w = rawH; h = rawW
            } else {
                w = rawW; h = rawH
            }
            hasAudio = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) != null
        }
        runCatching { retriever.release() }

        return EditorClip(
            uri = uri.toString(),
            displayName = name,
            isPhoto = false,
            sourceDurationMs = durMs,
            trimStartMs = 0L,
            trimEndMs = durMs,
            hasAudio = hasAudio,
            width = w,
            height = h,
        )
    }

    private fun inferAspectRatio(clip: EditorClip?): AspectRatio {
        if (clip == null || clip.width <= 0 || clip.height <= 0) return AspectRatio.PORTRAIT_9_16
        val ratio = clip.width.toFloat() / clip.height.toFloat()
        return when {
            ratio > 1.25f -> AspectRatio.LANDSCAPE_16_9
            ratio < 0.72f -> AspectRatio.PORTRAIT_9_16
            ratio < 0.92f -> AspectRatio.FEED_4_5
            else -> AspectRatio.SQUARE_1_1
        }
    }

    private fun queryDisplayName(uri: Uri): String? = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    private fun pausePlayback() {
        isPlaying = false
        if (::videoPlayer.isInitialized) videoPlayer.pause()
        if (::audioPlayer.isInitialized) audioPlayer.pause()
    }

    private fun syncPlayersToPlayhead(seekNow: Boolean) {
        val hit = EditorTimeline.clipAtPlayhead(project.clips, playheadMs)
        if (hit == null) {
            videoPlayer.pause()
            audioPlayer.pause()
            return
        }
        val (clipIndex, localTimelineMs) = hit
        val clip = project.clips[clipIndex]

        if (clip.isPhoto) {
            if (videoPlayer.isPlaying) videoPlayer.pause()
        } else {
            val targetSrcPos = (clip.trimStartMs + (localTimelineMs * clip.clampedSpeed).roundToLong())
                .coerceIn(clip.trimStartMs, clip.trimEndMs)
            if (loadedVideoUri != clip.uri) {
                loadedVideoUri = clip.uri
                videoPlayer.setMediaItem(MediaItem.fromUri(Uri.parse(clip.uri)))
                videoPlayer.prepare()
                videoPlayer.seekTo(targetSrcPos)
            } else if (seekNow || abs(videoPlayer.currentPosition - targetSrcPos) > 220L) {
                videoPlayer.seekTo(targetSrcPos)
            }
            videoPlayer.playbackParameters = PlaybackParameters(clip.clampedSpeed)
            videoPlayer.volume = if (clip.muted) 0f else clip.volume.coerceIn(0f, 1f)
            if (isPlaying && !videoPlayer.isPlaying) videoPlayer.play()
            if (!isPlaying && videoPlayer.isPlaying) videoPlayer.pause()
        }

        val bgm = project.audioTrack
        if (bgm != null && bgm.uri.isNotBlank()) {
            val targetBgmPos = (bgm.startOffsetMs + playheadMs).coerceAtLeast(0L)
            if (loadedAudioUri != bgm.uri) {
                loadedAudioUri = bgm.uri
                audioPlayer.setMediaItem(MediaItem.fromUri(Uri.parse(bgm.uri)))
                audioPlayer.prepare()
                audioPlayer.seekTo(targetBgmPos)
            } else if (seekNow || abs(audioPlayer.currentPosition - targetBgmPos) > 260L) {
                audioPlayer.seekTo(targetBgmPos)
            }
            audioPlayer.volume = bgm.volume.coerceIn(0f, 1f)
            if (isPlaying && !audioPlayer.isPlaying) audioPlayer.play()
            if (!isPlaying && audioPlayer.isPlaying) audioPlayer.pause()
        } else {
            if (audioPlayer.isPlaying) audioPlayer.pause()
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun EditorScreen() {
        val exportState by EditorExportService.state.collectAsState()

        // Smooth 30Hz timeline clock when playing (handles video clips, photo Ken Burns, and bgm sync)
        LaunchedEffect(isPlaying, project.clips, project.audioTrack) {
            if (!isPlaying) {
                syncPlayersToPlayhead(seekNow = false)
                return@LaunchedEffect
            }
            syncPlayersToPlayhead(seekNow = true)
            var lastTick = System.nanoTime()
            while (isActive && isPlaying) {
                delay(33L)
                val now = System.nanoTime()
                val deltaMs = ((now - lastTick) / 1_000_000L).coerceIn(1L, 100L)
                lastTick = now
                val total = project.totalDurationMs
                if (total <= 0L) {
                    pausePlayback()
                    break
                }
                val nextPos = playheadMs + deltaMs
                if (nextPos >= total) {
                    playheadMs = 0L
                    pausePlayback()
                    syncPlayersToPlayhead(seekNow = true)
                    break
                }
                playheadMs = nextPos
                syncPlayersToPlayhead(seekNow = false)
            }
        }

        Surface(
            modifier = Modifier
                .fillMaxSize()
                .background(bgCanvas)
                .safeDrawingPadding(),
            color = bgCanvas,
        ) {
            if (isLoadingClips) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = Brand.Lime)
                        Spacer(Modifier.height(12.dp))
                        Text(stringResource(R.string.ed_loading_clips), color = textSecondary)
                    }
                }
            } else {
                Column(modifier = Modifier.fillMaxSize()) {
                    TopActionBar()

                    // Preview Stage (spacious — no permanent 152dp peephole below!)
                    PreviewStage(
                        playheadProvider = { playheadMs },
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    )

                    // Playback bar
                    PlaybackTransportBar(playheadProvider = { playheadMs })

                    // Multi-clip timeline + audio beat strip + text pills
                    TimelineSection(playheadProvider = { playheadMs })

                    // Bottom Tool Dock (opens spacious ModalBottomSheet per tool)
                    BottomToolDock()
                }
            }
        }

        // Active Tool ModalBottomSheet (45-75% breathable workspace)
        activeSheetTab?.let { tab ->
            ModalBottomSheet(
                onDismissRequest = { activeSheetTab = null },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false),
                containerColor = bgPanel,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .padding(bottom = 24.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        text = stringResource(tab.labelRes),
                        style = MaterialTheme.typography.titleMedium,
                        color = textPrimary,
                    )
                    Spacer(Modifier.height(12.dp))
                    when (tab) {
                        DockTab.EDIT -> EditToolControls()
                        DockTab.AUDIO -> AudioToolControls()
                        DockTab.TEXT -> TextToolControls()
                        DockTab.FILTERS -> FiltersToolControls()
                        DockTab.CANVAS -> CanvasToolControls()
                    }
                }
            }
        }

        // Transition Picker Sheet
        transitionEditIndex?.let { idx ->
            if (idx in 0 until project.clips.lastIndex) {
                TransitionPickerSheet(
                    clipIndex = idx,
                    onDismiss = { transitionEditIndex = null },
                )
            }
        }

        // Auto Edit Preset Sheet
        if (showAutoEditSheet) {
            AutoEditSheet(onDismiss = { showAutoEditSheet = false })
        }

        // Export Modal Sheet
        if (showExportSheet) {
            ExportSheet(
                exportState = exportState,
                onDismiss = {
                    if (exportState !is EditorExportService.ExportState.Running) {
                        EditorExportService.reset()
                    }
                    showExportSheet = false
                },
            )
        }

        // Klipzu Library Music Picker Sheet
        if (showLibraryMusicSheet) {
            LibraryMusicSheet(onDismiss = { showLibraryMusicSheet = false })
        }

        // Text Overlay Editor Sheet
        if (showTextEditorDialog) {
            TextOverlayEditorSheet(
                existing = project.textOverlays.firstOrNull { it.id == selectedTextId },
                onDismiss = { showTextEditorDialog = false },
            )
        }
    }

    @Composable
    private fun TopActionBar() {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { finish() }) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.back), tint = textPrimary)
            }

            IconButton(
                onClick = {
                    if (history.canUndo) {
                        pausePlayback()
                        history = history.undo()
                        syncPlayersToPlayhead(seekNow = true)
                    }
                },
                enabled = history.canUndo,
            ) {
                Icon(
                    Icons.AutoMirrored.Rounded.Undo,
                    contentDescription = stringResource(R.string.ed_undo),
                    tint = if (history.canUndo) textPrimary else textSecondary.copy(alpha = 0.35f),
                )
            }

            IconButton(
                onClick = {
                    if (history.canRedo) {
                        pausePlayback()
                        history = history.redo()
                        syncPlayersToPlayhead(seekNow = true)
                    }
                },
                enabled = history.canRedo,
            ) {
                Icon(
                    Icons.AutoMirrored.Rounded.Redo,
                    contentDescription = stringResource(R.string.ed_redo),
                    tint = if (history.canRedo) textPrimary else textSecondary.copy(alpha = 0.35f),
                )
            }

            // Aspect ratio quick-cycle chip (>= 48dp touch height)
            Surface(
                onClick = {
                    val ratios = AspectRatio.entries
                    val next = ratios[(ratios.indexOf(project.aspectRatio) + 1) % ratios.size]
                    commit(project.copy(aspectRatio = next))
                },
                shape = RoundedCornerShape(10.dp),
                color = bgCard,
                border = BorderStroke(1.dp, borderSubtle),
                modifier = Modifier.heightIn(min = 40.dp),
            ) {
                Box(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
                    Text(
                        text = project.aspectRatio.label,
                        color = textPrimary,
                        style = MaterialTheme.typography.labelMedium.tabular(),
                    )
                }
            }

            Spacer(Modifier.weight(1f))

            // Auto Edit button
            Surface(
                onClick = { showAutoEditSheet = true },
                shape = RoundedCornerShape(20.dp),
                color = Brand.Mint.copy(alpha = 0.16f),
                border = BorderStroke(1.dp, Brand.Mint.copy(alpha = 0.65f)),
                modifier = Modifier.heightIn(min = 40.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = Brand.Mint, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.ed_auto_edit), color = Brand.Mint, style = MaterialTheme.typography.labelLarge)
                }
            }

            Spacer(Modifier.width(8.dp))

            // Export CTA
            Button(
                onClick = {
                    pausePlayback()
                    showExportSheet = true
                },
                enabled = project.clips.isNotEmpty(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Brand.Lime,
                    contentColor = Brand.Ink,
                ),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.heightIn(min = 42.dp),
            ) {
                Text(stringResource(R.string.ed_export), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.ExtraBold)
            }
        }
    }

    @Composable
    private fun PreviewStage(playheadProvider: () -> Long, modifier: Modifier = Modifier) {
        val clips = project.clips
        val activeClipIndex by remember(clips) {
            derivedStateOf { EditorTimeline.clipAtPlayhead(clips, playheadProvider())?.first }
        }
        val activeClip = activeClipIndex?.let { clips.getOrNull(it) }
        val activeClipStartMs = remember(clips, activeClipIndex) {
            activeClipIndex?.let { EditorTimeline.clipTimelineStartMs(clips, it) } ?: 0L
        }
        val colorFilter = remember(project.colorGrade) { buildPreviewColorFilter(project.colorGrade) }

        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxHeight()
                    .aspectRatio(project.aspectRatio.aspectFloat, matchHeightConstraintsFirst = true)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.Black)
                    .border(1.dp, borderSubtle, RoundedCornerShape(14.dp)),
            ) {
                val boxW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
                val boxH = constraints.maxHeight.toFloat().coerceAtLeast(1f)

                if (activeClip == null) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(stringResource(R.string.ed_add_clip_hint), color = textSecondary, style = MaterialTheme.typography.bodyMedium)
                    }
                } else if (activeClip.isPhoto) {
                    // Direct Compose photo rendering + draw-phase Ken Burns scale (zero 30Hz recomposition!)
                    val effDur = activeClip.effectiveDurationMs.coerceAtLeast(1L).toFloat()
                    val contentScale = if (project.canvasFit == CanvasFit.CROP_FILL) ContentScale.Crop else ContentScale.Fit

                    if (project.canvasFit == CanvasFit.FIT_BLUR) {
                        AsyncImage(
                            model = Uri.parse(activeClip.uri),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            colorFilter = colorFilter,
                            modifier = Modifier
                                .fillMaxSize()
                                .blur(22.dp)
                                .graphicsLayer {
                                    scaleX = 1.1f
                                    scaleY = 1.1f
                                },
                        )
                    }
                    AsyncImage(
                        model = Uri.parse(activeClip.uri),
                        contentDescription = activeClip.displayName,
                        contentScale = contentScale,
                        colorFilter = colorFilter,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                val local = (playheadProvider() - activeClipStartMs).coerceIn(0L, activeClip.effectiveDurationMs)
                                val kb = 1f + 0.14f * (local / effDur).coerceIn(0f, 1f)
                                scaleX = kb
                                scaleY = kb
                            },
                    )
                } else {
                    // Video preview via Media3 ExoPlayer with software fallback
                    val resizeMode = if (project.canvasFit == CanvasFit.CROP_FILL) {
                        AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    } else {
                        AspectRatioFrameLayout.RESIZE_MODE_FIT
                    }
                    AndroidView(
                        factory = { ctx ->
                            PlayerView(ctx).apply {
                                useController = false
                                player = videoPlayer
                                layoutParams = ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                )
                            }
                        },
                        update = { view ->
                            view.resizeMode = resizeMode
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                    // Subtle live tint preview overlay for video clips matching color preset
                    if (!project.colorGrade.isIdentity) {
                        val tintColor = previewTintForGrade(project.colorGrade)
                        if (tintColor != Color.Transparent) {
                            Box(Modifier.fillMaxSize().background(tintColor))
                        }
                    }
                }

                // Live timed text overlays — read playheadMs inside graphicsLayer (zero 30Hz parent recomposition)
                for (ov in project.textOverlays) {
                    if (ov.text.isBlank()) continue
                    val parsedColor = remember(ov.colorHex) {
                        runCatching { Color(android.graphics.Color.parseColor(ov.colorHex)) }.getOrDefault(Color.White)
                    }
                    val visible by remember(ov) {
                        derivedStateOf { playheadProvider() in ov.startMs..ov.endMs }
                    }
                    if (!visible) continue
                    Box(
                        modifier = Modifier
                            .offset {
                                IntOffset(
                                    x = ((ov.normalizedX - 0.5f) * boxW).roundToInt(),
                                    y = ((ov.normalizedY - 0.5f) * boxH).roundToInt(),
                                )
                            }
                            .align(Alignment.Center)
                            .graphicsLayer {
                                val t = playheadProvider()
                                alpha = if (ov.animation == TextAnimation.FADE) {
                                    minOf(1f, (t - ov.startMs) / 200f, (ov.endMs - t) / 200f).coerceIn(0f, 1f)
                                } else 1f
                                val sc = if (ov.animation == TextAnimation.POP) {
                                    val elapsed = (t - ov.startMs).coerceIn(0L, 180L)
                                    0.75f + 0.25f * (elapsed / 180f)
                                } else 1f
                                scaleX = sc
                                scaleY = sc
                            }
                            .then(
                                if (ov.bgPill) {
                                    Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Color(0xB00A0D12))
                                        .padding(horizontal = 12.dp, vertical = 6.dp)
                                } else {
                                    Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                },
                            )
                            .clickable {
                                selectedTextId = ov.id
                                showTextEditorDialog = true
                            },
                    ) {
                        Text(
                            text = ov.text,
                            color = parsedColor,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 18.sp,
                            textAlign = TextAlign.Center,
                            style = if (ov.shadow) {
                                TextStyle(shadow = Shadow(Color.Black.copy(alpha = 0.85f), Offset(0f, 2f), 6f))
                            } else {
                                TextStyle.Default
                            },
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun PlayheadTimecode(playheadProvider: () -> Long, totalMs: Long) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = formatTimeMs(playheadProvider()),
                color = Brand.Lime,
                style = MaterialTheme.typography.labelLarge.tabular(),
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = " / ${formatTimeMs(totalMs)}",
                color = textSecondary,
                style = MaterialTheme.typography.labelMedium.tabular(),
            )
        }
    }

    @Composable
    private fun PlaybackTransportBar(playheadProvider: () -> Long) {
        val total = project.totalDurationMs
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PlayheadTimecode(playheadProvider = playheadProvider, totalMs = total)
            Spacer(Modifier.weight(1f))
            IconButton(
                onClick = {
                    if (isPlaying) {
                        pausePlayback()
                    } else {
                        if (playheadMs >= project.totalDurationMs) playheadMs = 0L
                        isPlaying = true
                    }
                },
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(bgCard),
            ) {
                Icon(
                    imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = stringResource(if (isPlaying) R.string.pause else R.string.music_play),
                    tint = textPrimary,
                )
            }
            Spacer(Modifier.weight(1f))
            Text(
                text = if (project.clips.size == 1) stringResource(R.string.ed_clip_one) else stringResource(R.string.ed_clips_n, project.clips.size),
                color = textSecondary,
                style = MaterialTheme.typography.labelSmall.tabular(),
            )
        }
    }

    @Composable
    private fun PlayheadScrubber(playheadProvider: () -> Long, totalMs: Long) {
        val total = totalMs.coerceAtLeast(1L)
        Slider(
            value = (playheadProvider().toFloat() / total.toFloat()).coerceIn(0f, 1f),
            onValueChange = { frac ->
                if (isPlaying) pausePlayback()
                playheadMs = (frac * total).roundToLong()
                syncPlayersToPlayhead(seekNow = true)
            },
            colors = SliderDefaults.colors(
                thumbColor = Brand.Lime,
                activeTrackColor = Brand.Lime,
                inactiveTrackColor = borderSubtle,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(32.dp)
                .padding(horizontal = 12.dp),
        )
    }

    @Composable
    private fun TimelineSection(playheadProvider: () -> Long) {
        val context = LocalContext.current
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(bgPanel)
                .padding(top = 4.dp, bottom = 8.dp),
        ) {
            PlayheadScrubber(playheadProvider = playheadProvider, totalMs = project.totalDurationMs)

            // Horizontal clip track with transition badges between clips
            LazyRow(
                contentPadding = PaddingValues(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(78.dp),
            ) {
                itemsIndexed(project.clips, key = { _, c -> c.id }, contentType = { _, _ -> "clip" }) { idx, clip ->
                    val selected = clip.id == selectedClipId
                    val widthDp = ((clip.effectiveDurationMs / 1000f) * 28f).coerceIn(76f, 160f).dp
                    val clipThumbReq = remember(context, clip.uri) {
                        ImageRequest.Builder(context).data(Uri.parse(clip.uri)).size(240, 240).build()
                    }
                    Box(
                        modifier = Modifier
                            .width(widthDp)
                            .height(64.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(bgCard)
                            .border(
                                width = if (selected) 2.dp else 1.dp,
                                color = if (selected) Brand.Lime else borderSubtle,
                                shape = RoundedCornerShape(10.dp),
                            )
                            .clickable {
                                selectedClipId = clip.id
                                playheadMs = project.clipTimelineStartMs(idx)
                                syncPlayersToPlayhead(seekNow = true)
                            },
                    ) {
                        AsyncImage(
                            model = clipThumbReq,
                            contentDescription = clip.displayName,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer { alpha = 0.55f },
                        )
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(6.dp),
                            verticalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = clip.displayName.ifBlank { "Clip ${idx + 1}" },
                                color = Color.White,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = "%.1fs".format(Locale.US, clip.effectiveDurationMs / 1000f),
                                    color = Brand.Lime,
                                    style = MaterialTheme.typography.labelSmall.tabular(),
                                    fontWeight = FontWeight.Bold,
                                )
                                if (abs(clip.clampedSpeed - 1f) > 0.05f) {
                                    Text(
                                        text = "${clip.clampedSpeed}x",
                                        color = Brand.Mint,
                                        style = MaterialTheme.typography.labelSmall.tabular(),
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                                if (clip.isPhoto) {
                                    Text("IMG", color = textSecondary, fontSize = 9.sp)
                                }
                            }
                        }
                    }

                    // Tappable transition badge between clip idx and clip idx + 1 (48dp touch zone, crisp vector icon)
                    if (idx < project.clips.lastIndex) {
                        val hasTrans = clip.transition != ClipTransition.NONE
                        Box(
                            modifier = Modifier
                                .sizeIn(minWidth = 36.dp, minHeight = 48.dp)
                                .clickable { transitionEditIndex = idx },
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (hasTrans) Brand.Mint.copy(alpha = 0.22f) else bgCard)
                                    .border(1.dp, if (hasTrans) Brand.Mint else borderSubtle, RoundedCornerShape(8.dp)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = if (hasTrans) Icons.Rounded.AutoAwesome else Icons.Rounded.Add,
                                    contentDescription = stringResource(R.string.ed_transition_badge),
                                    tint = if (hasTrans) Brand.Mint else textSecondary,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }

                // Add clip button at end of track
                item(key = "add_clip_end", contentType = "add") {
                    Spacer(Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .size(52.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(bgCard)
                            .border(1.dp, borderSubtle, RoundedCornerShape(10.dp))
                            .clickable { pickClipsLauncher.launch(arrayOf("video/*", "image/*")) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = stringResource(R.string.ed_add_clips), tint = Brand.Lime)
                    }
                }
            }

            // Audio track strip with beat-marker ticks
            project.audioTrack?.let { bgm ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                        .height(32.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF102422))
                        .border(1.dp, Brand.Mint.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                        .clickable { activeSheetTab = DockTab.AUDIO },
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val dur = project.totalDurationMs.coerceAtLeast(1L).toFloat()
                        for (beat in bgm.beatsMs) {
                            if (beat in 0L..project.totalDurationMs) {
                                val x = (beat / dur) * size.width
                                val isDrop = bgm.dropMs > 0L && abs(beat - bgm.dropMs) <= 40L
                                drawLine(
                                    color = if (isDrop) Brand.Lime else Brand.Mint.copy(alpha = 0.45f),
                                    start = Offset(x, if (isDrop) 0f else size.height * 0.3f),
                                    end = Offset(x, size.height),
                                    strokeWidth = if (isDrop) 3.5f else 1.5f,
                                )
                            }
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = Brand.Mint, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = buildString {
                                append(bgm.title.ifBlank { getString(R.string.ed_bg_music) })
                                if (bgm.bpm > 0f) append(" · ${bgm.bpm.roundToInt()} BPM")
                            },
                            color = textPrimary,
                            style = MaterialTheme.typography.labelSmall.tabular(),
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            // Timed text overlay pills strip
            if (project.textOverlays.isNotEmpty()) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(top = 4.dp),
                ) {
                    items(project.textOverlays, key = { it.id }, contentType = { "text_pill" }) { ov ->
                        Surface(
                            onClick = {
                                selectedTextId = ov.id
                                playheadMs = ov.startMs
                                showTextEditorDialog = true
                            },
                            shape = RoundedCornerShape(8.dp),
                            color = Color(0xFF231C33),
                            border = BorderStroke(1.dp, Color(0xFF7B61FF)),
                        ) {
                            Text(
                                text = "T ${ov.text.take(18)} (${formatTimeMs(ov.startMs)})",
                                color = Color.White,
                                style = MaterialTheme.typography.labelSmall.tabular(),
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun EditToolControls() {
        val clipIdx = project.clips.indexOfFirst { it.id == selectedClipId }.takeIf { it >= 0 } ?: 0
        val clip = project.clips.getOrNull(clipIdx)

        // Quick action strip: Split, Reorder Left/Right, Duplicate, Mute, Delete, Add Clips
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SmallToolChip(stringResource(R.string.ed_split), Icons.Rounded.ContentCut) {
                commit(EditorTimeline.splitAtPlayhead(project, playheadMs))
            }
            if (clip != null) {
                SmallToolChip(stringResource(R.string.ed_move_left), Icons.Rounded.ChevronLeft, enabled = clipIdx > 0) {
                    commit(EditorTimeline.reorder(project, clipIdx, clipIdx - 1))
                }
                SmallToolChip(stringResource(R.string.ed_move_right), Icons.Rounded.ChevronRight, enabled = clipIdx < project.clips.lastIndex) {
                    commit(EditorTimeline.reorder(project, clipIdx, clipIdx + 1))
                }
                SmallToolChip(stringResource(R.string.ed_duplicate), Icons.Rounded.ContentCopy) {
                    commit(EditorTimeline.duplicate(project, clip.id))
                }
                if (!clip.isPhoto) {
                    SmallToolChip(
                        stringResource(if (clip.muted) R.string.ed_unmute else R.string.ed_mute),
                        if (clip.muted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                    ) {
                        val updated = project.clips.map { if (it.id == clip.id) it.copy(muted = !it.muted) else it }
                        commit(project.copy(clips = updated))
                    }
                }
                SmallToolChip(stringResource(R.string.delete), Icons.Rounded.Delete, enabled = project.clips.size > 1) {
                    commit(EditorTimeline.delete(project, clip.id))
                }
            }
            SmallToolChip(stringResource(R.string.ed_add_clips), Icons.Rounded.Add) {
                pickClipsLauncher.launch(arrayOf("video/*", "image/*"))
            }
        }

        if (clip != null) {
            Spacer(Modifier.height(12.dp))
            // Trim slider (undo committed on finger release only!)
            if (clip.isPhoto) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.ed_photo_duration, "%.1f".format(Locale.US, clip.effectiveDurationMs / 1000f)),
                        color = textSecondary,
                        style = MaterialTheme.typography.labelMedium.tabular(),
                    )
                    Spacer(Modifier.width(8.dp))
                    Slider(
                        value = (clip.trimEndMs / 1000f).coerceIn(0.5f, 10f),
                        onValueChange = { sec ->
                            previewDrag(EditorTimeline.trim(project, clip.id, 0L, (sec * 1000f).roundToLong()))
                        },
                        onValueChangeFinished = ::finishDragCommit,
                        valueRange = 0.5f..10f,
                        colors = SliderDefaults.colors(thumbColor = Brand.Lime, activeTrackColor = Brand.Lime),
                        modifier = Modifier.weight(1f),
                    )
                }
            } else {
                val maxDur = clip.sourceDurationMs.coerceAtLeast(EditorClip.MIN_CLIP_MS).toFloat()
                Text(
                    stringResource(R.string.ed_trim_range, formatTimeMs(clip.trimStartMs), formatTimeMs(clip.trimEndMs)),
                    color = textSecondary,
                    style = MaterialTheme.typography.labelMedium.tabular(),
                )
                RangeSlider(
                    value = (clip.trimStartMs / maxDur).coerceIn(0f, 1f)..(clip.trimEndMs / maxDur).coerceIn(0f, 1f),
                    onValueChange = { range ->
                        val s = (range.start * maxDur).roundToLong()
                        val e = (range.endInclusive * maxDur).roundToLong()
                        previewDrag(EditorTimeline.trim(project, clip.id, s, e))
                    },
                    onValueChangeFinished = ::finishDragCommit,
                    colors = SliderDefaults.colors(thumbColor = Brand.Lime, activeTrackColor = Brand.Lime),
                    modifier = Modifier.fillMaxWidth(),
                )

                Spacer(Modifier.height(8.dp))
                // Speed selector chips
                val speeds = listOf(0.25f, 0.5f, 1.0f, 1.5f, 2.0f, 4.0f)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.Speed, contentDescription = null, tint = textSecondary, modifier = Modifier.size(18.dp))
                    for (spd in speeds) {
                        val active = abs(clip.clampedSpeed - spd) < 0.05f
                        FilterChip(
                            selected = active,
                            onClick = {
                                val updated = project.clips.map { if (it.id == clip.id) it.copy(speed = spd) else it }
                                commit(project.copy(clips = updated))
                            },
                            label = { Text("${spd}x", style = MaterialTheme.typography.labelMedium.tabular()) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Brand.Lime.copy(alpha = 0.22f),
                                selectedLabelColor = Brand.Lime,
                            ),
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun AudioToolControls() {
        val bgm = project.audioTrack
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SmallToolChip(stringResource(R.string.ed_library_music), Icons.Rounded.LibraryMusic) {
                showLibraryMusicSheet = true
                lifecycleScope.launch {
                    libraryAudio = MediaRepo.scan(applicationContext, setOf(LocalMedia.Kind.AUDIO), klipzuOnly = false)
                }
            }
            SmallToolChip(stringResource(R.string.ed_device_file), Icons.Rounded.MusicNote) {
                pickAudioLauncher.launch(arrayOf("audio/*"))
            }
            if (bgm != null) {
                SmallToolChip(stringResource(R.string.remove), Icons.Rounded.Delete) {
                    commit(project.copy(audioTrack = null))
                    analyzedTrackInfo = null
                    analyzedSongParts = null
                }
            }
        }

        if (isAnalyzingAudio) {
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Brand.Mint)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.ed_analyzing_bpm), color = Brand.Mint, style = MaterialTheme.typography.bodySmall)
            }
        }

        if (bgm != null) {
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.ed_music_vol, (bgm.volume * 100).roundToInt()),
                    color = textSecondary,
                    style = MaterialTheme.typography.labelMedium.tabular(),
                    modifier = Modifier.width(108.dp),
                )
                Slider(
                    value = bgm.volume,
                    onValueChange = { v -> previewDrag(project.copy(audioTrack = bgm.copy(volume = v))) },
                    onValueChangeFinished = ::finishDragCommit,
                    valueRange = 0f..1.5f,
                    colors = SliderDefaults.colors(thumbColor = Brand.Mint, activeTrackColor = Brand.Mint),
                    modifier = Modifier.weight(1f),
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.ed_offset, formatTimeMs(bgm.startOffsetMs)),
                    color = textSecondary,
                    style = MaterialTheme.typography.labelMedium.tabular(),
                    modifier = Modifier.width(108.dp),
                )
                Slider(
                    value = (bgm.startOffsetMs / 1000f).coerceIn(0f, 180f),
                    onValueChange = { sec -> previewDrag(project.copy(audioTrack = bgm.copy(startOffsetMs = (sec * 1000f).roundToLong()))) },
                    onValueChangeFinished = ::finishDragCommit,
                    valueRange = 0f..180f,
                    colors = SliderDefaults.colors(thumbColor = Brand.Mint, activeTrackColor = Brand.Mint),
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                FilterChip(
                    selected = bgm.fadeInMs > 0L,
                    onClick = { commit(project.copy(audioTrack = bgm.copy(fadeInMs = if (bgm.fadeInMs > 0L) 0L else 400L))) },
                    label = { Text(stringResource(R.string.ed_fade_in)) },
                )
                FilterChip(
                    selected = bgm.fadeOutMs > 0L,
                    onClick = { commit(project.copy(audioTrack = bgm.copy(fadeOutMs = if (bgm.fadeOutMs > 0L) 0L else 700L))) },
                    label = { Text(stringResource(R.string.ed_fade_out)) },
                )
            }
        } else {
            Spacer(Modifier.height(12.dp))
            Text(stringResource(R.string.ed_audio_empty), color = textSecondary, style = MaterialTheme.typography.bodySmall)
        }
    }

    @Composable
    private fun TextToolControls() {
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SmallToolChip(stringResource(R.string.ed_add_text), Icons.Rounded.Add) {
                selectedTextId = null
                activeSheetTab = null
                showTextEditorDialog = true
            }
            val selected = project.textOverlays.firstOrNull { it.id == selectedTextId }
            if (selected != null) {
                SmallToolChip(stringResource(R.string.ed_edit_text), Icons.Rounded.TextFields) {
                    activeSheetTab = null
                    showTextEditorDialog = true
                }
                SmallToolChip(stringResource(R.string.delete), Icons.Rounded.Delete) {
                    commit(project.copy(textOverlays = project.textOverlays.filterNot { it.id == selected.id }))
                    selectedTextId = null
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            stringResource(if (project.textOverlays.isEmpty()) R.string.ed_text_empty else R.string.ed_text_hint),
            color = textSecondary,
            style = MaterialTheme.typography.bodySmall,
        )
    }

    @Composable
    private fun FiltersToolControls() {
        val grade = project.colorGrade
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (preset in ColorPreset.entries) {
                FilterChip(
                    selected = grade.preset == preset,
                    onClick = { commit(project.copy(colorGrade = grade.copy(preset = preset))) },
                    label = { Text(preset.label) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = Brand.Lime.copy(alpha = 0.22f),
                        selectedLabelColor = Brand.Lime,
                    ),
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.ed_bright), color = textSecondary, style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(72.dp))
            Slider(
                value = grade.brightness,
                onValueChange = { v -> previewDrag(project.copy(colorGrade = grade.copy(brightness = v))) },
                onValueChangeFinished = ::finishDragCommit,
                valueRange = -0.3f..0.3f,
                colors = SliderDefaults.colors(thumbColor = Brand.Lime, activeTrackColor = Brand.Lime),
                modifier = Modifier.weight(1f),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.ed_contrast), color = textSecondary, style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(72.dp))
            Slider(
                value = grade.contrast,
                onValueChange = { v -> previewDrag(project.copy(colorGrade = grade.copy(contrast = v))) },
                onValueChangeFinished = ::finishDragCommit,
                valueRange = 0.6f..1.6f,
                colors = SliderDefaults.colors(thumbColor = Brand.Lime, activeTrackColor = Brand.Lime),
                modifier = Modifier.weight(1f),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.ed_saturate), color = textSecondary, style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(72.dp))
            Slider(
                value = grade.saturation,
                onValueChange = { v -> previewDrag(project.copy(colorGrade = grade.copy(saturation = v))) },
                onValueChangeFinished = ::finishDragCommit,
                valueRange = 0f..2f,
                colors = SliderDefaults.colors(thumbColor = Brand.Lime, activeTrackColor = Brand.Lime),
                modifier = Modifier.weight(1f),
            )
        }
    }

    @Composable
    private fun CanvasToolControls() {
        Text(stringResource(R.string.ed_aspect_ratio), color = textSecondary, style = MaterialTheme.typography.labelMedium)
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
            for (ratio in AspectRatio.entries) {
                FilterChip(
                    selected = project.aspectRatio == ratio,
                    onClick = { commit(project.copy(aspectRatio = ratio)) },
                    label = { Text(ratio.label, style = MaterialTheme.typography.labelLarge.tabular()) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = Brand.Lime.copy(alpha = 0.22f),
                        selectedLabelColor = Brand.Lime,
                    ),
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(stringResource(R.string.ed_framing), color = textSecondary, style = MaterialTheme.typography.labelMedium)
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
            for (fit in CanvasFit.entries) {
                FilterChip(
                    selected = project.canvasFit == fit,
                    onClick = { commit(project.copy(canvasFit = fit)) },
                    label = { Text(fit.label) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = Brand.Mint.copy(alpha = 0.22f),
                        selectedLabelColor = Brand.Mint,
                    ),
                )
            }
        }
    }

    @Composable
    private fun BottomToolDock() {
        HorizontalDivider(color = borderSubtle)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(bgPanel)
                .padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            for (tab in DockTab.entries) {
                val active = activeSheetTab == tab
                val label = stringResource(tab.labelRes)
                Column(
                    modifier = Modifier
                        .sizeIn(minWidth = 56.dp, minHeight = 52.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { activeSheetTab = if (active) null else tab }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        imageVector = tab.icon,
                        contentDescription = label,
                        tint = if (active) Brand.Lime else textSecondary,
                        modifier = Modifier.size(22.dp),
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = label,
                        color = if (active) Brand.Lime else textSecondary,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }

    @Composable
    private fun SmallToolChip(
        label: String,
        icon: ImageVector,
        enabled: Boolean = true,
        onClick: () -> Unit,
    ) {
        Surface(
            onClick = onClick,
            enabled = enabled,
            shape = RoundedCornerShape(12.dp),
            color = if (enabled) bgCard else bgCard.copy(alpha = 0.4f),
            border = BorderStroke(1.dp, borderSubtle),
            modifier = Modifier.heightIn(min = 48.dp),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = if (enabled) textPrimary else textSecondary.copy(alpha = 0.4f),
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    label,
                    color = if (enabled) textPrimary else textSecondary.copy(alpha = 0.4f),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                )
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun TransitionPickerSheet(clipIndex: Int, onDismiss: () -> Unit) {
        val clip = project.clips.getOrNull(clipIndex) ?: return
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = bgPanel,
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(stringResource(R.string.ed_transition_after, clipIndex + 1), color = textPrimary, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (tr in ClipTransition.entries) {
                        FilterChip(
                            selected = clip.transition == tr,
                            onClick = {
                                val updated = project.clips.mapIndexed { idx, c ->
                                    if (idx == clipIndex) c.copy(transition = tr) else c
                                }
                                commit(project.copy(clips = updated))
                            },
                            label = { Text(tr.label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Brand.Mint.copy(alpha = 0.22f),
                                selectedLabelColor = Brand.Mint,
                            ),
                        )
                    }
                }
                if (clip.transition != ClipTransition.NONE) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        stringResource(R.string.ed_duration_sec, "%.2f".format(Locale.US, clip.transitionMs / 1000f)),
                        color = textSecondary,
                        style = MaterialTheme.typography.labelMedium.tabular(),
                    )
                    Slider(
                        value = (clip.transitionMs / 1000f).coerceIn(0.2f, 1.0f),
                        onValueChange = { sec ->
                            val ms = (sec * 1000f).roundToLong()
                            val updated = project.clips.mapIndexed { idx, c ->
                                if (idx == clipIndex) c.copy(transitionMs = ms) else c
                            }
                            previewDrag(project.copy(clips = updated))
                        },
                        onValueChangeFinished = ::finishDragCommit,
                        valueRange = 0.2f..1.0f,
                        colors = SliderDefaults.colors(thumbColor = Brand.Mint, activeTrackColor = Brand.Mint),
                    )
                }
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Brand.Lime, contentColor = Brand.Ink),
                ) {
                    Text(stringResource(R.string.done), fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun AutoEditSheet(onDismiss: () -> Unit) {
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = bgPanel,
        ) {
            Column(modifier = Modifier.padding(16.dp).verticalScroll(rememberScrollState())) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = Brand.Mint)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.ed_auto_edit_title), color = textPrimary, style = MaterialTheme.typography.titleMedium)
                }
                Spacer(Modifier.height(6.dp))
                val bgm = project.audioTrack
                Text(
                    text = if (bgm != null) {
                        stringResource(R.string.ed_soundtrack, bgm.title) + if (bgm.bpm > 0f) " · ${bgm.bpm.roundToInt()} BPM" else ""
                    } else {
                        stringResource(R.string.ed_no_soundtrack)
                    },
                    color = textSecondary,
                    style = MaterialTheme.typography.bodySmall.tabular(),
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            showLibraryMusicSheet = true
                            lifecycleScope.launch {
                                libraryAudio = MediaRepo.scan(applicationContext, setOf(LocalMedia.Kind.AUDIO), klipzuOnly = false)
                            }
                        },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(R.string.ed_pick_library_music))
                    }
                    OutlinedButton(
                        onClick = { pickAudioLauncher.launch(arrayOf("audio/*")) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(R.string.ed_device_audio))
                    }
                }

                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.ed_style_preset), color = textPrimary, style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(6.dp))
                for (preset in AutoEditPreset.entries) {
                    val selected = autoEditPreset == preset
                    Surface(
                        onClick = { autoEditPreset = preset },
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) Brand.Mint.copy(alpha = 0.14f) else bgCard,
                        border = BorderStroke(1.dp, if (selected) Brand.Mint else borderSubtle),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp),
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                            Text(preset.label, color = if (selected) Brand.Mint else textPrimary, style = MaterialTheme.typography.titleSmall)
                            Text(preset.description, color = textSecondary, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                Text(stringResource(R.string.ed_target_length), color = textPrimary, style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (len in AutoEditLength.entries) {
                        FilterChip(
                            selected = autoEditLength == len,
                            onClick = { autoEditLength = len },
                            label = { Text(len.label, style = MaterialTheme.typography.labelLarge.tabular()) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Brand.Lime.copy(alpha = 0.22f),
                                selectedLabelColor = Brand.Lime,
                            ),
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))
                Button(
                    onClick = { runAutoEdit() },
                    enabled = !isRunningAutoEdit && !isAnalyzingAudio && project.clips.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Brand.Lime, contentColor = Brand.Ink),
                ) {
                    if (isRunningAutoEdit) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Brand.Ink)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.ed_syncing_cuts), fontWeight = FontWeight.Bold)
                    } else {
                        Text(stringResource(R.string.ed_generate_edit), fontWeight = FontWeight.ExtraBold)
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun ExportSheet(
        exportState: EditorExportService.ExportState,
        onDismiss: () -> Unit,
    ) {
        val cfg = project.exportConfig
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = bgPanel,
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(stringResource(R.string.ed_export_video), color = textPrimary, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(12.dp))

                when (exportState) {
                    is EditorExportService.ExportState.Running -> {
                        Text(exportState.stage, color = Brand.Lime, style = MaterialTheme.typography.titleSmall)
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(
                            progress = { exportState.progress.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                            color = Brand.Lime,
                            trackColor = bgCard,
                        )
                        Spacer(Modifier.height(12.dp))
                        OutlinedButton(
                            onClick = { EditorExportService.cancel(this@VideoEditorActivity) },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        ) {
                            Text(stringResource(R.string.ed_cancel_export))
                        }
                    }

                    is EditorExportService.ExportState.Done -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = Brand.Lime, modifier = Modifier.size(26.dp))
                            Spacer(Modifier.width(8.dp))
                            Column {
                                Text(stringResource(R.string.ed_saved_gallery), color = textPrimary, style = MaterialTheme.typography.titleSmall)
                                Text(exportState.saved.name, color = textSecondary, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        exportState.note?.let { note ->
                            Spacer(Modifier.height(6.dp))
                            Text(note, color = textSecondary, style = MaterialTheme.typography.bodySmall)
                        }
                        Spacer(Modifier.height(14.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            Button(
                                onClick = {
                                    Open.media(this@VideoEditorActivity, Uri.parse(exportState.saved.uri), exportState.saved.mime, exportState.saved.name)
                                },
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Brand.Lime, contentColor = Brand.Ink),
                            ) {
                                Icon(Icons.Rounded.Movie, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.watch), fontWeight = FontWeight.Bold)
                            }
                            OutlinedButton(
                                onClick = {
                                    Open.share(this@VideoEditorActivity, listOf(Uri.parse(exportState.saved.uri)), listOf(exportState.saved.mime))
                                },
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            ) {
                                Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.share))
                            }
                        }
                    }

                    is EditorExportService.ExportState.Failed -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                            Spacer(Modifier.width(8.dp))
                            Text(exportState.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        }
                        Spacer(Modifier.height(12.dp))
                        Button(
                            onClick = { EditorExportService.start(this@VideoEditorActivity, project) },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Brand.Lime, contentColor = Brand.Ink),
                        ) {
                            Text(stringResource(R.string.ed_retry_export), fontWeight = FontWeight.Bold)
                        }
                    }

                    else -> {
                        Text(stringResource(R.string.ed_resolution), color = textSecondary, style = MaterialTheme.typography.labelMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(720, 1080).forEach { h ->
                                FilterChip(
                                    selected = cfg.safeHeightPx == h,
                                    onClick = { commit(project.copy(exportConfig = cfg.copy(heightPx = h))) },
                                    label = { Text("${h}p", style = MaterialTheme.typography.labelLarge.tabular()) },
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(stringResource(R.string.ed_frame_rate), color = textSecondary, style = MaterialTheme.typography.labelMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(30, 60).forEach { f ->
                                FilterChip(
                                    selected = cfg.safeFps == f,
                                    onClick = { commit(project.copy(exportConfig = cfg.copy(fps = f))) },
                                    label = { Text("${f}fps", style = MaterialTheme.typography.labelLarge.tabular()) },
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(stringResource(R.string.quality), color = textSecondary, style = MaterialTheme.typography.labelMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = !cfg.highQuality,
                                onClick = { commit(project.copy(exportConfig = cfg.copy(highQuality = false))) },
                                label = { Text(stringResource(R.string.ed_quality_standard)) },
                            )
                            FilterChip(
                                selected = cfg.highQuality,
                                onClick = { commit(project.copy(exportConfig = cfg.copy(highQuality = true))) },
                                label = { Text(stringResource(R.string.ed_quality_high)) },
                            )
                        }
                        Spacer(Modifier.height(14.dp))
                        Button(
                            onClick = { EditorExportService.start(this@VideoEditorActivity, project) },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Brand.Lime, contentColor = Brand.Ink),
                        ) {
                            Text(stringResource(R.string.ed_export_spec, cfg.safeHeightPx, cfg.safeFps), style = MaterialTheme.typography.labelLarge.tabular(), fontWeight = FontWeight.ExtraBold)
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun LibraryMusicSheet(onDismiss: () -> Unit) {
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = bgPanel,
        ) {
            Column(modifier = Modifier.padding(16.dp).height(420.dp)) {
                Text(stringResource(R.string.ed_music_library), color = textPrimary, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                if (libraryAudio.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(stringResource(R.string.ed_no_audio_library), color = textSecondary, style = MaterialTheme.typography.bodyMedium)
                            Spacer(Modifier.height(10.dp))
                            OutlinedButton(
                                onClick = {
                                    onDismiss()
                                    pickAudioLauncher.launch(arrayOf("audio/*"))
                                },
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Text(stringResource(R.string.ed_browse_device_audio))
                            }
                        }
                    }
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(libraryAudio, key = { it.uri.toString() }, contentType = { "audio_item" }) { item ->
                            Surface(
                                onClick = {
                                    attachMusicTrack(item.uri, item.title)
                                    onDismiss()
                                },
                                shape = RoundedCornerShape(12.dp),
                                color = bgCard,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = Brand.Mint)
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(item.title, color = textPrimary, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(item.artist ?: formatTimeMs(item.durationMs), color = textSecondary, style = MaterialTheme.typography.bodySmall.tabular())
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun TextOverlayEditorSheet(existing: TextOverlay?, onDismiss: () -> Unit) {
        val total = project.totalDurationMs.coerceAtLeast(1_000L)
        var text by remember(existing) { mutableStateOf(existing?.text ?: "") }
        var startMs by remember(existing) { mutableLongStateOf(existing?.startMs ?: playheadMs.coerceIn(0L, (total - 500L).coerceAtLeast(0L))) }
        var endMs by remember(existing) { mutableLongStateOf(existing?.endMs ?: (playheadMs + 2_500L).coerceAtMost(total)) }
        var x by remember(existing) { mutableFloatStateOf(existing?.x ?: 0.5f) }
        var y by remember(existing) { mutableFloatStateOf(existing?.y ?: 0.80f) }
        var colorHex by remember(existing) { mutableStateOf(existing?.colorHex ?: "#FFFFFF") }
        var bgPill by remember(existing) { mutableStateOf(existing?.bgPill ?: true) }
        var shadow by remember(existing) { mutableStateOf(existing?.shadow ?: true) }
        var animation by remember(existing) { mutableStateOf(existing?.animation ?: TextAnimation.FADE) }

        val swatches = listOf("#FFFFFF", "#C6FF4A", "#3EE6B8", "#FFD166", "#FF6B6B", "#7B61FF")

        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = bgPanel,
        ) {
            Column(
                modifier = Modifier
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(
                    stringResource(if (existing == null) R.string.ed_add_text_overlay else R.string.ed_edit_text_overlay),
                    color = textPrimary,
                    style = MaterialTheme.typography.titleMedium,
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text(stringResource(R.string.ed_caption)) },
                    singleLine = false,
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    stringResource(R.string.ed_timing, formatTimeMs(startMs), formatTimeMs(endMs)),
                    color = textSecondary,
                    style = MaterialTheme.typography.labelMedium.tabular(),
                )
                RangeSlider(
                    value = (startMs.toFloat() / total).coerceIn(0f, 1f)..(endMs.toFloat() / total).coerceIn(0f, 1f),
                    onValueChange = { r ->
                        startMs = (r.start * total).roundToLong()
                        endMs = (r.endInclusive * total).roundToLong().coerceAtLeast(startMs + 250L)
                    },
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("X", color = textSecondary, modifier = Modifier.width(24.dp))
                    Slider(value = x, onValueChange = { x = it }, valueRange = 0.12f..0.88f, modifier = Modifier.weight(1f))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Y", color = textSecondary, modifier = Modifier.width(24.dp))
                    Slider(value = y, onValueChange = { y = it }, valueRange = 0.12f..0.88f, modifier = Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    for (hex in swatches) {
                        val c = Color(android.graphics.Color.parseColor(hex))
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(c)
                                .border(if (colorHex == hex) 2.5.dp else 1.dp, if (colorHex == hex) Color.White else borderSubtle, CircleShape)
                                .clickable { colorHex = hex },
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.ed_pill_bg), color = textPrimary, style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.width(6.dp))
                        Switch(checked = bgPill, onCheckedChange = { bgPill = it })
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.ed_shadow), color = textPrimary, style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.width(6.dp))
                        Switch(checked = shadow, onCheckedChange = { shadow = it })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (anim in TextAnimation.entries) {
                        FilterChip(
                            selected = animation == anim,
                            onClick = { animation = anim },
                            label = { Text(anim.label) },
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    if (existing != null) {
                        TextButton(
                            onClick = {
                                commit(project.copy(textOverlays = project.textOverlays.filterNot { it.id == existing.id }))
                                selectedTextId = null
                                onDismiss()
                            },
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    Button(
                        onClick = {
                            val clean = text.trim()
                            if (clean.isNotEmpty()) {
                                val updatedOverlay = TextOverlay(
                                    id = existing?.id ?: newEditorId(),
                                    text = clean,
                                    startMs = startMs,
                                    endMs = endMs.coerceAtLeast(startMs + 250L),
                                    x = x,
                                    y = y,
                                    colorHex = colorHex,
                                    bgPill = bgPill,
                                    shadow = shadow,
                                    animation = animation,
                                )
                                val list = if (existing == null) {
                                    project.textOverlays + updatedOverlay
                                } else {
                                    project.textOverlays.map { if (it.id == existing.id) updatedOverlay else it }
                                }
                                commit(project.copy(textOverlays = list))
                                selectedTextId = updatedOverlay.id
                            }
                            onDismiss()
                        },
                        modifier = Modifier.heightIn(min = 48.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Brand.Lime, contentColor = Brand.Ink),
                    ) {
                        Text(stringResource(R.string.ed_save_text), fontWeight = FontWeight.Bold)
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    private fun buildPreviewColorFilter(grade: ColorGrade): ColorFilter? {
        if (grade.isIdentity) return null
        val sat = ColorMatrix().apply { setToSaturation(grade.effectiveSaturation) }
        val c = grade.effectiveContrast
        val t = (1f - c) * 128f + grade.effectiveBrightness * 255f
        val bc = ColorMatrix(
            floatArrayOf(
                c, 0f, 0f, 0f, t,
                0f, c, 0f, 0f, t,
                0f, 0f, c, 0f, t,
                0f, 0f, 0f, 1f, 0f,
            ),
        )
        bc.timesAssign(sat)
        return ColorFilter.colorMatrix(bc)
    }

    private fun previewTintForGrade(grade: ColorGrade): Color = when (grade.preset) {
        ColorPreset.WARM -> Color(0x18FF9933)
        ColorPreset.CINEMATIC -> Color(0x18004466)
        ColorPreset.CYBER_DARK -> Color(0x1C330066)
        ColorPreset.VIBRANT -> Color(0x10C6FF4A)
        ColorPreset.BW -> Color(0x28000000)
        ColorPreset.ORIGINAL -> Color.Transparent
    }

    private fun formatTimeMs(ms: Long): String {
        val totalSec = (ms.coerceAtLeast(0L) / 1000L)
        val m = totalSec / 60L
        val s = totalSec % 60L
        val tenths = (ms.coerceAtLeast(0L) % 1000L) / 100L
        return String.format(Locale.US, "%d:%02d.%d", m, s, tenths)
    }
}
