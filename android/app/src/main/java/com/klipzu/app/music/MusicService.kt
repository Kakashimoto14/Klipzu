package com.klipzu.app.music

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Size
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.klipzu.app.R
import com.klipzu.app.audio.MixerAudioProcessor
import com.klipzu.app.audio.MixerStore
import com.klipzu.app.data.History
import com.klipzu.app.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.ByteArrayOutputStream
import java.io.File

/** One song in the queue. [uri] is a content:// link to the file on the phone. */
@Serializable
data class Track(val uri: String, val title: String?, val artist: String?, val album: String?, val durationMs: Long) {
    fun toMediaItem(artworkBytes: ByteArray? = null): MediaItem = MediaItem.Builder()
        .setMediaId(uri)
        .setUri(Uri.parse(uri))
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title ?: "Audio track")
                .setDisplayTitle(title ?: "Audio track")
                .setArtist(artist ?: "Klipzu")
                .setAlbumTitle(album)
                .apply {
                    if (artworkBytes != null && artworkBytes.isNotEmpty()) {
                        setArtworkData(artworkBytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
                    }
                }
                .setIsPlayable(true)
                .setIsBrowsable(false)
                .build()
        )
        .build()
}

/** The saved queue, so music picks up where it was after Klipzu is closed. */
@Serializable
data class SavedQueue(val tracks: List<Track>, val index: Int, val positionMs: Long, val shuffle: Boolean, val repeat: Int, val speed: Float)

/**
 * Plays music in the background with Media3: rich lock screen & notification player with high-res
 * album artwork, seekbar scrubber, skip ±10s, shuffle/repeat toggles, and Bluetooth/headset controls.
 * Pauses itself when headphones are unplugged or another app takes audio focus.
 */
class MusicService : MediaSessionService() {
    companion object {
        private const val ACTION_REWIND_10 = "com.klipzu.app.music.REWIND_10"
        private const val ACTION_FORWARD_10 = "com.klipzu.app.music.FORWARD_10"
        private const val ACTION_TOGGLE_SHUFFLE = "com.klipzu.app.music.TOGGLE_SHUFFLE"
        private const val ACTION_CYCLE_REPEAT = "com.klipzu.app.music.CYCLE_REPEAT"
    }

    private var session: MediaSession? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val queueFile by lazy { File(filesDir, "music-queue.json") }
    private val artCache = object : LinkedHashMap<String, ByteArray>(24, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>?): Boolean = size > 24
    }

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        MixerStore.init(this)

        // Brand the notification & lockscreen player with Klipzu's icon.
        val notificationProvider = DefaultMediaNotificationProvider.Builder(this)
            .build()
            .apply { setSmallIcon(R.drawable.ic_stat_klipzu) }
        setMediaNotificationProvider(notificationProvider)

        val player = ExoPlayer.Builder(this, mixerRenderers())
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .setSeekBackIncrementMs(10_000L)
            .setSeekForwardIncrementMs(10_000L)
            .build()

        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                if (player.hasNextMediaItem()) {
                    player.seekToNextMediaItem()
                    player.prepare()
                    player.play()
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (!isPlaying) save(player)
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                save(player)
                if (mediaItem != null) enrichArtwork(player, player.currentMediaItemIndex, mediaItem)
            }

            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                updateLockscreenButtons(player)
                save(player)
            }

            override fun onRepeatModeChanged(repeatMode: Int) {
                updateLockscreenButtons(player)
                save(player)
            }
        })

        val open = PendingIntent.getActivity(
            this, 7, Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_TAB, "music")
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val callback = object : MediaSession.Callback {
            override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
                val sessionCommands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
                    .add(SessionCommand(ACTION_REWIND_10, Bundle.EMPTY))
                    .add(SessionCommand(ACTION_FORWARD_10, Bundle.EMPTY))
                    .add(SessionCommand(ACTION_TOGGLE_SHUFFLE, Bundle.EMPTY))
                    .add(SessionCommand(ACTION_CYCLE_REPEAT, Bundle.EMPTY))
                    .build()
                return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                    .setAvailableSessionCommands(sessionCommands)
                    .build()
            }

            override fun onCustomCommand(
                session: MediaSession,
                controller: MediaSession.ControllerInfo,
                customCommand: SessionCommand,
                args: Bundle,
            ): ListenableFuture<SessionResult> {
                val p = session.player
                when (customCommand.customAction) {
                    ACTION_REWIND_10 -> p.seekTo((p.currentPosition - 10_000L).coerceAtLeast(0L))
                    ACTION_FORWARD_10 -> {
                        val dur = p.duration.takeIf { it > 0 } ?: Long.MAX_VALUE
                        p.seekTo((p.currentPosition + 10_000L).coerceAtMost(dur))
                    }
                    ACTION_TOGGLE_SHUFFLE -> p.shuffleModeEnabled = !p.shuffleModeEnabled
                    ACTION_CYCLE_REPEAT -> p.repeatMode = when (p.repeatMode) {
                        Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                        Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                        else -> Player.REPEAT_MODE_OFF
                    }
                }
                updateLockscreenButtons(p)
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }
        }

        session = MediaSession.Builder(this, player)
            .setSessionActivity(open)
            .setCallback(callback)
            .build()
        updateLockscreenButtons(player)
        restore(player)
    }

    @OptIn(UnstableApi::class)
    private fun updateLockscreenButtons(player: Player) {
        val s = session ?: return
        val shuffleBtn = CommandButton.Builder(
            if (player.shuffleModeEnabled) CommandButton.ICON_SHUFFLE_ON else CommandButton.ICON_SHUFFLE_OFF
        )
            .setDisplayName(getString(if (player.shuffleModeEnabled) R.string.music_shuffle_on else R.string.music_shuffle_off))
            .setSessionCommand(SessionCommand(ACTION_TOGGLE_SHUFFLE, Bundle.EMPTY))
            .build()

        val repeatIcon = when (player.repeatMode) {
            Player.REPEAT_MODE_ONE -> CommandButton.ICON_REPEAT_ONE
            Player.REPEAT_MODE_ALL -> CommandButton.ICON_REPEAT_ALL
            else -> CommandButton.ICON_REPEAT_OFF
        }
        val repeatBtn = CommandButton.Builder(repeatIcon)
            .setDisplayName(getString(when (player.repeatMode) {
                Player.REPEAT_MODE_ONE -> R.string.music_repeat_one
                Player.REPEAT_MODE_ALL -> R.string.music_repeat_all
                else -> R.string.music_repeat_off
            }))
            .setSessionCommand(SessionCommand(ACTION_CYCLE_REPEAT, Bundle.EMPTY))
            .build()

        val rewBtn = CommandButton.Builder(CommandButton.ICON_SKIP_BACK_10)
            .setDisplayName(getString(R.string.back_10))
            .setSessionCommand(SessionCommand(ACTION_REWIND_10, Bundle.EMPTY))
            .build()

        val fwdBtn = CommandButton.Builder(CommandButton.ICON_SKIP_FORWARD_10)
            .setDisplayName(getString(R.string.forward_10))
            .setSessionCommand(SessionCommand(ACTION_FORWARD_10, Bundle.EMPTY))
            .build()

        s.setMediaButtonPreferences(listOf(rewBtn, fwdBtn, shuffleBtn, repeatBtn))
    }

    /**
     * Loads embedded/MediaStore cover art off-thread and attaches it to the active MediaItem so
     * lockscreen and notification players always display crisp artwork (even for M4A/Opus/WebM).
     */
    private fun enrichArtwork(player: ExoPlayer, index: Int, item: MediaItem) {
        if (item.mediaMetadata.artworkData != null) return
        val key = item.mediaId
        if (key.isBlank()) return
        scope.launch {
            val bytes = synchronized(artCache) { artCache[key] } ?: withContext(Dispatchers.IO) {
                loadArtworkBytes(Uri.parse(key))?.also { b -> synchronized(artCache) { artCache[key] = b } }
            } ?: return@launch
            if (index !in 0 until player.mediaItemCount) return@launch
            val live = player.getMediaItemAt(index)
            if (live.mediaId != key || live.mediaMetadata.artworkData != null) return@launch
            val updated = live.buildUpon()
                .setMediaMetadata(
                    live.mediaMetadata.buildUpon()
                        .setArtworkData(bytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
                        .build()
                )
                .build()
            player.replaceMediaItem(index, updated)
        }
    }

    private fun loadArtworkBytes(uri: Uri): ByteArray? {
        runCatching {
            val mmr = MediaMetadataRetriever()
            try {
                mmr.setDataSource(this, uri)
                val embedded = mmr.embeddedPicture
                if (embedded != null && embedded.isNotEmpty()) return embedded
            } finally {
                runCatching { mmr.release() }
            }
        }
        if (Build.VERSION.SDK_INT >= 29) {
            runCatching {
                val bmp = contentResolver.loadThumbnail(uri, Size(512, 512), null)
                val out = ByteArrayOutputStream()
                bmp.compress(Bitmap.CompressFormat.JPEG, 86, out)
                bmp.recycle()
                val arr = out.toByteArray()
                if (arr.isNotEmpty()) return arr
            }
        }
        return null
    }

    /**
     * The audio pipeline with Klipzu's mixer in it. The mixer only touches this player's sound;
     * other apps and the phone's own effects are left alone.
     */
    @OptIn(UnstableApi::class)
    private fun mixerRenderers(): RenderersFactory = object : DefaultRenderersFactory(this) {
        override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
            DefaultAudioSink.Builder(context)
                .setAudioProcessors(arrayOf<AudioProcessor>(MixerAudioProcessor({ MixerStore.live }, MixerStore::report)))
                .setEnableFloatOutput(enableFloatOutput)
                .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    /** Swiping Klipzu away stops the music only if nothing is playing. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = session?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    @Volatile private var destroyed = false

    override fun onDestroy() {
        destroyed = true
        session?.run {
            // Written right away: anything started on the scope is cancelled below.
            write(snapshot(player))
            player.release()
            release()
        }
        session = null
        scope.cancel()
        super.onDestroy()
    }

    private fun snapshot(player: Player): SavedQueue {
        val tracks = (0 until player.mediaItemCount).map { i ->
            val m = player.getMediaItemAt(i)
            Track(m.mediaId, m.mediaMetadata.title?.toString(), m.mediaMetadata.artist?.toString(), m.mediaMetadata.albumTitle?.toString(), 0)
        }
        return SavedQueue(tracks, player.currentMediaItemIndex, player.currentPosition, player.shuffleModeEnabled, player.repeatMode, player.playbackParameters.speed)
    }

    @Synchronized
    private fun write(q: SavedQueue) {
        runCatching {
            val payload = History.json.encodeToString(q)
            val tmp = File(queueFile.parentFile, "${queueFile.name}.tmp")
            tmp.writeText(payload)
            if (!tmp.renameTo(queueFile)) {
                queueFile.writeText(payload)
                tmp.delete()
            }
        }
    }

    private fun save(player: Player) {
        if (destroyed) return
        val q = snapshot(player)
        scope.launch(Dispatchers.IO) { if (!destroyed) write(q) }
    }

    private fun restore(player: ExoPlayer) {
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching { History.json.decodeFromString<SavedQueue>(queueFile.readText()) }.getOrNull()?.let { q ->
                    val alive = q.tracks.filter { t -> runCatching { contentResolver.openFileDescriptor(Uri.parse(t.uri), "r")?.use { true } ?: false }.getOrDefault(false) }
                    q to alive
                }
            } ?: return@launch
            val (q, alive) = saved
            if (alive.isEmpty() || player.mediaItemCount > 0) return@launch
            val current = q.tracks.getOrNull(q.index)
            val index = alive.indexOfFirst { it.uri == current?.uri }.let { if (it < 0) 0 else it }
            player.setMediaItems(alive.map { it.toMediaItem() }, index, if (alive.getOrNull(index)?.uri == current?.uri) q.positionMs else 0)
            player.shuffleModeEnabled = q.shuffle
            player.repeatMode = q.repeat
            player.setPlaybackSpeed(q.speed.coerceIn(0.25f, 3f))
            player.prepare()
            updateLockscreenButtons(player)
            player.currentMediaItem?.let { enrichArtwork(player, player.currentMediaItemIndex, it) }
        }
    }
}
