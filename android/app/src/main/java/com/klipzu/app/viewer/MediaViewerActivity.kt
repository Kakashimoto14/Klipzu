package com.klipzu.app.viewer

import android.app.WallpaperManager
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.RotateRight
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.MotionPhotosOn
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.res.stringResource
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.gif.AnimatedImageDecoder
import coil3.gif.GifDecoder
import coil3.request.ImageRequest
import coil3.video.VideoFrameDecoder
import com.klipzu.app.R
import com.klipzu.app.music.MusicPlayer
import com.klipzu.app.playback.PlaybackControl
import com.klipzu.app.playback.PlaybackUri
import com.klipzu.app.player.PlayerActivity
import com.klipzu.app.studio.ImageOps
import com.klipzu.app.studio.StudioActivity
import com.klipzu.app.ui.Format
import com.klipzu.app.ui.Open
import com.klipzu.app.ui.theme.KlipzuTheme
import com.klipzu.app.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.util.Collections

/**
 * Built-in universal media viewer for Klipzu:
 * - Static images (JPG, PNG, WebP, HEIC, AVIF, BMP) with pinch/double-tap zoom, pan, and 90° rotation
 * - Animated GIFs and Animated WebP natively via Coil GIF decoders
 * - Live / Motion Photos (detects embedded MP4 inside JPEG motion photos and loops live motion!)
 * - Inline Video playback (MP4, WebM, MKV, MOV) inside the swipeable pager, plus pop-out to full PlayerActivity
 * - File metadata sheet, Share, Set Wallpaper, Watermark Studio, and Open With fallback.
 */
@androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])
class MediaViewerActivity : ComponentActivity() {

    private data class ViewerItem(
        val uri: Uri,
        val mime: String,
        val title: String?,
    ) {
        val isVideo: Boolean get() = mime.startsWith("video/", ignoreCase = true)
        val isGif: Boolean get() = mime.equals("image/gif", ignoreCase = true) || uri.toString().lowercase().endsWith(".gif")
        val isJpegCandidate: Boolean
            get() = mime.equals("image/jpeg", ignoreCase = true) ||
                mime.equals("image/jpg", ignoreCase = true) ||
                mime.equals("image/*", ignoreCase = true)
    }

    private data class MediaMeta(
        val name: String,
        val mime: String,
        val sizeBytes: Long?,
        val width: Int?,
        val height: Int?,
        val isMotionPhoto: Boolean,
        val uriString: String,
    )

    private lateinit var animatedLoader: ImageLoader
    private val extractedLiveFiles = Collections.synchronizedSet(mutableSetOf<File>())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        animatedLoader = ImageLoader.Builder(applicationContext)
            .components {
                if (Build.VERSION.SDK_INT >= 28) add(AnimatedImageDecoder.Factory())
                else add(GifDecoder.Factory())
                add(VideoFrameDecoder.Factory())
            }
            .build()

        val initialUri = intent.data ?: run { finish(); return }
        val initialMime = intent.getStringExtra(EXTRA_MIME) ?: contentResolver.getType(initialUri) ?: "image/*"
        val initialTitle = intent.getStringExtra(EXTRA_TITLE)
        val siblingUris = intent.getStringArrayListExtra(EXTRA_SIBLING_URIS)
        val siblingMimes = intent.getStringArrayListExtra(EXTRA_SIBLING_MIMES)

        val items = buildList {
            if (!siblingUris.isNullOrEmpty() && siblingMimes != null && siblingUris.size == siblingMimes.size) {
                siblingUris.indices.forEach { i ->
                    val u = Uri.parse(siblingUris[i])
                    val m = siblingMimes[i]
                    if (m.startsWith("image/") || m.startsWith("video/")) {
                        add(ViewerItem(u, m, if (u == initialUri) initialTitle else null))
                    }
                }
            }
            if (none { it.uri == initialUri }) {
                add(0, ViewerItem(initialUri, initialMime, initialTitle))
            }
        }
        val startIdx = items.indexOfFirst { it.uri == initialUri }.coerceAtLeast(0)

        setContent {
            KlipzuTheme(com.klipzu.app.data.ThemeMode.DARK, dynamic = false) {
                ViewerScreen(items = items, startIndex = startIdx)
            }
        }
    }

    override fun onDestroy() {
        runCatching { animatedLoader.shutdown() }
        synchronized(extractedLiveFiles) {
            extractedLiveFiles.forEach { runCatching { it.delete() } }
            extractedLiveFiles.clear()
        }
        if (isFinishing) {
            runCatching {
                cacheDir.listFiles { f -> f.name.startsWith("live_") && f.name.endsWith(".mp4") }
                    ?.forEach { it.delete() }
            }
        }
        super.onDestroy()
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun ViewerScreen(items: List<ViewerItem>, startIndex: Int) {
        val context = LocalContext.current
        val pagerState = rememberPagerState(initialPage = startIndex, pageCount = { items.size })
        var chromeVisible by remember { mutableStateOf(true) }
        var pageZoomed by remember { mutableStateOf(false) }
        var rotationDeg by remember(pagerState.currentPage) { mutableFloatStateOf(0f) }
        var showInfo by remember { mutableStateOf(false) }
        var liveActive by remember(pagerState.currentPage) { mutableStateOf(true) }

        val current = items[pagerState.currentPage]
        var meta by remember(current.uri) { mutableStateOf<MediaMeta?>(null) }
        var motionVideoFile by remember(current.uri) { mutableStateOf<File?>(null) }

        LaunchedEffect(current.uri) {
            pageZoomed = false
            val loaded = withContext(Dispatchers.IO) { inspectMedia(current) }
            meta = loaded.first
            motionVideoFile = loaded.second
        }

        LaunchedEffect(chromeVisible) {
            val ctrl = WindowCompat.getInsetsController(window, window.decorView)
            if (chromeVisible) ctrl.show(WindowInsetsCompat.Type.systemBars())
            else ctrl.hide(WindowInsetsCompat.Type.systemBars())
        }

        Box(Modifier.fillMaxSize().background(Color.Black)) {
            HorizontalPager(
                state = pagerState,
                userScrollEnabled = !pageZoomed,
                modifier = Modifier.fillMaxSize(),
            ) { page ->
                val item = items[page]
                val isCurrent = page == pagerState.currentPage
                val liveFile = if (isCurrent) motionVideoFile else null
                when {
                    item.isVideo -> InlineVideoPage(
                        uri = item.uri,
                        active = isCurrent,
                        chromeVisible = chromeVisible,
                        onToggleChrome = { chromeVisible = !chromeVisible },
                        onOpenFullPlayer = {
                            PlayerActivity.start(
                                context,
                                item.uri,
                                item.title ?: meta?.name,
                                items.filter { it.isVideo }.map { it.uri },
                            )
                        },
                    )
                    liveFile != null && liveActive -> InlineLivePhotoPage(
                        imageUri = item.uri,
                        videoFile = liveFile,
                        active = isCurrent,
                        rotationDeg = if (isCurrent) rotationDeg else 0f,
                        onToggleChrome = { chromeVisible = !chromeVisible },
                    )
                    else -> ZoomableImagePage(
                        uri = item.uri,
                        rotationDeg = if (isCurrent) rotationDeg else 0f,
                        onZoomChanged = { z -> if (isCurrent) pageZoomed = z },
                        onSingleTap = { chromeVisible = !chromeVisible },
                    )
                }
            }

            // Top translucent overlay bar
            AnimatedVisibility(
                visible = chromeVisible,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.TopCenter),
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.72f), Color.Transparent)))
                        .statusBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = { finish() }) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, getString(R.string.back), tint = Color.White)
                    }
                    Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                        Text(
                            current.title ?: meta?.name ?: getString(R.string.media),
                            style = MaterialTheme.typography.titleSmall,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (items.size > 1) {
                                Text(
                                    "${pagerState.currentPage + 1} / ${items.size}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White.copy(alpha = 0.72f),
                                )
                            }
                            val badge = when {
                                current.isVideo -> "VIDEO"
                                current.isGif -> "GIF"
                                motionVideoFile != null -> "LIVE"
                                else -> current.mime.substringAfter('/').uppercase().takeIf { it.isNotBlank() && it != "*" }
                            }
                            badge?.let { label ->
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = if (label == "LIVE" && liveActive) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.18f),
                                    modifier = if (label == "LIVE") Modifier.clickable { liveActive = !liveActive } else Modifier,
                                ) {
                                    Row(
                                        Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                                    ) {
                                        if (label == "LIVE") {
                                            Icon(Icons.Rounded.MotionPhotosOn, null, Modifier.size(12.dp), tint = if (liveActive) Color.Black else Color.White)
                                        }
                                        Text(
                                            label,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (label == "LIVE" && liveActive) Color.Black else Color.White,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    IconButton(onClick = { showInfo = true }) {
                        Icon(Icons.Rounded.Info, getString(R.string.details), tint = Color.White)
                    }
                }
            }

            // Bottom translucent action dock
            AnimatedVisibility(
                visible = chromeVisible,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.78f))))
                        .navigationBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ViewerAction(Icons.Rounded.Share, getString(R.string.share)) {
                        Open.share(context, listOf(current.uri), listOf(current.mime))
                    }
                    if (!current.isVideo) {
                        ViewerAction(Icons.AutoMirrored.Rounded.RotateRight, getString(R.string.rotate)) {
                            rotationDeg = (rotationDeg + 90f) % 360f
                        }
                    }
                    ViewerAction(Icons.Rounded.AutoFixHigh, getString(R.string.editor_edit_video)) {
                        com.klipzu.app.editor.VideoEditorActivity.start(context, listOf(current.uri), listOf(current.mime), listOfNotNull(current.title ?: meta?.name))
                    }
                    ViewerAction(Icons.Rounded.AutoFixHigh, getString(R.string.studio)) {
                        StudioActivity.start(context, current.uri, current.mime, current.title ?: meta?.name)
                    }
                    if (!current.isVideo && !current.isGif) {
                        ViewerAction(Icons.Rounded.Wallpaper, getString(R.string.wallpaper)) {
                            setAsWallpaper(current.uri)
                        }
                    }
                    ViewerAction(Icons.AutoMirrored.Rounded.OpenInNew, getString(R.string.open_with)) {
                        Open.external(context, current.uri, current.mime)
                    }
                }
            }
        }

        if (showInfo) {
            ModalBottomSheet(
                onDismissRequest = { showInfo = false },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = Space.screen, vertical = Space.s),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(getString(R.string.media_info), style = MaterialTheme.typography.titleLarge)
                    InfoRow(getString(R.string.info_name), meta?.name ?: current.title ?: getString(R.string.unknown))
                    InfoRow(getString(R.string.info_format), meta?.mime ?: current.mime)
                    meta?.sizeBytes?.let { InfoRow(getString(R.string.info_size), Format.size(it) ?: "$it B") }
                    if (meta?.width != null && meta?.height != null) {
                        InfoRow(getString(R.string.info_resolution), "${meta!!.width} × ${meta!!.height}")
                    }
                    if (meta?.isMotionPhoto == true) {
                        InfoRow(getString(R.string.live_photo), getString(R.string.info_live))
                    }
                    InfoRow(getString(R.string.info_address), meta?.uriString ?: current.uri.toString())
                    Spacer(Modifier.height(Space.l))
                }
            }
        }
    }

    @Composable
    private fun ZoomableImagePage(
        uri: Uri,
        rotationDeg: Float,
        onZoomChanged: (Boolean) -> Unit,
        onSingleTap: () -> Unit,
    ) {
        val context = LocalContext.current
        var scale by remember(uri) { mutableFloatStateOf(1f) }
        var offset by remember(uri) { mutableStateOf(Offset.Zero) }
        var boxSize by remember { mutableStateOf(IntSize.Zero) }
        val transformState = rememberTransformableState { zoomChange, panChange, _ ->
            val next = (scale * zoomChange).coerceIn(1f, 5f)
            scale = next
            offset = if (next > 1.02f) {
                val maxX = ((boxSize.width * (next - 1f)) / 2f).coerceAtLeast(0f)
                val maxY = ((boxSize.height * (next - 1f)) / 2f).coerceAtLeast(0f)
                val raw = offset + panChange
                Offset(raw.x.coerceIn(-maxX, maxX), raw.y.coerceIn(-maxY, maxY))
            } else {
                Offset.Zero
            }
            onZoomChanged(next > 1.05f)
        }

        var failed by remember(uri) { mutableStateOf(false) }
        Box(
            Modifier
                .fillMaxSize()
                .onSizeChanged { boxSize = it }
                .pointerInput(uri) {
                    detectTapGestures(
                        onTap = { onSingleTap() },
                        onDoubleTap = {
                            if (scale > 1.2f) {
                                scale = 1f
                                offset = Offset.Zero
                                onZoomChanged(false)
                            } else {
                                scale = 2.6f
                                onZoomChanged(true)
                            }
                        },
                    )
                }
                .transformable(state = transformState, canPan = { scale > 1.02f }),
            contentAlignment = Alignment.Center,
        ) {
            AsyncImage(
                model = ImageRequest.Builder(context).data(uri).build(),
                imageLoader = animatedLoader,
                contentDescription = null,
                onError = { failed = true },
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer(
                        scaleX = scale,
                        scaleY = scale,
                        translationX = offset.x,
                        translationY = offset.y,
                        rotationZ = rotationDeg,
                    ),
            )
            if (failed) {
                Text(
                    getString(R.string.viewer_cant_open),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 40.dp),
                )
            }
        }
    }

    @Composable
    private fun InlineLivePhotoPage(
        imageUri: Uri,
        videoFile: File,
        active: Boolean,
        rotationDeg: Float,
        onToggleChrome: () -> Unit,
    ) {
        val context = LocalContext.current
        val lifecycleOwner = LocalLifecycleOwner.current
        val player = remember(videoFile.absolutePath) {
            ExoPlayer.Builder(context, PlaybackControl.renderersFactory(context))
                .setAudioAttributes(
                    AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
                    true,
                )
                .setHandleAudioBecomingNoisy(true)
                .build().apply {
                    setMediaItem(MediaItem.fromUri(Uri.fromFile(videoFile)))
                    repeatMode = Player.REPEAT_MODE_ALL
                    prepare()
                }
        }
        DisposableEffect(lifecycleOwner, player) {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                    player.pause()
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
                player.release()
            }
        }
        LaunchedEffect(active, player) {
            if (active) MusicPlayer.pause()
            player.playWhenReady = active
        }
        Box(
            Modifier
                .fillMaxSize()
                .clickable { onToggleChrome() },
            contentAlignment = Alignment.Center,
        ) {
            AsyncImage(
                model = imageUri,
                imageLoader = animatedLoader,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().graphicsLayer(rotationZ = rotationDeg),
            )
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        useController = false
                        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                        this.player = player
                    }
                },
                update = { it.player = player },
                onRelease = { it.player = null },
                modifier = Modifier.fillMaxSize().graphicsLayer(rotationZ = rotationDeg),
            )
        }
    }

    @Composable
    private fun InlineVideoPage(
        uri: Uri,
        active: Boolean,
        chromeVisible: Boolean,
        onToggleChrome: () -> Unit,
        onOpenFullPlayer: () -> Unit,
    ) {
        val context = LocalContext.current
        val lifecycleOwner = LocalLifecycleOwner.current
        val player = remember(uri) {
            ExoPlayer.Builder(context, PlaybackControl.renderersFactory(context))
                .setAudioAttributes(
                    AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
                    true,
                )
                .setHandleAudioBecomingNoisy(true)
                .build().apply {
                    setMediaItem(MediaItem.fromUri(uri))
                    repeatMode = Player.REPEAT_MODE_ONE
                    prepare()
                }
        }
        var playing by remember(uri) { mutableStateOf(active) }
        var muted by remember(uri) { mutableStateOf(false) }
        var posMs by remember(uri) { mutableLongStateOf(0L) }
        var durMs by remember(uri) { mutableLongStateOf(0L) }
        var draggingFrac by remember(uri) { mutableStateOf<Float?>(null) }
        var videoError by remember(uri) { mutableStateOf<String?>(null) }

        DisposableEffect(lifecycleOwner, player) {
            val listener = object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
                override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                    if (!playWhenReady && player.playbackState != Player.STATE_BUFFERING) playing = false
                }
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_READY) {
                        videoError = null
                        durMs = player.duration.coerceAtLeast(0L)
                    } else if (playbackState == Player.STATE_ENDED) {
                        playing = false
                    }
                }
                override fun onPlayerError(error: PlaybackException) {
                    PlaybackUri.logPlayFailure(uri, player.playbackState, error)
                    playing = false
                    videoError = error.localizedMessage ?: context.getString(R.string.player_err_title)
                }
            }
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                    player.pause()
                }
            }
            player.addListener(listener)
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
                player.removeListener(listener)
                player.release()
            }
        }

        LaunchedEffect(active, player) {
            if (active) {
                MusicPlayer.pause()
                if (player.playbackState == Player.STATE_IDLE || player.playerError != null) {
                    player.setMediaItem(MediaItem.fromUri(uri))
                    player.prepare()
                }
            }
            player.playWhenReady = active
        }
        LaunchedEffect(active, playing) {
            posMs = player.currentPosition.coerceAtLeast(0L)
            durMs = player.duration.coerceAtLeast(0L)
            while (active && playing) {
                delay(250)
                posMs = player.currentPosition.coerceAtLeast(0L)
                durMs = player.duration.coerceAtLeast(0L)
            }
        }

        Box(Modifier.fillMaxSize().clickable { onToggleChrome() }) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        useController = false
                        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                        this.player = player
                    }
                },
                update = { it.player = player },
                onRelease = { it.player = null },
                modifier = Modifier.fillMaxSize(),
            )

            if (videoError != null) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = Color.Black.copy(alpha = 0.78f),
                    modifier = Modifier.align(Alignment.Center).padding(24.dp),
                ) {
                    Column(
                        Modifier.padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(videoError.orEmpty(), color = Color.White, style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = {
                            PlaybackControl.togglePlay(
                                player = player,
                                onBeforePlay = { MusicPlayer.pause() },
                                onClearError = { videoError = null },
                                onRecover = { player.setMediaItem(MediaItem.fromUri(uri)) },
                            )
                        }) {
                            Text(stringResource(R.string.retry), color = Color(0xFFC6FF00))
                        }
                    }
                }
            }

            // Compact inline play/mute/scrubber + Full Player button above the bottom dock
            AnimatedVisibility(
                visible = chromeVisible,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                Column(
                    Modifier
                        .navigationBarsPadding()
                        .padding(start = 16.dp, end = 16.dp, bottom = 76.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = Color.Black.copy(alpha = 0.58f),
                            modifier = Modifier.size(40.dp).clickable {
                                PlaybackControl.togglePlay(
                                    player = player,
                                    onBeforePlay = { MusicPlayer.pause() },
                                    onClearError = { videoError = null },
                                    onRecover = { player.setMediaItem(MediaItem.fromUri(uri)) },
                                )
                            },
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, null, tint = Color.White)
                            }
                        }
                        Surface(
                            shape = CircleShape,
                            color = Color.Black.copy(alpha = 0.58f),
                            modifier = Modifier.size(40.dp).clickable {
                                muted = !muted
                                player.volume = if (muted) 0f else 1f
                            },
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    if (muted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                                    null,
                                    tint = Color.White,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.clickable {
                                player.pause()
                                onOpenFullPlayer()
                            },
                        ) {
                            Text(
                                getString(R.string.full_player),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            )
                        }
                    }
                    if (durMs > 0L) {
                        Slider(
                            value = draggingFrac ?: (posMs.toFloat() / durMs).coerceIn(0f, 1f),
                            onValueChange = { frac -> draggingFrac = frac },
                            onValueChangeFinished = {
                                draggingFrac?.let { frac ->
                                    val target = (frac * durMs).toLong()
                                    player.seekTo(target)
                                    posMs = target
                                }
                                draggingFrac = null
                            },
                            colors = SliderDefaults.colors(
                                thumbColor = MaterialTheme.colorScheme.primary,
                                activeTrackColor = MaterialTheme.colorScheme.primary,
                                inactiveTrackColor = Color.White.copy(alpha = 0.3f),
                            ),
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun ViewerAction(icon: ImageVector, label: String, onClick: () -> Unit) {
        Column(
            modifier = Modifier
                .clickable(onClick = onClick)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Icon(icon, label, tint = Color.White, modifier = Modifier.size(22.dp))
            Text(label, style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.88f))
        }
    }

    @Composable
    private fun InfoRow(label: String, value: String) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
    }

    private fun setAsWallpaper(uri: Uri) {
        runCatching {
            val wm = WallpaperManager.getInstance(this)
            val intent = wm.getCropAndSetWallpaperIntent(uri)
            startActivity(intent)
        }.onFailure {
            runCatching {
                val intent = Intent(Intent.ACTION_ATTACH_DATA).apply {
                    addCategory(Intent.CATEGORY_DEFAULT)
                    setDataAndType(uri, "image/*")
                    putExtra("mimeType", "image/*")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(Intent.createChooser(intent, getString(R.string.viewer_wallpaper)))
            }.onFailure {
                Toast.makeText(this, getString(R.string.wallpaper_failed), Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun inspectMedia(item: ViewerItem): Pair<MediaMeta, File?> {
        var name = item.title ?: item.uri.lastPathSegment ?: getString(R.string.media)
        var size: Long? = null
        runCatching {
            contentResolver.query(item.uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    c.getString(0)?.takeIf { it.isNotBlank() }?.let { name = it }
                    if (!c.isNull(1)) size = c.getLong(1)
                }
            }
        }
        var w: Int? = null
        var h: Int? = null
        if (!item.isVideo) {
            runCatching {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                contentResolver.openInputStream(item.uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                if (opts.outWidth > 0 && opts.outHeight > 0) {
                    val orient = runCatching {
                        contentResolver.openInputStream(item.uri)?.use { inp ->
                            ExifInterface(inp).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
                        } ?: ExifInterface.ORIENTATION_NORMAL
                    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
                    if (ImageOps.swapsDimensions(orient)) {
                        w = opts.outHeight
                        h = opts.outWidth
                    } else {
                        w = opts.outWidth
                        h = opts.outHeight
                    }
                }
            }
        }
        val motionFile = if (!item.isVideo && !item.isGif && item.isJpegCandidate) extractEmbeddedMotionMp4(item.uri) else null
        return MediaMeta(
            name = name,
            mime = item.mime,
            sizeBytes = size,
            width = w,
            height = h,
            isMotionPhoto = motionFile != null,
            uriString = item.uri.toString(),
        ) to motionFile
    }

    /**
     * Streams a JPEG to verify SOI (`FF D8`), walks headers past SOS (`FF DA`) to locate the true
     * EOI (`FF D9`), and streams any appended MP4 (`....ftyp`) to cache using a small buffer
     * without buffering the whole file on the heap.
     */
    private fun extractEmbeddedMotionMp4(uri: Uri): File? {
        return runCatching {
            val maxBytes = 40L * 1024 * 1024
            val declaredSize = contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
            }
            if (declaredSize != null && (declaredSize > maxBytes || declaredSize < 4096L)) return null

            contentResolver.openInputStream(uri)?.use { raw ->
                val inp = BufferedInputStream(raw, 64 * 1024)
                // 1. Verify JPEG SOI marker (FF D8)
                if (inp.read() != 0xFF || inp.read() != 0xD8) return null

                // 2. Walk JPEG markers up to SOS (FF DA), inspecting APP1 XMP metadata.
                var foundSos = false
                while (true) {
                    var b = inp.read()
                    if (b < 0) return null
                    while (b != 0xFF) {
                        b = inp.read()
                        if (b < 0) return null
                    }
                    var marker = inp.read()
                    while (marker == 0xFF) marker = inp.read()
                    if (marker < 0 || marker == 0xD9) return null // EOI before SOS or EOF
                    if (marker == 0xDA) {
                        foundSos = true
                        break
                    }
                    // Standalone markers without length
                    if (marker == 0x01 || marker in 0xD0..0xD7) continue
                    val hi = inp.read(); val lo = inp.read()
                    if (hi < 0 || lo < 0) return null
                    val segLen = ((hi shl 8) or lo) - 2
                    if (segLen < 0) return null
                    var toSkip = segLen.toLong()
                    while (toSkip > 0) {
                        val skipped = inp.skip(toSkip)
                        if (skipped <= 0) {
                            if (inp.read() < 0) return null
                            toSkip--
                        } else {
                            toSkip -= skipped
                        }
                    }
                }
                if (!foundSos) return null

                // 3. Stream-scan entropy data for true EOI (FF D9) with a 64 KB buffer
                val buf = ByteArray(64 * 1024)
                var prev = 0
                var eoiBufIdx = -1
                var nRead = 0
                var scanned = 0L
                while (eoiBufIdx < 0) {
                    nRead = inp.read(buf)
                    if (nRead <= 0) return null
                    scanned += nRead
                    if (scanned > maxBytes) return null
                    for (i in 0 until nRead) {
                        val cur = buf[i].toInt() and 0xFF
                        if (prev == 0xFF && cur == 0xD9) {
                            eoiBufIdx = i + 1
                            break
                        }
                        prev = cur
                    }
                }

                // 4. Inspect bytes immediately after EOI for an MP4 box (`00 00 xx xx 'f' 't' 'y' 'p'`)
                val tailHead = ByteArray(512)
                var tailLen = 0
                val remInBuf = nRead - eoiBufIdx
                val copyNow = minOf(remInBuf, tailHead.size)
                if (copyNow > 0) {
                    System.arraycopy(buf, eoiBufIdx, tailHead, 0, copyNow)
                    tailLen += copyNow
                }
                while (tailLen < tailHead.size) {
                    val r = inp.read(tailHead, tailLen, tailHead.size - tailLen)
                    if (r <= 0) break
                    tailLen += r
                }
                if (tailLen < 12) return null

                var ftypOffset = -1
                for (i in 4..tailLen - 4) {
                    if (tailHead[i] == 0x66.toByte() && tailHead[i + 1] == 0x74.toByte() &&
                        tailHead[i + 2] == 0x79.toByte() && tailHead[i + 3] == 0x70.toByte() &&
                        tailHead[i - 4] == 0.toByte() && tailHead[i - 3] == 0.toByte()
                    ) {
                        ftypOffset = i - 4
                        break
                    }
                }
                if (ftypOffset < 0) return null

                // 5. Stream MP4 directly to cache file
                val outFile = File(cacheDir, "live_${uri.toString().hashCode().toUInt()}.mp4")
                var written = 0L
                FileOutputStream(outFile).use { fos ->
                    val headRem = tailLen - ftypOffset
                    fos.write(tailHead, ftypOffset, headRem)
                    written += headRem
                    if (remInBuf > copyNow) {
                        val extra = remInBuf - copyNow
                        fos.write(buf, eoiBufIdx + copyNow, extra)
                        written += extra
                    }
                    while (true) {
                        val r = inp.read(buf)
                        if (r <= 0) break
                        written += r
                        if (written > maxBytes) {
                            outFile.delete()
                            return null
                        }
                        fos.write(buf, 0, r)
                    }
                }
                if (written < 4096L) {
                    outFile.delete()
                    return null
                }
                extractedLiveFiles.add(outFile)
                outFile
            }
        }.getOrNull()
    }

    companion object {
        private const val EXTRA_MIME = "mime"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_SIBLING_URIS = "sibling_uris"
        private const val EXTRA_SIBLING_MIMES = "sibling_mimes"

        fun start(
            context: Context,
            uri: Uri,
            mime: String,
            title: String? = null,
            siblings: List<Pair<Uri, String>> = emptyList(),
        ) {
            val intent = Intent(context, MediaViewerActivity::class.java).apply {
                data = uri
                putExtra(EXTRA_MIME, mime)
                if (!title.isNullOrBlank()) putExtra(EXTRA_TITLE, title)
                if (siblings.isNotEmpty()) {
                    putStringArrayListExtra(EXTRA_SIBLING_URIS, ArrayList(siblings.map { it.first.toString() }))
                    putStringArrayListExtra(EXTRA_SIBLING_MIMES, ArrayList(siblings.map { it.second }))
                }
                if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            PlaybackUri.attachReadGrant(intent, listOf(uri) + siblings.map { it.first })
            context.startActivity(intent)
        }
    }
}
