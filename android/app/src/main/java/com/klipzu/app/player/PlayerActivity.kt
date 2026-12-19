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
import android.util.Rational
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material.icons.rounded.ClosedCaption
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
import androidx.media3.ui.PlayerView
import com.klipzu.app.R
import com.klipzu.app.data.AppSettings
import com.klipzu.app.data.Chapter
import com.klipzu.app.data.History
import com.klipzu.app.data.Settings
import com.klipzu.app.db.KlipzuDb
import com.klipzu.app.db.PlaybackEntity
import com.klipzu.app.ui.Format
import com.klipzu.app.ui.Open
import com.klipzu.app.ui.theme.KlipzuTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Klipzu's video player (Media3 ExoPlayer). Plays local files only, so it works offline.
 * Built-in controls: play/pause, seek, previous/next, speed, audio and subtitle tracks.
 * On top: chapters, your own subtitle file, picture-in-picture, rotation, and gestures
 * (double-tap the sides to skip 10 s, swipe up/down on the left for brightness, right for volume).
 */
@androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])
class PlayerActivity : ComponentActivity() {
    companion object {
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_LIST = "list"

        fun start(context: Context, uri: Uri, title: String?, playlist: List<Uri> = emptyList()) {
            context.startActivity(
                Intent(context, PlayerActivity::class.java).setData(uri)
                    .putExtra(EXTRA_TITLE, title)
                    .putExtra(EXTRA_LIST, ArrayList(playlist.map { it.toString() }))
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    private lateinit var player: ExoPlayer
    private lateinit var view: PlayerView
    private lateinit var gestures: ComposeView
    private var settings = AppSettings()
    private var title by mutableStateOf<String?>(null)
    private var controlsVisible by mutableStateOf(true)
    private var chapters by mutableStateOf<List<Chapter>>(emptyList())
    private var showChapters by mutableStateOf(false)
    private var error by mutableStateOf<String?>(null)
    private var hud by mutableStateOf<String?>(null)
    private var inPip by mutableStateOf(false)
    private var rotatedOnce = false
    private var uris: List<Uri> = emptyList()
    private var externalSubs: Uri? = null

    private val pickSubtitles = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(::loadSubtitles) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        volumeControlStream = AudioManager.STREAM_MUSIC

        player = ExoPlayer.Builder(this)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .build()
        player.addListener(object : Player.Listener {
            override fun onPlayerError(e: PlaybackException) { error = describe(e) }
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) { onItemChanged() }
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                // Wide video: turn to landscape once, like other players (the rotate button undoes it).
                if (!rotatedOnce && videoSize.width > videoSize.height && videoSize.height > 0) {
                    rotatedOnce = true
                    requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                }
                updatePip()
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) { if (!isPlaying) savePosition() }
        })

        view = PlayerView(this).apply {
            player = this@PlayerActivity.player
            useController = true
            setShowSubtitleButton(true)
            setShowNextButton(true)
            setShowPreviousButton(true)
            setShowShuffleButton(false)
            setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { v ->
                controlsVisible = v == android.view.View.VISIBLE
                gestures.visibility = if (controlsVisible) android.view.View.GONE else android.view.View.VISIBLE
                systemBars(show = controlsVisible)
            })
            keepScreenOn = true
        }
        gestures = ComposeView(this).apply { setContent { GestureLayer() } }
        val top = ComposeView(this).apply { setContent { KlipzuTheme(settings.theme, false) { TopBar() } } }
        val root = FrameLayout(this).apply {
            addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(gestures, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(top, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))
        }
        gestures.visibility = android.view.View.GONE
        setContentView(root)
        load(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        savePosition()
        setIntent(intent)
        load(intent)
    }

    private fun load(intent: Intent) {
        val uri = intent.data ?: return finish()
        val list = intent.getStringArrayListExtra(EXTRA_LIST).orEmpty().map(Uri::parse)
        uris = if (uri in list) list else listOf(uri)
        externalSubs = null
        error = null
        lifecycleScope.launch {
            settings = Settings(applicationContext).current()
            player.setMediaItems(uris.map { MediaItem.Builder().setUri(it).setMediaId(it.toString()).build() }, uris.indexOf(uri).coerceAtLeast(0), 0)
            player.setPlaybackSpeed(settings.playbackSpeed.coerceIn(0.25f, 3f))
            player.prepare()
            resumePosition(uri)
            player.play()
            title = intent.getStringExtra(EXTRA_TITLE) ?: titleOf(uri)
            onItemChanged()
        }
    }

    private fun titleOf(uri: Uri): String? = runCatching {
        contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull()?.substringBeforeLast('.')

    /** Chapters and the title of the file now playing (chapters come from the site, saved with the download). */
    private fun onItemChanged() {
        val id = player.currentMediaItem?.mediaId ?: return
        val item = History.items.value.firstOrNull { d -> d.files.any { it.uri == id } }
        chapters = item?.chapters.orEmpty()
        title = item?.title ?: titleOf(Uri.parse(id)) ?: title
    }

    private suspend fun resumePosition(uri: Uri) {
        if (!settings.resumePlayback) return
        val saved = withContext(Dispatchers.IO) { KlipzuDb.get(applicationContext).playback().get(uri.toString()) } ?: return
        // Not worth resuming in the first or last seconds.
        if (saved.positionMs > 5_000 && (saved.durationMs <= 0 || saved.positionMs < saved.durationMs - 5_000)) player.seekTo(saved.positionMs)
    }

    private fun savePosition() {
        val id = player.currentMediaItem?.mediaId ?: return
        val pos = player.currentPosition
        val dur = player.duration.takeIf { it > 0 } ?: 0
        val speed = player.playbackParameters.speed
        lifecycleScope.launch(Dispatchers.IO) {
            val dao = KlipzuDb.get(applicationContext).playback()
            if (dur > 0 && pos >= dur - 5_000) dao.clear(id) else dao.save(PlaybackEntity(id, pos, dur, System.currentTimeMillis()))
            if (speed != settings.playbackSpeed) Settings(applicationContext).update { it.copy(playbackSpeed = speed) }
        }
    }

    private fun describe(e: PlaybackException): String = when (e.errorCode) {
        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND, PlaybackException.ERROR_CODE_IO_NO_PERMISSION -> getString(R.string.player_err_missing)
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED, PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES, PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED -> getString(R.string.player_err_codec)
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED, PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED -> getString(R.string.player_err_format)
        else -> getString(R.string.player_err_generic, e.errorCodeName)
    }

    /** Adds a subtitle file you picked (SRT, VTT, ASS) to the video now playing. */
    private fun loadSubtitles(sub: Uri) {
        val item = player.currentMediaItem ?: return
        val name = titleOf(sub).orEmpty() + (contentResolver.getType(sub) ?: "")
        val mime = when {
            name.contains("vtt", true) -> MimeTypes.TEXT_VTT
            name.contains("ass", true) || name.contains("ssa", true) -> MimeTypes.TEXT_SSA
            else -> MimeTypes.APPLICATION_SUBRIP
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
        // Android only allows ratios between 1:2.39 and 2.39:1.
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
        // Leaving with Home while a video plays: keep watching in a small window (Android 12+ does this itself).
        if (Build.VERSION.SDK_INT in 26..30 && player.isPlaying) enterPip()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip = isInPictureInPictureMode
        view.useController = !isInPictureInPictureMode
        if (isInPictureInPictureMode) view.hideController()
    }

    override fun onStop() {
        super.onStop()
        savePosition()
        // Closed from picture-in-picture, or left the app: stop the sound.
        if (!inPip) player.pause()
    }

    override fun onDestroy() {
        savePosition()
        player.release()
        super.onDestroy()
    }

    private fun brightness(delta: Float) {
        val lp = window.attributes
        val now = if (lp.screenBrightness < 0) 0.5f else lp.screenBrightness
        lp.screenBrightness = (now + delta).coerceIn(0.02f, 1f)
        window.attributes = lp
        hud = getString(R.string.player_brightness, (lp.screenBrightness * 100).toInt())
    }

    private var volumeAcc = 0f
    private fun volume(delta: Float) {
        val am = getSystemService(AudioManager::class.java)
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        volumeAcc += delta * max
        val steps = volumeAcc.toInt()
        if (steps != 0) {
            volumeAcc -= steps
            am.setStreamVolume(AudioManager.STREAM_MUSIC, (am.getStreamVolume(AudioManager.STREAM_MUSIC) + steps).coerceIn(0, max), 0)
        }
        hud = getString(R.string.player_volume, am.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / max.coerceAtLeast(1))
    }

    /** Taps and swipes while the controls are hidden (they're also reachable with a single tap). */
    @Composable
    private fun GestureLayer() {
        Box(
            Modifier.fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { view.showController() },
                        onDoubleTap = { o ->
                            if (o.x < size.width / 2) { player.seekBack(); hud = getString(R.string.player_back_10) }
                            else { player.seekForward(); hud = getString(R.string.player_forward_10) }
                        },
                    )
                }
                .pointerInput(Unit) {
                    var left = true
                    detectVerticalDragGestures(
                        onDragStart = { o -> left = o.x < size.width / 2 },
                        onDragEnd = { hud = null },
                        onDragCancel = { hud = null },
                    ) { _, dy ->
                        val d = -dy / size.height
                        if (left) brightness(d) else volume(d * 1.5f)
                    }
                },
        ) {
            hud?.let {
                Surface(Modifier.align(Alignment.Center), shape = MaterialTheme.shapes.medium, color = Color.Black.copy(alpha = 0.6f)) {
                    Text(it, color = Color.White, modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
                }
            }
        }
    }

    @Composable
    private fun TopBar() {
        if (!controlsVisible || inPip) return
        Row(
            Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.7f), Color.Transparent)))
                .statusBarsPadding().padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { finish() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.back), tint = Color.White) }
            Text(title.orEmpty(), color = Color.White, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (chapters.isNotEmpty()) IconButton(onClick = { showChapters = true }) { Icon(Icons.Rounded.Bookmarks, stringResource(R.string.player_chapters), tint = Color.White) }
            IconButton(onClick = { pickSubtitles.launch(arrayOf("application/x-subrip", "text/vtt", "text/x-ssa", "application/octet-stream", "text/plain")) }) {
                Icon(Icons.Rounded.ClosedCaption, stringResource(R.string.player_load_subs), tint = Color.White)
            }
            IconButton(onClick = {
                requestedOrientation = if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE)
                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            }) { Icon(Icons.Rounded.ScreenRotation, stringResource(R.string.player_rotate), tint = Color.White) }
            if (Build.VERSION.SDK_INT >= 26) IconButton(onClick = { enterPip() }) { Icon(Icons.Rounded.PictureInPictureAlt, stringResource(R.string.player_pip), tint = Color.White) }
        }
        if (showChapters) ChaptersDialog()
        error?.let { ErrorDialog(it) }
    }

    @Composable
    private fun ChaptersDialog() {
        AlertDialog(
            onDismissRequest = { showChapters = false },
            title = { Text(stringResource(R.string.player_chapters)) },
            text = {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    itemsIndexed(chapters) { i, ch ->
                        Row(Modifier.fillMaxWidth().clickable { player.seekTo((ch.startSec * 1000).toLong()); showChapters = false }.padding(vertical = 10.dp)) {
                            Text(Format.duration(ch.startSec.coerceAtLeast(0.001)) ?: "0:00", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(end = 12.dp))
                            Text(ch.title.ifBlank { getString(R.string.player_chapter_n, i + 1) }, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showChapters = false }) { Text(stringResource(R.string.close)) } },
        )
    }

    @Composable
    private fun ErrorDialog(message: String) {
        AlertDialog(
            onDismissRequest = { error = null },
            title = { Text(stringResource(R.string.player_err_title)) },
            text = { Column { Text(message) } },
            confirmButton = { TextButton(onClick = { error = null; finish() }) { Text(stringResource(R.string.close)) } },
            dismissButton = {
                player.currentMediaItem?.mediaId?.let { id ->
                    TextButton(onClick = { Open.external(this@PlayerActivity, Uri.parse(id), contentResolver.getType(Uri.parse(id)) ?: "video/*") }) {
                        Icon(Icons.AutoMirrored.Rounded.OpenInNew, null); Text(" " + stringResource(R.string.open_with))
                    }
                }
            },
        )
    }
}
