package com.klipzu.app.viewer

import android.app.WallpaperManager
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.MediaItem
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
import com.klipzu.app.player.PlayerActivity
import com.klipzu.app.studio.StudioActivity
import com.klipzu.app.ui.Format
import com.klipzu.app.ui.Open
import com.klipzu.app.ui.theme.KlipzuTheme
import com.klipzu.app.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * Built-in universal media viewer for Klipzu:
 * - Static images (JPG, PNG, WebP, HEIC, AVIF, BMP) with pinch/double-tap zoom, pan, and 90° rotation
 * - Animated GIFs and Animated WebP natively via Coil GIF decoders
 * - Live / Motion Photos (detects embedded MP4 inside JPEG motion photos and loops live motion!)
 * - Inline Video playback (MP4, WebM, MKV, MOV) inside the swipeable pager, plus pop-out to full PlayerActivity
 * - File metadata sheet, Share, Set Wallpaper, Watermark Studio, and Open With fallback.
 */
class MediaViewerActivity : ComponentActivity() {

    private data class ViewerItem(
        val uri: Uri,
        val mime: String,
        val title: String?,
    ) {
        val isVideo: Boolean get() = mime.startsWith("video/", ignoreCase = true)
        val isGif: Boolean get() = mime.equals("image/gif", ignoreCase = true) || uri.toString().lowercase().endsWith(".gif")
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
        val transformState = rememberTransformableState { zoomChange, panChange, _ ->
            val next = (scale * zoomChange).coerceIn(1f, 5f)
            scale = next
            offset = if (next > 1.02f) {
                offset + panChange
            } else {
                Offset.Zero
            }
            onZoomChanged(next > 1.05f)
        }

        var failed by remember(uri) { mutableStateOf(false) }
        Box(
            Modifier
                .fillMaxSize()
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
        val player = remember(videoFile.absolutePath) {
            ExoPlayer.Builder(context).build().apply {
                setMediaItem(MediaItem.fromUri(Uri.fromFile(videoFile)))
                repeatMode = Player.REPEAT_MODE_ALL
                prepare()
            }
        }
        DisposableEffect(player) {
            onDispose { player.release() }
        }
        LaunchedEffect(active, player) {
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
                modifier = Modifier.fillMaxSize().graphicsLayer(rotationZ = rotationDeg),
            )
        }
    }

    @Composable
    private fun InlineVideoPage(
        uri: Uri,
        active: Boolean,
        onToggleChrome: () -> Unit,
        onOpenFullPlayer: () -> Unit,
    ) {
        val context = LocalContext.current
        val player = remember(uri) {
            ExoPlayer.Builder(context).build().apply {
                setMediaItem(MediaItem.fromUri(uri))
                repeatMode = Player.REPEAT_MODE_ONE
                prepare()
            }
        }
        var playing by remember(uri) { mutableStateOf(active) }
        var muted by remember(uri) { mutableStateOf(false) }
        var posMs by remember(uri) { mutableLongStateOf(0L) }
        var durMs by remember(uri) { mutableLongStateOf(0L) }

        DisposableEffect(player) {
            val listener = object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
                override fun onPlaybackStateChanged(playbackState: Int) {
                    durMs = player.duration.coerceAtLeast(0L)
                }
            }
            player.addListener(listener)
            onDispose {
                player.removeListener(listener)
                player.release()
            }
        }

        LaunchedEffect(active, player) {
            player.playWhenReady = active
        }
        LaunchedEffect(active, playing) {
            while (active) {
                posMs = player.currentPosition.coerceAtLeast(0L)
                durMs = player.duration.coerceAtLeast(0L)
                delay(250)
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
                modifier = Modifier.fillMaxSize(),
            )

            // Compact inline play/mute/scrubber + Full Player button above the bottom dock
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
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
                            if (player.isPlaying) player.pause() else player.play()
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
                        value = (posMs.toFloat() / durMs).coerceIn(0f, 1f),
                        onValueChange = { frac ->
                            val target = (frac * durMs).toLong()
                            player.seekTo(target)
                            posMs = target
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
                    w = opts.outWidth
                    h = opts.outHeight
                }
            }
        }
        val motionFile = if (!item.isVideo && !item.isGif) extractEmbeddedMotionMp4(item.uri) else null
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
     * Detects Android Motion Photo / Google Pixel / Samsung / Klipzu Live Photos where an MP4
     * container (`....ftyp`) is appended after the JPEG EOI marker (`FF D9`) and extracts it to cache.
     */
    private fun extractEmbeddedMotionMp4(uri: Uri): File? {
        return runCatching {
            val maxRead = 25 * 1024 * 1024 // guard against huge non-motion files
            val declaredSize = contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
            }
            if (declaredSize != null && (declaredSize > maxRead || declaredSize < 4096L)) return null

            val bytes = contentResolver.openInputStream(uri)?.use { stream ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val r = stream.read(buf)
                    if (r <= 0) break
                    total += r
                    if (total > maxRead) return null
                    out.write(buf, 0, r)
                }
                if (total < 4096) return null
                out.toByteArray()
            } ?: return null

            // Locate MP4 box signature `ftyp` occurring after byte 1024 (past JPEG header)
            var mp4Start = -1
            for (i in 1024 until bytes.size - 8) {
                if (bytes[i] == 0x66.toByte() && bytes[i + 1] == 0x74.toByte() &&
                    bytes[i + 2] == 0x79.toByte() && bytes[i + 3] == 0x70.toByte()
                ) {
                    if (i >= 4 && bytes[i - 4] == 0.toByte() && bytes[i - 3] == 0.toByte()) {
                        mp4Start = i - 4
                        break
                    }
                }
            }
            if (mp4Start < 0 || bytes.size - mp4Start < 4096) return null
            val outFile = File(cacheDir, "live_${uri.toString().hashCode().toUInt()}.mp4")
            if (!outFile.exists() || outFile.length() != (bytes.size - mp4Start).toLong()) {
                FileOutputStream(outFile).use { it.write(bytes, mp4Start, bytes.size - mp4Start) }
            }
            outFile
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
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }
}
