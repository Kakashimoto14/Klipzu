package com.klipzu.app.music

import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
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
    val sleepEndMs: Long = 0L,
    val error: String? = null,
) {
    val hasSleepTimer: Boolean get() = sleepEndMs > System.currentTimeMillis()
    override fun equals(other: Any?) = other is NowPlaying && other.hashCode() == hashCode()
    override fun hashCode(): Int = listOf(connected, hasMedia, isPlaying, title, artist, album, artwork?.size, uri, durationMs, shuffle, repeat, speed, queue, index, sleepEndMs, error).hashCode()
}

/**
 * The app's side of the music player: a Media3 controller connected to [MusicService].
 * Every button here really drives the player in the service, plus sleep timer and relative seeking.
 */
object MusicPlayer {
    private var controller: MediaController? = null
    private var connecting = false
    private val pending = mutableListOf<(MediaController) -> Unit>()
    private val _state = MutableStateFlow(NowPlaying())
    val state: StateFlow<NowPlaying> = _state

    private val mainHandler = Handler(Looper.getMainLooper())
    private var sleepEndAtMs: Long = 0L
    private val sleepRunnable = Runnable {
        sleepEndAtMs = 0L
        controller?.pause()
        publish()
    }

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
        val activeSleep = if (sleepEndAtMs > System.currentTimeMillis()) sleepEndAtMs else 0L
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
            sleepEndMs = activeSleep,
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

    fun pause() { controller?.pause() }
    fun next() { controller?.seekToNext() }
    fun previous() { controller?.seekToPrevious() }
    fun seekTo(ms: Long) { controller?.seekTo(ms.coerceAtLeast(0L)) }
    fun seekRelative(deltaMs: Long) {
        controller?.let { c ->
            val dur = c.duration.takeIf { it > 0 } ?: Long.MAX_VALUE
            c.seekTo((c.currentPosition + deltaMs).coerceIn(0L, dur))
        }
    }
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

    /** Pauses music automatically after [minutes] minutes (0 cancels the sleep timer). */
    fun setSleepTimer(minutes: Int) {
        mainHandler.removeCallbacks(sleepRunnable)
        sleepAfterTrack = false
        if (minutes <= 0) {
            sleepEndAtMs = 0L
        } else {
            val delayMs = minutes * 60_000L
            sleepEndAtMs = System.currentTimeMillis() + delayMs
            mainHandler.postDelayed(sleepRunnable, delayMs)
        }
        publish()
    }

    @Volatile private var sleepAfterTrack = false

    /** Pauses automatically as soon as the current track finishes. */
    fun setSleepAfterTrack(on: Boolean) {
        mainHandler.removeCallbacks(sleepRunnable)
        sleepEndAtMs = 0L
        sleepAfterTrack = on
        publish()
    }

    internal fun onTrackTransition() {
        if (sleepAfterTrack) {
            sleepAfterTrack = false
            controller?.pause()
            publish()
        }
    }

    fun removeAt(index: Int) { controller?.removeMediaItem(index) }
    fun move(from: Int, to: Int) {
        val c = controller ?: return
        if (to < 0 || to >= c.mediaItemCount) return
        c.moveMediaItem(from, to)
    }
    fun stop() {
        setSleepTimer(0)
        controller?.let { it.stop(); it.clearMediaItems() }
    }
    fun clearError() { _state.value = _state.value.copy(error = null) }
}

/** A single timestamped lyric line from a `.lrc` file. */
data class LrcLine(val timeMs: Long, val text: String)

/** Pure JVM-testable parser for standard `[mm:ss.xx]` synced `.lrc` lyrics files. */
object LrcParser {
    private val tag = Regex("\\[(\\d{1,3}):(\\d{2})(?:[.:](\\d{1,3}))?]")

    fun parse(raw: String): List<LrcLine> {
        val out = ArrayList<LrcLine>()
        raw.lineSequence().forEach { line ->
            val matches = tag.findAll(line).toList()
            if (matches.isEmpty()) return@forEach
            val text = line.replace(tag, "").trim()
            if (text.isEmpty()) return@forEach
            for (m in matches) {
                val min = m.groupValues[1].toLongOrNull() ?: continue
                val sec = m.groupValues[2].toLongOrNull() ?: continue
                val fracRaw = m.groupValues[3]
                val ms = when (fracRaw.length) {
                    0 -> 0L
                    1 -> (fracRaw.toLongOrNull() ?: 0L) * 100L
                    2 -> (fracRaw.toLongOrNull() ?: 0L) * 10L
                    else -> fracRaw.take(3).toLongOrNull() ?: 0L
                }
                out += LrcLine(min * 60_000L + sec * 1_000L + ms, text)
            }
        }
        return out.sortedBy { it.timeMs }
    }

    /** Returns the active lyric index at [positionMs], or -1 before the first line. */
    fun activeIndex(lines: List<LrcLine>, positionMs: Long): Int {
        var lo = 0; var hi = lines.lastIndex; var ans = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (lines[mid].timeMs <= positionMs) { ans = mid; lo = mid + 1 } else hi = mid - 1
        }
        return ans
    }
}
