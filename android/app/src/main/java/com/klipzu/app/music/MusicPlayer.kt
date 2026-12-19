package com.klipzu.app.music

import android.content.ComponentName
import android.content.Context
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** What the music screens show. Positions come from [MusicPlayer.position], read while visible. */
data class NowPlaying(
    val connected: Boolean = false,
    val hasMedia: Boolean = false,
    val isPlaying: Boolean = false,
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val artwork: ByteArray? = null,
    val uri: String? = null,
    val durationMs: Long = 0,
    val shuffle: Boolean = false,
    val repeat: Int = Player.REPEAT_MODE_OFF,
    val speed: Float = 1f,
    val queue: List<Track> = emptyList(),
    val index: Int = 0,
    val error: String? = null,
) {
    override fun equals(other: Any?) = other is NowPlaying && other.hashCode() == hashCode()
    override fun hashCode(): Int = listOf(connected, hasMedia, isPlaying, title, artist, album, artwork?.size, uri, durationMs, shuffle, repeat, speed, queue, index, error).hashCode()
}

/**
 * The app's side of the music player: a Media3 controller connected to [MusicService].
 * Every button here really drives the player in the service.
 */
object MusicPlayer {
    private var controller: MediaController? = null
    private var connecting = false
    private val pending = mutableListOf<(MediaController) -> Unit>()
    private val _state = MutableStateFlow(NowPlaying())
    val state: StateFlow<NowPlaying> = _state

    /** Connects to the music service (starting it if needed). Safe to call often. */
    fun connect(context: Context) {
        if (controller != null || connecting) return
        connecting = true
        val app = context.applicationContext
        val token = SessionToken(app, ComponentName(app, MusicService::class.java))
        val future = MediaController.Builder(app, token).buildAsync()
        future.addListener({
            connecting = false
            val c = runCatching { future.get() }.getOrNull() ?: return@addListener
            controller = c
            c.addListener(object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) = publish()
                override fun onPlayerError(error: PlaybackException) {
                    _state.value = _state.value.copy(error = error.errorCodeName)
                }
            })
            publish()
            pending.forEach { it(c) }
            pending.clear()
        }, ContextCompat.getMainExecutor(app))
    }

    private fun withController(context: Context, block: (MediaController) -> Unit) {
        controller?.let { block(it); return }
        pending += block
        connect(context)
    }

    private fun publish() {
        val c = controller ?: return
        val m: MediaMetadata = c.mediaMetadata
        val queue = (0 until c.mediaItemCount).map { i ->
            val item: MediaItem = c.getMediaItemAt(i)
            Track(item.mediaId, item.mediaMetadata.title?.toString(), item.mediaMetadata.artist?.toString(), item.mediaMetadata.albumTitle?.toString(), 0)
        }
        _state.value = NowPlaying(
            connected = true,
            hasMedia = c.mediaItemCount > 0,
            isPlaying = c.isPlaying,
            title = m.title?.toString() ?: m.displayTitle?.toString(),
            artist = m.artist?.toString(),
            album = m.albumTitle?.toString(),
            artwork = m.artworkData,
            uri = c.currentMediaItem?.mediaId,
            durationMs = c.duration.coerceAtLeast(0),
            shuffle = c.shuffleModeEnabled,
            repeat = c.repeatMode,
            speed = c.playbackParameters.speed,
            queue = queue,
            index = c.currentMediaItemIndex,
            error = if (c.playerError != null) _state.value.error else null,
        )
    }

    /** Current position in ms (read it on a timer while a screen shows it). */
    fun position(): Long = controller?.currentPosition ?: 0

    fun play(context: Context, tracks: List<Track>, startIndex: Int = 0) {
        if (tracks.isEmpty()) return
        withController(context) { c ->
            c.setMediaItems(tracks.map { it.toMediaItem() }, startIndex.coerceIn(0, tracks.lastIndex), 0)
            c.prepare()
            c.play()
        }
    }

    fun addToQueue(context: Context, tracks: List<Track>, next: Boolean = false) = withController(context) { c ->
        val items = tracks.map { it.toMediaItem() }
        if (next && c.mediaItemCount > 0) c.addMediaItems(c.currentMediaItemIndex + 1, items) else c.addMediaItems(items)
        if (c.playbackState == Player.STATE_IDLE) c.prepare()
    }

    fun toggle() { controller?.let { if (it.isPlaying) it.pause() else { if (it.playbackState == Player.STATE_IDLE) it.prepare(); it.play() } } }
    fun next() { controller?.seekToNext() }
    fun previous() { controller?.seekToPrevious() }
    fun seekTo(ms: Long) { controller?.seekTo(ms) }
    fun playAt(index: Int) { controller?.let { it.seekTo(index, 0); it.play() } }
    fun setShuffle(on: Boolean) { controller?.shuffleModeEnabled = on }
    fun cycleRepeat() {
        controller?.let {
            it.repeatMode = when (it.repeatMode) {
                Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                else -> Player.REPEAT_MODE_OFF
            }
        }
    }
    fun setSpeed(speed: Float) { controller?.setPlaybackSpeed(speed) }
    fun removeAt(index: Int) { controller?.removeMediaItem(index) }
    fun move(from: Int, to: Int) {
        val c = controller ?: return
        if (to < 0 || to >= c.mediaItemCount) return
        c.moveMediaItem(from, to)
    }
    fun stop() { controller?.let { it.stop(); it.clearMediaItems() } }
    fun clearError() { _state.value = _state.value.copy(error = null) }
}
