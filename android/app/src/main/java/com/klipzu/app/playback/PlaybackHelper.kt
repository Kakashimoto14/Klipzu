package com.klipzu.app.playback

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import java.io.File

/**
 * Safe URI parsing and scoped-storage permission helpers shared across Klipzu's video players.
 * Prevents raw `Uri.parse("/path/with #?% spaces.mp4")` truncation and ensures playlist siblings
 * receive `FLAG_GRANT_READ_URI_PERMISSION` via `ClipData`.
 */
object PlaybackUri {
    private const val TAG = "KlipzuPlayer"

    /**
     * Parses a stored URI or local filesystem path safely without truncating on `#`, `?`, `%`, or spaces.
     * Raw filesystem paths (starting with `/` or lacking a scheme) are converted via [Uri.fromFile].
     */
    fun parse(raw: String): Uri {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return Uri.EMPTY
        if (trimmed.startsWith("/")) return Uri.fromFile(File(trimmed))
        if (trimmed.startsWith("file://")) {
            val path = trimmed.removePrefix("file://")
            // Already percent-encoded file URI vs unencoded raw path containing # or ?
            if ('#' in path || '?' in path || ' ' in path) {
                return Uri.fromFile(File(path))
            }
        }
        val parsed = Uri.parse(trimmed)
        return if (parsed.scheme.isNullOrEmpty()) Uri.fromFile(File(trimmed)) else parsed
    }

    /**
     * Grants read permission on [intent] for the primary URI and every `content://` sibling in [uris]
     * via [ClipData], preventing SecurityException / silent playback stalls on Android 11+ Scoped Storage.
     */
    fun attachReadGrant(intent: Intent, uris: List<Uri>): Intent {
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val contentUris = uris.filter { it.scheme == "content" }.distinct()
        if (contentUris.isNotEmpty()) {
            val clip = ClipData.newRawUri("media", contentUris.first())
            for (i in 1 until contentUris.size) {
                clip.addItem(ClipData.Item(contentUris[i]))
            }
            intent.clipData = clip
        }
        return intent
    }

    fun logPlayFailure(uri: Uri?, state: Int, error: Throwable?) {
        Log.w(TAG, "play failed uri=$uri state=$state error=${error?.message ?: error}")
    }
}

/**
 * Bulletproof ExoPlayer playback state machine & codec-fallback factory.
 */
object PlaybackControl {
    /**
     * Pure testable action enum representing what [decidePlayAction] commands for the current player state.
     */
    enum class Action { PAUSE, RECOVER_AND_PLAY, RESTART_FROM_ZERO, PLAY }

    fun decidePlayAction(isPlaying: Boolean, playbackState: Int, hasError: Boolean): Action = when {
        isPlaying -> Action.PAUSE
        hasError || playbackState == Player.STATE_IDLE -> Action.RECOVER_AND_PLAY
        playbackState == Player.STATE_ENDED -> Action.RESTART_FROM_ZERO
        else -> Action.PLAY
    }

    /**
     * Unified Play/Pause handler that cleanly recovers from `STATE_IDLE`, `STATE_ENDED`, and `playerError != null`
     * instead of relying on a bare `player.play()` call that silently does nothing.
     */
    fun togglePlay(
        player: Player,
        onBeforePlay: () -> Unit = {},
        onClearError: () -> Unit = {},
        onRecover: (() -> Unit)? = null,
    ): Action {
        val action = decidePlayAction(player.isPlaying, player.playbackState, player.playerError != null)
        when (action) {
            Action.PAUSE -> player.pause()
            Action.RECOVER_AND_PLAY -> {
                onBeforePlay()
                onClearError()
                onRecover?.invoke()
                player.prepare()
                player.playWhenReady = true
                player.play()
            }
            Action.RESTART_FROM_ZERO -> {
                onBeforePlay()
                onClearError()
                player.seekTo(0L)
                player.playWhenReady = true
                player.play()
            }
            Action.PLAY -> {
                onBeforePlay()
                onClearError()
                player.playWhenReady = true
                player.play()
            }
        }
        return action
    }

    /**
     * Creates a [DefaultRenderersFactory] with software decoder fallback enabled so 10-bit HEVC/HDR
     * phone recordings and downloaded AV1/VP9/Opus videos play cleanly even when hardware MediaCodec rejects them.
     */
    @OptIn(UnstableApi::class)
    fun renderersFactory(context: Context): DefaultRenderersFactory =
        DefaultRenderersFactory(context)
            .setEnableDecoderFallback(true)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
}
