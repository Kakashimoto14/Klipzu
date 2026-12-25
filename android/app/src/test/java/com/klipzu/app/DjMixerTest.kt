package com.klipzu.app

import android.app.Application
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.klipzu.app.dj.BeatJump
import com.klipzu.app.dj.beatNudge
import com.klipzu.app.dj.Deck
import com.klipzu.app.dj.DjMixer
import com.klipzu.app.dj.DjTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DjMixerTest {
    private val scope = CoroutineScope(Job() + Dispatchers.Main)
    private val mixer = DjMixer(ApplicationProvider.getApplicationContext<Application>(), scope, { true })

    @After fun close() { mixer.release(); scope.cancel() }

    private fun Deck.with(name: String, tempo: Float) = apply {
        mixer.load(this, DjTrack(Uri.parse("content://x/$name"), name, null, false))
        bpm = tempo
        isPlaying = true
    }

    private fun pass(ms: Long) {
        ShadowSystemClock.advanceBy(Duration.ofMillis(ms))
        for (d in mixer.decks) if (d.isPlaying) d.player.seekTo(d.player.currentPosition + (ms * d.player.playbackParameters.speed).toLong())
        mixer.tick()
    }

    @Test fun syncNeedsBothTempos() {
        mixer.a.with("a", 128f); mixer.b.with("b", 0f)
        assertFalse(mixer.sync(mixer.b))
        mixer.b.bpm = 120f
        assertTrue(mixer.sync(mixer.b))
        assertEquals(128f, mixer.b.liveBpm, 0.01f)
    }

    @Test fun aSyncedDeckFollowsTheOtherOnesTempo() {
        mixer.a.with("a", 128f); mixer.b.with("b", 120f)
        mixer.sync(mixer.b)
        mixer.changeTempo(mixer.a, 1.05f)
        pass(50)
        assertEquals(134.4f, mixer.b.liveBpm, 0.05f)
    }

    /** A correction still running when Auto-Mix ended used to leave the new song too slow for good. */
    @Test fun autoMixEndsAtTheRightSpeed() {
        mixer.a.with("a", 128f); mixer.b.with("b", 120f)
        mixer.b.beatMs = 100f // so the beats need correcting
        mixer.b.isPlaying = false
        mixer.mixNow()
        assertTrue(mixer.b.synced)
        mixer.b.isPlaying = true
        var corrected = false
        while (mixer.mixing) {
            pass(50)
            mixer.b.jumpsLeft = 0
            if (mixer.b.player.playbackParameters.speed != mixer.b.speed) corrected = true
        }
        assertTrue(corrected)
        assertEquals(1f, mixer.crossfader, 0f)
        assertFalse(mixer.b.synced)
        assertEquals(128f / 120f, mixer.b.player.playbackParameters.speed, 0.0001f)
    }

    @Test fun jumpsToTheBeatLearnHowLongAJumpTakes() {
        val jump = BeatJump()
        var off = 175f
        jump.landed(off) // before any jump: nothing to learn from
        fun go() { off = off - jump.aim(off) + 154f; jump.landed(off) }
        go(); assertEquals(154f, off, 0.1f)
        go(); assertEquals(0f, off, 0.1f)
        off = 120f; go(); assertEquals("and remembers it", 0f, off, 0.1f)
    }

    @Test fun autoDjTakesFromTheQueueFirst() {
        assertFalse(mixer.switchAutoDj(true))
        mixer.queue += listOf("one", "two").map { DjTrack(Uri.parse("content://x/$it"), it, null, false) }
        assertTrue(mixer.switchAutoDj(true))
        assertEquals("one", mixer.a.track?.title)
        mixer.a.isPlaying = true
        mixer.tick()
        assertEquals("two", mixer.b.track?.title)
        assertTrue(mixer.queue.isEmpty())
    }

    /** Android silences music on a headset whose mic is in use, unless it's part of the call. */
    @Test fun musicStaysWhereYouChoseIt() {
        fun usage() = mixer.a.player.audioAttributes.usage
        mixer.a.with("a", 128f)
        val call = DjMixer::class.java.getDeclaredMethod("onCall", Boolean::class.java, Boolean::class.java).apply { isAccessible = true }
        call.invoke(mixer, true, false)
        assertEquals(androidx.media3.common.C.USAGE_VOICE_COMMUNICATION, usage())
        call.invoke(mixer, false, false)
        assertEquals(androidx.media3.common.C.USAGE_MEDIA, usage())
        assertFalse("singing doesn't lower the music by itself", mixer.autoDuck)
    }

    @Test
    fun aSongHurriesToTheBeatOnlyWhileNobodyHearsIt() {
        val (fast, ms) = beatNudge(180f, 4_000)
        assertEquals(0.12f, fast, 0.001f)
        assertEquals(180f, fast * ms, 1f)
        val (slow, _) = beatNudge(-180f, 0)
        assertEquals(-0.04f, slow, 0.001f)
        // It never goes on hurrying once the song is heard.
        assertEquals(1_000L, beatNudge(300f, 1_000).second)
        assertEquals(0.02f, beatNudge(20f, 4_000).first, 0.001f)
    }
}
