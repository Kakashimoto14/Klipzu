package com.klipzu.app

import android.app.Application
import android.net.Uri
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.klipzu.app.dj.Deck
import com.klipzu.app.dj.DjBrain
import com.klipzu.app.dj.DjChoice
import com.klipzu.app.dj.DjVibes
import com.klipzu.app.dj.EngineSongs
import com.klipzu.app.dj.DjDsp
import com.klipzu.app.dj.DjFxParams
import com.klipzu.app.dj.DjMixer
import com.klipzu.app.dj.DjOnline
import com.klipzu.app.dj.DjRide
import com.klipzu.app.dj.DjSong
import com.klipzu.app.dj.DjStyle
import com.klipzu.app.dj.DjTrack
import com.klipzu.app.dj.Ending
import com.klipzu.app.dj.Mix
import com.klipzu.app.dj.PartySfxBoard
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

    /** [seconds] long, quiet until the drop, with a drum on every beat. */
    private fun info(bpm: Float, dropSec: Int, seconds: Int = 200): TrackInfo {
        fun drum(i: Int) = (i * 20f - 100f).mod(60_000f / bpm) < 60f
        return TrackInfo(
            bpm, 100f,
            ByteArray(seconds * 50) { ((if (it < dropSec * 50) 70 else 170) + if (drum(it)) 50 else 0).toByte() },
            ByteArray(seconds * 50) { ((if (it < dropSec * 50) 10 else 120) + if (drum(it)) 80 else 0).toByte() },
        )
    }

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

    @Test fun otherVersionsOfASongAreTheSameSong() {
        assertTrue(DjChoice.same(song("DJ Snake - Get Low (Official Video)"), song("Get Low (Dance Remix) 2026")))
        assertFalse(DjChoice.same(song("Budots Remix 1"), song("Budots Remix 2")))
        assertFalse(DjChoice.same(song("Get Low"), song("Get Lucky")))
        assertFalse(DjChoice.fitsSet(song("Get Low (slowed + reverb)"), "party"))
    }

    @Test fun findsTheSameRecordingElsewhere() {
        val want = song("DJ Snake - Get Low (Official Video)", 214)
        val right = song("Get Low", 212, DjSong.Site.SOUNDCLOUD, "DJ Snake")
        assertEquals(right, DjChoice.standIn(want, listOf(song("Get Low", 30, artist = "DJ Snake"), song("Low", 214), right)))
        assertNull(DjChoice.standIn(want, listOf(song("Something else", 214))))
    }

    // ---- Mixing ----

    /** Time goes by, and the songs that play move on with it. */
    private fun pass(ms: Long) {
        ShadowSystemClock.advanceBy(Duration.ofMillis(ms))
        for (d in mixer.decks) if (d.isPlaying) d.player.seekTo(d.player.currentPosition + Math.round(ms * d.player.playbackParameters.speed.toDouble()))
        mixer.tick()
        for (d in mixer.decks) d.isPlaying = d.player.playWhenReady
    }

    private fun Deck.play(t: DjTrack) = apply { mixer.load(this, t); player.play(); isPlaying = true; durMs = 200_000; fresh = false }

    /** Mixes from A to B, and says how; the first number is how far apart the moments that should meet were. */
    private fun mixOnce(bpmA: Float, bpmB: Float, title: String): Mix? {
        mixer.b.player.pause(); mixer.b.isPlaying = false
        mixer.a.play(track("$title a", bpmA)); mixer.a.player.seekTo(60_000)
        mixer.load(mixer.b, track("$title b", bpmB))
        mixer.moveCrossfader(0f)
        mixer.mixNow()
        var mix: Mix? = null
        var both = 0
        var silent = 0
        var bass = 0
        while (mixer.mixing) {
            pass(50)
            if (!mixer.mixing) break
            Mix.entries.firstOrNull { it.label == mixer.doing }?.let { mix = it }
            val a = mixer.a.hands.cut < 0.9f
            val b = mixer.b.isPlaying && mixer.b.hands.cut < 0.9f
            if (a && b) both++
            silent = if (!a && !b) silent + 1 else 0
            assertTrue("$mix: no hole between the songs", silent <= 2)
            // The songs may be up to 15 ms apart, so one look can fall between the two hands.
            bass = if (a && b && mixer.a.hands.bassOut == 0f && mixer.b.hands.bassOut == 0f && mix != Mix.CHOP) bass + 1 else 0
            assertTrue("$mix: only one bass at a time", bass <= 1)
        }
        assertEquals(1f, mixer.crossfader, 0f)
        for (d in mixer.decks) { assertEquals(DjRide(), d.hands); assertNull(d.plan) }
        assertTrue(mixer.b.isPlaying)
        assertFalse(mixer.a.isPlaying)
        if (mix!!.apart) assertTrue("$mix: never over each other", both <= 1)
        // The new song's drop was the end of the mix; four beats of the old song went by since.
        val since = (mixer.b.player.currentPosition - mixer.b.parts!!.drop) / mixer.b.speed / (60_000f / bpmA)
        assertEquals("$mix: lands on the drop", 4f, since, 0.6f)
        return mix
    }

    private fun mixes(bpmA: Float, bpmB: Float, title: String) = (1..50).map { mixOnce(bpmA, bpmB, "$title $it") }.toSet()

    private fun autoDj() {
        mixer.random = kotlin.random.Random(7)
        mixer.queue += track("q", 126f)
        mixer.switchAutoDj(true)
    }

    @Test fun songsThatFitAreMixedInTheWaysOfTheirMusic() {
        autoDj()
        assertEquals(setOf(Mix.BLEND, Mix.FILTER, Mix.RUNNING_DROP_SWAP, Mix.WORD_ECHO_OUT), mixes(128f, 124f, "budots"))
        assertEquals("nothing wild in calm music", setOf(Mix.BLEND, Mix.FILTER), mixes(128f, 124f, "smooth jazz"))
    }

    @Test fun songsWithOtherTemposAreNotPlayedOverEachOther() {
        autoDj()
        assertEquals(setOf(Mix.WORD_ECHO_OUT, Mix.WASH_OUT, Mix.LOOP_ROLL_DROP, Mix.STOP), mixes(128f, 100f, "budots"))
    }

    @Test fun aMixBeginsOnABarOfTheOldSong() {
        autoDj()
        mixer.a.play(track("budots a", 120f)); mixer.a.player.seekTo(61_234)
        mixer.b.player.pause(); mixer.b.isPlaying = false
        mixer.load(mixer.b, track("budots b", 122f))
        mixer.mixNow()
        val bars = (mixer.a.plan!!.from - mixer.a.parts!!.drop) / (4 * 500f)
        assertEquals(0f, abs(bars - Math.round(bars)), 0.001f)
        assertTrue("with time to get in time first", mixer.a.plan!!.from > 61_234 + 2_900)
        assertEquals("the new song waits silently", 1f, mixer.b.plan!!.before.cut, 0f)
    }

    @Test fun movingTheCrossfaderTakesOver() {
        autoDj()
        mixer.a.play(track("budots a", 120f)); mixer.a.player.seekTo(60_000)
        mixer.b.player.pause(); mixer.b.isPlaying = false
        mixer.load(mixer.b, track("budots b", 122f))
        mixer.mixNow()
        while (!mixer.b.isPlaying) pass(50)
        pass(50)
        assertTrue(mixer.mixing)
        mixer.moveCrossfader(0.1f)
        assertFalse(mixer.mixing)
        assertFalse("nobody heard it yet", mixer.b.player.playWhenReady)
        assertNull(mixer.a.plan)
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

    @Test fun tricksEndOnTheFirstBeatOfAPhraseAndLeaveNothingBehind() {
        mixer.random = kotlin.random.Random(3)
        mixer.a.play(track("budots", 120f, drop = 40))
        mixer.switchAutoDj(true)
        mixer.b.fresh = true
        mixer.b.durMs = 200_000
        mixer.songLength = com.klipzu.app.dj.SongLength.WHOLE
        val drop = mixer.a.parts!!.drop
        var used = 0
        var last: com.klipzu.app.dj.DjPlan? = null
        mixer.a.player.seekTo(4_000)
        while (mixer.a.player.currentPosition < 150_000) {
            pass(50)
            val plan = mixer.a.plan
            if (plan != null && plan !== last && !mixer.mixing) {
                used++
                last = plan
                val t = mixer.tricking!!
                val phrases = (plan.to - t.tail * 500f - drop) / 16_000f
                assertEquals("$t", 0f, abs(phrases - Math.round(phrases)), 0.001f)
                assertTrue("$t is planned before it has to begin", plan.from > mixer.a.player.currentPosition + 200)
            }
        }
        assertTrue("used $used", used in 2..6)
        mixer.switchAutoDj(false)
        assertEquals(DjRide(), mixer.a.hands)
    }

    /** What went wrong before: the bass went away in the middle of the best part, for bars on end. */
    @Test fun theBeatStaysInTheBestPart() {
        fun phrase(energy: Float, bass: Float = energy, steady: Boolean = true) = SongParts.Phrase(energy, bass, steady)
        fun ideas(here: SongParts.Phrase, next: SongParts.Phrase, style: DjStyle) = (0 until 400).mapNotNull {
            DjBrain(kotlin.random.Random(it)).idea(SongParts(0f, 500f, 0, listOf(here, next)), 0, style, 0, true)?.trick
        }
        for (style in DjStyle.entries) {
            val groove = ideas(phrase(0.9f), phrase(0.95f), style)
            assertFalse("$style", Trick.RISE in groove || Trick.SWEEP in groove)
            for (t in groove) assertTrue("$t", (0..32).count { b -> b < 32 && t.ride(b.toFloat()).bassOut > 0f && b >= t.from } <= 4)
            assertTrue("$style", ideas(phrase(0.9f, steady = false), phrase(0.9f), style).isEmpty())
            val b = DjBrain(kotlin.random.Random(1))
            val parts = SongParts(0f, 500f, 0, listOf(phrase(0.9f), phrase(0.95f)))
            b.idea(parts, 0, style, 100_000L, true)
            assertNull("not all the time (cooldown enforced)", b.idea(parts, 0, style, 116_000L, true))
        }
        assertTrue(Trick.RISE in ideas(phrase(0.4f), phrase(1f), DjStyle.EDM))
        assertTrue(ideas(phrase(0.4f), phrase(1f), DjStyle.JAZZ).isEmpty())
    }

    @Test fun shoutsAreRareAndJokesCanBeOff() {
        val brain = DjBrain(kotlin.random.Random(1))
        val jokes = setOf(PartySfxBoard.Pad.MEME_BOOM, PartySfxBoard.Pad.BOING, PartySfxBoard.Pad.COWBELL, PartySfxBoard.Pad.LEVEL_UP, PartySfxBoard.Pad.RIMSHOT)
        val said = (0L until 600_000L step 1_000L).mapNotNull { brain.shout(DjStyle.BUDOTS, it, false, true) }
        assertTrue("${said.size}", said.size in 5..15)
        assertTrue(said.none { it in jokes })
        val brain2 = DjBrain(kotlin.random.Random(1))
        assertTrue((0L until 600_000L step 1_000L).mapNotNull { brain2.shout(DjStyle.BUDOTS, it, true, true) }.count { it in jokes } in 1..6)
        assertNull(brain.shout(DjStyle.JAZZ, 9_000_000, true, true))
    }

    @Test fun everySongGetsTheSoundOfItsMusic() {
        fun style(title: String, wish: String? = null, info: TrackInfo? = null) = DjStyle.of(title, null, wish, info)
        assertEquals(DjStyle.BUDOTS, style("Budots Dance Remix"))
        assertEquals(DjStyle.HIP_HOP, style("Some Song", "hip hop party"))
        assertEquals("the name says more than the wish", DjStyle.ACOUSTIC, style("Perfect (acoustic cover)", "pop hits"))
        assertEquals(DjStyle.HIP_HOP, style("Hello (Remix)", "hip hop party"))
        assertEquals(DjStyle.KPOP, style("\uBD04\uB0A0"))
        assertEquals(DjStyle.HOUSE, style("Untitled", null, info(124f, 5)))
        for (s in DjStyle.entries) assertTrue(com.klipzu.app.dj.DjPresets.any { it.name == s.preset })

        mixer.load(mixer.a, track("Smooth Jazz", 120f))
        assertEquals("Jazz", mixer.a.preset)
        mixer.editFx(listOf(mixer.a), "Rock") { it }
        assertFalse("your choice stays", mixer.autoSound)
        mixer.load(mixer.a, track("Budots", 120f))
        assertEquals("Rock", mixer.a.preset)
        mixer.chooseSounds(true)
        assertEquals("Budots", mixer.a.preset)
    }

    @Test fun trendingSoundsLastForEverySong() {
        mixer.a.play(track("a", 120f))
        mixer.changeVibe(com.klipzu.app.dj.Vibe.SLOWED)
        assertEquals(0.85f, mixer.a.player.playbackParameters.speed, 0.001f)
        assertEquals(0.85f, mixer.a.player.playbackParameters.pitch, 0.001f)
        mixer.load(mixer.b, track("b", 122f))
        assertEquals(0.85f, mixer.b.speed, 0.001f)
        assertTrue(mixer.sync(mixer.b))
        assertEquals("still in time", mixer.a.liveBpm, mixer.b.liveBpm, 0.01f)
        mixer.changeVibe(com.klipzu.app.dj.Vibe.OFF)
        assertEquals(1f, mixer.a.speed, 0.001f)
        assertEquals(1f, mixer.a.player.playbackParameters.pitch, 0.001f)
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
            mixer.a.player.seekTo(50_350)
            mixer.doTrick(t)
            assertEquals(t, mixer.tricking)
            var end = 0L
            while (mixer.tricking != null) { pass(50); end = mixer.a.player.currentPosition }
            assertTrue("$t lasts ${end - 50_350}", end - 50_350 in 500..10_000)
            // Bars of 2 s, one of them at the drop.
            val bars = (end - 25 - t.tail * 500f - mixer.a.parts!!.drop) / 2_000f
            assertEquals("$t", 0f, abs(bars - Math.round(bars)), 0.03f)
            assertEquals(DjRide(), mixer.a.hands)
            assertNull(mixer.a.plan)
        }
    }

    @Test fun tappingATrickAgainStopsIt() {
        mixer.a.play(track("a", 120f))
        mixer.doTrick(Trick.BASS_DROP)
        while (mixer.a.player.currentPosition < mixer.a.plan!!.from) pass(50)
        assertEquals(1f, mixer.a.hands.bassOut, 0f)
        mixer.doTrick(Trick.BASS_DROP)
        assertNull(mixer.tricking)
        assertEquals(DjRide(), mixer.a.hands)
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
            assertEquals(DjRide(), mixer.a.hands)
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
        assertEquals(4, mixer.queue.size)
        assertEquals("the broken one was skipped", 6, source.fetched.size)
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
        val online = DjOnline(app, mixer, scope, source, { info(124f, 40) }, { info(124f, 20, seconds = 48) to false }, youtubePaceMs = 0L, ytExtractionMs = 150L)
        online.start("quick party", false)
        repeat(20) { Thread.sleep(30); shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100)) }
        assertTrue("slow YouTube stalls abort and fail over to SoundCloud", asked.contains("Tube 1") && asked.contains("Cloud 1"))
        assertEquals("Cloud 1", mixer.a.track?.title)
        assertTrue("the rest is listened to while it plays", mixer.a.track!!.glance)
        assertEquals(124f, mixer.a.bpm, 0f)
        online.stop()
    }

    @Test fun realRecordingsComeBeforePhoneVideos() {
        fun q(title: String, artist: String? = null, plays: Long? = null, site: DjSong.Site = DjSong.Site.YOUTUBE, wish: String = "macho dance") = DjChoice.quality(song(title, site = site, artist = artist).copy(plays = plays), wish)
        assertTrue(q("Macho Dancer (Official Audio)", "Viva Records", 2_000_000) > 2f)
        for (bad in listOf("Macho dance LIVE in Cebu", "Macho Dance contest fiesta", "Careless Whisper macho dance (live performance)", "Song on Wish 107.5 Bus", "Macho dance fancam", "Hello (cover by Juan)", "Dance practice"))
            assertTrue(bad, q(bad, plays = 9_000_000) < 0f)
        assertTrue("somebody's own video", q("macho dance", "AJ Martinez TV", 900) < 0f)
        assertTrue("you asked for it", q("Eraserheads LIVE", "Eraserheads Official", 900_000, wish = "eraserheads live") > 0f)
        assertTrue(DjChoice.quality(song("Song").copy(studio = true), "x") > q("Song", "Music", 9_000_000))
        val info = info(120f, 40)
        assertTrue(TrackInfo(120f, 0f, info.peaks, info.bass, depth = -22f).thin)
        assertFalse(TrackInfo(120f, 0f, info.peaks, info.bass, depth = -7f).thin)
        assertFalse("unknown", info.thin)
    }

    /** What happened on Aaron's phone: one song played, a search never answered, and the party was over. */
    @Test fun aSearchOrADownloadThatHangsDoesNotEndTheParty() {
        mayPlay = false
        val source = object : SongSource {
            val searched = ArrayList<String>()
            override suspend fun search(words: String, video: Boolean, limit: Int, early: (List<DjSong>) -> Unit): List<DjSong> {
                searched += words
                if (searched.size > 1) return (1..8).map { song("More $it") }
                early(listOf(song("First"), song("Stuck"), song("Stuck too")))
                kotlinx.coroutines.awaitCancellation()
            }
            override suspend fun fetch(song: DjSong, video: Boolean, dir: File, onProgress: (Int) -> Unit): SongSource.Got {
                if (song.title.startsWith("Stuck")) kotlinx.coroutines.awaitCancellation()
                return SongSource.Got(File(dir, "${song.title.hashCode()}.wav").apply { writeBytes(silence) }, song.title, song.artist)
            }
        }
        val online = DjOnline(app, mixer, scope, source, { info(124f, 40) }, { null })
        online.start("hip hop party", false)
        var first: String? = null
        repeat(20) { settle(); first = first ?: mixer.a.track?.title; ShadowSystemClock.advanceBy(Duration.ofSeconds(5)) }
        assertEquals("${online.problem} ${online.starting} ${online.coming.map { it.song.title }} ${source.searched} ${org.robolectric.shadows.ShadowLog.getLogsForTag("KlipzuDj").map { it.msg }}", "First", first)
        assertTrue("asked again: ${source.searched}", source.searched.size >= 2)
        assertTrue("${mixer.queue.map { it.title }}", mixer.queue.size >= 3)
        online.stop()
    }

    @Test fun knowsWhatYouMeanByAMood() {
        fun titles(wish: String) = DjVibes.songs(wish).map { it.title }
        assertTrue("Meet Me Halfway" in titles("sexy dance"))
        assertTrue("Pantropiko" in titles("party"))
        assertTrue("In Da Club" in titles("Hip-hop") && "In Da Club" in titles("hip hop party"))
        assertTrue("only what is both", titles("90s hip hop").let { "Juicy" in it && "In Da Club" !in it && "Barbie Girl" !in it })
        assertTrue("Gasolina" in titles("reggaeton") && "Gasolina" !in titles("reggae"))
        for (other in listOf("Eraserheads", "meet me halfway", "https://x.y/party")) assertEquals(other, emptyList<String>(), titles(other))
    }

    @Test fun aSongCalledLikeTheMoodComesLast() {
        val found = listOf(song("Sexy Dance", artist = "Someone"), song("Pony", artist = "Ginuwine"))
        assertEquals(listOf(0, 1), DjChoice.fitted(found, "sexy dance").map { it.fit })
        val artist = listOf(song("With a Smile", artist = "Eraserheads"), song("Magasin", artist = "Eraserheads"), song("Eraserheads tribute", artist = "X"))
        assertEquals(listOf(3, 3, 1), DjChoice.fitted(artist, "eraserheads").map { it.fit })
        val one = listOf(song("Meet Me Halfway", artist = "Black Eyed Peas").copy(studio = true), song("Other"))
        assertEquals(listOf(4, 1), DjChoice.fitted(one, "meet me halfway").map { it.fit })
    }

    @Test fun aMoodStartsWithoutASearchAndGoesOnWithMoreLikeIt() {
        mayPlay = false
        val source = object : SongSource {
            var likes = 0
            override fun suggest(words: String) = listOf(DjSong.named("Meet Me Halfway", "Black Eyed Peas"))
            override suspend fun playlists(words: String) = listOf(song("From a playlist").copy(fit = 2))
            override suspend fun like(song: DjSong): List<DjSong> { likes++; return listOf(song("Like $likes")) }
            override suspend fun search(words: String, video: Boolean, limit: Int, early: (List<DjSong>) -> Unit): List<DjSong> { kotlinx.coroutines.delay(60_000); return emptyList() }
            override suspend fun fetch(song: DjSong, video: Boolean, dir: File, onProgress: (Int) -> Unit) =
                SongSource.Got(File(dir, "${song.title.hashCode()}.wav").apply { writeBytes(silence) }, song.title, song.artist)
        }
        val online = DjOnline(app, mixer, scope, source, { info(124f, 40) }, { null })
        online.start("sexy dance", false)
        settle()
        assertFalse(online.starting)
        assertTrue((listOf(mixer.a.track) + mixer.queue).any { it?.title == "Meet Me Halfway" })
        repeat(300) { ShadowSystemClock.advanceBy(Duration.ofSeconds(3)); shadowOf(Looper.getMainLooper()).idle() }
        assertTrue("went on with songs like it", source.likes > 0)
        online.stop()
    }

    @Test fun noKaraokeUnlessYouAskForIt() {
        val atomic = song("FOREVER'S NOT ENOUGH", artist = "Atomic Karaoke")
        assertFalse(DjChoice.fitsSet(atomic, "OPM hits"))
        assertTrue(DjChoice.fitsSet(atomic, "opm karaoke"))
        assertTrue(DjVibes.songs("budots remix").isEmpty())
        assertEquals("its titles do say budots", listOf(1), DjChoice.fitted(listOf(song("Paro Budots Remix")), "budots remix").map { it.fit })
    }

    @Test fun aMoodThatWasPreparedStartsWithoutTheInternet() {
        mayPlay = false
        var online = true
        val source = object : SongSource {
            override fun suggest(words: String) = listOf(DjSong.named("Ready", "Star"), DjSong.named("Other", "Star"))
            override suspend fun search(words: String, video: Boolean, limit: Int, early: (List<DjSong>) -> Unit): List<DjSong> = kotlinx.coroutines.awaitCancellation()
            override suspend fun fetch(song: DjSong, video: Boolean, dir: File, onProgress: (Int) -> Unit): SongSource.Got {
                if (!online) kotlinx.coroutines.awaitCancellation()
                return SongSource.Got(File(dir, "${EngineSongs.name(song.url, video)}.wav").apply { writeBytes(silence) }, song.title, song.artist)
            }
        }
        val dj = DjOnline(app, mixer, scope, source, { info(124f, 40) }, { info(124f, 40) to true })
        dj.prepare(listOf("mood"), { true })
        settle()
        online = false
        assertNull("nothing plays by itself", mixer.a.track)
        dj.start("mood", false)
        var steps = 0
        while (mixer.a.track == null && steps++ < 100) { Thread.sleep(5); shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10)) }
        assertNotNull(mixer.a.track)
        dj.stop()
    }

    @Test fun gettingMoodsReadyMakesWayForARecording() {
        var begun = 0
        var stopped = 0
        val source = object : SongSource {
            override fun suggest(words: String) = listOf(DjSong.named("Ready", "Star"))
            override suspend fun search(words: String, video: Boolean, limit: Int, early: (List<DjSong>) -> Unit) = emptyList<DjSong>()
            override suspend fun fetch(song: DjSong, video: Boolean, dir: File, onProgress: (Int) -> Unit): SongSource.Got {
                if (++begun == 1) try { kotlinx.coroutines.awaitCancellation() } finally { stopped++ }
                return SongSource.Got(File(dir, "${EngineSongs.name(song.url, video)}.wav").apply { writeBytes(silence) }, song.title, song.artist)
            }
        }
        DjOnline(app, mixer, scope, source, { info(124f, 40) }, { null }).prepare(listOf("mood"), { true })
        settle()
        assertEquals("one song on its way", 1 to 0, begun to stopped)
        mixer.startRecording {}
        settle()
        assertEquals("it stopped and waits", 1 to 1, begun to stopped)
        mixer.stopRecording()
        settle()
        assertEquals("and then it's fetched after all", 2, begun)
    }

    /** What Aaron saw: "palayo sa mundo" gave a queue of nothing but songs called Palayo sa Mundo. */
    @Test fun oneSongIsFollowedByOthersLikeIt() {
        mayPlay = false
        fun studio(title: String, artist: String) = song(title, artist = artist).copy(studio = true)
        val source = object : SongSource {
            val searched = ArrayList<String>()
            override suspend fun playlists(words: String) = listOf(studio("From a playlist called so", "X"))
            override suspend fun like(song: DjSong) = if (song.title != "Palayo Sa Mundo") emptyList() else
                listOf(studio("Palayo Sa Mundo (Acoustic)", "The Band"), studio("Tadhana", "Up Dharma Down"), studio("Leaves", "Ben&Ben"), studio("Mundo", "IV of Spades"), studio("Buwan", "Juan Karlos"))
            override suspend fun search(words: String, video: Boolean, limit: Int, early: (List<DjSong>) -> Unit): List<DjSong> {
                searched += words
                val cloud = (1..6).map { song("palayo sa mundo v$it", site = DjSong.Site.SOUNDCLOUD) }
                early(cloud)
                kotlinx.coroutines.delay(500)
                return cloud + (1..5).map { studio(if (it == 1) "Palayo Sa Mundo" else "Palayo sa Mundo $it", "Band $it") }
            }
            override suspend fun fetch(song: DjSong, video: Boolean, dir: File, onProgress: (Int) -> Unit): SongSource.Got {
                if (song.title == "Palayo Sa Mundo") kotlinx.coroutines.delay(1_000) // the others would be quicker
                return SongSource.Got(File(dir, "${song.title.hashCode()}.wav").apply { writeBytes(silence) }, song.title, song.artist)
            }
        }
        val online = DjOnline(app, mixer, scope, source, { info(124f, 40) }, { null })
        online.start("palayo sa mundo", false)
        settle()
        assertEquals("Palayo Sa Mundo", mixer.a.track?.title)
        assertEquals(setOf("Tadhana", "Leaves", "Mundo", "Buwan"), mixer.queue.map { it.title }.toSet())
        assertEquals(listOf("palayo sa mundo"), source.searched)
        online.stop()
    }

    @Test fun knowsWhetherYouNamedASong() {
        fun studio(title: String, artist: String) = song(title, artist = artist).copy(studio = true)
        for (one in listOf("palayo sa mundo", "meet me half way", "dancing queen", "tadhana")) assertTrue(one, DjChoice.mayBeSong(one))
        for (more in listOf("sexy dance", "party", "budots remix", "songs for cooking", "https://x.y/z", "90s hits")) assertFalse(more, DjChoice.mayBeSong(more))
        val half = studio("Meet Me Halfway", "Black Eyed Peas")
        assertEquals(half, DjChoice.meant(listOf(studio("Other", "X"), half), "meet me half way", true))
        assertEquals("with the artist", half, DjChoice.meant(listOf(half), "meet me halfway black eyed peas", true))
        assertNull("a line from a song isn't sure at once", DjChoice.meant(listOf(studio("Mundo", "IV of Spades")), "limutin na ang mundo", true))
        assertEquals("Mundo", DjChoice.meant(listOf(studio("Mundo", "IV of Spades")), "limutin na ang mundo", false)?.title)
        assertTrue(DjChoice.isArtist(listOf(studio("Harana", "Parokya ni Edgar"), studio("Halaga", "Parokya ni Edgar")), "parokya ni edgar"))
        assertTrue(DjVibes.like("Mundo", "IV of Spades").any { it.title == "Tadhana" })
        assertTrue(DjVibes.like("Palayo sa Mundo ng", "Nobody").isNotEmpty())
        assertTrue(DjVibes.like("Unknown", "Nobody").isEmpty())
    }

    @Test fun findsTheSongThatWasMeant() {
        val stay = DjSong.named("Stay", "Rihanna")
        val found = listOf(song("Stay", artist = "Zedd"), song("Rihanna - Stay (Deep House Remix)", artist = "X"), song("Stay", artist = "Rihanna"))
        assertEquals("Rihanna", DjChoice.standIn(stay, found)?.artist)
        assertNull(DjChoice.standIn(stay, found.take(1)))
    }

    @Test fun whenTheKnownSongsCantBeHadOthersPlay() {
        mayPlay = false
        val source = object : SongSource {
            override fun suggest(words: String) = (1..20).map { DjSong.named("Hit $it", "Star") }
            override suspend fun search(words: String, video: Boolean, limit: Int, early: (List<DjSong>) -> Unit) = listOf(song("Something", site = DjSong.Site.SOUNDCLOUD))
            override suspend fun fetch(song: DjSong, video: Boolean, dir: File, onProgress: (Int) -> Unit): SongSource.Got {
                if (song.site == DjSong.Site.NAMED) error("blocked")
                return SongSource.Got(File(dir, "${song.title.hashCode()}.wav").apply { writeBytes(silence) }, song.title, song.artist)
            }
        }
        val online = DjOnline(app, mixer, scope, source, { info(124f, 40) }, { null })
        online.start("debut", false)
        settle()
        assertEquals("Something", mixer.a.track?.title)
        online.stop()
    }

    @Test fun aSongOneSiteDoesNotGiveComesFromAnother() = kotlinx.coroutines.runBlocking {
        suspend fun first(own: suspend (() -> Unit) -> String, other: suspend () -> String) = EngineSongs.firstOf(60, own, other)
        val never: suspend (() -> Unit) -> String = { kotlinx.coroutines.awaitCancellation() }
        assertEquals("own", first({ "own" }, { "other" }))
        assertEquals("other", first(never, { "other" }))
        assertEquals("other", first({ error("refused") }, { "other" }))
        assertEquals("slow but coming", "own", first({ moving -> moving(); kotlinx.coroutines.delay(150); "own" }, { "other" }))
        assertEquals("the other one failed", "own", first({ kotlinx.coroutines.delay(150); "own" }, { error("nothing") }))
        assertEquals("refused", runCatching { first({ error("refused") }, { error("nothing") }) }.exceptionOrNull()?.message)
    }

    @Test fun whenEverythingWasPlayedTheSetStartsOver() {
        mayPlay = false
        val source = FakeSongs(mapOf("party" to (1..5).map { song("Song $it") }))
        val online = DjOnline(app, mixer, scope, source, { info(124f, 40) }, { null })
        online.start("party", false)
        settle()
        mixer.queue.clear()
        repeat(3) { settle() }
        assertEquals("party", online.playing)
        assertTrue("songs come back", mixer.queue.isNotEmpty())
        online.stop()
    }

    @Test fun aSiteThatRefusesIsLeftAloneForAWhile() {
        var now = 1_000_000L
        val site = com.klipzu.app.dj.SiteRest { now }
        site.failed()
        assertFalse("once can happen", site.resting)
        site.worked(); site.failed(); site.failed()
        assertTrue(site.resting)
        assertFalse(site.mayTry())
        now += 61_000
        assertTrue("a try now and then", site.mayTry())
        assertFalse(site.mayTry())
        site.worked()
        assertFalse(site.resting)
        assertTrue(site.mayTry())
    }

    /** YouTube refused song after song, and nothing came after the one that played. */
    @Test fun whenYouTubeRefusesTheOtherSiteIsUsed() {
        mayPlay = false
        val tube = (1..12).map { song("Tube $it") }
        val cloud = (1..12).map { song("Cloud $it", site = DjSong.Site.SOUNDCLOUD) }
        val fake = FakeSongs(mapOf("fiesta" to tube + cloud), broken = tube.map { it.title }.toSet())
        val source = object : SongSource by fake { override val youTubeRests get() = true }
        val online = DjOnline(app, mixer, scope, source, { info(124f, 40) }, { null })
        online.start("fiesta", false)
        settle()
        assertTrue("${fake.fetched}", fake.fetched.none { it.startsWith("Tube") })
        assertEquals(4, mixer.queue.size)
        online.stop()
    }

    /** Every new song fails, so one that's still on the phone comes back before the music stops. */
    @Test fun theMusicNeverRunsOut() {
        mayPlay = false
        var broken = false
        // Listening to a whole song again would take too long.
        var listened = 0
        val fake = FakeSongs(mapOf("salu-salo" to (1..40).map { song("Piece $it") }))
        val source = object : SongSource by fake {
            override suspend fun fetch(song: DjSong, video: Boolean, dir: File, onProgress: (Int) -> Unit): SongSource.Got {
                if (broken) error("refused")
                val got = fake.fetch(song, video, dir, onProgress)
                return SongSource.Got(File(dir, "${EngineSongs.name(song.url, video)}.wav").also { got.file.renameTo(it) }, song.title, song.artist)
            }
        }
        val online = DjOnline(app, mixer, scope, source, { listened++; info(124f, 40) }, { null })
        online.start("salu-salo", false)
        settle()
        broken = true
        val before = listened
        mixer.queue.clear()
        mixer.a.isPlaying = true
        mixer.b.fresh = false
        mixer.a.durMs = 90_000
        mixer.a.player.seekTo(60_000)
        assertTrue(mixer.runningOut)
        settle()
        assertTrue("a song came back", mixer.queue.isNotEmpty() || mixer.b.fresh)
        assertEquals(before, listened)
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

    @Test fun playHistoryRecordsOnlyAfterOnAirPlaybackNeverOnSilentPrefetch() {
        // Loading Deck B silently (pre-fetch) must NEVER burn it into the 6h cooldown history.
        mixer.moveCrossfader(0f)
        mixer.load(mixer.b, track("Prefetched Song", 120f))
        repeat(10) { pass(200) }
        assertFalse("Silent pre-fetched Deck B must not be recorded as played", mixer.playHistory.isHardSkipped("Prefetched Song", null))

        // Playing Deck A for only 3s (below 8s on-air threshold) must NOT record it either.
        mixer.a.play(track("Short Preview", 120f))
        repeat(15) { pass(200) }
        assertFalse("Track played < 8s must not be recorded in playHistory", mixer.playHistory.isHardSkipped("Short Preview", null))

        // Playing Deck A on-air for >= 8s MUST record it in playHistory.
        repeat(35) { pass(200) }
        assertTrue("Track played >= 8s on-air must be recorded in playHistory", mixer.playHistory.isHardSkipped("Short Preview", null))
    }
}

