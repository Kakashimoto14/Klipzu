package com.klipzu.app.music

import android.app.PendingIntent
import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import com.klipzu.app.audio.MixerAudioProcessor
import com.klipzu.app.audio.MixerStore
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.klipzu.app.data.History
import com.klipzu.app.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.File

/** One song in the queue. [uri] is a content:// link to the file on the phone. */
@Serializable
data class Track(val uri: String, val title: String?, val artist: String?, val album: String?, val durationMs: Long) {
    fun toMediaItem(): MediaItem = MediaItem.Builder()
        .setMediaId(uri)
        .setUri(Uri.parse(uri))
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setArtist(artist)
                .setAlbumTitle(album)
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
 * Plays music in the background with Media3: the notification, lock screen, headset buttons and
 * Bluetooth controls all come from the media session. Pauses itself when headphones are unplugged
 * or another app takes audio focus (a call, navigation).
 */
class MusicService : MediaSessionService() {
    private var session: MediaSession? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val queueFile by lazy { File(filesDir, "music-queue.json") }

    @OptIn(UnstableApi::class) // ExoPlayer.Builder with a renderers factory (for the mixer)
    override fun onCreate() {
        super.onCreate()
        MixerStore.init(this)
        val player = ExoPlayer.Builder(this, mixerRenderers())
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                // A song that was deleted or can't be decoded: skip it instead of stopping the music.
                if (player.hasNextMediaItem()) {
                    player.seekToNextMediaItem()
                    player.prepare()
                    player.play()
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) { if (!isPlaying) save(player) }
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) { save(player) }
        })
        val open = PendingIntent.getActivity(
            this, 7, Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_TAB, "music")
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaSession.Builder(this, player).setSessionActivity(open).build()
        restore(player)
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

    override fun onDestroy() {
        session?.run {
            save(player)
            player.release()
            release()
        }
        session = null
        scope.cancel()
        super.onDestroy()
    }

    private fun save(player: Player) {
        val tracks = (0 until player.mediaItemCount).map { i ->
            val m = player.getMediaItemAt(i)
            Track(m.mediaId, m.mediaMetadata.title?.toString(), m.mediaMetadata.artist?.toString(), m.mediaMetadata.albumTitle?.toString(), 0)
        }
        val q = SavedQueue(tracks, player.currentMediaItemIndex, player.currentPosition, player.shuffleModeEnabled, player.repeatMode, player.playbackParameters.speed)
        scope.launch(Dispatchers.IO) { runCatching { queueFile.writeText(History.json.encodeToString(q)) } }
    }

    private fun restore(player: Player) {
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching { History.json.decodeFromString<SavedQueue>(queueFile.readText()) }.getOrNull()?.let { q ->
                    // Leave out songs that were deleted since.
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
        }
    }

    @Suppress("unused")
    private val noExtras = Bundle.EMPTY
}
