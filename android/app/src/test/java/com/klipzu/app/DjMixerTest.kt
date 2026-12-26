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

    private fun song(name: String, fromSet: Boolean = true) = DjTrack(Uri.parse("content://x/$name"), name, null, false, fromSet = fromSet)

    /** Song "on" plays, "ready" waits on the other deck and "1" to "3" come after it. */
    private fun party() {
        mixer.queue += listOf("on", "ready").map { song(it, fromSet = false) }
        mixer.switchAutoDj(true)
        mixer.a.isPlaying = true
        mixer.tick()
        mixer.queue += listOf("1", "2", "3").map { song(it) }
        assertEquals(listOf("ready", "1", "2", "3"), names())
    }

    private fun names() = mixer.coming.map { it.title }
    private fun find(name: String) = mixer.coming.first { it.title == name }

    @Test fun youCanMoveSongsWhileAutoDjPlays() {
        party()
        mixer.arrange(find("3"), 1)
        assertEquals(listOf("ready", "3", "1", "2"), names())
        assertEquals("the ready song stays", "ready", mixer.b.track?.title)
        mixer.arrange(find("2"), 0)
        assertEquals("2", mixer.b.track?.title)
        assertEquals(listOf("2", "ready", "3", "1"), names())
        mixer.arrange(find("2"), 3)
        assertEquals(listOf("ready", "3", "1", "2"), names())
        assertEquals("ready", mixer.b.track?.title)
        assertEquals("on", mixer.a.track?.title)
    }

    /** The DJ may choose among its own songs, but not against the order you made. */
    @Test fun theOrderYouMadeIsKept() {
        party()
        mixer.arrange(find("3"), 1)
        mixer.arrange(find("2"), 2)
        for (name in listOf("3", "2")) {
            mixer.drop(mixer.coming.first())
            assertEquals(name, mixer.b.track?.title)
        }
    }

    @Test fun yourSongsComeBeforeTheDjs() {
        party()
        mixer.enqueue(song("mine", fromSet = false))
        mixer.enqueue(song("mine too", fromSet = false))
        assertEquals(listOf("ready", "mine", "mine too", "1", "2", "3"), names())
    }

    @Test fun aSongCanBeThrownOutOrPlayedNext() {
        party()
        mixer.drop(find("2"))
        assertEquals(listOf("ready", "1", "3"), names())
        mixer.playNext(find("3"))
        assertEquals("3", mixer.b.track?.title)
        assertEquals(listOf("3", "ready", "1"), names())
    }

    @Test fun playNowMixesRightAway() {
        party()
        mixer.playNow(find("2"))
        assertEquals("2", mixer.b.track?.title)
        repeat(200) { if (!mixer.mixing) pass(50) }
        assertTrue("it mixes", mixer.mixing || mixer.crossfader == 1f)
        assertEquals(listOf("ready", "1", "3"), names())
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

    /** The next song started so late that it jumped, and the moment of the jump called the whole mix off. */
    @Test fun aJumpToTheBeatDoesntCallOffTheMix() {
        mixer.a.with("a", 128f); mixer.b.with("b", 120f)
        mixer.b.isPlaying = false
        mixer.a.durMs = 200_000
        mixer.mixNow()
        assertTrue(mixer.mixing)
        // It's jumping for the whole time until it should be heard.
        mixer.b.jumping = true
        repeat(300) { if (mixer.crossfader == 0f) pass(50) }
        assertTrue("the mix went on", mixer.mixing && mixer.crossfader > 0f)
    }

    @Test
    fun aSongHurriesToTheBeatOnlyWhileNobodyHearsIt() {
        val (fast, ms) = beatNudge(415f, 3_000)
        assertEquals(0.4f, fast, 0.001f)
        assertEquals(415f, fast * ms, 1f)
        assertTrue("with time to look again", ms < 1_100)
        val (slow, _) = beatNudge(-180f, 0)
        assertEquals(-0.03f, slow, 0.001f)
        // It never goes on hurrying once the song is heard.
        assertEquals(1_000L, beatNudge(600f, 1_000).second)
        assertEquals(0.02f, beatNudge(16f, 4_000).first, 0.001f)
    }
}
