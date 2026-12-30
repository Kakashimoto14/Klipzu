package com.klipzu.app

import android.net.Uri
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.klipzu.app.dj.DjChoice
import com.klipzu.app.dj.DjKey
import com.klipzu.app.dj.DjMixer
import com.klipzu.app.dj.DjOnline
import com.klipzu.app.dj.DjSong
import com.klipzu.app.dj.DjTrack
import com.klipzu.app.dj.EngineSongs
import com.klipzu.app.dj.SequentialDownloadGate
import com.klipzu.app.dj.SongSource
import com.klipzu.app.dj.TrackInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Duration
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DjOnlineSearchTest {
    private lateinit var app: android.app.Application
    private lateinit var scope: CoroutineScope
    private lateinit var mixer: DjMixer

    private val silence = ByteBuffer.allocate(44 + 16_000 * 4).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("RIFF".toByteArray()); putInt(capacity() - 8); put("WAVEfmt ".toByteArray()); putInt(16); putShort(1); putShort(1)
        putInt(8_000); putInt(16_000); putShort(2); putShort(16); put("data".toByteArray()); putInt(capacity() - 44)
    }.array()

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        mixer = DjMixer(app, scope, mayPlay = { false }, onCantPlay = {})
    }

    @After
    fun tearDown() {
        mixer.release()
        scope.cancel()
    }

    private fun song(
        title: String,
        artist: String? = null,
        seconds: Int = 200,
        site: DjSong.Site = DjSong.Site.YOUTUBE,
        studio: Boolean = false,
        plays: Long? = null,
    ) = DjSong(
        url = "https://example.com/${title.hashCode()}-${artist.orEmpty().hashCode()}",
        title = title,
        artist = artist,
        seconds = seconds,
        thumbnail = "",
        site = site,
        plays = plays,
        studio = studio,
    )

    @Test
    fun sequentialDownloadGateEnforcesMaxOneConcurrentAndPriorityOrder() = runBlocking {
        val active = AtomicInteger(0)
        val maxObserved = AtomicInteger(0)
        val order = mutableListOf<String>()
        val gate = SequentialDownloadGate(youtubePaceMs = 0L)

        // Hold the gate with an initial job so Deck A, Deck B, and Queue all enqueue behind it.
        val holder = async {
            gate.withPermit(SequentialDownloadGate.PRIORITY_QUEUE, isYouTube = false) {
                val now = active.incrementAndGet()
                maxObserved.updateAndGet { maxOf(it, now) }
                delay(60)
                order += "initial"
                active.decrementAndGet()
            }
        }
        delay(10)
        val queueJob = async {
            gate.withPermit(SequentialDownloadGate.PRIORITY_QUEUE, isYouTube = false) {
                val now = active.incrementAndGet()
                maxObserved.updateAndGet { maxOf(it, now) }
                delay(20)
                order += "queue"
                active.decrementAndGet()
            }
        }
        val deckBJob = async {
            gate.withPermit(SequentialDownloadGate.PRIORITY_DECK_B, isYouTube = false) {
                val now = active.incrementAndGet()
                maxObserved.updateAndGet { maxOf(it, now) }
                delay(20)
                order += "deckB"
                active.decrementAndGet()
            }
        }
        val deckAJob = async {
            gate.withPermit(SequentialDownloadGate.PRIORITY_DECK_A, isYouTube = false) {
                val now = active.incrementAndGet()
                maxObserved.updateAndGet { maxOf(it, now) }
                delay(20)
                order += "deckA"
                active.decrementAndGet()
            }
        }

        awaitAll(holder, queueJob, deckBJob, deckAJob)
        assertEquals("Never more than 1 concurrent download", 1, maxObserved.get())
        assertEquals(listOf("initial", "deckA", "deckB", "queue"), order)
    }

    @Test
    fun djOnlineDownloadsStrictlyOneTrackAtATime() {
        val active = AtomicInteger(0)
        val maxConcurrent = AtomicInteger(0)
        val source = object : SongSource {
            override suspend fun search(words: String, video: Boolean, limit: Int, early: (List<DjSong>) -> Unit): List<DjSong> = emptyList()
            override suspend fun fetch(song: DjSong, video: Boolean, dir: File, onProgress: (Int) -> Unit): SongSource.Got {
                val n = active.incrementAndGet()
                maxConcurrent.updateAndGet { maxOf(it, n) }
                try {
                    onProgress(40)
                    delay(40)
                    onProgress(100)
                    val file = File(dir, "${song.title.hashCode()}.wav").apply { writeBytes(silence) }
                    return SongSource.Got(file, song.title, song.artist)
                } finally {
                    active.decrementAndGet()
                }
            }
        }
        val fakeInfo = TrackInfo(124f, 0f, ByteArray(160) { 100 }, ByteArray(160) { 100 }, 0, -9f)
        val online = DjOnline(app, mixer, scope, source, listen = { fakeInfo }, glance = { null }, youtubePaceMs = 0L)

        online.load(mixer.a, song("Track A", seconds = 0, site = DjSong.Site.SOUNDCLOUD), false) {}
        online.load(mixer.b, song("Track B", seconds = 0, site = DjSong.Site.SOUNDCLOUD), false) {}
        online.toggleNext(song("Track Q", seconds = 0, site = DjSong.Site.SOUNDCLOUD), false) {}

        repeat(40) {
            Thread.sleep(5)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
        }

        assertEquals("Max 1 concurrent download across decks and queue", 1, maxConcurrent.get())
        assertEquals("Track A", mixer.a.track?.title)
        assertEquals("Track B", mixer.b.track?.title)
        assertEquals(1, mixer.queue.size)
        assertEquals("Track Q", mixer.queue.first().title)
    }

    @Test
    fun fastSoundCloudFailoverOnBotCheck403AndStallTimeout() = runBlocking {
        // 1. Instant failover on YouTube bot-check / LOGIN_REQUIRED
        var botGatedCount = 0
        var ytCalls = 0
        val fromBotCheck = EngineSongs.fetchWithFailover(
            stallTimeoutMs = 200L,
            tryYouTube = {
                ytCalls++
                error("Sign in to confirm you're not a bot (LOGIN_REQUIRED)")
            },
            trySoundCloud = { "soundcloud-track" },
            onYouTubeBotGated = { botGatedCount++ },
        )
        assertEquals("soundcloud-track", fromBotCheck)
        assertEquals("Never loop retrying YouTube", 1, ytCalls)
        assertEquals(1, botGatedCount)

        // 2. Instant failover on HTTP 403 Forbidden
        var gated403 = 0
        val from403 = EngineSongs.fetchWithFailover(
            stallTimeoutMs = 200L,
            tryYouTube = { error("HTTP Error 403: Forbidden") },
            trySoundCloud = { "sc-after-403" },
            onYouTubeBotGated = { gated403++ },
        )
        assertEquals("sc-after-403", from403)
        assertEquals(1, gated403)

        // 3. Fast failover on 0-byte stall timeout (aborts stalled YouTube immediately)
        var ytAborted = false
        val fromTimeout = EngineSongs.fetchWithFailover(
            stallTimeoutMs = 60L,
            tryYouTube = {
                try {
                    delay(10_000L)
                    "never"
                } finally {
                    ytAborted = true
                }
            },
            trySoundCloud = { "sc-after-stall" },
        )
        assertEquals("sc-after-stall", fromTimeout)
        assertTrue("Stalled YouTube attempt must be aborted", ytAborted)

        // 4. Lightweight audio-only format selector check
        assertTrue(EngineSongs.DJ_AUDIO_FORMAT.contains("abr<=160"))
    }

    @Test
    fun exactTitleRanksStrictlyAbovePartialArtistCoversAndLongMixes() {
        val exactAlice = song("Alice", artist = "Lady Gaga", seconds = 178, studio = true, plays = 40_000_000)
        val artistDashExact = song("Pogo - Alice (Official Video)", artist = "Pogo", seconds = 210, plays = 20_000_000)
        val aliceInChains = song("Alice In Chains", artist = "Alice In Chains", seconds = 230, studio = true, plays = 80_000_000)
        val aliceMerton = song("Alice Merton - No Roots", artist = "Alice Merton", seconds = 236, studio = true, plays = 250_000_000)
        val aliceCover = song("Alice (Acoustic Cover)", artist = "Random Singer", seconds = 190, plays = 500_000)
        val aliceHourMix = song("Alice 1 Hour Nonstop Mix", artist = "DJ Mixes", seconds = 3600, plays = 2_000_000)

        val ranked = DjChoice.rankSearchResults(
            query = "Alice",
            items = listOf(aliceHourMix, aliceMerton, aliceInChains, aliceCover, artistDashExact, exactAlice),
            limit = 10,
        )

        val idxExact = ranked.indexOf(exactAlice)
        val idxDashExact = ranked.indexOf(artistDashExact)
        val idxChains = ranked.indexOf(aliceInChains)
        val idxMerton = ranked.indexOf(aliceMerton)
        val idxCover = ranked.indexOf(aliceCover)
        val idxMix = ranked.indexOf(aliceHourMix)

        assertEquals("Exact song title 'Alice' must rank #1", 0, idxExact)
        assertTrue("Exact title ranks strictly above Alice In Chains", idxExact < idxChains)
        assertTrue("Exact title ranks strictly above Alice Merton - No Roots", idxExact < idxMerton)
        assertTrue("Artist - Exact Title ranks strictly above Alice Merton - No Roots", idxDashExact < idxMerton)
        assertTrue("Exact title ranks strictly above cover", idxExact < idxCover)
        assertTrue("Exact title ranks strictly above > 9 min mix", idxExact < idxMix)
    }

    @Test
    fun emptyDeckStateHasNoStaleBpmKeyTimeOrWaveform() {
        val fakeInfo = TrackInfo(
            bpm = 128.0f,
            beatMs = 120f,
            peaks = ByteArray(200) { 120 },
            bass = ByteArray(200) { 90 },
            key = 5,
            loudness = -8f,
        )
        val track = DjTrack(
            uri = Uri.parse("file:///tmp/test-track.wav"),
            title = "Test Song",
            artist = "Test Artist",
            isVideo = false,
            info = fakeInfo,
        )

        mixer.load(mixer.a, track)
        assertEquals(128.0f, mixer.a.bpm, 0.01f)
        assertEquals(5, mixer.a.key)
        assertTrue(mixer.a.peaks != null)

        // Clear the deck and verify zero stale metadata leaks
        mixer.clearDeck(mixer.a)

        assertNull("Track must be null", mixer.a.track)
        assertEquals("BPM must reset to 0", 0f, mixer.a.bpm, 0f)
        assertEquals("Key must reset to UNKNOWN", DjKey.UNKNOWN, mixer.a.key)
        assertEquals("Duration must reset to 0", 0L, mixer.a.durMs)
        assertEquals("Position must reset to 0", 0L, mixer.a.posMs)
        assertNull("Peaks must reset to null", mixer.a.peaks)
        assertFalse("isPlaying must be false", mixer.a.isPlaying)
        assertFalse("synced must be false", mixer.a.synced)
        assertTrue("All hot cues must be cleared", mixer.a.hotCues.all { it == null })
    }
}
