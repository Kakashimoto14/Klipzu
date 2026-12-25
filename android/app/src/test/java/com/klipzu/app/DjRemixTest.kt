package com.klipzu.app

import android.app.Application
import android.net.Uri
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.klipzu.app.dj.Deck
import com.klipzu.app.dj.DjChoice
import com.klipzu.app.dj.DjDsp
import com.klipzu.app.dj.DjFxParams
import com.klipzu.app.dj.DjMixer
import com.klipzu.app.dj.DjOnline
import com.klipzu.app.dj.DjRide
import com.klipzu.app.dj.DjSong
import com.klipzu.app.dj.DjTrack
import com.klipzu.app.dj.Ending
import com.klipzu.app.dj.Mix
import com.klipzu.app.dj.SongParts
import com.klipzu.app.dj.SongSource
import com.klipzu.app.dj.TrackInfo
import com.klipzu.app.dj.Trick
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Duration
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DjRemixTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val scope = CoroutineScope(Job() + Dispatchers.Main)
    private var mayPlay = true
    private val mixer = DjMixer(app, scope, { mayPlay })

    @After fun close() { mixer.release(); scope.cancel() }

    /** [seconds] long, quiet until the drop. */
    private fun info(bpm: Float, dropSec: Int, seconds: Int = 200) = TrackInfo(
        bpm, 100f,
        ByteArray(seconds * 50) { if (it < dropSec * 50) 90 else 220.toByte() },
        ByteArray(seconds * 50) { if (it < dropSec * 50) 20 else 200.toByte() },
    )

    private fun track(name: String, bpm: Float, drop: Int = 40, fromSet: Boolean = true) =
        DjTrack(Uri.parse("content://x/$name"), name, null, false, info(bpm, drop), fromSet)

    private fun song(title: String, seconds: Int = 200, site: DjSong.Site = DjSong.Site.YOUTUBE, artist: String? = null) =
        DjSong("https://x/${site.name}/$title", title, artist, seconds, "", site)

    // ---- Parts of a song ----

    @Test fun findsWhereTheSongLiftsOff() {
        val p = SongParts.of(info(120f, 40))
        assertEquals(40_000f, p.drop, 500f)
        assertEquals("on a beat", 100f, p.drop.mod(500f), 1f)
        assertEquals(p.drop - 16 * 500, p.startBefore(16).toFloat(), 1f)
    }

    @Test fun aShortIntroStillStartsInTime() {
        val p = SongParts(5_100f, 500f) // 10 beats before the drop
        assertEquals(1_100, p.startBefore(32)) // 8 of them: two whole bars
    }

    @Test fun leavesAtTheEndOfAPhraseThatFits() {
        val p = SongParts(10_000f, 500f) // a phrase lasts 16 s
        assertEquals(10_000L + 4 * 16_000, p.end(60_000, 300_000, 8_000))
        assertEquals("two phrases fit", 10_000L + 2 * 16_000, p.end(60_000, 60_000, 8_000))
        assertEquals("not even one", 14_000L, p.end(60_000, 25_000, 8_000))
    }

    // ---- Choosing songs ----

    @Test fun aSetHasSongsAndNotHourLongMixes() {
        assertTrue(DjChoice.fitsSet(song("Budots Dance Craze", 210), "budots"))
        assertFalse(DjChoice.fitsSet(song("Budots Nonstop 2026", 210), "budots"))
        assertTrue(DjChoice.fitsSet(song("Budots Nonstop 2026", 210), "budots nonstop"))
        assertFalse(DjChoice.fitsSet(song("Budots", 3_600), "budots"))
    }

    @Test fun theSameSongFromTwoSitesCountsOnce() {
        val mixed = DjChoice.mixed(listOf(
            listOf(song("Get Low (Official Video)"), song("Other")),
            listOf(song("get low", site = DjSong.Site.SOUNDCLOUD), song("Third", site = DjSong.Site.SOUNDCLOUD)),
        ))
        assertEquals(listOf("Get Low (Official Video)", "Other", "Third"), mixed.map { it.title })
    }

    @Test fun findsTheSameRecordingElsewhere() {
        val want = song("DJ Snake - Get Low (Official Video)", 214)
        val right = song("Get Low", 212, DjSong.Site.SOUNDCLOUD, "DJ Snake")
        assertEquals(right, DjChoice.standIn(want, listOf(song("Get Low", 30, artist = "DJ Snake"), song("Low", 214), right)))
        assertNull(DjChoice.standIn(want, listOf(song("Something else", 214))))
    }

    // ---- Mixing ----

    private fun pass(ms: Long) { ShadowSystemClock.advanceBy(Duration.ofMillis(ms)); mixer.tick() }

    private fun Deck.play(t: DjTrack) = apply { mixer.load(this, t); isPlaying = true; durMs = 200_000; fresh = false }

    private fun mixes(bpmA: Float, bpmB: Float): Set<Mix?> {
        mixer.random = kotlin.random.Random(7) // chance could leave one out
        val seen = HashSet<Mix?>()
        repeat(6) {
            mixer.a.play(track("a$it", bpmA))
            mixer.b.isPlaying = false
            mixer.load(mixer.b, track("b$it", bpmB))
            mixer.moveCrossfader(0f)
            mixer.mixNow()
            assertEquals("starts before the drop", mixer.b.parts!!.drop, mixer.b.player.currentPosition.toFloat(), 17 * 600f)
            pass(50)
            seen += Mix.entries.firstOrNull { m -> m.label == mixer.doing }
            var most = DjRide()
            while (mixer.mixing) {
                pass(50)
                if (mixer.b.player.playWhenReady) mixer.b.isPlaying = true
                if (mixer.a.ride != DjRide()) most = mixer.a.ride
            }
            assertTrue("something was done to the old song", most != DjRide())
            assertEquals(1f, mixer.crossfader, 0f)
            for (d in mixer.decks) assertEquals(DjRide(), d.ride)
            assertFalse(mixer.a.looping)
        }
        return seen
    }

    @Test fun songsThatFitAreMixedInDifferentWays() {
        mixer.queue += track("q", 126f)
        mixer.switchAutoDj(true)
        assertEquals(setOf(Mix.BLEND, Mix.FILTER, Mix.BUILD), mixes(128f, 124f))
    }

    @Test fun songsWithOtherTemposAreNotPlayedOverEachOther() {
        mixer.queue += track("q", 126f)
        mixer.switchAutoDj(true)
        assertEquals(setOf(Mix.ECHO, Mix.SPIN), mixes(128f, 100f))
    }

    @Test fun theDjPicksTheClosestTempoButYourSongsComeFirst() {
        mixer.a.play(track("now", 125f))
        mixer.queue += listOf(track("slow", 95f), track("close", 126f), track("yours", 90f, fromSet = false))
        mixer.switchAutoDj(true)
        mixer.b.isPlaying = false; mixer.b.fresh = false
        mixer.tick()
        assertEquals("yours", mixer.b.track?.title)
        mixer.b.fresh = false
        mixer.tick()
        assertEquals("close", mixer.b.track?.title)
    }

    @Test fun tricksHappenAtTheEndOfAPhraseAndLeaveNothingBehind() {
        mixer.a.play(track("a", 120f))
        mixer.switchAutoDj(true)
        mixer.b.fresh = true
        val drop = mixer.a.parts!!.drop
        var used = 0
        for (beat in 0 until 32 * 4) {
            mixer.a.player.seekTo((drop + beat * 500f + 20).toLong())
            pass(500)
            if (beat % 32 < 24) { assertEquals("beat $beat", DjRide(), mixer.a.ride); assertFalse(mixer.a.looping) } else if (mixer.a.ride != DjRide()) used++
        }
        assertTrue(used > 3)
        mixer.a.player.seekTo((drop + 31.6f * 500f).toLong())
        pass(500)
        mixer.switchAutoDj(false)
        assertEquals(DjRide(), mixer.a.ride)
    }

    @Test fun aSongInAFittingKeyIsWorthASmallStepInTempo() {
        fun keyed(name: String, bpm: Float, key: Int) = DjTrack(Uri.parse("content://x/$name"), name, null, false, info(bpm, 40).let { TrackInfo(it.bpm, it.beatMs, it.peaks, it.bass, key) }, true)
        mixer.a.play(keyed("now", 125f, 0))
        mixer.queue += listOf(keyed("clash", 126f, 1), keyed("fits", 127f, 7), keyed("fits but slow", 100f, 0))
        mixer.switchAutoDj(true)
        mixer.b.isPlaying = false; mixer.b.fresh = false
        mixer.tick()
        assertEquals("fits", mixer.b.track?.title)
    }

    // ---- Your own hands ----

    @Test fun aTrickYouTapEndsOnABar() {
        for (t in Trick.entries) {
            mixer.a.play(track("$t", 120f))
            mixer.a.player.seekTo(30_350)
            mixer.doTrick(t)
            var end = 0L
            var used = false
            for (i in 1..250) {
                mixer.a.player.seekTo(30_350L + i * 50)
                pass(50)
                if (mixer.a.ride != DjRide()) used = true
                if (mixer.tricking == null) { end = 30_350L + i * 50; break }
            }
            assertTrue("$t did something", used)
            assertTrue("$t lasts ${end - 30_350}", end - 30_350 in 500..9_000)
            // Bars of 2 s, the first at 100 ms.
            assertEquals("$t", 0f, (end - 100).mod(2_000L).toFloat(), 51f)
            assertEquals(DjRide(), mixer.a.ride)
            assertFalse(mixer.a.looping)
        }
    }

    @Test fun tappingATrickAgainStopsIt() {
        mixer.a.play(track("a", 120f))
        mixer.doTrick(Trick.BASS_DROP); pass(50)
        assertEquals(1f, mixer.a.ride.bassOut, 0f)
        mixer.doTrick(Trick.BASS_DROP)
        assertNull(mixer.tricking)
        assertEquals(DjRide(), mixer.a.ride)
    }

    @Test fun anEndingStopsTheSongAndAutoDjGoesOn() {
        for (e in Ending.entries) {
            mixer.a.play(track("a$e", 120f)); mixer.a.player.play()
            mixer.b.isPlaying = false; mixer.b.player.pause()
            mixer.moveCrossfader(0f)
            mixer.end(mixer.a, e)
            pass(200)
            assertEquals(e, mixer.a.ending)
            pass(e.ms)
            assertNull(mixer.a.ending)
            assertFalse(mixer.a.player.playWhenReady)
            assertEquals(DjRide(), mixer.a.ride)
        }
        mixer.queue += track("next", 122f)
        mixer.a.play(track("a", 120f)); mixer.a.player.play()
        mixer.switchAutoDj(true)
        pass(50)
        mixer.end(mixer.a, Ending.SPIN)
        pass(Ending.SPIN.ms + 50); mixer.a.isPlaying = false
        repeat(3) { pass(50) }
        assertEquals("next", mixer.b.track?.title)
        assertTrue(mixer.b.player.playWhenReady)
    }

    @Test fun theKeyIsMovedAsLittleAsPossible() {
        fun keyed(d: Deck, key: Int) { d.play(track("k$key", 120f)); d.ownKey = key }
        keyed(mixer.a, 0); keyed(mixer.b, 1)
        mixer.changeTempo(mixer.b, 1.1f)
        assertTrue(mixer.matchKey(mixer.b))
        assertEquals(-1, mixer.b.pitch)
        assertEquals(0.944f, mixer.b.player.playbackParameters.pitch, 0.001f)
        assertEquals("the tempo stays", 1.1f, mixer.b.player.playbackParameters.speed, 0.001f)
        mixer.load(mixer.b, track("other", 120f))
        assertEquals(0, mixer.b.pitch)
        assertFalse(mixer.matchKey(mixer.b))
    }

    @Test fun jumpingByBeatsStaysInTime() {
        mixer.a.play(track("a", 120f))
        mixer.a.player.seekTo(30_350)
        mixer.jumpBeats(mixer.a, 16)
        assertEquals(38_350, mixer.a.player.currentPosition)
        mixer.jumpBeats(mixer.a, -4)
        assertEquals(36_350, mixer.a.player.currentPosition)
    }

    @Test fun everyTrickBuildsUpWithinItsPhrase() {
        for (t in Trick.entries) for (b in 0..40) t.ride(t.from + (32 - t.from) * b / 40f).let { r ->
            assertTrue(abs(r.filter) <= 1f && r.echo <= 1f && r.flanger <= 1f)
        }
    }

    @Test fun aCutSongLeavesItsEcho() {
        val dsp = DjDsp(48_000, 1)
        val loud = FloatArray(48_000) { if (it / 24 % 2 == 0) 0.5f else -0.5f }
        dsp.process(loud, loud.size, DjFxParams(echoWet = 0.8f, bpm = 120))
        val after = FloatArray(48_000) { if (it / 24 % 2 == 0) 0.5f else -0.5f }
        dsp.process(after, after.size, DjFxParams(echoWet = 0.8f, bpm = 120, cut = 1f))
        fun level(from: Int) = (from until from + 4_800).maxOf { abs(after[it]) }
        assertTrue("rings on", level(6_000) > 0.05f)
        assertTrue("and dies away", level(43_000) < level(6_000) / 2)
        val dry = FloatArray(48_000) { 0.5f }
        DjDsp(48_000, 1).process(dry, dry.size, DjFxParams(cut = 1f))
        assertTrue(abs(dry.last()) < 0.001f)
    }

    // ---- Sets from the internet ----

    /** A real file, or the player gives the song up. */
    private val silence = ByteBuffer.allocate(44 + 16_000 * 90).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("RIFF".toByteArray()); putInt(capacity() - 8); put("WAVEfmt ".toByteArray()); putInt(16); putShort(1); putShort(1)
        putInt(8_000); putInt(16_000); putShort(2); putShort(16); put("data".toByteArray()); putInt(capacity() - 44)
    }.array()

    private inner class FakeSongs(val songs: Map<String, List<DjSong>>, val broken: Set<String> = emptySet()) : SongSource {
        val searched = ArrayList<String>()
        val fetched = ArrayList<String>()
        override suspend fun search(words: String, video: Boolean, limit: Int, early: (List<DjSong>) -> Unit): List<DjSong> { searched += words; return songs[words].orEmpty() }
        override suspend fun fetch(song: DjSong, video: Boolean, dir: File, onProgress: (Int) -> Unit): SongSource.Got {
            fetched += song.title
            onProgress(50)
            if (song.title in broken) error("blocked")
            return SongSource.Got(File(dir, "${song.title.hashCode()}.wav").apply { writeBytes(silence) }, song.title, song.artist)
        }
    }

    private fun settle() = repeat(60) { Thread.sleep(5); shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100)) }

    @Test fun aSetStartsByItselfAndStaysAFewSongsAhead() {
        mayPlay = false // the test player would rush through the song
        val source = FakeSongs(mapOf("party" to (1..12).map { song("Song $it") }), broken = setOf("Song 1"))
        val online = DjOnline(app, mixer, scope, source, { info(124f, 40) }, { null })
        online.start(" party ", false)
        settle()
        assertNotNull(mixer.a.track)
        assertTrue(mixer.autoDj)
        assertFalse(online.starting)
        assertEquals("starts near the drop", 40_000f - 16 * 484f, mixer.a.player.currentPosition.toFloat(), 1_000f)
        assertEquals(3, mixer.queue.size)
        assertEquals("the broken one was skipped", 5, source.fetched.size)
        online.stop()
        assertNull(online.playing)
        assertTrue(online.coming.isEmpty())
        assertTrue("Auto DJ goes on with what's there", mixer.autoDj)
    }

    /** One slow site, or one slow song, must not keep you waiting; and what was found and saved is used again. */
    @Test fun theQuickestSongStartsTheSet() {
        mayPlay = false
        val asked = ArrayList<String>()
        val source = object : SongSource {
            var searches = 0
            override suspend fun search(words: String, video: Boolean, limit: Int, early: (List<DjSong>) -> Unit): List<DjSong> {
                searches++
                val quick = (1..6).map { song("Tube $it") }
                early(quick)
                kotlinx.coroutines.delay(400)
                val more = (1..6).map { song("Cloud $it", site = DjSong.Site.SOUNDCLOUD) }
                early(more)
                kotlinx.coroutines.delay(60_000) // a third site that never gets there
                return quick + more
            }
            override suspend fun fetch(song: DjSong, video: Boolean, dir: File, onProgress: (Int) -> Unit): SongSource.Got {
                asked += song.title
                if (song.site == DjSong.Site.YOUTUBE) kotlinx.coroutines.delay(30_000)
                return SongSource.Got(File(dir, "${com.klipzu.app.dj.EngineSongs.name(song.url, video)}.wav").apply { writeBytes(silence) }, song.title, song.artist)
            }
        }
        val online = DjOnline(app, mixer, scope, source, { info(124f, 40) }, { info(124f, 20, seconds = 48) to false })
        online.start("quick", false)
        settle()
        assertEquals(setOf("Tube 1", "Tube 2", "Cloud 1"), asked.take(3).toSet())
        assertEquals("Cloud 1", mixer.a.track?.title)
        assertTrue("the rest is listened to while it plays", mixer.a.track!!.glance)
        assertEquals(124f, mixer.a.bpm, 0f)
        online.stop()
    }

    @Test fun aSetThatCantGetSongsSaysWhy() {
        val names = (1..12).map { "Song $it" }
        val source = FakeSongs(mapOf("fiesta" to names.map { song(it) }), broken = names.toSet())
        val online = DjOnline(app, mixer, scope, source, { info(124f, 40) }, { null })
        online.start("fiesta", false)
        settle()
        assertEquals("blocked", online.problem)
        assertNull(online.playing)
        assertTrue("gives up instead of trying them all", source.fetched.size <= 8)
    }

    @Test fun aHalfMinutePreviewIsNotASong() {
        val online = DjOnline(app, mixer, scope, FakeSongs(emptyMap()), { info(124f, 5, seconds = 30) })
        var problem: String? = null
        online.load(mixer.a, song("Preview", 200), false) { problem = it }
        settle()
        assertNotNull(problem)
        assertNull(mixer.a.track)
        assertNull(mixer.a.coming)
    }

    @Test fun anOnlineSongGoesToTheDeckYouChose() {
        val online = DjOnline(app, mixer, scope, FakeSongs(emptyMap()), { info(124f, 40) })
        online.load(mixer.b, song("Mine"), false) { throw AssertionError(it) }
        settle()
        assertEquals("Mine", mixer.b.track?.title)
        assertEquals(124f, mixer.b.bpm, 0f)
    }
}
