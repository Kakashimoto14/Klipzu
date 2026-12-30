package com.klipzu.app.player

import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import android.util.Rational
import android.view.ViewGroup
import androidx.annotation.StringRes
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material.icons.rounded.Brightness6
import androidx.compose.material.icons.rounded.ClosedCaption
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.klipzu.app.R
import com.klipzu.app.data.AppSettings
import com.klipzu.app.data.Chapter
import com.klipzu.app.data.History
import com.klipzu.app.data.Settings
import com.klipzu.app.db.KlipzuDb
import com.klipzu.app.db.PlaybackEntity
import com.klipzu.app.media.Ffmpeg
import com.klipzu.app.music.MusicPlayer
import com.klipzu.app.playback.PlaybackControl
import com.klipzu.app.playback.PlaybackUri
import com.klipzu.app.ui.Format
import com.klipzu.app.ui.Open
import com.klipzu.app.ui.theme.Brand
import com.klipzu.app.ui.theme.KlipzuTheme
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Klipzu's cinema-grade video player (Media3 ExoPlayer + custom Jetpack Compose overlay).
 * Supports double-tap ±10s seek, long-press 2× speed boost, left/right brightness & volume swipes
 * with visual HUD bars, horizontal swipe-to-seek, screen lock, Fit/Zoom/Fill aspect modes,
 * speed presets, chapters, external subtitles, PiP, rotation, and automatic resume.
 */
@androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])
class PlayerActivity : ComponentActivity() {
    companion object {
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_LIST = "list"

        private val SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
        private val saveScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        fun start(context: Context, uri: Uri, title: String?, playlist: List<Uri> = emptyList()) {
            val intent = Intent(context, PlayerActivity::class.java).setData(uri)
                .putExtra(EXTRA_TITLE, title)
                .putExtra(EXTRA_LIST, ArrayList(playlist.map { it.toString() }))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            PlaybackUri.attachReadGrant(intent, listOf(uri) + playlist)
            context.startActivity(intent)
        }
    }

    private enum class ResizeOption(val mode: Int, @StringRes val label: Int) {
        FIT(AspectRatioFrameLayout.RESIZE_MODE_FIT, R.string.fit),
        ZOOM(AspectRatioFrameLayout.RESIZE_MODE_ZOOM, R.string.zoom),
        FILL(AspectRatioFrameLayout.RESIZE_MODE_FILL, R.string.fill),
    }

    private data class HudState(
        val icon: ImageVector,
        val label: String,
        val progress: Float? = null,
    )

    private lateinit var player: ExoPlayer
    private var mediaSession: MediaSession? = null
    private var playerView: PlayerView? = null
    private var settings by mutableStateOf(AppSettings())

    private var title by mutableStateOf<String?>(null)
    private var controlsVisible by mutableStateOf(true)
    private var interactionTick by mutableIntStateOf(0)
    private var locked by mutableStateOf(false)
    private var isPlaying by mutableStateOf(false)
    private var isBuffering by mutableStateOf(false)
    private var positionMs by mutableLongStateOf(0L)
    private var durationMs by mutableLongStateOf(0L)
    private var speed by mutableFloatStateOf(1f)
    private var boost2x by mutableStateOf(false)
    private var resizeOption by mutableStateOf(ResizeOption.FIT)
    private var showRemaining by mutableStateOf(false)
    private var currentIndex by mutableIntStateOf(0)
    private var playlistSize by mutableIntStateOf(1)
    private var chapters by mutableStateOf<List<Chapter>>(emptyList())
    private var showChapters by mutableStateOf(false)
    private var showSpeedDialog by mutableStateOf(false)
    private var error by mutableStateOf<String?>(null)
    private var hud by mutableStateOf<HudState?>(null)
    private var hudTick by mutableIntStateOf(0)
    private var inPip by mutableStateOf(false)
    private var loopStartMs by mutableStateOf<Long?>(null)
    private var loopEndMs by mutableStateOf<Long?>(null)
    private var rotatedOnce = false
    private var uris: List<Uri> = emptyList()
    private var externalSubs: Uri? = null
    private var lastMediaId: String? = null
    private var lastPositionMs: Long = 0L
    private var lastDurationMs: Long = 0L

    private val pickSubtitles = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(::loadSubtitles) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        volumeControlStream = AudioManager.STREAM_MUSIC

        player = ExoPlayer.Builder(this, PlaybackControl.renderersFactory(this))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .build()

        mediaSession = MediaSession.Builder(this, player)
            .setId("klipzu-player-${System.identityHashCode(this)}")
            .build()

        player.addListener(object : Player.Listener {
            override fun onPlayerError(e: PlaybackException) {
                PlaybackUri.logPlayFailure(player.currentMediaItem?.localConfiguration?.uri, player.playbackState, e)
                isPlaying = false
                error = describe(e)
            }
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val prevId = lastMediaId
                val newId = mediaItem?.mediaId
                if (prevId != null && prevId != newId) {
                    savePosition(prevId, lastPositionMs, lastDurationMs)
                }
                onItemChanged()
                if (newId != null && newId != prevId && reason != Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) {
                    lifecycleScope.launch { resumePosition(PlaybackUri.parse(newId)) }
                }
            }
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (!rotatedOnce && videoSize.width > videoSize.height && videoSize.height > 0) {
                    rotatedOnce = true
                    val autoRotate = runCatching {
                        android.provider.Settings.System.getInt(contentResolver, android.provider.Settings.System.ACCELEROMETER_ROTATION, 1) == 1
                    }.getOrDefault(true)
                    if (autoRotate) {
                        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                    }
                }
                updatePip()
            }
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                if (!playing) savePosition()
                updatePip()
            }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady && player.playbackState != Player.STATE_BUFFERING) {
                    isPlaying = false
                }
            }
            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_READY) {
                    error = null
                    durationMs = player.duration.coerceAtLeast(0L)
                    lastDurationMs = durationMs
                } else if (playbackState == Player.STATE_ENDED) {
                    isPlaying = false
                }
            }
        })

        setContent {
            KlipzuTheme(settings.theme, false, settings.accent) {
                PlayerScreen()
            }
        }
        load(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        savePosition()
        setIntent(intent)
        load(intent)
    }

    private fun togglePlay() {
        PlaybackControl.togglePlay(
            player = player,
            onBeforePlay = { MusicPlayer.pause() },
            onClearError = { error = null },
            onRecover = {
                val curIdx = player.currentMediaItemIndex.coerceIn(0, (uris.size - 1).coerceAtLeast(0))
                val curPos = player.currentPosition.coerceAtLeast(0L)
                if (uris.isNotEmpty()) {
                    player.setMediaItems(uris.map { MediaItem.Builder().setUri(it).setMediaId(it.toString()).build() }, curIdx, curPos)
                }
            },
        )
    }

    private fun load(intent: Intent) {
        val uri = intent.data ?: return finish()
        val list = intent.getStringArrayListExtra(EXTRA_LIST).orEmpty().map(PlaybackUri::parse)
        uris = if (uri in list) list else listOf(uri)
        playlistSize = uris.size
        externalSubs = null
        error = null
        rotatedOnce = false
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        lastMediaId = null
        lastPositionMs = 0L
        lastDurationMs = 0L
        MusicPlayer.pause()
        lifecycleScope.launch {
            settings = Settings(applicationContext).current()
            val startIdx = uris.indexOf(uri).coerceAtLeast(0)
            currentIndex = startIdx
            player.setMediaItems(uris.map { MediaItem.Builder().setUri(it).setMediaId(it.toString()).build() }, startIdx, 0)
            speed = settings.playbackSpeed.coerceIn(0.25f, 3f)
            player.setPlaybackSpeed(speed)
            player.prepare()
            resumePosition(uri)
            player.playWhenReady = true
            player.play()
            title = intent.getStringExtra(EXTRA_TITLE) ?: titleOf(uri)
            onItemChanged()
        }
    }

    private fun rawDisplayName(uri: Uri): String? = runCatching {
        contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')

    private fun titleOf(uri: Uri): String? = rawDisplayName(uri)?.substringBeforeLast('.')

    private fun onItemChanged() {
        currentIndex = player.currentMediaItemIndex
        playlistSize = player.mediaItemCount.coerceAtLeast(1)
        val id = player.currentMediaItem?.mediaId ?: return
        lastMediaId = id
        lastPositionMs = player.currentPosition.coerceAtLeast(0L)
        lastDurationMs = player.duration.takeIf { it > 0 } ?: 0L
        val item = History.items.value.firstOrNull { d -> d.files.any { it.uri == id } }
        chapters = item?.chapters.orEmpty()
        title = item?.title ?: titleOf(Uri.parse(id)) ?: title
    }

    private suspend fun resumePosition(uri: Uri) {
        if (!settings.resumePlayback) return
        val saved = withContext(Dispatchers.IO) { KlipzuDb.get(applicationContext).playback().get(uri.toString()) } ?: return
        if (saved.positionMs > 5_000 && (saved.durationMs <= 0 || saved.positionMs < saved.durationMs - 5_000)) {
            player.seekTo(saved.positionMs)
            positionMs = saved.positionMs
            lastPositionMs = saved.positionMs
        }
    }

    private fun savePosition(
        mediaIdOverride: String? = null,
        posOverride: Long? = null,
        durOverride: Long? = null,
    ) {
        if (!::player.isInitialized) return
        val id = mediaIdOverride ?: player.currentMediaItem?.mediaId ?: return
        val pos = posOverride ?: player.currentPosition
        val dur = durOverride ?: (player.duration.takeIf { it > 0 } ?: 0L)
        val savedSpeed = speed
        val speedChanged = savedSpeed != settings.playbackSpeed
        if (speedChanged) settings = settings.copy(playbackSpeed = savedSpeed)
        val appCtx = applicationContext
        saveScope.launch {
            runCatching {
                val dao = KlipzuDb.get(appCtx).playback()
                if (dur > 0 && pos >= dur - 5_000) dao.clear(id) else dao.save(PlaybackEntity(id, pos, dur, System.currentTimeMillis()))
                if (speedChanged) Settings(appCtx).update { it.copy(playbackSpeed = savedSpeed) }
            }
        }
    }

    private fun describe(e: PlaybackException): String = when (e.errorCode) {
        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND, PlaybackException.ERROR_CODE_IO_NO_PERMISSION -> getString(R.string.player_err_missing)
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED, PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES, PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED -> getString(R.string.player_err_codec)
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED, PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED -> getString(R.string.player_err_format)
        else -> getString(R.string.player_err_generic, e.errorCodeName)
    }

    private fun loadSubtitles(sub: Uri) {
        val item = player.currentMediaItem ?: return
        val rawName = rawDisplayName(sub).orEmpty()
        val ext = rawName.substringAfterLast('.', "").lowercase()
        val resolvedMime = contentResolver.getType(sub)?.lowercase().orEmpty()
        val mime = when (ext) {
            "vtt" -> MimeTypes.TEXT_VTT
            "ass", "ssa" -> MimeTypes.TEXT_SSA
            "srt" -> MimeTypes.APPLICATION_SUBRIP
            else -> when {
                resolvedMime.contains("vtt") -> MimeTypes.TEXT_VTT
                resolvedMime.contains("ssa") || resolvedMime.contains("ass") -> MimeTypes.TEXT_SSA
                else -> MimeTypes.APPLICATION_SUBRIP
            }
        }
        runCatching { contentResolver.takePersistableUriPermission(sub, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        externalSubs = sub
        val pos = player.currentPosition
        val updated = item.buildUpon().setSubtitleConfigurations(
            listOf(MediaItem.SubtitleConfiguration.Builder(sub).setMimeType(mime).setSelectionFlags(C.SELECTION_FLAG_DEFAULT).build())
        ).build()
        player.replaceMediaItem(player.currentMediaItemIndex, updated)
        player.seekTo(pos)
        player.prepare()
        showHud(Icons.Rounded.ClosedCaption, getString(R.string.player_subs_loaded))
    }

    private fun systemBars(show: Boolean) {
        val c = WindowInsetsControllerCompat(window, window.decorView)
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (show) c.show(WindowInsetsCompat.Type.systemBars()) else c.hide(WindowInsetsCompat.Type.systemBars())
    }

    private fun pipParams(): PictureInPictureParams? {
        if (Build.VERSION.SDK_INT < 26) return null
        val size = player.videoSize
        val ratio = if (size.width > 0 && size.height > 0) Rational(size.width, size.height) else Rational(16, 9)
        val clamped = when {
            ratio.toFloat() > 2.39f -> Rational(239, 100)
            ratio.toFloat() < 1 / 2.39f -> Rational(100, 239)
            else -> ratio
        }
        return PictureInPictureParams.Builder().setAspectRatio(clamped).apply {
            if (Build.VERSION.SDK_INT >= 31) setAutoEnterEnabled(player.isPlaying)
        }.build()
    }

    private fun updatePip() { if (Build.VERSION.SDK_INT >= 26) pipParams()?.let { runCatching { setPictureInPictureParams(it) } } }

    private fun enterPip() {
        if (Build.VERSION.SDK_INT >= 26 && packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            pipParams()?.let { runCatching { enterPictureInPictureMode(it) } }
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT in 26..30 && player.isPlaying) enterPip()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip = isInPictureInPictureMode
        if (isInPictureInPictureMode) controlsVisible = false
    }

    override fun onResume() {
        super.onResume()
        // Re-attach PlayerView surface cleanly after screen lock or orientation change so video never freezes on a black frame.
        if (::player.isInitialized && playerView != null && playerView?.player !== player) {
            playerView?.player = player
        }
        playerView?.onResume()
    }

    override fun onStop() {
        super.onStop()
        savePosition()
        // Always pause in onStop: while PiP is visible the activity is STARTED (not stopped),
        // so onStop fires only when hidden or when the user dismisses the PiP window.
        if (::player.isInitialized) player.pause()
    }

    override fun onDestroy() {
        savePosition()
        playerView?.player = null
        playerView = null
        mediaSession?.release()
        mediaSession = null
        if (::player.isInitialized) player.release()
        super.onDestroy()
    }

    private fun showHud(icon: ImageVector, label: String, progress: Float? = null) {
        hud = HudState(icon, label, progress)
        hudTick++
    }

    private fun adjustBrightness(delta: Float) {
        val lp = window.attributes
        val now = if (lp.screenBrightness < 0f) {
            runCatching {
                android.provider.Settings.System.getInt(contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS) / 255f
            }.getOrDefault(0.5f).coerceIn(0.02f, 1f)
        } else lp.screenBrightness
        lp.screenBrightness = (now + delta).coerceIn(0.02f, 1f)
        window.attributes = lp
        showHud(Icons.Rounded.Brightness6, "${(lp.screenBrightness * 100).toInt()}%", lp.screenBrightness)
    }

    private var volumeAcc = 0f
    private fun adjustVolume(delta: Float) {
        val am = getSystemService(AudioManager::class.java)
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        volumeAcc += delta * max
        val steps = volumeAcc.toInt()
        if (steps != 0) {
            volumeAcc -= steps
            am.setStreamVolume(AudioManager.STREAM_MUSIC, (am.getStreamVolume(AudioManager.STREAM_MUSIC) + steps).coerceIn(0, max), 0)
        }
        val frac = am.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max
        showHud(Icons.AutoMirrored.Rounded.VolumeUp, "${(frac * 100).toInt()}%", frac)
    }

    private fun bumpControls() {
        controlsVisible = true
        interactionTick++
    }

    private fun applySpeed(next: Float) {
        speed = next
        if (!boost2x) player.setPlaybackSpeed(next)
        bumpControls()
    }

    @Composable
    private fun PlayerScreen() {
        var draggingSeek by remember { mutableStateOf<Float?>(null) }

        // Smooth 250ms playback position ticker (runs only while playing)
        LaunchedEffect(isPlaying, currentIndex) {
            positionMs = player.currentPosition.coerceAtLeast(0L)
            lastPositionMs = positionMs
            val d0 = player.duration
            if (d0 > 0) {
                durationMs = d0
                lastDurationMs = d0
            }
            while (isPlaying) {
                delay(250)
                positionMs = player.currentPosition.coerceAtLeast(0L)
                lastPositionMs = positionMs
                val a = loopStartMs
                val b = loopEndMs
                if (a != null && b != null && b > a + 300L && positionMs >= b) {
                    player.seekTo(a)
                    positionMs = a
                }
                val d = player.duration
                if (d > 0) {
                    durationMs = d
                    lastDurationMs = d
                }
            }
        }

        // Auto-hide controls after 3.5s while playing; keep system bars synced with PiP state
        LaunchedEffect(controlsVisible, isPlaying, interactionTick, locked, inPip) {
            systemBars(show = controlsVisible && !inPip && !locked)
            if (controlsVisible && isPlaying && !locked && !inPip) {
                delay(3500)
                controlsVisible = false
            }
        }

        // Auto-clear transient HUD
        LaunchedEffect(hudTick) {
            if (hud != null) {
                delay(900)
                hud = null
            }
        }

        Box(Modifier.fillMaxSize().background(Color.Black)) {
            // 1. Hardware-accelerated Media3 video surface (zero XML controller clutter)
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                        player = this@PlayerActivity.player
                        useController = false
                        keepScreenOn = isPlaying
                        resizeMode = resizeOption.mode
                        playerView = this
                    }
                },
                update = { pv ->
                    pv.resizeMode = resizeOption.mode
                    pv.keepScreenOn = isPlaying
                },
                onRelease = { pv ->
                    pv.player = null
                    if (playerView === pv) playerView = null
                },
            )

            // 2. Full-screen Gesture Surface (Tap, Double-Tap ±10s, Long-Press 2×, Vertical Brightness/Volume, Horizontal Seek)
            if (!inPip) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .pointerInput(locked) {
                            detectTapGestures(
                                onTap = {
                                    controlsVisible = !controlsVisible
                                    interactionTick++
                                },
                                onDoubleTap = { offset ->
                                    if (locked) return@detectTapGestures
                                    if (offset.x < size.width / 2f) {
                                        player.seekBack()
                                        positionMs = player.currentPosition
                                        showHud(Icons.Rounded.Replay10, "-10s")
                                    } else {
                                        player.seekForward()
                                        positionMs = player.currentPosition
                                        showHud(Icons.Rounded.Forward10, "+10s")
                                    }
                                },
                                onLongPress = {
                                    if (locked) return@detectTapGestures
                                    boost2x = true
                                    player.setPlaybackSpeed(2f)
                                },
                                onPress = {
                                    try {
                                        tryAwaitRelease()
                                    } finally {
                                        if (boost2x) {
                                            boost2x = false
                                            player.setPlaybackSpeed(speed)
                                        }
                                    }
                                },
                            )
                        }
                        .pointerInput(locked, durationMs) {
                            if (locked) return@pointerInput
                            var axis = 0 // 0 = undecided, 1 = vertical (brightness/volume), 2 = horizontal (seek)
                            var left = true
                            var accX = 0f
                            var accY = 0f
                            var baseMs = 0L
                            var targetMs = 0L
                            detectDragGestures(
                                onDragStart = { startOffset ->
                                    axis = 0
                                    accX = 0f
                                    accY = 0f
                                    volumeAcc = 0f
                                    left = startOffset.x < size.width / 2f
                                    baseMs = player.currentPosition
                                    targetMs = baseMs
                                    if (boost2x) {
                                        boost2x = false
                                        player.setPlaybackSpeed(speed)
                                    }
                                },
                                onDragEnd = {
                                    if (axis == 2) {
                                        player.seekTo(targetMs)
                                        positionMs = targetMs
                                    }
                                    hud = null
                                },
                                onDragCancel = { hud = null },
                            ) { change, dragAmount ->
                                change.consume()
                                if (axis == 0) {
                                    accX += dragAmount.x
                                    accY += dragAmount.y
                                    val threshold = 18f
                                    if (kotlin.math.abs(accY) > threshold || kotlin.math.abs(accX) > threshold) {
                                        axis = if (kotlin.math.abs(accY) >= kotlin.math.abs(accX)) 1 else 2
                                    }
                                }
                                when (axis) {
                                    1 -> {
                                        val d = -dragAmount.y / size.height
                                        if (left) adjustBrightness(d) else adjustVolume(d * 1.5f)
                                    }
                                    2 -> {
                                        val dur = durationMs.coerceAtLeast(1L)
                                        val deltaMs = ((dragAmount.x / size.width) * 90_000f).toLong()
                                        targetMs = (targetMs + deltaMs).coerceIn(0L, dur)
                                        val diffSec = (targetMs - baseMs) / 1000L
                                        val sign = if (diffSec >= 0) "+" else ""
                                        showHud(
                                            Icons.Rounded.FastForward,
                                            "${Format.durationMs(targetMs)} ($sign${diffSec}s)",
                                            targetMs.toFloat() / dur,
                                        )
                                    }
                                }
                            }
                        },
                )
            }

            // 3. 2× Speed Boost Badge (while long-pressing)
            AnimatedVisibility(
                visible = boost2x && !inPip,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 18.dp),
            ) {
                Surface(shape = CircleShape, color = Color.Black.copy(alpha = 0.72f)) {
                    Row(
                        Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(Icons.Rounded.FastForward, null, Modifier.size(16.dp), tint = Brand.Lime)
                        Text(getString(R.string.speed_2x), color = Color.White, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }

            // 4. Visual Brightness / Volume / Seek HUD
            AnimatedVisibility(
                visible = hud != null && !inPip,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.Center),
            ) {
                hud?.let { state ->
                    Surface(shape = RoundedCornerShape(18.dp), color = Color.Black.copy(alpha = 0.76f)) {
                        Column(
                            Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(state.icon, null, Modifier.size(20.dp), tint = Brand.Lime)
                                Text(state.label, color = Color.White, style = MaterialTheme.typography.titleSmall)
                            }
                            state.progress?.let { frac ->
                                LinearProgressIndicator(
                                    progress = { frac.coerceIn(0f, 1f) },
                                    modifier = Modifier.width(120.dp).height(4.dp).clip(CircleShape),
                                    color = Brand.Lime,
                                    trackColor = Color.White.copy(alpha = 0.25f),
                                    strokeCap = StrokeCap.Round,
                                )
                            }
                        }
                    }
                }
            }

            // 5. Buffering spinner
            if (isBuffering && !inPip) {
                CircularProgressIndicator(
                    modifier = Modifier.align(Alignment.Center).size(44.dp),
                    color = Brand.Lime,
                    strokeWidth = 3.dp,
                )
            }

            // 6. Lock-Mode Unlock Pill (only visible when locked & user taps screen)
            AnimatedVisibility(
                visible = locked && controlsVisible && !inPip,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 28.dp),
            ) {
                Surface(
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.75f),
                    modifier = Modifier.clip(CircleShape).clickable {
                        locked = false
                        bumpControls()
                    },
                ) {
                    Row(
                        Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Rounded.LockOpen, null, Modifier.size(18.dp), tint = Brand.Lime)
                        Text(getString(R.string.player_unlock), color = Color.White, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }

            // 7. Full Cinema Controls Overlay (Top bar + Center Transport + Bottom Scrubber & Quick Pills)
            AnimatedVisibility(
                visible = controlsVisible && !locked && !inPip,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.fillMaxSize(),
            ) {
                Box(Modifier.fillMaxSize()) {
                    // Top Gradient & Header Bar
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .align(Alignment.TopCenter)
                            .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.78f), Color.Transparent)))
                            .statusBarsPadding()
                            .padding(horizontal = 6.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = { finish() }) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.back), tint = Color.White)
                        }
                        Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                            Text(
                                title.orEmpty(),
                                color = Color.White,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (playlistSize > 1) {
                                Text(
                                    "${currentIndex + 1} / $playlistSize",
                                    color = Color.White.copy(alpha = 0.7f),
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                        }
                        if (chapters.isNotEmpty()) {
                            IconButton(onClick = { showChapters = true; bumpControls() }) {
                                Icon(Icons.Rounded.Bookmarks, stringResource(R.string.player_chapters), tint = Color.White)
                            }
                        }
                        IconButton(onClick = {
                            pickSubtitles.launch(arrayOf("application/x-subrip", "text/vtt", "text/x-ssa", "application/octet-stream", "text/plain"))
                        }) {
                            Icon(Icons.Rounded.ClosedCaption, stringResource(R.string.player_load_subs), tint = if (externalSubs != null) Brand.Lime else Color.White)
                        }
                        if (Build.VERSION.SDK_INT >= 26) {
                            IconButton(onClick = { enterPip() }) {
                                Icon(Icons.Rounded.PictureInPictureAlt, stringResource(R.string.player_pip), tint = Color.White)
                            }
                        }
                        IconButton(onClick = { locked = true; controlsVisible = false }) {
                            Icon(Icons.Rounded.Lock, getString(R.string.player_lock), tint = Color.White)
                        }
                    }

                    // Center Transport Row (Prev, -10s, Play/Pause, +10s, Next)
                    Row(
                        Modifier.align(Alignment.Center),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        if (playlistSize > 1) {
                            IconButton(
                                onClick = { player.seekToPrevious(); bumpControls() },
                                enabled = currentIndex > 0,
                                modifier = Modifier.size(44.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)),
                            ) {
                                Icon(Icons.Rounded.SkipPrevious, getString(R.string.music_previous), tint = Color.White, modifier = Modifier.size(26.dp))
                            }
                        }
                        IconButton(
                            onClick = {
                                player.seekBack()
                                positionMs = player.currentPosition
                                bumpControls()
                            },
                            modifier = Modifier.size(48.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)),
                        ) {
                            Icon(Icons.Rounded.Replay10, getString(R.string.back_10), tint = Color.White, modifier = Modifier.size(28.dp))
                        }
                        Surface(
                            shape = CircleShape,
                            color = Brand.Lime,
                            modifier = Modifier.size(66.dp).clip(CircleShape).clickable {
                                togglePlay()
                                bumpControls()
                            },
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    contentDescription = getString(if (isPlaying) R.string.pause else R.string.music_play),
                                    tint = Brand.Ink,
                                    modifier = Modifier.size(36.dp),
                                )
                            }
                        }
                        IconButton(
                            onClick = {
                                player.seekForward()
                                positionMs = player.currentPosition
                                bumpControls()
                            },
                            modifier = Modifier.size(48.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)),
                        ) {
                            Icon(Icons.Rounded.Forward10, getString(R.string.forward_10), tint = Color.White, modifier = Modifier.size(28.dp))
                        }
                        if (playlistSize > 1) {
                            IconButton(
                                onClick = { player.seekToNext(); bumpControls() },
                                enabled = currentIndex < playlistSize - 1,
                                modifier = Modifier.size(44.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)),
                            ) {
                                Icon(Icons.Rounded.SkipNext, getString(R.string.music_next), tint = Color.White, modifier = Modifier.size(26.dp))
                            }
                        }
                    }

                    // Bottom Gradient, Smooth Scrubber & Quick Controls
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter)
                            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f))))
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        val dur = durationMs.coerceAtLeast(1L)
                        val frac = draggingSeek ?: (positionMs.toFloat() / dur).coerceIn(0f, 1f)
                        val displayPosMs = (frac * dur).toLong()
                        val remainingMs = (dur - displayPosMs).coerceAtLeast(0L)

                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(Format.durationMs(displayPosMs), color = Color.White, style = MaterialTheme.typography.labelMedium)
                            Text(
                                if (showRemaining) "-${Format.durationMs(remainingMs)}" else Format.durationMs(durationMs),
                                color = Color.White.copy(alpha = 0.85f),
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.clickable { showRemaining = !showRemaining; bumpControls() },
                            )
                        }

                        Slider(
                            value = frac,
                            onValueChange = { draggingSeek = it; interactionTick++ },
                            onValueChangeFinished = {
                                draggingSeek?.let {
                                    val target = (it * dur).toLong()
                                    player.seekTo(target)
                                    positionMs = target
                                }
                                draggingSeek = null
                                bumpControls()
                            },
                            colors = SliderDefaults.colors(
                                thumbColor = Brand.Lime,
                                activeTrackColor = Brand.Lime,
                                inactiveTrackColor = Color.White.copy(alpha = 0.3f),
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )

                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CinemaChip(
                                icon = Icons.Rounded.Speed,
                                label = if (speed == 1f) "1×" else "${speed}×",
                                highlighted = speed != 1f,
                                onClick = { showSpeedDialog = true; bumpControls() },
                            )
                            CinemaChip(
                                icon = Icons.Rounded.AspectRatio,
                                label = getString(resizeOption.label),
                                highlighted = resizeOption != ResizeOption.FIT,
                                onClick = {
                                    val next = ResizeOption.entries[(resizeOption.ordinal + 1) % ResizeOption.entries.size]
                                    resizeOption = next
                                    showHud(Icons.Rounded.AspectRatio, getString(next.label))
                                    bumpControls()
                                },
                            )
                            CinemaChip(
                                icon = Icons.Rounded.ScreenRotation,
                                label = stringResource(R.string.player_rotate),
                                onClick = {
                                    requestedOrientation = if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE)
                                        ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                                    bumpControls()
                                },
                            )
                            CinemaChip(
                                icon = Icons.Rounded.FastForward,
                                label = when {
                                    loopStartMs == null -> "A-B"
                                    loopEndMs == null -> "A: ${Format.durationMs(loopStartMs!!)} · Set B"
                                    else -> "Loop ${Format.durationMs(loopStartMs!!)}–${Format.durationMs(loopEndMs!!)}"
                                },
                                highlighted = loopStartMs != null,
                                onClick = {
                                    val cur = player.currentPosition.coerceAtLeast(0L)
                                    when {
                                        loopStartMs == null -> {
                                            loopStartMs = cur
                                            showHud(Icons.Rounded.FastForward, "Loop A set: ${Format.durationMs(cur)}")
                                        }
                                        loopEndMs == null -> {
                                            if (cur > loopStartMs!! + 300L) {
                                                loopEndMs = cur
                                                player.seekTo(loopStartMs!!)
                                                showHud(Icons.Rounded.FastForward, "A-B Loop active")
                                            } else {
                                                loopStartMs = null
                                            }
                                        }
                                        else -> {
                                            loopStartMs = null
                                            loopEndMs = null
                                            showHud(Icons.Rounded.FastForward, "A-B Loop off")
                                        }
                                    }
                                    bumpControls()
                                },
                            )
                            player.currentMediaItem?.mediaId?.let { id ->
                                val parsed = PlaybackUri.parse(id)
                                val itemMime = contentResolver.getType(parsed) ?: "video/mp4"
                                CinemaChip(
                                    icon = Icons.AutoMirrored.Rounded.OpenInNew,
                                    label = stringResource(R.string.editor_edit_video),
                                    onClick = { com.klipzu.app.editor.VideoEditorActivity.start(this@PlayerActivity, listOf(parsed), listOf(itemMime), listOfNotNull(title)) },
                                )
                                CinemaChip(
                                    icon = Icons.AutoMirrored.Rounded.OpenInNew,
                                    label = "Trim",
                                    onClick = { com.klipzu.app.trim.TrimActivity.start(this@PlayerActivity, parsed, itemMime, title) },
                                )
                                CinemaChip(
                                    icon = Icons.AutoMirrored.Rounded.OpenInNew,
                                    label = "Studio",
                                    onClick = { com.klipzu.app.studio.StudioActivity.start(this@PlayerActivity, parsed, itemMime, title) },
                                )
                                CinemaChip(
                                    icon = Icons.AutoMirrored.Rounded.OpenInNew,
                                    label = stringResource(R.string.open_with),
                                    onClick = { Open.external(this@PlayerActivity, parsed, itemMime) },
                                )
                            }
                        }
                    }
                }
            }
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
                                    applySpeed(sp)
                                    showSpeedDialog = false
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
                confirmButton = { TextButton(onClick = { showSpeedDialog = false }) { Text(stringResource(R.string.close)) } },
            )
        }
        if (showChapters) ChaptersDialog()
        error?.let { ErrorDialog(it) }
    }

    @Composable
    private fun CinemaChip(icon: ImageVector, label: String, highlighted: Boolean = false, onClick: () -> Unit) {
        Surface(
            shape = CircleShape,
            color = if (highlighted) Brand.Lime.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.14f),
            modifier = Modifier.clip(CircleShape).clickable(onClick = onClick),
        ) {
            Row(
                Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(icon, null, Modifier.size(16.dp), tint = if (highlighted) Brand.Lime else Color.White)
                Text(label, color = if (highlighted) Brand.Lime else Color.White, style = MaterialTheme.typography.labelMedium)
            }
        }
    }

    @Composable
    private fun ChaptersDialog() {
        AlertDialog(
            onDismissRequest = { showChapters = false },
            title = { Text(stringResource(R.string.player_chapters)) },
            text = {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    itemsIndexed(chapters) { i, ch ->
                        Row(Modifier.fillMaxWidth().clickable { player.seekTo((ch.startSec * 1000).toLong()); showChapters = false; bumpControls() }.padding(vertical = 10.dp)) {
                            Text(Format.duration(ch.startSec.coerceAtLeast(0.001)) ?: "0:00", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(end = 12.dp))
                            Text(ch.title.ifBlank { getString(R.string.player_chapter_n, i + 1) }, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showChapters = false }) { Text(stringResource(R.string.close)) } },
        )
    }

    private var fixingCodec by mutableStateOf(false)

    private fun reencodeAndPlay(uri: Uri) {
        if (fixingCodec) return
        fixingCodec = true
        lifecycleScope.launch {
            val fixed = withContext(Dispatchers.IO) {
                runCatching {
                    val workDir = File(cacheDir, "player_fix").apply { mkdirs() }
                    val staged = File(workDir, "src_${System.currentTimeMillis()}.mp4")
                    contentResolver.openInputStream(uri)?.use { input ->
                        staged.outputStream().use { out -> input.copyTo(out) }
                    } ?: error("Cannot read video")
                    val outFile = File(workDir, "fixed_${System.currentTimeMillis()}.mp4")
                    try {
                        Ffmpeg.encode(applicationContext) { codec ->
                            listOf("-i", staged.absolutePath) + codec + listOf("-c:a", "aac", "-b:a", "192k", "-movflags", "+faststart", outFile.absolutePath)
                        }
                        outFile
                    } finally {
                        staged.delete()
                    }
                }.getOrNull()
            }
            fixingCodec = false
            if (fixed != null && fixed.isFile && fixed.length() > 0L) {
                val fixedUri = Uri.fromFile(fixed)
                error = null
                uris = listOf(fixedUri)
                currentIndex = 0
                MusicPlayer.pause()
                player.setMediaItem(MediaItem.Builder().setUri(fixedUri).setMediaId(fixedUri.toString()).build())
                player.prepare()
                player.playWhenReady = true
                player.play()
            } else {
                Toast.makeText(this@PlayerActivity, R.string.player_err_title, Toast.LENGTH_SHORT).show()
            }
        }
    }

    @Composable
    private fun ErrorDialog(message: String) {
        val curUri = player.currentMediaItem?.mediaId?.let(PlaybackUri::parse)
        AlertDialog(
            onDismissRequest = { if (!fixingCodec) error = null },
            title = { Text(stringResource(R.string.player_err_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(message)
                    if (fixingCodec) {
                        Text(stringResource(R.string.player_fixing_codec), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(enabled = !fixingCodec, onClick = { togglePlay() }) {
                        Text(stringResource(R.string.retry))
                    }
                    if (curUri != null) {
                        TextButton(enabled = !fixingCodec, onClick = { reencodeAndPlay(curUri) }) {
                            Text(stringResource(R.string.player_fix_reencode))
                        }
                    }
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (curUri != null) {
                        TextButton(enabled = !fixingCodec, onClick = { Open.external(this@PlayerActivity, curUri, contentResolver.getType(curUri) ?: "video/*") }) {
                            Icon(Icons.AutoMirrored.Rounded.OpenInNew, null); Text(" " + stringResource(R.string.open_with))
                        }
                    }
                    TextButton(enabled = !fixingCodec, onClick = { error = null; finish() }) { Text(stringResource(R.string.close)) }
                }
            },
        )
    }
}
