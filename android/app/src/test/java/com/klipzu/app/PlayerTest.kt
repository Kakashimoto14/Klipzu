package com.klipzu.app

import android.content.Intent
import android.net.Uri
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import com.klipzu.app.playback.PlaybackControl
import com.klipzu.app.playback.PlaybackUri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.lang.reflect.Proxy

/**
 * Regression tests for Klipzu's Video Player playback reliability:
 * - Safe URI resolution for filenames containing spaces, #, ?, %, and Unicode characters
 * - Bulletproof togglePlay() recovery from STATE_IDLE, STATE_ENDED, and playerError != null
 * - DefaultRenderersFactory software decoder fallback and FLAG_GRANT_READ_URI_PERMISSION ClipData grants
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class PlayerTest {

    @Test fun trickyFilenamesWithSpacesHashQuestionPercentAndUnicodeResolveSafely() {
        val rawPath = "/storage/emulated/0/Movies/Klipzu/My Mix #1 (100% Live)? — Tagalog 🎵.mp4"
        val parsed = PlaybackUri.parse(rawPath)
        assertEquals("file", parsed.scheme)
        assertEquals(rawPath, parsed.path)

        val rawFileUri = "file:///storage/emulated/0/Movies/Klipzu/Clip #2?v=100%25.mp4"
        val parsedFile = PlaybackUri.parse(rawFileUri)
        assertEquals("file", parsedFile.scheme)
        assertTrue("Hash/query characters in local file path must not be truncated", parsedFile.path?.contains("#2?v=100") == true)

        val content = "content://media/external/video/media/42"
        assertEquals(content, PlaybackUri.parse(content).toString())
    }

    @Test fun togglePlayRecoversCleanlyFromIdleEndedAndErrorStates() {
        assertEquals(PlaybackControl.Action.PAUSE, PlaybackControl.decidePlayAction(isPlaying = true, playbackState = Player.STATE_READY, hasError = false))
        assertEquals(PlaybackControl.Action.RECOVER_AND_PLAY, PlaybackControl.decidePlayAction(isPlaying = false, playbackState = Player.STATE_IDLE, hasError = false))
        assertEquals(PlaybackControl.Action.RECOVER_AND_PLAY, PlaybackControl.decidePlayAction(isPlaying = false, playbackState = Player.STATE_READY, hasError = true))
        assertEquals(PlaybackControl.Action.RESTART_FROM_ZERO, PlaybackControl.decidePlayAction(isPlaying = false, playbackState = Player.STATE_ENDED, hasError = false))
        assertEquals(PlaybackControl.Action.PLAY, PlaybackControl.decidePlayAction(isPlaying = false, playbackState = Player.STATE_READY, hasError = false))

        var prepared = false
        var played = false
        var soughtTo = -1L
        var beforePlay = 0
        var recovered = false

        fun fakePlayer(state: Int, playing: Boolean, err: PlaybackException?): Player =
            Proxy.newProxyInstance(Player::class.java.classLoader, arrayOf(Player::class.java)) { _, method, args ->
                when (method.name) {
                    "isPlaying" -> playing
                    "getPlaybackState" -> state
                    "getPlayerError" -> err
                    "prepare" -> { prepared = true; Unit }
                    "play" -> { played = true; Unit }
                    "pause" -> Unit
                    "setPlayWhenReady" -> Unit
                    "seekTo" -> { if (args?.size == 1 && args[0] is Long) soughtTo = args[0] as Long; Unit }
                    else -> null
                }
            } as Player

        // 1. STATE_ENDED -> must seekTo(0) and play
        val endedAction = PlaybackControl.togglePlay(fakePlayer(Player.STATE_ENDED, false, null), onBeforePlay = { beforePlay++ })
        assertEquals(PlaybackControl.Action.RESTART_FROM_ZERO, endedAction)
        assertEquals(0L, soughtTo)
        assertTrue(played)
        assertEquals(1, beforePlay)

        // 2. STATE_IDLE / error -> must invoke onRecover, prepare(), and play()
        prepared = false; played = false
        val err = PlaybackException("codec failed", null, PlaybackException.ERROR_CODE_DECODING_FAILED)
        val errAction = PlaybackControl.togglePlay(fakePlayer(Player.STATE_IDLE, false, err), onBeforePlay = { beforePlay++ }, onRecover = { recovered = true })
        assertEquals(PlaybackControl.Action.RECOVER_AND_PLAY, errAction)
        assertTrue(recovered)
        assertTrue(prepared)
        assertTrue(played)
        assertEquals(2, beforePlay)
    }

    @Test fun renderersFactoryAndIntentReadGrantsAreConfigured() {
        val app = RuntimeEnvironment.getApplication()
        val factory = PlaybackControl.renderersFactory(app)
        assertNotNull(factory)

        val u1 = Uri.parse("content://media/external/video/media/101")
        val u2 = Uri.parse("content://media/external/video/media/102")
        val intent = PlaybackUri.attachReadGrant(Intent(), listOf(u1, u2))
        assertTrue("FLAG_GRANT_READ_URI_PERMISSION must be set", (intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)
        assertNotNull("ClipData must carry scoped content URIs", intent.clipData)
        assertEquals(2, intent.clipData!!.itemCount)
    }
}
