package com.klipzu.app.dj

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.klipzu.app.R
import com.klipzu.app.data.Settings
import com.klipzu.app.download.Downloads
import com.klipzu.app.engine.Engine
import com.klipzu.app.engine.SearchVideo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import kotlin.math.abs

/** A song or video found online. */
data class DjSong(
    val url: String,
    val title: String,
    val artist: String?,
    /** 0 when unknown. */
    val seconds: Int,
    val thumbnail: String,
    val site: Site,
) {
    enum class Site(val label: String) { YOUTUBE("YouTube"), SOUNDCLOUD("SoundCloud"), LINK("Link") }
}

/** Which of the songs found are good for a set, and which are the same song. Pure, so it's unit tested. */
object DjChoice {
    private val notASong = Regex(
        "full album|non-?stop|mega ?mix|mix ?tape|playlist|compilation|\\bhours?\\b|reaction|tutorial|karaoke|podcast|interview|lesson|how to|trailer|" +
            "live ?stream|greatest hits|top \\d+|\\d+ songs|\\bdj set\\b|unboxing",
        RegexOption.IGNORE_CASE,
    )

    /** One song of a normal length, not an hour-long mix or a video about music. Words you typed yourself are fine. */
    fun fitsSet(song: DjSong, words: String): Boolean =
        (song.seconds == 0 || song.seconds in 75..480) && notASong.findAll(song.title).all { words.contains(it.value, true) }

    /** The words that name a song, without "official video" and the like. */
    fun words(title: String): Set<String> =
        title.lowercase().replace(Regex("[\\[(][^\\])]*(official|video|audio|lyric|visuali[sz]er|hd|hq|4k|mv)[^\\])]*[\\])]"), " ")
            .split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() && it !in filler }.toSet()

    private val filler = setOf("official", "video", "audio", "lyrics", "lyric", "music", "mv", "hd", "hq", "4k", "ft", "feat", "the", "a", "and", "visualizer")

    fun same(a: DjSong, b: DjSong): Boolean = a.url == b.url || words(a.title).let { it.isNotEmpty() && it == words(b.title) }

    /** The same recording on another site, for when the first site doesn't hand the song over. */
    fun standIn(wanted: DjSong, found: List<DjSong>): DjSong? {
        val want = words(wanted.title)
        if (want.isEmpty()) return null
        return found.filter { wanted.seconds == 0 || it.seconds == 0 || abs(it.seconds - wanted.seconds) <= 15 }
            .map { it to words("${it.artist.orEmpty()} ${it.title}").let { has -> want.count { w -> w in has } / want.size.toFloat() } }
            .filter { it.second >= 0.6f }.maxByOrNull { it.second }?.first
    }

    /** Takes turns between the lists, so a site that fails doesn't hold up the others. */
    fun mixed(lists: List<List<DjSong>>): List<DjSong> {
        val all = (0 until (lists.maxOfOrNull { it.size } ?: 0)).flatMap { i -> lists.mapNotNull { it.getOrNull(i) } }
        val kept = ArrayList<DjSong>()
        for (s in all) if (kept.none { same(it, s) }) kept += s
        return kept
    }
}

/** Searches for songs and gets their files. Replaced by a fake one in tests. */
interface SongSource {
    /** Songs from every site that answers. Throws when none does. [early] gets those of each site as soon as they're there. */
    suspend fun search(words: String, video: Boolean, limit: Int, early: (List<DjSong>) -> Unit = {}): List<DjSong>
    /** Gets the song into [dir]. [onProgress] gets 0..100. */
    suspend fun fetch(song: DjSong, video: Boolean, dir: File, onProgress: (Int) -> Unit): Got

    class Got(val file: File, val title: String, val artist: String?)
}

/** Songs through Klipzu's own search and download engine. */
class EngineSongs(private val context: Context) : SongSource {
    private val settings = Settings(context)

    override suspend fun search(words: String, video: Boolean, limit: Int, early: (List<DjSong>) -> Unit): List<DjSong> = coroutineScope {
        if (words.startsWith("http", true)) return@coroutineScope listOf(DjSong(words, words, null, 0, "", DjSong.Site.LINK))
        val dns = settings.current().secureDns
        suspend fun ask(site: DjSong.Site, search: suspend () -> List<SearchVideo>) =
            runCatching { search().map { it.song(site) } }.onFailure { if (it is CancellationException) throw it }.onSuccess(early)
        val searches = buildList {
            add(async { ask(DjSong.Site.YOUTUBE) { Engine.searchVideos(words, limit, dns) } })
            // SoundCloud has no videos.
            if (!video) add(async { ask(DjSong.Site.SOUNDCLOUD) { Engine.searchSoundCloud(words, limit, dns) } })
        }.map { it.await() }
        if (searches.none { it.isSuccess }) throw searches.first().exceptionOrNull()!!
        DjChoice.mixed(searches.map { it.getOrDefault(emptyList()) })
    }

    private fun SearchVideo.song(site: DjSong.Site) = DjSong(url, title.replace(Regex("\\.(mp3|m4a|wav|flac|mp4)$", RegexOption.IGNORE_CASE), ""), channel, durationSec?.toInt() ?: 0, thumbnail, site)

    override suspend fun fetch(song: DjSong, video: Boolean, dir: File, onProgress: (Int) -> Unit): SongSource.Got {
        val s = settings.current()
        if (s.wifiOnly && !Downloads.unmetered.value) error(context.getString(R.string.dj_wifi_only))
        return try {
            get(song, video, dir, s.secureDns, onProgress)
        } catch (e: Exception) {
            if (e is CancellationException || song.site != DjSong.Site.YOUTUBE || video) throw e
            Log.i("KlipzuDj", "looking for the song on SoundCloud instead: ${e.message}")
            val other = runCatching { Engine.searchSoundCloud("${song.artist.orEmpty()} ${song.title}".trim(), 8, s.secureDns) }
                .getOrDefault(emptyList()).map { it.song(DjSong.Site.SOUNDCLOUD) }
            get(DjChoice.standIn(song, other) ?: throw e, false, dir, s.secureDns, onProgress)
        }
    }

    private suspend fun get(song: DjSong, video: Boolean, dir: File, dns: Boolean, onProgress: (Int) -> Unit): SongSource.Got {
        val id = "dj-${song.url.hashCode()}-${System.nanoTime()}"
        val part = File(dir, id).apply { mkdirs() }
        fun keep(file: File, title: String, artist: String?): SongSource.Got {
            val done = File(dir, "${name(song.url, video)}.${file.extension}")
            done.delete()
            if (!file.renameTo(done)) error(context.getString(R.string.dj_song_failed))
            return SongSource.Got(done, title, artist)
        }
        try {
            if (song.site == DjSong.Site.SOUNDCLOUD) Engine.quickSound(song.url, null, part, dns, onProgress)?.let { return keep(it, song.title, song.artist) }
            val media = Engine.analyze(song.url, secureDns = dns)
            if (song.site == DjSong.Site.YOUTUBE && !video) media.infoFile?.let { info ->
                Engine.quickSound(song.url, info, part, dns, onProgress)?.let { return keep(it, song.title, song.artist ?: media.uploader) }
            }
            val format = if (video) "b[height<=720][ext=mp4]/bv*[height<=720][vcodec^=avc]+ba[ext=m4a]/b[height<=720]/b" else "ba[ext=m4a]/ba/b"
            val file = Engine.downloadSound(song.url, dns, null, media.infoFile, part, format, id) { t -> t.percent?.let { onProgress(it.toInt()) } }
                ?: error(context.getString(R.string.dj_song_failed))
            return keep(file, if (song.site == DjSong.Site.LINK) media.title else song.title, song.artist ?: media.uploader)
        } finally {
            // Also when you no longer want it: stops the download itself.
            Engine.cancel(id)
            part.deleteRecursively()
        }
    }

    companion object {
        fun name(url: String, video: Boolean): String =
            MessageDigest.getInstance("SHA-1").digest("$url $video".toByteArray()).joinToString("") { "%02x".format(it) }.take(24)
    }
}

/** A song on its way from the internet. */
class Coming(val song: DjSong, internal val forSet: Boolean = false) {
    var percent by mutableStateOf(0)
        internal set
}

/**
 * Finds songs online for DJ Studio: one you pick for a deck, or a whole set from a few words, which it keeps
 * going for as long as you like. Everything here runs on the main thread, besides the work of [source].
 */
class DjOnline(
    context: Context,
    private val mixer: DjMixer,
    private val scope: CoroutineScope,
    private val source: SongSource = EngineSongs(context.applicationContext),
    /** Finds the tempo and the parts of a song. Null when the file can't be played. */
    private val listen: suspend (Uri) -> TrackInfo? = mixer::listen,
    /** The same, but only as far as the first song of a set needs. */
    private val glance: suspend (Uri) -> Pair<TrackInfo, Boolean>? = mixer::glance,
) {
    private val app = context.applicationContext
    private val dir = File(app.cacheDir, "dj_songs")
    private val gate = Semaphore(AT_START)

    /** Songs being fetched for Up next. */
    val coming = mutableStateListOf<Coming>()

    /** What the DJ plays, in your words, or null when it's off. */
    var playing by mutableStateOf<String?>(null)
        private set
    /** True until the first song of a set is there. */
    var starting by mutableStateOf(false)
        private set
    /** Why the DJ stopped by itself. */
    var problem by mutableStateOf<String?>(null)
        private set
    private var set: Job? = null

    suspend fun search(words: String, video: Boolean): List<DjSong> = source.search(words.trim(), video, 20)

    private suspend fun fetch(song: DjSong, video: Boolean, onProgress: (Int) -> Unit, fromSet: Boolean): DjTrack = gate.withPermit {
        val began = SystemClock.elapsedRealtime()
        val saved = withContext(Dispatchers.IO) {
            dir.mkdirs()
            savedFile(song, video)
                ?.also { it.setLastModified(System.currentTimeMillis()) }
        }
        val got = saved?.let { SongSource.Got(it, song.title, song.artist) } ?: source.fetch(song, video, dir) { p -> scope.launch { onProgress(p) } }
        val uri = Uri.fromFile(got.file)
        val there = SystemClock.elapsedRealtime()
        val first = if (fromSet && starting) glance(uri) else null
        val info = first?.first ?: listen(uri) ?: run {
            withContext(Dispatchers.IO) { got.file.delete() }
            error(app.getString(R.string.dj_song_failed))
        }
        // Some sites only hand out the first half minute.
        if (first?.second != false && song.seconds > 60 && info.peaks.size / TrackInfo.PEAKS_PER_SECOND < song.seconds * 0.6) {
            withContext(Dispatchers.IO) { got.file.delete() }
            error(app.getString(R.string.dj_song_failed))
        }
        Log.i("KlipzuDj", "got a song from ${song.site} in ${there - began} ms${if (saved != null) " (saved before)" else ""}, listened for ${SystemClock.elapsedRealtime() - there} ms")
        tidy()
        DjTrack(uri, got.title, got.artist, video, info, fromSet, glance = first?.second == false)
    }

    private fun savedFile(song: DjSong, video: Boolean): File? =
        EngineSongs.name(song.url, video).let { name -> dir.listFiles()?.firstOrNull { it.isFile && it.nameWithoutExtension == name } }

    /** Gets [song] and puts it on deck [d]. Another choice for that deck replaces it. */
    fun load(d: Deck, song: DjSong, video: Boolean, onFailed: (String) -> Unit) {
        d.fetching?.cancel()
        val c = Coming(song)
        d.coming = c
        d.fetching = scope.launch {
            try {
                val track = fetch(song, video, { c.percent = it }, false)
                if (d.coming === c) { d.coming = null; mixer.load(d, track) }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (d.coming === c) d.coming = null
                onFailed(e.message ?: app.getString(R.string.dj_song_failed))
            }
        }
    }

    fun wanted(song: DjSong) = coming.any { it.song.url == song.url }

    /** Gets [song] for Up next, or forgets it again. */
    fun toggleNext(song: DjSong, video: Boolean, onFailed: (String) -> Unit) {
        if (coming.removeAll { it.song.url == song.url }) return
        val c = Coming(song)
        coming += c
        scope.launch {
            try {
                val track = fetch(song, video, { c.percent = it }, false)
                if (coming.remove(c)) mixer.queue += track
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (coming.remove(c)) onFailed(e.message ?: app.getString(R.string.dj_song_failed))
            }
        }
    }

    /** Plays a set made from [words] ("80s party", an artist, a link) until you stop it. */
    fun start(words: String, video: Boolean) {
        val wish = words.trim()
        if (wish.isEmpty()) return
        stop()
        playing = wish
        starting = true
        problem = null
        mixer.queue.removeAll { it.fromSet }
        mixer.onlyQueue = true
        set = scope.launch {
            val why = try { keepGoing(wish, video) } catch (e: Exception) {
                if (e is CancellationException) throw e
                e.message ?: app.getString(R.string.dj_song_failed)
            }
            problem = why
            finish()
        }
    }

    /** Stops looking for songs. What plays goes on, and so does Auto DJ with the songs that are there. */
    fun stop() {
        set?.cancel()
        finish()
    }

    private fun finish() {
        set = null
        playing = null
        starting = false
        mixer.onlyQueue = false
        coming.removeAll { it.forSet }
    }

    /** Returns why there are no more songs. */
    private suspend fun keepGoing(wish: String, video: Boolean): String = coroutineScope {
        val began = SystemClock.elapsedRealtime()
        val seen = ArrayList<DjSong>()
        var lastProblem = app.getString(R.string.dj_set_nothing, wish)
        // When a search is used up, a slightly different one finds more of the same.
        for (more in listOf("", " remix", " party", " club mix")) {
            val pool = ArrayDeque<DjSong>()
            fun add(found: List<DjSong>) = found.forEach { s ->
                if ((s.site == DjSong.Site.LINK || DjChoice.fitsSet(s, wish)) && seen.none { DjChoice.same(it, s) }) { pool += s; seen += s }
            }
            val words = wish + more
            val known = searches[words to video]?.takeIf { SystemClock.elapsedRealtime() - it.first < KEEP_SEARCH_MS }?.second
            val searching = async {
                if (known != null) add(known) else try {
                    add(source.search(words, video, 30, ::add).also { if (it.isNotEmpty()) searches[words to video] = began to it })
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    lastProblem = e.message ?: lastProblem
                }
            }
            while (pool.isEmpty() && searching.isActive) delay(20)
            if (starting && pool.isNotEmpty()) {
                Log.i("KlipzuDj", "songs found after ${SystemClock.elapsedRealtime() - began} ms")
                // A song that's still on the phone starts at once. Not the same one twice in a row, though.
                val here = withContext(Dispatchers.IO) { pool.filter { savedFile(it, video) != null } }
                here.filter { it.url != lastFirst }.randomOrNull()?.let { pool.remove(it); pool.addFirst(it) }
            }
            val getting = ArrayList<Deferred<Unit>>()
            var failed = 0
            while (isActive && (searching.isActive || pool.isNotEmpty() || getting.any { it.isActive })) {
                getting.removeAll { !it.isActive }
                // To start, several race each other. After that a few ahead, so there's a choice of tempo, but not so many that they waste your data.
                while (pool.isNotEmpty() && getting.size < (if (starting) AT_START else 2) && mixer.queue.count { it.fromSet } + getting.size < AHEAD) {
                    // Not all from one site: it may be slow today, or refuse.
                    val next = if (!starting) 0 else pool.indexOfFirst { s -> coming.count { it.forSet && it.song.site == s.site } < 2 }
                    if (next < 0) break
                    val c = Coming(pool.removeAt(next), true)
                    coming += c
                    getting += async {
                        try {
                            val track = fetch(c.song, video, { c.percent = it }, true)
                            mixer.queue += track
                            failed = 0
                            if (starting) {
                                starting = false
                                lastFirst = c.song.url
                                mixer.startSet()
                                Log.i("KlipzuDj", "first song after ${SystemClock.elapsedRealtime() - began} ms")
                            }
                        } catch (e: Exception) {
                            if (e is CancellationException) throw e
                            Log.i("KlipzuDj", "skipped ${c.song.site}: ${e.message}")
                            lastProblem = e.message ?: lastProblem
                            failed++
                        } finally {
                            coming.remove(c)
                        }
                        Unit
                    }
                }
                if (failed >= GIVE_UP) return@coroutineScope lastProblem
                delay(100)
            }
            if (wish.startsWith("http", true)) break
        }
        if (starting) lastProblem else app.getString(R.string.dj_set_over)
    }

    /** Keeps the songs of the last sets (they may come back), up to [KEEP_BYTES]. */
    private suspend fun tidy() {
        val used = (mixer.decks.mapNotNull { it.track } + mixer.queue).mapNotNull { it.uri.path }.toSet()
        withContext(Dispatchers.IO) {
            val files = dir.listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() }.orEmpty()
            var size = 0L
            files.forEach { f -> size += f.length(); if (size > KEEP_BYTES && f.path !in used) f.delete() }
        }
    }

    private companion object {
        /** What was found for the last wishes, and when, so tapping a mood again needs no search. */
        val searches = object : LinkedHashMap<Pair<String, Boolean>, Pair<Long, List<DjSong>>>() {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<String, Boolean>, Pair<Long, List<DjSong>>>?) = size > 30
        }
        const val KEEP_SEARCH_MS = 3 * 3_600_000L
        /** The song the last set began with. */
        var lastFirst: String? = null
        const val AT_START = 3
        const val AHEAD = 3
        const val GIVE_UP = 6
        const val KEEP_BYTES = 600L * 1024 * 1024
    }
}
