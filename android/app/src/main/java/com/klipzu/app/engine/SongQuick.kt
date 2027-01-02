package com.klipzu.app.engine

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.URI
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/**
 * Searches YouTube and SoundCloud and fetches songs with the app's own requests, which takes a fraction of the
 * time yt-dlp needs to get going. Every function throws when a site answers in a way it doesn't know;
 * the caller then leaves the work to yt-dlp.
 */
class SongQuick(
    private val keys: Keys,
    private val youtube: String = "https://www.youtube.com",
    private val soundcloud: String = "https://soundcloud.com",
    private val soundcloudApi: String = "https://api-v2.soundcloud.com",
    private val music: String = "https://music.youtube.com",
    dns: Dns = Dns.SYSTEM,
) {
    /** Where SoundCloud's key for its own website is kept between runs. */
    interface Keys { var soundcloud: String? }

    /** A song's sound on the internet. */
    class Sound(val url: String, val ext: String, val pieces: Boolean, val agent: String = UA)

    private val http = com.klipzu.app.net.NetClient.newBuilder()
        .dns(com.klipzu.app.net.NetClient.ipv4FirstDns(dns))
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS)
        .build()

    /** For asking again next to a request that hangs: shares no connection with [http]. */
    private val fresh = http.newBuilder().connectionPool(ConnectionPool()).protocols(listOf(Protocol.HTTP_1_1)).build()

    private val keyMutex = kotlinx.coroutines.sync.Mutex()

    /** Searches going on. Songs being saved leave them the connection. */
    private val searching = AtomicInteger()

    private class Refused(val code: Int) : IOException("HTTP $code")
    private class Answer(val code: Int, val bytes: ByteArray, val total: Long)

    private suspend fun ask(request: Request, with: OkHttpClient = http): Answer = suspendCancellableCoroutine { waiting ->
        val call = with.newCall(request)
        waiting.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { if (waiting.isActive) waiting.resumeWithException(e) }
            override fun onResponse(call: Call, response: Response) {
                val answer = runCatching {
                    response.use {
                        if (!it.isSuccessful) throw Refused(it.code)
                        Answer(it.code, it.body!!.bytes(), it.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull() ?: -1)
                    }
                }
                if (waiting.isActive) answer.fold({ waiting.resume(it) }, { waiting.resumeWithException(it) })
            }
        })
    }

    private suspend fun askResponse(request: Request, with: OkHttpClient = http): Pair<Call, Response> = suspendCancellableCoroutine { waiting ->
        val call = with.newCall(request)
        waiting.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { if (waiting.isActive) waiting.resumeWithException(e) }
            override fun onResponse(call: Call, response: Response) {
                if (!waiting.isActive) {
                    response.close()
                    return
                }
                if (!response.isSuccessful) {
                    val code = response.code
                    response.close()
                    waiting.resumeWithException(Refused(code))
                    return
                }
                waiting.resume(call to response)
            }
        })
    }

    private inline fun <T> safeCatching(block: () -> T): Result<T> =
        try {
            Result.success(block())
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (t: Throwable) {
            Result.failure(t)
        }

    /**
     * For short answers someone is waiting for. A phone that changed networks or slept keeps connections that are
     * dead without knowing, and then waits many seconds; so when there's no answer soon, it asks again on a new
     * connection and takes whichever answers first.
     */
    private suspend fun askSoon(request: Request): Answer = withTimeoutOrNull(ANSWER_MS) {
        coroutineScope {
            val answers = Channel<Result<Answer>>(2)
            launch { answers.send(safeCatching { ask(request) }) }
            var got = withTimeoutOrNull(AGAIN_MS) { answers.receive() }
            if (got == null || got.exceptionOrNull().let { it != null && it !is Refused }) {
                val waitFor = if (got == null) 2 else 1
                launch { answers.send(safeCatching { ask(request, fresh) }) }
                got = answers.receive()
                if (got.isFailure && waitFor == 2) got = answers.receive()
            }
            coroutineContext.cancelChildren()
            got.getOrThrow()
        }
    } ?: throw IOException("no answer in time")

    private suspend fun <T> search(how: suspend () -> T): T {
        searching.incrementAndGet()
        try { return how() } finally { searching.decrementAndGet() }
    }

    /** Waits for a search to finish, though not for long. */
    private suspend fun letSearchGoFirst() {
        var waited = 0
        while (searching.get() > 0 && waited < 3_000) { delay(50); waited += 50 }
    }

    private fun get(url: String, agent: String = UA) = Request.Builder().url(url).header("User-Agent", agent)
    private suspend fun text(request: Request) = String(askSoon(request).bytes)
    private suspend fun json(request: Request) = Json.parseToJsonElement(text(request))

    // ---- Search ----

    suspend fun searchYouTube(words: String, limit: Int): List<SearchVideo> = search {
        val body = buildJsonObject {
            putJsonObject("context") {
                putJsonObject("client") { put("clientName", "WEB"); put("clientVersion", WEB_VERSION); put("hl", "en") }
            }
            put("query", words)
            put("params", "EgIQAfABAQ==") // videos only
        }
        val answer = json(
            get("$youtube/youtubei/v1/search?prettyPrint=false")
                .header("Origin", "https://www.youtube.com").header("X-YouTube-Client-Name", "1").header("X-YouTube-Client-Version", WEB_VERSION)
                .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        )
        val found = ArrayList<SearchVideo>()
        fun look(e: JsonElement) {
            when (e) {
                is JsonArray -> e.forEach(::look)
                is JsonObject -> e.forEach { (k, v) -> if (k == "videoRenderer" && v is JsonObject) video(v)?.let(found::add) else look(v) }
                else -> Unit
            }
        }
        look(answer)
        if (found.isEmpty()) throw IOException("no videos in the answer")
        found.distinctBy { it.id }.take(limit)
    }

    /**
     * YouTube Music's songs: the recordings artists released themselves, so no phone videos, concerts or vlogs.
     * They are ordinary YouTube videos with only the song in them.
     */
    suspend fun searchMusic(words: String, limit: Int): List<SearchVideo> = search {
        // Songs only, the same as yt-dlp asks for.
        val found = all(askMusic("search") { put("query", words); put("params", "EgWKAQIIAWoKEAoQAxAEEAkQBQ==") }, "musicResponsiveListItemRenderer").mapNotNull(::released)
        if (found.isEmpty()) throw IOException("no songs in the answer")
        found.distinctBy { it.id }.take(limit)
    }

    /**
     * The songs in the first few playlists for [mood], those that are in most of them first. That's how it knows
     * what fits "road trip with the barkada" without the words being in any title.
     */
    suspend fun playlistSongs(mood: String, limit: Int): List<SearchVideo> = coroutineScope {
        // YouTube Music's own lists, and those of its listeners.
        val lists = listOf("EgeKAQQoADgBagwQDhAKEAMQBBAJEAU=" to 2, "EgeKAQQoAEABagwQDhAKEAMQBBAJEAU=" to 3).map { (params, n) ->
            async {
                safeCatching {
                    all(askMusic("search") { put("query", mood); put("params", params) }, "musicResponsiveListItemRenderer")
                        .mapNotNull { row -> all(row, "browseEndpoint").firstNotNullOfOrNull { e -> e.str("browseId")?.takeIf { it.startsWith("VL") } } }.distinct().take(n)
                }
            }
        }.awaitAll()
        val ids = lists.flatMap { it.getOrDefault(emptyList()) }.distinct()
        if (ids.isEmpty()) throw IOException(lists.firstNotNullOfOrNull { it.exceptionOrNull() }?.message ?: "no playlists in the answer")
        val songs = ids.map { id ->
            async { safeCatching { all(askMusic("browse") { put("browseId", id) }, "musicResponsiveListItemRenderer").mapNotNull(::released) }.getOrDefault(emptyList()) }
        }.awaitAll()
        val times = songs.flatMap { list -> list.map { it.id }.distinct() }.groupingBy { it }.eachCount()
        // Takes turns between the lists.
        val all = (0 until (songs.maxOfOrNull { it.size } ?: 0)).flatMap { i -> songs.mapNotNull { it.getOrNull(i) } }.distinctBy { it.id }
        if (all.isEmpty()) throw IOException("no songs in the playlists")
        all.sortedByDescending { times[it.id] }.take(limit)
    }

    /** The radio of a song: what goes well after it. */
    suspend fun songsLike(videoId: String): List<SearchVideo> {
        val answer = askMusic("next") {
            put("enablePersistentPlaylistPanel", true); put("isAudioOnly", true); put("tunerSettingValue", "AUTOMIX_SETTING_NORMAL")
            put("videoId", videoId); put("playlistId", "RDAMVM$videoId"); put("params", "wAEB")
        }
        return all(answer, "playlistPanelVideoRenderer").mapNotNull { v ->
            val id = v.str("videoId")?.takeIf { it != videoId } ?: return@mapNotNull null
            SearchVideo(
                id, v.words("title") ?: return@mapNotNull null, "https://www.youtube.com/watch?v=$id", v.words("longBylineText")?.substringBefore(" • "),
                v.words("lengthText")?.let(::seconds), null, "https://i.ytimg.com/vi/$id/hqdefault.jpg",
            )
        }.distinctBy { it.id }.ifEmpty { throw IOException("no songs in the answer") }
    }

    private suspend fun askMusic(what: String, more: JsonObjectBuilder.() -> Unit): JsonElement {
        val body = buildJsonObject {
            putJsonObject("context") {
                putJsonObject("client") { put("clientName", "WEB_REMIX"); put("clientVersion", MUSIC_VERSION); put("hl", "en") }
            }
            more()
        }
        return json(
            get("$music/youtubei/v1/$what?prettyPrint=false")
                .header("Origin", "https://music.youtube.com").header("X-YouTube-Client-Name", "67").header("X-YouTube-Client-Version", MUSIC_VERSION)
                .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        )
    }

    /** Every object called [name] in [answer], wherever it is. */
    private fun all(answer: JsonElement, name: String): List<JsonObject> {
        val found = ArrayList<JsonObject>()
        fun look(e: JsonElement) {
            when (e) {
                is JsonArray -> e.forEach(::look)
                is JsonObject -> e.forEach { (k, v) -> if (k == name && v is JsonObject) found += v else look(v) }
                else -> Unit
            }
        }
        look(answer)
        return found
    }

    private fun seconds(time: String): Double? = time.trim().takeIf { TIME.matches(it) }?.split(":")?.fold(0.0) { sum, part -> sum * 60 + part.toInt() }

    private fun released(v: JsonObject): SearchVideo? {
        val columns = (v["flexColumns"] as? JsonArray)?.mapNotNull { ((it as? JsonObject)?.get("musicResponsiveListItemFlexColumnRenderer") as? JsonObject) }.orEmpty()
        val title = columns.getOrNull(0)?.words("text")?.takeIf { it.isNotBlank() } ?: return null
        val id = (v["playlistItemData"] as? JsonObject)?.str("videoId")
            ?: all(v, "watchEndpoint").firstNotNullOfOrNull { it.str("videoId") } ?: return null
        // Somebody's own upload, which may be anything.
        if ("MUSIC_VIDEO_TYPE_UGC" in v.toString()) return null
        // "Artist • Album • 3:25"
        val about = columns.getOrNull(1)?.words("text").orEmpty().split(" • ").filter { it != "Song" }
        // In a playlist, the length has a column of its own.
        val seconds = about.firstNotNullOfOrNull(::seconds)
            ?: all(v, "musicResponsiveListItemFixedColumnRenderer").firstNotNullOfOrNull { it.words("text")?.let(::seconds) }
        return SearchVideo(id, title, "https://www.youtube.com/watch?v=$id", about.firstOrNull()?.takeIf { it.isNotBlank() && !TIME.matches(it) }, seconds, null, "https://i.ytimg.com/vi/$id/hqdefault.jpg")
    }

    private fun video(v: JsonObject): SearchVideo? {
        val id = v.str("videoId") ?: return null
        val title = v.words("title")?.takeIf { it.isNotBlank() } ?: return null
        // Live streams have no length.
        val length = v.words("lengthText") ?: return null
        val seconds = length.split(":").fold(0.0) { sum, part -> sum * 60 + (part.trim().toIntOrNull() ?: return null) }
        return SearchVideo(
            id, title, "https://www.youtube.com/watch?v=$id", v.words("ownerText") ?: v.words("longBylineText"), seconds,
            v.words("viewCountText")?.filter { it.isDigit() }?.toLongOrNull(), "https://i.ytimg.com/vi/$id/hqdefault.jpg",
        )
    }

    private fun JsonObject.words(key: String): String? = (this[key] as? JsonObject)?.let { t ->
        t.str("simpleText") ?: (t["runs"] as? JsonArray)?.joinToString("") { (it as? JsonObject)?.str("text").orEmpty() }
    }

    /** Only songs that play in full without an account. */
    suspend fun searchSoundCloud(words: String, limit: Int): List<SearchVideo> = search {
        tracks(api("$soundcloudApi/search/tracks?q=${URLEncoder.encode(words, "UTF-8")}&limit=${limit + 10}&offset=0&linked_partitioning=1")).take(limit)
    }

    /** Songs that go well with one from [searchSoundCloud]. */
    suspend fun soundCloudLike(url: String): List<SearchVideo> {
        val id = TRACK.find(url)?.groupValues?.get(1) ?: throw IOException("not a song's address")
        return tracks(api("$soundcloudApi/tracks/$id/related?limit=30&offset=0&linked_partitioning=1"))
    }

    private fun tracks(answer: JsonObject): List<SearchVideo> {
        val songs = (answer["collection"] as? JsonArray ?: throw IOException("no songs in the answer")).filterIsInstance<JsonObject>()
        return songs.filter { s ->
            val durMs = s.str("duration")?.toDoubleOrNull()
            s.str("policy") !in setOf("SNIP", "BLOCK") &&
                (durMs == null || durMs >= 75_000.0) &&
                stream(s) != null
        }.mapNotNull { s ->
            val id = s.str("id") ?: return@mapNotNull null
            SearchVideo(
                id, s.str("title") ?: return@mapNotNull null, s.str("uri") ?: "https://api.soundcloud.com/tracks/$id",
                (s["user"] as? JsonObject)?.str("username"), s.str("duration")?.toDoubleOrNull()?.div(1000),
                s.str("playback_count")?.toLongOrNull(), s.str("artwork_url").orEmpty(),
            )
        }
    }

    private suspend fun api(url: String): JsonObject {
        suspend fun with(key: String) = json(get("$url${if ('?' in url) "&" else "?"}client_id=$key").build()) as JsonObject
        val kept = keys.soundcloud
        if (kept != null) try { return with(kept) } catch (e: Refused) { if (e.code != 401 && e.code != 403) throw e }
        return with(newKey(kept))
    }

    /** SoundCloud's website carries the key it uses itself. Coalesced via [keyMutex] so concurrent callers share one refresh. */
    private suspend fun newKey(staleKey: String? = null): String {
        keyMutex.lock()
        try {
            val existing = keys.soundcloud
            if (existing != null && existing != staleKey) return existing
            val page = text(get("$soundcloud/").build())
            for (script in SCRIPT.findAll(page).map { it.groupValues[1] }.toList().reversed()) {
                val key = safeCatching { KEY.find(text(get(script).build())) }.getOrNull()?.groupValues?.get(1) ?: continue
                keys.soundcloud = key
                return key
            }
            throw IOException("no key on the page")
        } finally {
            keyMutex.unlock()
        }
    }

    /** Opens the connection to SoundCloud early. Only when it was used before. */
    fun warmUp() {
        if (keys.soundcloud == null) return
        http.newCall(get("$soundcloudApi/").build()).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = Unit
            override fun onResponse(call: Call, response: Response) = response.close()
        })
    }

    // ---- Songs ----

    /** The best stream that can be saved as it is: its address, whether it comes in pieces, and the kind of file. */
    private fun stream(song: JsonObject): Triple<String, Boolean, String>? {
        val all = ((song["media"] as? JsonObject)?.get("transcodings") as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty().mapNotNull { t ->
            val url = t.str("url") ?: return@mapNotNull null
            val protocol = (t["format"] as? JsonObject)?.str("protocol")
            val preset = t.str("preset").orEmpty()
            val ext = when { preset.startsWith("mp3") -> "mp3"; preset.startsWith("aac") -> "m4a"; else -> return@mapNotNull null }
            if (t.str("snipped") == "true" || "/preview/" in url || protocol !in setOf("progressive", "hls")) return@mapNotNull null
            Triple(url, protocol == "hls", ext)
        }
        // One file is quickest; in pieces, AAC sounds better than their MP3.
        return all.minByOrNull { (_, pieces, ext) -> if (!pieces) 0 else if (ext == "m4a") 1 else 2 }
    }

    /** The sound of a song from [searchSoundCloud]. */
    suspend fun soundCloudSound(url: String): Sound {
        val id = TRACK.find(url)?.groupValues?.get(1) ?: throw IOException("not a song's address")
        val (address, pieces, ext) = stream(api("$soundcloudApi/tracks/$id")) ?: throw IOException("no stream to save")
        return Sound(api(address).str("url") ?: throw IOException("no address"), ext, pieces)
    }

    /** Saves [sound] to [file], several pieces at a time. [onProgress] gets 0..100. */
    suspend fun save(sound: Sound, file: File, onProgress: (Int) -> Unit) =
        save(sound, file, {}, onProgress)

    /** Saves [sound] to [file], several pieces at a time. [onBytes] fires on every read chunk; [onProgress] gets 0..100. */
    suspend fun save(sound: Sound, file: File, onBytes: (Long) -> Unit, onProgress: (Int) -> Unit) = withContext(Dispatchers.IO) {
        if (sound.pieces) savePieces(sound, file, onProgress, onBytes) else saveFile(sound, file, onProgress, onBytes)
    }

    private suspend fun partStream(url: String, agent: String, from: Long, to: Long, out: RandomAccessFile, onChunk: (Int) -> Unit): Long =
        patiently {
            val (call, resp) = askResponse(get(url, agent).header("Range", "bytes=$from-$to").build())
            val expected = to - from + 1
            var copied = 0L
            try {
                resp.use { r ->
                    val input = r.body?.byteStream() ?: throw IOException("empty range body")
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        synchronized(out) {
                            out.seek(from + copied)
                            out.write(buf, 0, n)
                        }
                        copied += n
                        onChunk(n)
                    }
                }
            } catch (e: IOException) {
                call.cancel()
                throw e
            }
            if (copied != expected) throw IOException("a piece came incomplete ($copied/$expected)")
            copied
        }

    /** Phones lose connections all the time: tries again before giving up. A refusal is final. */
    private suspend fun <T> patiently(what: suspend () -> T): T {
        repeat(2) {
            try {
                return what()
            } catch (e: IOException) {
                kotlinx.coroutines.currentCoroutineContext().let { ctx ->
                    if (!kotlinx.coroutines.Job.let { ctx[it]?.isActive != false }) throw kotlinx.coroutines.CancellationException("Cancelled", e)
                }
                if (e is Refused && e.code < 500) throw e
            }
        }
        return what()
    }

    @OptIn(kotlinx.coroutines.InternalCoroutinesApi::class)
    private suspend fun saveFile(sound: Sound, file: File, onProgress: (Int) -> Unit, onBytes: (Long) -> Unit) {
        RandomAccessFile(file, "rw").use { out ->
            out.setLength(0)
            val (firstCall, firstResp) = patiently {
                askResponse(get(sound.url, sound.agent).header("Range", "bytes=0-${PIECE - 1}").build())
            }
            val cancelReg = kotlin.coroutines.coroutineContext[kotlinx.coroutines.Job]?.invokeOnCompletion(
                onCancelling = true,
                invokeImmediately = true,
            ) { cause ->
                if (cause != null) firstCall.cancel()
            }
            val firstCode: Int
            val totalFromRange: Long
            var firstLen = 0L
            try {
                firstResp.use { resp ->
                    firstCode = resp.code
                    totalFromRange = resp.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull() ?: -1L
                    val contentLength = resp.body?.contentLength() ?: -1L
                    val expectedTotal = if (totalFromRange > 0) totalFromRange else contentLength
                    val input = resp.body?.byteStream() ?: throw IOException("empty response")
                    val buf = ByteArray(32 * 1024)
                    var lastPct = -1
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        synchronized(out) {
                            out.seek(firstLen)
                            out.write(buf, 0, n)
                        }
                        firstLen += n
                        onBytes(firstLen)
                        val pct = if (expectedTotal > 0) {
                            ((firstLen * 100L) / expectedTotal).toInt().coerceIn(1, 99)
                        } else {
                            1
                        }
                        if (pct != lastPct) {
                            lastPct = pct
                            onProgress(pct)
                        }
                    }
                }
            } catch (e: IOException) {
                if (kotlin.coroutines.coroutineContext[kotlinx.coroutines.Job]?.isActive == false) {
                    throw kotlinx.coroutines.CancellationException("Cancelled", e)
                }
                throw e
            } finally {
                cancelReg?.dispose()
            }
            // Without ranges (HTTP 200), we already streamed the entire file without buffering in memory.
            if (firstCode != 206) {
                onProgress(100)
                return
            }
            val total = totalFromRange.takeIf { it > 0 } ?: throw IOException("unknown size")
            val done = AtomicLong(firstLen)
            val lastEmittedPct = AtomicInteger((firstLen * 100 / total).toInt().coerceIn(1, 100))
            onProgress(lastEmittedPct.get())
            if (firstLen < total) {
                atOnce((firstLen until total step PIECE).toList()) { from ->
                    val to = minOf(from + PIECE, total) - 1
                    partStream(sound.url, sound.agent, from, to, out) { n ->
                        val soFar = done.addAndGet(n.toLong())
                        onBytes(soFar)
                        val pct = (soFar * 100 / total).toInt().coerceIn(1, 100)
                        if (pct > lastEmittedPct.get()) {
                            lastEmittedPct.set(pct)
                            onProgress(pct)
                        }
                    }
                }
            }
            onProgress(100)
        }
    }

    private suspend fun savePieces(sound: Sound, file: File, onProgress: (Int) -> Unit, onBytes: (Long) -> Unit) {
        val list = pieces(text(get(sound.url, sound.agent).build()), sound.url)
        val done = AtomicLong()
        val bytesDone = AtomicLong()
        val dir = File(file.path + ".pieces").apply { mkdirs() }
        try {
            atOnce(list.indices.toList()) { i ->
                val data = patiently { ask(get(list[i], sound.agent).build()) }.bytes
                File(dir, "$i").writeBytes(data)
                onBytes(bytesDone.addAndGet(data.size.toLong()))
                onProgress((done.incrementAndGet() * 100 / list.size).toInt().coerceIn(1, 100))
            }
            file.outputStream().use { out -> for (i in list.indices) File(dir, "$i").inputStream().use { it.copyTo(out) } }
        } finally {
            dir.deleteRecursively()
        }
    }

    private suspend fun <T> atOnce(all: List<T>, each: suspend (T) -> Unit) = coroutineScope {
        val gate = Semaphore(AT_ONCE)
        all.map { async { gate.withPermit { letSearchGoFirst(); each(it) } } }.awaitAll()
        Unit
    }

    companion object {
        const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36"
        private const val WEB_VERSION = "2.20260708.00.00"
        private const val MUSIC_VERSION = "1.20260707.12.00"
        private val TIME = Regex("\\d+(:\\d\\d)+")
        private const val AGAIN_MS = 1_200L
        private const val ANSWER_MS = 8_000L
        private const val PIECE = 512L * 1024
        private const val AT_ONCE = 4
        private val SCRIPT = Regex("<script[^>]+src=\"([^\"]+)\"")
        private val KEY = Regex("client_id\\s*:\\s*\"([0-9a-zA-Z]{32})\"")
        private val TRACK = Regex("/tracks/(?:soundcloud(?:%3A|:)tracks(?:%3A|:))?(\\d+)")

        /** The addresses in a playlist of pieces, the header first. */
        internal fun pieces(list: String, address: String): List<String> {
            if ("#EXT-X-ENDLIST" !in list || "#EXT-X-BYTERANGE" in list || Regex("#EXT-X-KEY:METHOD=(?!NONE)").containsMatchIn(list)) throw IOException("a playlist it can't read")
            val base = URI(address)
            val header = Regex("#EXT-X-MAP:.*URI=\"([^\"]+)\"").findAll(list).map { it.groupValues[1] }.distinct().toList()
            if (header.size > 1) throw IOException("a playlist with several parts")
            return (header + list.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }).map { base.resolve(it).toString() }
        }

        /**
         * Picks the fastest playable audio stream from yt-dlp / [YouTubeQuick] info JSON:
         * 1. Direct DASH M4A (mp4a, itag 140)
         * 2. Direct DASH Opus/WebM (opus, itag 251/250/249 — natively decoded by Media3/MediaCodec)
         * 3. Direct HLS AAC (m3u8_native, 234/233)
         * 4. Progressive MP4 with AAC audio (itag 18) when DASH audio is hidden
         */
        fun soundOf(info: JsonObject): Sound? {
            val formats = (info["formats"] as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty().filter {
                it.str("url") != null &&
                    it.str("protocol") in setOf("https", "http", "m3u8_native") &&
                    it["has_drm"]?.toString() != "true"
            }
            fun JsonObject.number(key: String) = str(key)?.toDoubleOrNull() ?: 0.0
            fun JsonObject.rankTier(): Int {
                val vcodec = str("vcodec").orEmpty()
                val acodec = str("acodec").orEmpty()
                val proto = str("protocol").orEmpty()
                val fid = str("format_id").orEmpty()
                val isAudioOnly = vcodec == "none"
                return when {
                    isAudioOnly && acodec.startsWith("mp4a") && proto != "m3u8_native" -> 4
                    isAudioOnly && (acodec.contains("opus", true) || str("ext") == "webm") && proto != "m3u8_native" -> 3
                    isAudioOnly && acodec.startsWith("mp4a") && proto == "m3u8_native" -> 2
                    (fid == "18" || (acodec != "none" && acodec.isNotEmpty() && proto != "m3u8_native")) -> 1
                    else -> 0
                }
            }
            val eligible = formats.filter { it.rankTier() > 0 }
            val best = eligible.maxWithOrNull(
                compareBy<JsonObject>(
                    { it.number("language_preference") },
                    { it.rankTier() },
                    { if ("drc" in it.str("format_id").orEmpty()) 0 else 1 },
                    { it.number("abr").takeIf { v -> v > 0 } ?: it.number("tbr") },
                ),
            ) ?: return null
            val acodec = best.str("acodec").orEmpty()
            val isPieces = best.str("protocol") == "m3u8_native"
            val ext = when {
                best.str("vcodec") != "none" -> "mp4"
                acodec.contains("opus", true) || best.str("ext") == "webm" -> "webm"
                else -> "m4a"
            }
            return Sound(
                best.str("url")!!,
                ext,
                isPieces,
                (best["http_headers"] as? JsonObject)?.str("User-Agent") ?: UA,
            )
        }
    }
}
