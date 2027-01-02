package com.klipzu.app.watch

import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ViewSidebar
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.session.MediaSession
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil3.compose.AsyncImage
import com.klipzu.app.R
import com.klipzu.app.data.AppSettings
import com.klipzu.app.data.Profile
import com.klipzu.app.data.Settings
import com.klipzu.app.download.Downloads
import com.klipzu.app.engine.AudioOption
import com.klipzu.app.engine.Engine
import com.klipzu.app.engine.Media
import com.klipzu.app.engine.Quality
import com.klipzu.app.engine.SearchVideo
import com.klipzu.app.engine.WatchQueueItem
import com.klipzu.app.engine.WatchStream
import com.klipzu.app.engine.WatchStreamData
import com.klipzu.app.net.DohProxy
import com.klipzu.app.playback.ScreenPlaybackService
import com.klipzu.app.ui.Format
import com.klipzu.app.ui.components.Pill
import com.klipzu.app.ui.theme.Brand
import com.klipzu.app.ui.theme.KlipzuTheme
import com.klipzu.app.ui.theme.Space
import com.klipzu.app.ui.theme.hairlineBorder
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.Dns
import okhttp3.OkHttpClient
import java.net.InetAddress
import java.net.URI
import java.util.concurrent.TimeUnit

/**
 * Klipzu's native ad-free In-App Watch Hub:
 * - Plays searched videos directly inside the app via Media3 ExoPlayer (supports 1080p/720p/480p/360p
 *   progressive + adaptive MergingMediaSource video+audio pairs AND Audio-Only mode — ZERO ads, ZERO browser!).
 * - Includes every tool right inside: Quality picker, Speed, Loop, Chapters, Picture-in-Picture,
 *   1-tap Download Video / Save MP3, Share, Copy Link, and Auto-Play Up Next queue.
 * - Adapts seamlessly to Landscape (Fullscreen Cinema OR Split Theater Side-Panel!).
 */
@OptIn(UnstableApi::class)
class WatchActivity : ComponentActivity() {

    private lateinit var player: ExoPlayer
    private var session: MediaSession? = null
    private lateinit var appSettings: Settings
    private var resolveJob: Job? = null

    private var queue by mutableStateOf<List<WatchQueueItem>>(emptyList())
    private var currentItem by mutableStateOf<WatchQueueItem?>(null)
    private var streamData by mutableStateOf<WatchStreamData?>(null)
    private var activeStream by mutableStateOf<WatchStream?>(null)
    private var resolving by mutableStateOf(true)
    private var resolveError by mutableStateOf<String?>(null)

    private var isPlaying by mutableStateOf(false)
    private var isBuffering by mutableStateOf(false)
    private var positionMs by mutableLongStateOf(0L)
    private var durationMs by mutableLongStateOf(0L)
    private var controlsVisible by mutableStateOf(true)
    private var interactionTick by mutableIntStateOf(0)
    private var speed by mutableFloatStateOf(1f)
    private var boost2x by mutableStateOf(false)
    private var loopEnabled by mutableStateOf(false)
    private var autoPlayNext by mutableStateOf(true)
    private var zoomFill by mutableStateOf(false)
    private var inPip by mutableStateOf(false)
    private var landscapeShowPanel by mutableStateOf(false)

    private var showQualityDialog by mutableStateOf(false)
    private var showSpeedDialog by mutableStateOf(false)
    private var showDownloadSheet by mutableStateOf(false)
    private var showDescription by mutableStateOf(false)
    private var hudText by mutableStateOf<String?>(null)
    private var hudTick by mutableIntStateOf(0)
    private var attemptedStreamIndices = mutableSetOf<Int>()
    private var secureDnsEnabled = true
    private var reResolvedExpired = false
    private var exitingLandscape by mutableStateOf(false)

    private val plainHttpClient by lazy {
        com.klipzu.app.net.NetClient.newBuilder()
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    private val dohHttpClient by lazy {
        plainHttpClient.newBuilder()
            .dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> {
                    val viaDoh = DohProxy.resolve(hostname)
                    if (viaDoh.isNotEmpty()) return viaDoh
                    return Dns.SYSTEM.lookup(hostname)
                }
            })
            .build()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Dark behind both system bars whatever the theme, so their icons must be light.
        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT).let { enableEdgeToEdge(it, it) }
        volumeControlStream = AudioManager.STREAM_MUSIC
        appSettings = Settings(applicationContext)

        player = ExoPlayer.Builder(this)
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setSeekBackIncrementMs(10_000L)
            .setSeekForwardIncrementMs(10_000L)
            .build()

        session = MediaSession.Builder(this, player).setId("watch")
            .setSessionActivity(
                PendingIntent.getActivity(
                    this, 9, Intent(this, WatchActivity::class.java).setAction(ACTION_RETURN).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            )
            .build().also { ScreenPlaybackService.attach(this, it) }

        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                updatePip()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_READY) {
                    val d = player.duration
                    if (d > 0L) durationMs = d
                } else if (playbackState == Player.STATE_ENDED) {
                    if (loopEnabled) {
                        player.seekTo(0L)
                        player.play()
                    } else if (autoPlayNext) {
                        playNextInQueue()
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                val item = currentItem
                val wantAudioOnly = activeStream?.isAudioOnly == true
                val desiredHeight = activeStream?.height
                val resumePos = player.currentPosition.coerceAtLeast(0L)

                // Re-resolve once on HTTP 403/410 (expired signed stream URL) via Engine.forget() + resolveWatchStreams().
                if (isExpiredHttpError(error) && !reResolvedExpired && item != null) {
                    reResolvedExpired = true
                    resolveJob?.cancel()
                    resolving = true
                    resolveError = null
                    resolveJob = lifecycleScope.launch {
                        val s = appSettings.current()
                        secureDnsEnabled = s.secureDns
                        try {
                            Engine.forget(item.url)
                            val data = Engine.resolveWatchStreams(
                                videoUrl = item.url,
                                allowHdr = s.allowHdr,
                                preferH264 = s.preferH264,
                                secureDns = s.secureDns,
                            )
                            streamData = data
                            resolving = false
                            attemptedStreamIndices.clear()
                            val idx = data.streams.indexOfFirst { it.isAudioOnly == wantAudioOnly && (wantAudioOnly || it.height == desiredHeight) }
                                .takeIf { it >= 0 }
                                ?: data.streams.indexOfFirst { it.isAudioOnly == wantAudioOnly }.takeIf { it >= 0 }
                                ?: 0
                            attemptedStreamIndices.add(idx)
                            playStream(data.streams[idx], seekMs = resumePos)
                        } catch (t: Throwable) {
                            if (t is kotlinx.coroutines.CancellationException) throw t
                            resolving = false
                            resolveError = getString(R.string.watch_err_stream, error.errorCodeName)
                        }
                    }
                    return
                }

                // Automatically try next playable stream quality matching current video/audio-only mode before showing retry!
                val streams = streamData?.streams.orEmpty()
                val nextIdx = streams.indices.firstOrNull {
                    it !in attemptedStreamIndices && streams[it].isAudioOnly == wantAudioOnly
                }
                if (nextIdx != null) {
                    attemptedStreamIndices.add(nextIdx)
                    playStream(streams[nextIdx], seekMs = resumePos)
                } else {
                    resolveError = getString(R.string.watch_err_stream, error.errorCodeName)
                }
            }
        })

        parseIntentAndLoad(intent)

        setContent {
            val s by appSettings.flow.collectAsState(initial = AppSettings())
            KlipzuTheme(s.theme, s.dynamicColor, s.accent) {
                WatchScreen()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Tapped the playback notification or re-entered without a new video: keep current playback.
        if (intent.action == ACTION_RETURN || intent.getStringExtra(EXTRA_ITEM) == null) return
        setIntent(intent)
        parseIntentAndLoad(intent)
    }

    private fun parseIntentAndLoad(intent: Intent) {
        val rawItem = intent.getStringExtra(EXTRA_ITEM)
        val rawQueue = intent.getStringExtra(EXTRA_QUEUE)
        val item = rawItem?.let { runCatching { json.decodeFromString<WatchQueueItem>(it) }.getOrNull() }
        val q = rawQueue?.let { runCatching { json.decodeFromString<List<WatchQueueItem>>(it) }.getOrNull() }.orEmpty()
        if (item == null) {
            finish()
            return
        }
        queue = if (q.any { it.id == item.id }) q else listOf(item) + q
        loadVideo(item)
    }

    private fun isExpiredHttpError(error: PlaybackException): Boolean {
        var cause: Throwable? = error
        while (cause != null) {
            if (cause is HttpDataSource.InvalidResponseCodeException &&
                (cause.responseCode == 403 || cause.responseCode == 410)
            ) {
                return true
            }
            cause = cause.cause
        }
        return false
    }

    private fun isHlsUrl(url: String): Boolean {
        val lower = url.lowercase()
        val path = runCatching { URI(url).rawPath?.lowercase().orEmpty() }.getOrDefault(lower.substringBefore('?'))
        return path.endsWith(".m3u8") ||
            lower.contains("format=m3u8") ||
            lower.contains("mime=application%2fvnd.apple.mpegurl") ||
            lower.contains("manifest/hls")
    }

    private fun loadVideo(item: WatchQueueItem) {
        resolveJob?.cancel()
        // Listening with the screen off: the next video is only listened to as well, and the ended
        // one stays loaded meanwhile, because Android ends background playback of an empty player.
        val listening = activeStream?.isAudioOnly == true
        if (listening) player.pause() else { player.stop(); player.clearMediaItems() }
        currentItem = item
        streamData = null
        activeStream = null
        resolving = true
        resolveError = null
        positionMs = 0L
        durationMs = (item.durationSec?.times(1000.0))?.toLong() ?: 0L
        showDescription = false
        showQualityDialog = false
        showSpeedDialog = false
        showDownloadSheet = false
        reResolvedExpired = false
        attemptedStreamIndices.clear()
        updatePip()

        resolveJob = lifecycleScope.launch {
            val s = appSettings.current()
            secureDnsEnabled = s.secureDns
            try {
                val data = Engine.resolveWatchStreams(
                    videoUrl = item.url,
                    allowHdr = s.allowHdr,
                    preferH264 = s.preferH264,
                    secureDns = s.secureDns,
                )
                streamData = data
                resolving = false
                // Default to 720p (or highest <= 720p, else first available) for fast, crisp start
                val preferredIdx = data.streams.indexOfFirst { it.isAudioOnly }.takeIf { listening && it >= 0 }
                    ?: data.streams.indexOfFirst { !it.isAudioOnly && it.height <= 720 }
                    .takeIf { it >= 0 }
                    ?: data.streams.indexOfFirst { !it.isAudioOnly }.takeIf { it >= 0 }
                    ?: 0
                attemptedStreamIndices.add(preferredIdx)
                playStream(data.streams[preferredIdx], seekMs = 0L)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                resolving = false
                resolveError = t.message ?: getString(R.string.watch_err_load)
            }
        }
    }

    private fun playStream(stream: WatchStream, seekMs: Long) {
        activeStream = stream
        resolveError = null
        updatePip()
        val httpClient = if (secureDnsEnabled) dohHttpClient else plainHttpClient
        val factory = OkHttpDataSource.Factory(httpClient).apply {
            if (stream.headers.isNotEmpty()) setDefaultRequestProperties(stream.headers)
        }
        fun source(url: String) = MediaItem.Builder().setUri(url)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(streamData?.title ?: currentItem?.title)
                    .setArtworkUri((streamData?.thumbnail ?: currentItem?.thumbnail)?.let(Uri::parse))
                    .build()
            )
            .build()
            .let { item ->
                if (isHlsUrl(url)) {
                    HlsMediaSource.Factory(factory).createMediaSource(item)
                } else {
                    ProgressiveMediaSource.Factory(factory).createMediaSource(item)
                }
            }
        val mediaSource = when {
            stream.isAudioOnly && stream.audioUrl != null -> {
                source(stream.audioUrl)
            }
            stream.videoUrl != null && stream.audioUrl != null -> {
                val vSrc = source(stream.videoUrl)
                val aSrc = source(stream.audioUrl)
                MergingMediaSource(vSrc, aSrc)
            }
            stream.videoUrl != null -> {
                source(stream.videoUrl)
            }
            else -> return
        }
        player.setMediaSource(mediaSource, seekMs.coerceAtLeast(0L))
        player.setPlaybackSpeed(speed)
        player.repeatMode = if (loopEnabled) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        player.prepare()
        // A video that finished loading after you left waits for you instead of playing unseen.
        player.playWhenReady = stream.isAudioOnly || inPip || lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        updatePip()
    }

    private fun playNextInQueue() {
        val cur = currentItem ?: return
        val idx = queue.indexOfFirst { it.id == cur.id }
        val next = queue.getOrNull(idx + 1) ?: return
        loadVideo(next)
    }

    private fun showHud(msg: String) {
        hudText = msg
        hudTick++
    }

    private fun bumpControls() {
        controlsVisible = true
        interactionTick++
    }

    private fun exitLandscape() {
        if (requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE) {
            exitingLandscape = false
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        } else {
            exitingLandscape = true
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        }
    }

    private fun toggleFullscreenOrientation() {
        val isLand = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        if (isLand) {
            exitLandscape()
        } else {
            exitingLandscape = false
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }

    private fun pipParams(): PictureInPictureParams? {
        if (Build.VERSION.SDK_INT < 26) return null
        return PictureInPictureParams.Builder()
            .setAspectRatio(Rational(16, 9))
            .apply { if (Build.VERSION.SDK_INT >= 31) setAutoEnterEnabled(player.isPlaying && activeStream?.isAudioOnly != true) }
            .build()
    }

    private fun updatePip() {
        if (Build.VERSION.SDK_INT >= 26) pipParams()?.let { runCatching { setPictureInPictureParams(it) } }
    }

    private fun enterPip() {
        if (Build.VERSION.SDK_INT >= 26 && packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            pipParams()?.let { runCatching { enterPictureInPictureMode(it) } }
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT in 26..30 && player.isPlaying && activeStream?.isAudioOnly != true) enterPip()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip = isInPictureInPictureMode
        if (isInPictureInPictureMode) controlsVisible = false
        // The small window was closed (not opened up again): stop, or the sound would go on.
        else if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) && activeStream?.isAudioOnly != true) player.pause()
    }

    override fun onStop() {
        super.onStop()
        if (!inPip && activeStream?.isAudioOnly != true) player.pause()
    }

    override fun onDestroy() {
        resolveJob?.cancel()
        session?.let { ScreenPlaybackService.detach(it); it.release() }
        session = null
        player.release()
        super.onDestroy()
    }

    private fun quickSaveAudio() {
        val media = streamData?.media
        if (media == null) {
            Toast.makeText(this, getString(R.string.watch_waiting_info), Toast.LENGTH_SHORT).show()
            return
        }
        val opt = media.audioOptions.firstOrNull { it.isRecommended } ?: media.audioOptions.firstOrNull()
        val res = Downloads.enqueue(applicationContext, media, Media.Kind.AUDIO, null, profile = Profile.AUDIO_ONLY, audioOption = opt)
        Toast.makeText(
            this,
            if (res.duplicate) getString(R.string.toast_already) else getString(R.string.watch_saving_mp3),
            Toast.LENGTH_SHORT,
        ).show()
    }

    private fun copyCurrentLink() {
        val url = currentItem?.url ?: return
        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Video link", url))
        Toast.makeText(this, getString(R.string.toast_link_copied), Toast.LENGTH_SHORT).show()
    }

    private fun shareCurrentVideo() {
        val item = currentItem ?: return
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, item.title)
            putExtra(Intent.EXTRA_TEXT, item.url)
        }
        startActivity(Intent.createChooser(intent, getString(R.string.share_video)))
    }

    @kotlin.OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun WatchScreen() {
        val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

        LaunchedEffect(isPlaying) {
            positionMs = player.currentPosition.coerceAtLeast(0L)
            val d = player.duration
            if (d > 0L) durationMs = d
            while (isPlaying) {
                delay(250)
                positionMs = player.currentPosition.coerceAtLeast(0L)
                val dur = player.duration
                if (dur > 0L) durationMs = dur
            }
        }

        LaunchedEffect(isLandscape, exitingLandscape) {
            if (!isLandscape && exitingLandscape) {
                delay(2000)
                exitingLandscape = false
                if (requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT) {
                    requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                }
            }
        }

        LaunchedEffect(controlsVisible, isPlaying, interactionTick) {
            if (controlsVisible && isPlaying) {
                delay(3500)
                controlsVisible = false
            }
        }

        LaunchedEffect(hudTick) {
            if (hudText != null) {
                delay(900)
                hudText = null
            }
        }

        // Immersive system bars in landscape fullscreen
        LaunchedEffect(isLandscape, landscapeShowPanel, controlsVisible, inPip) {
            val ctrl = WindowCompat.getInsetsController(window, window.decorView)
            ctrl.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (isLandscape && !landscapeShowPanel && !controlsVisible && !inPip) {
                ctrl.hide(WindowInsetsCompat.Type.systemBars())
            } else {
                ctrl.show(WindowInsetsCompat.Type.systemBars())
            }
        }

        BackHandler(enabled = isLandscape && !inPip) {
            exitLandscape()
        }

        if (inPip) {
            PlayerStage(Modifier.fillMaxSize(), isLandscape = true)
            return
        }

        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            if (isLandscape) {
                // Landscape: Fullscreen Cinema OR Split Theater Mode (Player Left + Tools/Up Next Right!)
                Row(Modifier.fillMaxSize().background(Color.Black)) {
                    PlayerStage(
                        modifier = Modifier.weight(if (landscapeShowPanel) 1.55f else 1f).fillMaxHeight(),
                        isLandscape = true,
                    )
                    if (landscapeShowPanel) {
                        Surface(
                            Modifier.weight(1f).fillMaxHeight().statusBarsPadding().navigationBarsPadding(),
                            color = MaterialTheme.colorScheme.background,
                        ) {
                            DetailsAndUpNextPane(compact = true)
                        }
                    }
                }
            } else {
                // Portrait: Crisp 16:9 Cinema Stage pinned on top + Scrollable Tools & Up Next below!
                Column(Modifier.fillMaxSize().background(Color.Black).statusBarsPadding()) {
                    PlayerStage(Modifier.fillMaxWidth().aspectRatio(16f / 9f), isLandscape = false)
                    Surface(
                        Modifier.fillMaxWidth().weight(1f).navigationBarsPadding(),
                        color = MaterialTheme.colorScheme.background,
                    ) {
                        DetailsAndUpNextPane(compact = false)
                    }
                }
            }
        }

        if (showQualityDialog) {
            val streams = streamData?.streams.orEmpty()
            AlertDialog(
                onDismissRequest = { showQualityDialog = false },
                title = { Text(getString(R.string.watch_quality)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        streams.forEachIndexed { idx, st ->
                            val selected = activeStream == st
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable {
                                    showQualityDialog = false
                                    attemptedStreamIndices.add(idx)
                                    playStream(st, seekMs = player.currentPosition.coerceAtLeast(0L))
                                    showHud(st.label)
                                },
                            ) {
                                Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        st.label,
                                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal),
                                        color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (!st.isAudioOnly && st.height >= 720) {
                                        Text("HD", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                    }
                                }
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { showQualityDialog = false }) { Text(getString(R.string.close)) } },
            )
        }

        if (showSpeedDialog) {
            AlertDialog(
                onDismissRequest = { showSpeedDialog = false },
                title = { Text(getString(R.string.playback_speed)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        SPEEDS.forEach { sp ->
                            val selected = sp == speed
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable {
                                    speed = sp
                                    player.setPlaybackSpeed(sp)
                                    showSpeedDialog = false
                                    showHud("${sp}×")
                                },
                            ) {
                                Text(
                                    if (sp == 1f) getString(R.string.speed_normal) else "${sp}×",
                                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal),
                                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                )
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { showSpeedDialog = false }) { Text(getString(R.string.close)) } },
            )
        }

        val media = streamData?.media
        if (showDownloadSheet && media != null) {
            ModalBottomSheet(
                onDismissRequest = { showDownloadSheet = false },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            ) {
                InAppDownloadSheet(
                    media = media,
                    onDownloadVideo = { q ->
                        showDownloadSheet = false
                        val res = Downloads.enqueue(applicationContext, media, Media.Kind.VIDEO, q, profile = Profile.CUSTOM)
                        Toast.makeText(
                            this@WatchActivity,
                            if (res.duplicate) getString(R.string.toast_already) else getString(R.string.toast_downloading_x, q?.label ?: getString(R.string.kind_video)),
                            Toast.LENGTH_SHORT,
                        ).show()
                    },
                    onDownloadAudio = { opt ->
                        showDownloadSheet = false
                        val res = Downloads.enqueue(applicationContext, media, Media.Kind.AUDIO, null, profile = Profile.AUDIO_ONLY, audioOption = opt)
                        Toast.makeText(
                            this@WatchActivity,
                            if (res.duplicate) getString(R.string.toast_already) else getString(R.string.toast_downloading_x, opt.label),
                            Toast.LENGTH_SHORT,
                        ).show()
                    },
                )
            }
        }
    }

    @Composable
    private fun PlayerStage(modifier: Modifier, isLandscape: Boolean) {
        var draggingSeek by remember { mutableStateOf<Float?>(null) }
        val item = currentItem
        val audioMode = activeStream?.isAudioOnly == true

        Box(modifier.background(Color.Black)) {
            if (!audioMode) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                            this.player = this@WatchActivity.player
                            useController = false
                            keepScreenOn = true
                            resizeMode = if (zoomFill) AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT
                        }
                    },
                    update = { pv ->
                        pv.resizeMode = if (zoomFill) AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT
                    },
                )
            }

            // Show thumbnail backdrop while resolving or in Audio-Only mode
            if (resolving || audioMode || resolveError != null) {
                AsyncImage(
                    model = streamData?.thumbnail ?: item?.thumbnail,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = if (audioMode) 0.55f else 0.45f)))
            }

            if (audioMode && !resolving) {
                Surface(
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.65f),
                    modifier = Modifier.align(Alignment.Center),
                ) {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.Headphones, null, tint = Brand.Lime)
                        Text(getString(R.string.watch_audio_only), color = Color.White, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }

            // Touch gesture surface (Tap, Double-Tap ±10s, Long-Press 2×)
            if (!inPip) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            detectTapGestures(
                                onTap = { controlsVisible = !controlsVisible; interactionTick++ },
                                onDoubleTap = { offset ->
                                    if (offset.x < size.width / 2f) {
                                        player.seekBack()
                                        positionMs = player.currentPosition
                                        showHud("-10s")
                                    } else {
                                        player.seekForward()
                                        positionMs = player.currentPosition
                                        showHud("+10s")
                                    }
                                },
                                onLongPress = {
                                    boost2x = true
                                    player.setPlaybackSpeed(2f)
                                },
                                onPress = {
                                    tryAwaitRelease()
                                    if (boost2x) {
                                        boost2x = false
                                        player.setPlaybackSpeed(speed)
                                    }
                                },
                            )
                        },
                )
            }

            // Loading / Buffering spinner
            if ((resolving || isBuffering) && resolveError == null) {
                Column(
                    Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularProgressIndicator(Modifier.size(38.dp), color = Brand.Lime, strokeWidth = 3.dp)
                    if (resolving) {
                        Text(getString(R.string.watch_loading), color = Color.White, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }

            // In-app error & Retry overlay (NEVER opens browser!)
            resolveError?.let { err ->
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = Color.Black.copy(alpha = 0.82f),
                    modifier = Modifier.align(Alignment.Center).padding(16.dp),
                ) {
                    Column(
                        Modifier.padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(Icons.Rounded.ErrorOutline, null, tint = Color(0xFFFF8A80))
                        Text(err, color = Color.White, style = MaterialTheme.typography.bodySmall)
                        Button(onClick = { currentItem?.let(::loadVideo) }) {
                            Icon(Icons.Rounded.Refresh, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(getString(R.string.retry))
                        }
                    }
                }
            }

            // 2× Speed badge or transient HUD
            AnimatedVisibility(
                visible = (boost2x || hudText != null) && !inPip,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.TopCenter).padding(top = if (isLandscape) 18.dp else 12.dp),
            ) {
                Surface(shape = CircleShape, color = Color.Black.copy(alpha = 0.72f)) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (boost2x) Icon(Icons.Rounded.FastForward, null, Modifier.size(15.dp), tint = Brand.Lime)
                        Text(if (boost2x) getString(R.string.speed_2x) else hudText.orEmpty(), color = Color.White, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }

            // Cinema Controls Overlay
            AnimatedVisibility(
                visible = controlsVisible && !inPip && resolveError == null,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.fillMaxSize(),
            ) {
                Box(Modifier.fillMaxSize()) {
                    // Top bar
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .align(Alignment.TopCenter)
                            .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.76f), Color.Transparent)))
                            .then(if (isLandscape) Modifier.statusBarsPadding() else Modifier)
                            .padding(horizontal = 4.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = {
                            if (isLandscape) exitLandscape()
                            else finish()
                        }) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, getString(R.string.back), tint = Color.White)
                        }
                        if (isLandscape) {
                            Text(
                                streamData?.title ?: item?.title.orEmpty(),
                                color = Color.White,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        } else {
                            Spacer(Modifier.weight(1f))
                        }
                        if (streamData != null) {
                            Surface(
                                shape = CircleShape,
                                color = Color.White.copy(alpha = 0.16f),
                                modifier = Modifier.clip(CircleShape).clickable { showQualityDialog = true; bumpControls() },
                            ) {
                                Text(
                                    activeStream?.label ?: getString(R.string.auto),
                                    color = Brand.Lime,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                )
                            }
                        }
                        if (Build.VERSION.SDK_INT >= 26) {
                            IconButton(onClick = { enterPip() }) {
                                Icon(Icons.Rounded.PictureInPictureAlt, getString(R.string.watch_pip), tint = Color.White, modifier = Modifier.size(20.dp))
                            }
                        }
                        if (isLandscape) {
                            IconButton(onClick = { landscapeShowPanel = !landscapeShowPanel; bumpControls() }) {
                                Icon(
                                    Icons.AutoMirrored.Rounded.ViewSidebar,
                                    getString(R.string.watch_toggle_panel),
                                    tint = if (landscapeShowPanel) Brand.Lime else Color.White,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }

                    // Center transport
                    if (!resolving) {
                        Row(
                            Modifier.align(Alignment.Center),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(20.dp),
                        ) {
                            IconButton(
                                onClick = { player.seekBack(); positionMs = player.currentPosition; bumpControls() },
                                modifier = Modifier.size(44.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)),
                            ) {
                                Icon(Icons.Rounded.Replay10, getString(R.string.back_10), tint = Color.White, modifier = Modifier.size(26.dp))
                            }
                            Surface(
                                shape = CircleShape,
                                color = Brand.Lime,
                                modifier = Modifier.size(56.dp).clip(CircleShape).clickable {
                                    if (player.isPlaying) player.pause() else player.play()
                                    bumpControls()
                                },
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                        getString(if (isPlaying) R.string.pause else R.string.music_play),
                                        tint = Brand.Ink,
                                        modifier = Modifier.size(32.dp),
                                    )
                                }
                            }
                            IconButton(
                                onClick = { player.seekForward(); positionMs = player.currentPosition; bumpControls() },
                                modifier = Modifier.size(44.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)),
                            ) {
                                Icon(Icons.Rounded.Forward10, getString(R.string.forward_10), tint = Color.White, modifier = Modifier.size(26.dp))
                            }
                        }
                    }

                    // Bottom scrubber + fullscreen
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter)
                            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.84f))))
                            .then(if (isLandscape) Modifier.navigationBarsPadding() else Modifier)
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        val dur = durationMs.coerceAtLeast(1L)
                        val frac = draggingSeek ?: (positionMs.toFloat() / dur).coerceIn(0f, 1f)
                        val pos = (frac * dur).toLong()
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                "${Format.durationMs(pos)} / ${Format.durationMs(durationMs)}",
                                color = Color.White,
                                style = MaterialTheme.typography.labelSmall,
                            )
                            Spacer(Modifier.weight(1f))
                            if (isLandscape) {
                                IconButton(onClick = { zoomFill = !zoomFill; bumpControls() }, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Rounded.AspectRatio, getString(R.string.watch_fit_zoom), tint = if (zoomFill) Brand.Lime else Color.White, modifier = Modifier.size(18.dp))
                                }
                            }
                            IconButton(onClick = { toggleFullscreenOrientation(); bumpControls() }, modifier = Modifier.size(32.dp)) {
                                Icon(
                                    if (isLandscape) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
                                    getString(R.string.fullscreen),
                                    tint = Color.White,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                        Slider(
                            value = frac,
                            onValueChange = { draggingSeek = it; interactionTick++ },
                            onValueChangeFinished = {
                                draggingSeek?.let {
                                    val t = (it * dur).toLong()
                                    player.seekTo(t)
                                    positionMs = t
                                }
                                draggingSeek = null
                                bumpControls()
                            },
                            colors = SliderDefaults.colors(
                                thumbColor = Brand.Lime,
                                activeTrackColor = Brand.Lime,
                                inactiveTrackColor = Color.White.copy(alpha = 0.3f),
                            ),
                            modifier = Modifier.fillMaxWidth().height(26.dp),
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun DetailsAndUpNextPane(compact: Boolean) {
        val item = currentItem ?: return
        val data = streamData
        val upNext = remember(queue, item.id) { queue.filterNot { it.id == item.id } }

        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = Space.screen, vertical = Space.m),
            verticalArrangement = Arrangement.spacedBy(Space.m),
        ) {
            // Title, channel & meta
            item("meta") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Pill(getString(R.string.ad_free), color = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer)
                        activeStream?.let {
                            Pill(it.label, color = MaterialTheme.colorScheme.surfaceContainerHigh, contentColor = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                    Text(
                        data?.title ?: item.title,
                        style = if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val views = (data?.viewCount ?: item.viewCount)?.let { v ->
                        when {
                            v >= 1_000_000L -> getString(R.string.n_views, "${String.format(java.util.Locale.US, "%.1f", v / 1_000_000.0)}M")
                            v >= 1_000L -> getString(R.string.n_views, "${v / 1_000L}K")
                            else -> getString(R.string.n_views, "$v")
                        }
                    }
                    val meta = listOfNotNull(data?.channel ?: item.channel, views, Format.uploadDate(data?.uploadDate)).joinToString(" · ")
                    if (meta.isNotBlank()) {
                        Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            // Every In-App Tool right at your fingertips!
            item("tools") {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(Space.s),
                ) {
                    ToolPill(
                        icon = Icons.Rounded.Download,
                        label = getString(R.string.download),
                        primary = true,
                        enabled = data != null,
                        onClick = { showDownloadSheet = true },
                    )
                    ToolPill(
                        icon = Icons.Rounded.Movie,
                        label = getString(R.string.editor_edit_video),
                        enabled = data != null,
                        onClick = {
                            Toast.makeText(this@WatchActivity, R.string.editor_watch_download_first, Toast.LENGTH_SHORT).show()
                            showDownloadSheet = true
                        },
                    )
                    ToolPill(
                        icon = Icons.Rounded.MusicNote,
                        label = getString(R.string.watch_save_mp3),
                        enabled = data != null,
                        onClick = { quickSaveAudio() },
                    )
                    ToolPill(
                        icon = Icons.Rounded.HighQuality,
                        label = activeStream?.label ?: getString(R.string.quality),
                        enabled = data != null,
                        onClick = { showQualityDialog = true },
                    )
                    ToolPill(
                        icon = Icons.Rounded.Speed,
                        label = if (speed == 1f) getString(R.string.speed) else "${speed}×",
                        active = speed != 1f,
                        onClick = { showSpeedDialog = true },
                    )
                    ToolPill(
                        icon = Icons.Rounded.Repeat,
                        label = getString(R.string.loop),
                        active = loopEnabled,
                        onClick = {
                            loopEnabled = !loopEnabled
                            player.repeatMode = if (loopEnabled) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
                            showHud(if (loopEnabled) getString(R.string.loop_on) else getString(R.string.loop_off))
                        },
                    )
                    ToolPill(
                        icon = Icons.Rounded.Share,
                        label = getString(R.string.share),
                        onClick = { shareCurrentVideo() },
                    )
                    ToolPill(
                        icon = Icons.Rounded.ContentCopy,
                        label = getString(R.string.copy_link),
                        onClick = { copyCurrentLink() },
                    )
                }
            }

            // Chapters (if available)
            if (data != null && data.chapters.isNotEmpty()) {
                item("chapters") {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(getString(R.string.player_chapters), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                            data.chapters.forEach { ch ->
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    border = hairlineBorder(),
                                    modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable {
                                        val ms = (ch.startSec * 1000.0).toLong().coerceAtLeast(0L)
                                        player.seekTo(ms)
                                        positionMs = ms
                                        showHud(ch.title.ifBlank { Format.durationMs(ms) })
                                    },
                                ) {
                                    Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(Format.duration(ch.startSec.coerceAtLeast(0.001)) ?: "0:00", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                        Text(ch.title, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Expandable description
            val desc = data?.description?.trim()?.takeIf { it.isNotBlank() }
            if (desc != null) {
                item("desc") {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = hairlineBorder(),
                        modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable { showDescription = !showDescription },
                    ) {
                        Column(Modifier.padding(Space.m), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(getString(R.string.description), style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                                Icon(if (showDescription) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null, Modifier.size(18.dp))
                            }
                            Text(
                                desc,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = if (showDescription) 40 else 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            // Up Next / Related Queue
            if (upNext.isNotEmpty()) {
                item("upNextHead") {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(getString(R.string.up_next), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        Text(getString(R.string.auto_play), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(6.dp))
                        Switch(checked = autoPlayNext, onCheckedChange = { autoPlayNext = it })
                    }
                }
                items(upNext, key = { "up_${it.id}" }) { next ->
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = hairlineBorder(),
                        modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable { loadVideo(next) },
                    ) {
                        Row(Modifier.padding(8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier
                                    .width(124.dp)
                                    .aspectRatio(16f / 9f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Rounded.Movie, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f))
                                AsyncImage(model = next.thumbnail, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                Format.duration(next.durationSec)?.let { dur ->
                                    Pill(dur, Modifier.align(Alignment.BottomEnd).padding(4.dp), color = Color.Black.copy(alpha = 0.78f), contentColor = Color.White)
                                }
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(next.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                next.channel?.let {
                                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun ToolPill(
        icon: ImageVector,
        label: String,
        primary: Boolean = false,
        active: Boolean = false,
        enabled: Boolean = true,
        onClick: () -> Unit,
    ) {
        val bg = when {
            primary -> MaterialTheme.colorScheme.primary
            active -> MaterialTheme.colorScheme.primaryContainer
            else -> MaterialTheme.colorScheme.surfaceContainerLow
        }
        val fg = when {
            primary -> MaterialTheme.colorScheme.onPrimary
            active -> MaterialTheme.colorScheme.onPrimaryContainer
            else -> MaterialTheme.colorScheme.onSurface
        }
        Surface(
            shape = CircleShape,
            color = if (enabled) bg else bg.copy(alpha = 0.45f),
            border = if (primary || active) null else hairlineBorder(),
            modifier = Modifier.clip(CircleShape).clickable(enabled = enabled, onClick = onClick),
        ) {
            Row(
                Modifier.padding(horizontal = 13.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(icon, null, Modifier.size(16.dp), tint = if (enabled) fg else fg.copy(alpha = 0.5f))
                Text(label, style = MaterialTheme.typography.labelMedium, color = if (enabled) fg else fg.copy(alpha = 0.5f))
            }
        }
    }

    @Composable
    private fun InAppDownloadSheet(
        media: Media,
        onDownloadVideo: (Quality?) -> Unit,
        onDownloadAudio: (AudioOption) -> Unit,
    ) {
        var pickedVideo by remember(media) { mutableStateOf(media.qualities.firstOrNull()) }
        var pickedAudio by remember(media) { mutableStateOf<AudioOption?>(if (!media.hasVideo) media.audioOptions.firstOrNull() else null) }

        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 540.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Space.screen, vertical = Space.s),
            verticalArrangement = Arrangement.spacedBy(Space.m),
        ) {
            Text(getString(R.string.watch_save_title), style = MaterialTheme.typography.titleLarge)
            if (media.audioOptions.isNotEmpty()) {
                Text(getString(R.string.audio_mp3), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    media.audioOptions.forEach { opt ->
                        val sel = pickedAudio == opt
                        val sz = Format.size(opt.sizeBytes)?.let { if (opt.sizeIsEstimate) "~$it" else it }
                        DownloadOptionRow(Icons.Rounded.MusicNote, opt.label, listOf(opt.container, opt.bitrateLabel).distinct().joinToString(" · "), sz, sel) {
                            pickedAudio = opt; pickedVideo = null
                        }
                    }
                }
            }
            if (media.qualities.isNotEmpty()) {
                Text(getString(R.string.kind_video), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    media.qualities.forEach { q ->
                        val sel = pickedVideo == q && pickedAudio == null
                        val sz = Format.size(q.sizeBytes)?.let { if (q.sizeIsEstimate) "~$it" else it }
                        DownloadOptionRow(Icons.Rounded.Movie, q.label, listOfNotNull(q.container, q.videoCodec).joinToString(" · "), sz, sel) {
                            pickedVideo = q; pickedAudio = null
                        }
                    }
                }
            }
            Button(
                onClick = {
                    val a = pickedAudio
                    if (a != null) onDownloadAudio(a) else onDownloadVideo(pickedVideo)
                },
                modifier = Modifier.fillMaxWidth().height(50.dp),
            ) {
                Icon(Icons.Rounded.Download, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(pickedAudio?.let { getString(R.string.download_x, it.label) } ?: pickedVideo?.let { getString(R.string.download_x, it.label) } ?: getString(R.string.download))
            }
            Spacer(Modifier.height(Space.m))
        }
    }

    @Composable
    private fun DownloadOptionRow(icon: ImageVector, title: String, subtitle: String, size: String?, selected: Boolean, onClick: () -> Unit) {
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f) else MaterialTheme.colorScheme.surfaceContainerHigh,
            border = if (selected) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary) else null,
            modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable(onClick = onClick),
        ) {
            Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(icon, null, Modifier.size(20.dp), tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (subtitle.isNotBlank()) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
                size?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                RadioButton(selected = selected, onClick = null)
            }
        }
    }

    companion object {
        private const val EXTRA_ITEM = "watch_item"
        private const val ACTION_RETURN = "com.klipzu.app.watch.RETURN"
        private const val EXTRA_QUEUE = "watch_queue"
        private val SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
        private val json = Json { ignoreUnknownKeys = true }

        fun start(context: Context, video: SearchVideo, related: List<SearchVideo> = emptyList()) {
            val item = WatchQueueItem(video.id, video.title, video.url, video.channel, video.durationSec, video.viewCount, video.thumbnail)
            val queue = related.take(30).map { WatchQueueItem(it.id, it.title, it.url, it.channel, it.durationSec, it.viewCount, it.thumbnail) }
            val intent = Intent(context, WatchActivity::class.java).apply {
                putExtra(EXTRA_ITEM, json.encodeToString(item))
                putExtra(EXTRA_QUEUE, json.encodeToString(queue))
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }
}
