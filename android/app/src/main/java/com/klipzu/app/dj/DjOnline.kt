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
import com.klipzu.app.data.SiteCookies
import com.klipzu.app.download.Downloads
import com.klipzu.app.engine.Engine
import com.klipzu.app.engine.SearchVideo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.security.MessageDigest
import java.util.PriorityQueue
import kotlin.math.abs

/** A song or video found online. */
@androidx.compose.runtime.Immutable
data class DjSong(
    val url: String,
    val title: String,
    val artist: String?,
    /** 0 when unknown. */
    val seconds: Int,
    val thumbnail: String,
    val site: Site,
    /** How often it was played, when the site says. */
    val plays: Long? = null,
    /** Released by the artist, so it's a proper recording. */
    val studio: Boolean = false,
    /** How well it suits what you asked for: 0 has only the words in its title, 3 is surely what you mean. */
    val fit: Int = 1,
) {
    /** [NAMED] is a song known by name only; where to get it is found out when it's wanted. */
    enum class Site(val label: String) { YOUTUBE("YouTube"), SOUNDCLOUD("SoundCloud"), LINK("Link"), NAMED("Top pick") }

    companion object {
        fun named(title: String, artist: String) = DjSong("klipzu:${title.lowercase()}|${artist.lowercase()}", title, artist, 0, "", Site.NAMED, studio = true, fit = 3)
    }
}

/** Which of the songs found are good for a set, and which are the same song. Pure, so it's unit tested. */
object DjChoice {
    private val notASong = Regex(
        "full album|non-?stop|mega ?mix|mix ?tape|playlist|compilation|\\bhours?\\b|reaction|tutorial|karaoke|podcast|interview|lesson|how to|trailer|" +
            "live ?stream|slowed|sped ?up|nightcore|8d audio|instrumental|\\(live\\b|live at\\b|behind the scenes|teaser|snippet|greatest hits|top \\d+|\\d+ songs|\\bdj set\\b|unboxing",
        RegexOption.IGNORE_CASE,
    )

    private val noSinger = Regex("karaoke|kara ?oke|videoke|minus ?one|sing ?king|backing track|instrumental|no vocals?|stingray", RegexOption.IGNORE_CASE)

    /** One song of a normal length, not an hour-long mix or a video about music. Words you typed yourself are fine. */
    fun fitsSet(song: DjSong, words: String): Boolean =
        (song.seconds == 0 || song.seconds in 75..480) && notASong.findAll(song.title).all { words.contains(it.value, true) } &&
            // "Atomic Karaoke" sings nothing, whatever the title says.
            (noSinger.findAll("${song.title} ${song.artist.orEmpty()}").all { words.contains(it.value, true) })

    /** Filmed at a concert, on the street or on the phone: the crowd is louder than the song. */
    private val filmed = Regex(
        "\\blive\\b|concert|\\btour\\b|on stage|perform(s|ed|ance|ing)\\b|fan ?cam|crowd|busking|\\bgig\\b|guesting|rehearsal|sound ?check|\\bjam(ming)?\\b|" +
            "wish ?107|wish bus|wishclusive|asap natin|showtime|the voice|got talent|x factor|audition|open mic|fiesta 20|foam party|sayawan|disco sa|street party|" +
            "vlog|prank|challenge|compilation|tiktok trend|dance (practice|cover|video|contest|battle|challenge|tutorial|workout)|choreo|zumba|cover dance|cover by|" +
            "\\bcover\\b|behind|shot on|phone video|cp ?video|cctv|street dance|line dance|kids? danc|\\bfails?\\b|sing-?along|battle of|raw video|actual video|whatsapp",
        RegexOption.IGNORE_CASE,
    )
    private val studioWords = Regex("official (audio|music video|video|lyric|visuali[sz]er)|\\blyrics?\\b|\\baudio\\b|remaster|\\bprod\\b", RegexOption.IGNORE_CASE)
    private val labels = Regex("vevo$| - topic$|records|\\bmusic\\b|official|recordings|entertainment|\\bdj\\b|remix", RegexOption.IGNORE_CASE)
    private val people = Regex("vlogs?\\b|\\btv\\b|channel|adventures?|family|moto|gaming|news", RegexOption.IGNORE_CASE)

    /** Whether you asked for concert recordings and the like yourself. */
    fun wantsFilmed(words: String) = filmed.containsMatchIn(words)

    /**
     * How sure it is that this is a proper recording of a song; under 0 it's better left out. Goes by what the
     * title and the uploader say and how many people played it, next to [words], what you asked for.
     */
    fun quality(song: DjSong, words: String): Float {
        if (song.site == DjSong.Site.LINK) return 5f
        val bad = filmed.findAll(song.title).count { !words.contains(it.value.trim(), true) }
        if (bad > 0) return if (song.studio) -0.5f else -2f * bad
        if (song.studio) return 4f
        var q = 1f
        if (studioWords.containsMatchIn(song.title)) q += 1.5f
        if (labels.containsMatchIn(song.artist.orEmpty())) q += 1f
        if (people.containsMatchIn(song.artist.orEmpty())) q -= 1.5f
        // On YouTube anybody uploads anything; on SoundCloud it's nearly always a sound file.
        val plays = song.plays
        if (song.site == DjSong.Site.SOUNDCLOUD) q += 0.5f
        if (plays != null) q += when { plays >= 5_000_000 -> 1.5f; plays >= 500_000 -> 1f; plays >= 30_000 -> 0.3f; plays >= 3_000 -> -0.5f; else -> -1.6f }
        return q
    }

    /** [found] by its words for a set, with how well each suits [wish]. */
    fun fitted(found: List<DjSong>, wish: String): List<DjSong> {
        if (found.any { it.site == DjSong.Site.LINK }) return found
        val want = words(wish)
        val byArtist = found.filter { words(it.artist.orEmpty()).containsAll(want) }.toSet()
        // Several songs by somebody with that name: you asked for an artist.
        if (want.isNotEmpty() && byArtist.size >= 2 && !DjVibes.isVibe(wish)) return found.map { it.copy(fit = if (it in byArtist) 3 else 1) }
        val exact = if (DjVibes.isVibe(wish)) null else found.take(5).firstOrNull { it.studio && words(it.title) == want }
        val names = !DjVibes.isLiteral(wish)
        return found.map { s ->
            when {
                s === exact -> s.copy(fit = 4) // that very song first, then others like it
                names && want.isNotEmpty() && words(s.title).containsAll(want) -> s.copy(fit = 0) // called "Sexy Dance", but is it one?
                else -> s
            }
        }
    }

    /** Words that ask for many songs and not for one. */
    private val many = Regex("\\b(songs?|music|hits?|playlist|mix|best|top|new|latest|trend\\w*|viral|tiktok|vibes?|non-?stop|kanta|tugtog|for)\\b", RegexOption.IGNORE_CASE)
    private fun squash(s: String) = words(s).joinToString("")

    /** Whether [wish] could be the name of one song, so it's worth finding out before anything plays. */
    fun mayBeSong(wish: String) = words(wish).isNotEmpty() && !wish.startsWith("http", true) && !DjVibes.isLiteral(wish) && !many.containsMatchIn(wish) && (!DjVibes.isVibe(wish) || DjVibes.isTitle(wish))

    /** Whether [found] says that [wish] is the name of an artist. */
    fun isArtist(found: List<DjSong>, wish: String): Boolean {
        val want = words(wish)
        return want.isNotEmpty() && found.count { words(it.artist.orEmpty()).containsAll(want) } >= 2
    }

    /** Whether [title] is what [wish] says, give or take the artist and the way it's spelled. */
    private fun called(song: DjSong, wish: String): Boolean {
        val want = words(wish); val title = words(song.title)
        if (title.isEmpty()) return false
        if ((title + words(song.artist.orEmpty())).containsAll(want) && title.any { it in want }) return true
        return squash(song.title).let { it.length >= 5 && it == squash(wish) }
    }

    /** Distinguishes specific song/artist lookups ("Alice", "Dilemma") from genre/vibe requests ("90s r&b", "budots"). */
    enum class QueryIntent { SPECIFIC_SONG_OR_ARTIST, GENRE_OR_VIBE }

    fun classifyIntent(wish: String): QueryIntent {
        val trimmed = wish.trim()
        if (trimmed.isEmpty() || trimmed.startsWith("http", true)) return QueryIntent.GENRE_OR_VIBE
        return if (mayBeSong(trimmed)) QueryIntent.SPECIFIC_SONG_OR_ARTIST else QueryIntent.GENRE_OR_VIBE
    }

    /**
     * Relevance scorer for specific song/artist queries:
     * exact song title match > starts-with song title match > exact artist match > partial artist match,
     * while penalizing unrelated substring-only matches (e.g. "Her Name Is Alice" for "Alice"),
     * partial artist-name prefixes in "Artist - Other Song" titles (e.g. "Alice Merton - No Roots" for "Alice"),
     * covers/karaoke/slowed, and >9 min compilation mixes.
     */
    private val PARENS_RE = Regex("\\s*[\\(\\[].*?[\\)\\]]")
    private val MULTI_SPACE_RE = Regex("\\s+")
    private val DASH_SPLIT_RE = Regex("\\s+[-–—|]\\s+")
    private val FEAT_RE = Regex("\\b(feat\\.?|ft\\.?)\\b", RegexOption.IGNORE_CASE)
    private val NOISE_TAG_RE = Regex("[\\[(][^\\])]*(official|video|audio|lyric|visuali[sz]er|hd|hq|4k|mv)[^\\])]*[\\])]")
    private val NON_WORD_RE = Regex("[^\\p{L}\\p{N}]+")

    fun relevanceScore(song: DjSong, wish: String): Float {
        val trimmedWish = wish.trim().lowercase()
        val want = words(wish)
        if (want.isEmpty()) return quality(song, wish)
        val cleanTitle = song.title
            .replace(PARENS_RE, " ")
            .replace(MULTI_SPACE_RE, " ")
            .trim()
            .lowercase()
        val artistClean = song.artist.orEmpty().trim().lowercase()
        val artistWords = words(artistClean)

        // Split "Artist - Song Title" YouTube-style titles so "Alice Merton - No Roots" is recognized as
        // a partial artist prefix rather than a starts-with song title match for "Alice".
        val dashParts = cleanTitle.split(DASH_SPLIT_RE, limit = 2)
        val hasArtistPrefix = dashParts.size == 2 && (
            artistWords.isNotEmpty() && words(dashParts[0]).any { it in artistWords } ||
                words(dashParts[0]).size in 1..4 && words(dashParts[1]).isNotEmpty()
            )
        val songTitlePart = if (hasArtistPrefix) dashParts[1].trim() else cleanTitle
        val songTitleWords = words(songTitlePart)
        val titleWords = words(cleanTitle)
        val combinedArtistWords = if (hasArtistPrefix) artistWords + words(dashParts[0]) else artistWords

        var score = quality(song, wish)

        // Detect when the title is just a multi-word artist name (e.g., "Alice In Chains" for query "Alice")
        val isMultiWordArtistTitle = artistWords.size > want.size &&
            artistWords.containsAll(want) &&
            titleWords == artistWords

        when {
            // Pure exact song title match (e.g., "Alice") beats everything
            !isMultiWordArtistTitle && (cleanTitle == trimmedWish || titleWords == want) -> {
                score += 26.0f
            }
            // "Artist - Exact Song Title" match (e.g., "Pogo - Alice (Official Video)")
            !isMultiWordArtistTitle && (songTitlePart == trimmedWish || songTitleWords == want) -> {
                score += 23.0f
            }
            // Starts-with match on the actual song title (not an artist prefix like "Alice Merton - No Roots")
            !isMultiWordArtistTitle && (
                songTitlePart.startsWith("$trimmedWish ") ||
                    (songTitleWords.size > want.size && songTitleWords.take(want.size) == want)
                ) -> {
                score += 10.0f
            }
            // Exact artist name match
            artistClean == trimmedWish || (artistWords.isNotEmpty() && artistWords == want) -> {
                score += 6.0f
            }
            // Partial artist name match (e.g., "Alice In Chains", "Alice Merton - No Roots")
            combinedArtistWords.containsAll(want) -> {
                score += 1.0f
            }
            // Unrelated substring match in title (e.g., "Her Name Is Alice")
            songTitleWords.containsAll(want) || titleWords.containsAll(want) -> {
                val leadingExtra = songTitleWords.indexOf(want.first()).coerceAtLeast(0)
                score -= (2.5f + leadingExtra * 1.2f)
            }
            else -> score -= 5.0f
        }

        // Strongly penalize covers / karaoke / slowed / live recordings unless user asked for them
        if (filmed.containsMatchIn(song.title) && !wantsFilmed(wish)) {
            score -= 10.0f
        }
        // Penalize > 9 minute mixes / compilations unless user explicitly asked for a mix
        if (song.seconds > 540 && !wish.contains("mix", true) && !wish.contains("hour", true)) {
            score -= 16.0f
        }
        if (!fitsSet(song, wish)) score -= 8.0f
        return score
    }

    /** Minimum duration (seconds) for a SoundCloud track to be treated as a full song rather than a 30s Go+ preview. */
    const val MIN_SOUNDCLOUD_SECONDS = 75
    private val PREVIEW_OR_DRM_REGEX = Regex("(_preview\\b|\\bpreview\\b|\\bsnippet\\b|\\bgo\\+\\b|\\bdrm\\b)", RegexOption.IGNORE_CASE)
    private val COVER_OR_AMATEUR_REGEX = Regex("\\b(cover|karaoke|instrumental|tribute|reprise|nightcore|slowed|8d audio)\\b", RegexOption.IGNORE_CASE)

    /** Rejects 30-second SoundCloud Go+ previews, `_preview` URLs/streams, and DRM-flagged tracks. */
    fun isValidSoundCloudCandidate(song: DjSong): Boolean {
        if (song.site != DjSong.Site.SOUNDCLOUD) return true
        if (song.seconds in 1 until MIN_SOUNDCLOUD_SECONDS) return false
        if (PREVIEW_OR_DRM_REGEX.containsMatchIn(song.url) || PREVIEW_OR_DRM_REGEX.containsMatchIn(song.title)) return false
        return true
    }

    /** Normalized token overlap ratio in [0f, 1f]: fraction of [need] tokens present in [have]. */
    fun tokenOverlap(need: Set<String>, have: Set<String>): Float {
        if (need.isEmpty()) return 0f
        return need.count { it in have }.toFloat() / need.size.toFloat()
    }

    /**
     * Strict artist + title match gate (`>= 0.72` normalized token overlap on title AND artist when known)
     * so SoundCloud failover never loads random amateur covers (e.g. "STAY (feat. ODP...) - groundZERO Reco...").
     */
    fun matchesArtistAndTitle(wanted: DjSong, candidate: DjSong): Boolean {
        if (!isValidSoundCloudCandidate(candidate)) return false
        val wantTitle = words(wanted.title)
        if (wantTitle.isEmpty()) return false
        val candTitle = words(candidate.title)
        val candAll = words("${candidate.artist.orEmpty()} ${candidate.title}")
        if (tokenOverlap(wantTitle, candAll) < 0.72f) return false
        // If wanted.title is "Artist - Song", verify the song-title half matches candTitle too.
        val pureWantTitle = wanted.title.substringAfter(" - ", wanted.title).let(::words)
        if (pureWantTitle.isNotEmpty() && tokenOverlap(pureWantTitle, candTitle) < 0.72f) return false

        // Reject covers/karaoke/remixes unless explicitly requested in the wanted title.
        if (COVER_OR_AMATEUR_REGEX.containsMatchIn(candidate.title) && !COVER_OR_AMATEUR_REGEX.containsMatchIn(wanted.title)) {
            return false
        }
        if (candTitle.any { it in versions && it !in wantTitle }) return false

        // When artist is known on the wanted track, enforce >= 0.72 artist token overlap (for ALL sites).
        val wantArtist = words(wanted.artist.orEmpty())
        if (wantArtist.isNotEmpty()) {
            if (tokenOverlap(wantArtist, candAll) < 0.72f) return false
        } else {
            // Even when artist is unknown, reject mismatched "(feat. X)" covers when wanted had no feat.
            val candHasFeat = FEAT_RE.containsMatchIn(candidate.title)
            val wantHasFeat = FEAT_RE.containsMatchIn(wanted.title)
            if (candHasFeat && !wantHasFeat) return false
        }
        return true
    }

    /**
     * Ranks search [items] for [query]: exact song title matches and official tracks strictly above
     * partial artist-name matches, covers, and > 9 min mixes. Filters out SoundCloud < 75s previews
     * and covers/karaoke/1-hour mixes unless explicitly typed; deduplicates across YouTube & SoundCloud.
     */
    fun rankSearchResults(query: String, items: List<DjSong>, limit: Int = 10): List<DjSong> {
        val wantsMix = query.contains("mix", true) || query.contains("hour", true) || query.contains("mashup", true)
        val wantsCover = COVER_OR_AMATEUR_REGEX.containsMatchIn(query)
        val filtered = items.filter { s ->
            if (!isValidSoundCloudCandidate(s)) return@filter false
            if (!wantsMix && s.seconds > 540) return@filter false
            if (!wantsCover && COVER_OR_AMATEUR_REGEX.containsMatchIn(s.title)) return@filter false
            true
        }
        val ranked = filtered.sortedByDescending { relevanceScore(it, query) }
        val out = ArrayList<DjSong>(limit)
        for (s in ranked) {
            if (out.size >= limit) break
            val dup = out.any {
                it.url == s.url ||
                    (sameName(it, s) && (it.artist.isNullOrBlank() || s.artist.isNullOrBlank() || it.artist.equals(s.artist, true)))
            }
            if (!dup) out.add(s)
        }
        return out
    }

    /** Returns top [limit] selectable results ranked by [relevanceScore], deduplicated by song name. */
    fun rankSpecificResults(found: List<DjSong>, wish: String, limit: Int = 6): List<DjSong> =
        rankSearchResults(wish, found.filter { it.seconds == 0 || it.seconds <= 540 || wish.contains("mix", true) }, limit)

    /** The one song that is meant by [wish], if it's one. [sure] only takes a proper release that is called so. */
    fun meant(found: List<DjSong>, wish: String, sure: Boolean): DjSong? {
        val good = found.filter { isValidSoundCloudCandidate(it) && fitsSet(it, wish) && quality(it, wish) >= 0f }
        val studioMatches = good.filter { it.studio && called(it, wish) }
        if (studioMatches.isNotEmpty()) return studioMatches.maxByOrNull { relevanceScore(it, wish) }
        if (sure) return null
        return good.filter { called(it, wish) }.maxByOrNull { relevanceScore(it, wish) }
            ?: good.firstOrNull { it.studio }?.takeIf { words(wish).size >= 3 }
    }

    /** Another version, or another song with the same name: nobody wants to hear it again right after. */
    fun sameName(a: DjSong, b: DjSong): Boolean {
        fun name(s: DjSong) = words(s.title).filter { it !in common && it !in versions }.toSet() - words(s.artist.orEmpty())
        val x = name(a); val y = words(b.title)
        return same(a, b) || x.isNotEmpty() && (if (x.size > 1) y.containsAll(x) else name(b) == x)
    }

    /** The order to play them in: what suits best, in a proper recording. */
    fun rank(song: DjSong, wish: String): Int = Math.round(quality(song, wish) + song.fit * 2)

    /** The words that name a song, without "official video" and the like. */
    fun words(title: String): Set<String> =
        title.lowercase().replace(NOISE_TAG_RE, " ")
            .split(NON_WORD_RE).filter { it.isNotEmpty() && it !in filler }.toSet()

    private val filler = setOf("official", "video", "audio", "lyrics", "lyric", "music", "mv", "hd", "hq", "4k", "ft", "feat", "the", "a", "and", "visualizer")

    /** Words that many songs share, so they don't tell which one it is. */
    private val common = setOf("remix", "mix", "dj", "party", "dance", "budots", "viral", "tiktok", "trend", "edit", "extended", "original", "version", "new", "song", "by", "feat", "x")

    fun same(a: DjSong, b: DjSong): Boolean {
        if (a.url == b.url) return true
        val x = words(a.title); val y = words(b.title)
        if (x.isNotEmpty() && x == y) return true
        // "DJ Snake - Get Low" and "Get Low (Dance Remix)": nobody wants it twice in one evening.
        fun name(w: Set<String>) = w.filter { it !in common && it.toIntOrNull() == null }
        val n = name(x); val m = name(y)
        return minOf(n.size, m.size) >= 2 && (n.containsAll(m) || m.containsAll(n))
    }

    /** The same recording on another site, for when the first site doesn't hand the song over. */
    fun standIn(wanted: DjSong, found: List<DjSong>): DjSong? {
        val want = words(wanted.title)
        if (want.isEmpty()) return null
        val wantArtist = words(wanted.artist.orEmpty())
        return found.asSequence()
            .filter { isValidSoundCloudCandidate(it) }
            .filter { wanted.seconds == 0 || it.seconds == 0 || abs(it.seconds - wanted.seconds) <= 20 }
            .filter { fitsSet(it, wanted.title) && quality(it, wanted.title) >= 0f }
            .filter { matchesArtistAndTitle(wanted, it) }
            .map { cand ->
                val titleOverlap = tokenOverlap(want, words(cand.title))
                val artistOverlap = if (wantArtist.isNotEmpty()) tokenOverlap(wantArtist, words("${cand.artist.orEmpty()} ${cand.title}")) else 1f
                cand to (titleOverlap * 0.6f + artistOverlap * 0.4f)
            }
            .maxByOrNull { it.second }?.first
    }

    private val versions = setOf("remix", "edit", "version", "mix", "bootleg", "mashup", "flip", "budots", "cover", "acoustic")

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
    /** The same for a set, where nobody checks the songs: proper recordings first. */
    suspend fun searchForSet(words: String, video: Boolean, limit: Int, early: (List<DjSong>) -> Unit = {}): List<DjSong> = search(words, video, limit, early)
    /** Songs it knows for [words] without asking anybody. */
    fun suggest(words: String): List<DjSong> = emptyList()
    /** What people play for the mood [words]. Empty when nobody knows. */
    suspend fun playlists(words: String): List<DjSong> = emptyList()
    /** Songs that go well with [song]. Empty when nobody knows. */
    suspend fun like(song: DjSong): List<DjSong> = emptyList()
    /** YouTube doesn't hand out songs for now, so those of other sites are a better choice. */
    val youTubeRests: Boolean get() = false
    /** True when YouTube recently returned a bot-check / LOGIN_REQUIRED / 403 gate. */
    val youTubeBotGated: Boolean get() = false
    /** Gets the song into [dir]. [onProgress] gets 0..100. */
    suspend fun fetch(song: DjSong, video: Boolean, dir: File, onProgress: (Int) -> Unit): Got

    /**
     * Resolves a direct progressive audio URL for Deck A Play-While-Caching (`Media3 CacheDataSource`)
     * in < 1s without downloading the whole file first. Returns null to fall back to full [fetch].
     */
    suspend fun resolveDirectStream(song: DjSong, video: Boolean): StreamTarget? = null

    class Got(val file: File, val title: String, val artist: String?)

    class StreamTarget(val url: String, val cacheKey: String, val title: String, val artist: String?)
}

/**
 * Notices when a site refuses one song after another. Asking it even more would only make that last longer, so it's
 * left alone for a while, besides a try now and then.
 */
internal class SiteRest(private val now: () -> Long = SystemClock::elapsedRealtime) {
    private var refused = 0
    private var until = 0L
    private var tried = 0L

    @get:Synchronized val resting get() = now() < until

    @Synchronized fun worked() { refused = 0; until = 0L }

    @Synchronized fun failed() {
        if (++refused < ENOUGH) return
        until = now() + REST_MS
        tried = now()
    }

    /** Immediately puts the site into rest mode (used on hard bot-check / LOGIN_REQUIRED / 403). */
    @Synchronized fun restNow() {
        refused = ENOUGH
        until = now() + REST_MS
        tried = now()
    }

    /** Clears rest state (for example, right after the user signs in via Klipzu's built-in browser). */
    @Synchronized fun reset() {
        refused = 0
        until = 0L
        tried = 0L
    }

    /** Whether to ask the site for a song now. */
    @Synchronized fun mayTry(): Boolean {
        if (now() >= until) return true
        if (now() - tried < TRY_MS) return false
        tried = now()
        return true
    }

    private companion object {
        const val ENOUGH = 2
        const val REST_MS = 10 * 60_000L
        const val TRY_MS = 60_000L
    }
}

/** Songs through Klipzu's own search and download engine. */
class EngineSongs(private val context: Context) : SongSource {
    private val settings = Settings(context)

    override suspend fun search(words: String, video: Boolean, limit: Int, early: (List<DjSong>) -> Unit) = search(words, video, limit, false, early)
    override suspend fun searchForSet(words: String, video: Boolean, limit: Int, early: (List<DjSong>) -> Unit) = search(words, video, limit, true, early)

    private suspend fun search(words: String, video: Boolean, limit: Int, forSet: Boolean, early: (List<DjSong>) -> Unit): List<DjSong> = coroutineScope {
        if (words.startsWith("http", true)) return@coroutineScope listOf(DjSong(words, words, null, 0, "", DjSong.Site.LINK))
        // You typed a mood: the songs people mean by it are there before any site has answered.
        val known = if (forSet) emptyList() else suggest(words)
        if (known.isNotEmpty()) early(known)
        val dns = settings.current().secureDns
        suspend fun ask(site: DjSong.Site, studio: Boolean = false, search: suspend () -> List<SearchVideo>) =
            // One site that hangs must not hold up the others for good.
            runCatching { (withTimeoutOrNull(SEARCH_MS) { search() } ?: error(context.getString(R.string.dj_slow_internet))).map { it.song(site, studio) } }
                .onFailure { if (it is CancellationException) throw it }.onSuccess(early)
        val searches = buildList {
            if (forSet && !video) add(async {
                // Ordinary YouTube has all kinds of videos, so it's only for what YouTube Music doesn't know.
                ask(DjSong.Site.YOUTUBE, true) { Engine.searchMusic(words, limit, dns) }.takeIf { it.getOrDefault(emptyList()).size >= 5 }
                    ?: ask(DjSong.Site.YOUTUBE) { Engine.searchVideos("$words audio", limit, dns) }
            }) else if (!forSet && !video) {
                add(async { ask(DjSong.Site.YOUTUBE, true) { Engine.searchMusic(words, limit, dns) } })
                add(async { ask(DjSong.Site.YOUTUBE) { Engine.searchVideos(words, limit, dns) } })
            } else add(async { ask(DjSong.Site.YOUTUBE) { Engine.searchVideos(if (forSet) "$words official music video" else words, limit, dns) } })
            // SoundCloud has no videos.
            if (!video) add(async { ask(DjSong.Site.SOUNDCLOUD) { Engine.searchSoundCloud(words, limit, dns) } })
            if (!forSet && DjVibes.isVibe(words)) add(async { runCatching { playlists(words).also(early) } })
        }.map { it.await() }
        if (known.isEmpty() && searches.none { it.isSuccess }) throw searches.first().exceptionOrNull()!!
        // YouTube Music gives an empty list rather than say it failed.
        searches.firstNotNullOfOrNull { it.exceptionOrNull() }?.let { why -> if (known.isEmpty() && searches.all { it.getOrNull().isNullOrEmpty() }) throw why }
        if (!forSet) known + searches.flatMap { it.getOrDefault(emptyList()) }.distinctBy { it.url } else DjChoice.mixed(searches.map { it.getOrDefault(emptyList()) })
    }

    override fun suggest(words: String): List<DjSong> = DjVibes.songs(words).map { DjSong.named(it.title, it.artist) }

    override suspend fun playlists(words: String): List<DjSong> =
        (withTimeoutOrNull(SEARCH_MS) { Engine.playlistSongs(words, 60, settings.current().secureDns) }).orEmpty().map { it.song(DjSong.Site.YOUTUBE, true).copy(fit = 2) }

    override suspend fun like(song: DjSong): List<DjSong> = withTimeoutOrNull(SEARCH_MS) {
        val dns = settings.current().secureDns
        val id = song.url.substringAfter("watch?v=", "").ifEmpty { Engine.searchMusic("${song.title} ${song.artist.orEmpty()}", 1, dns).firstOrNull()?.id }
        id?.let { Engine.songsLike(it, dns) }.orEmpty().map { it.song(DjSong.Site.YOUTUBE, true).copy(fit = 2) }
    }.orEmpty().ifEmpty {
        withTimeoutOrNull(SEARCH_MS) {
            val dns = settings.current().secureDns
            val there = if (song.site == DjSong.Site.SOUNDCLOUD) song
                else DjChoice.standIn(song, Engine.searchSoundCloud("${song.title} ${song.artist.orEmpty()}".trim(), 8, dns).map { it.song(DjSong.Site.SOUNDCLOUD) })
            there?.let { Engine.soundCloudLike(it.url, dns) }.orEmpty().map { it.song(DjSong.Site.SOUNDCLOUD).copy(fit = 2) }
        }.orEmpty()
    }

    private fun SearchVideo.song(site: DjSong.Site, studio: Boolean = false) = DjSong(url, title.replace(Regex("\\.(mp3|m4a|wav|flac|mp4)$", RegexOption.IGNORE_CASE), ""), channel, durationSec?.toInt() ?: 0, thumbnail, site, viewCount, studio)

    override suspend fun fetch(song: DjSong, video: Boolean, dir: File, onProgress: (Int) -> Unit): SongSource.Got {
        val s = settings.current()
        if (s.wifiOnly && !Downloads.unmetered.value) error(context.getString(R.string.dj_wifi_only))
        val words = "${song.title} ${song.artist.orEmpty()}".trim()
        suspend fun find(others: List<DjSong>) = DjChoice.standIn(song, others) ?: error(context.getString(R.string.dj_song_failed))
        suspend fun fromMusic() = find(Engine.searchMusic(words, 8, s.secureDns).map { it.song(DjSong.Site.YOUTUBE, true) })
        suspend fun fromSoundCloud() = find(Engine.searchSoundCloud(words, 8, s.secureDns).map { it.song(DjSong.Site.SOUNDCLOUD) })
        val named = song.site == DjSong.Site.NAMED
        if (video) return get(if (named) find(Engine.searchVideos("$words official video", 8, s.secureDns).map { it.song(DjSong.Site.YOUTUBE) }) else song, true, dir, s.secureDns, song, onProgress)
        if (song.site == DjSong.Site.LINK) return get(song, false, dir, s.secureDns, song, onProgress)
        suspend fun soundCloud(progress: (Int) -> Unit) = try {
            get(if (song.site == DjSong.Site.SOUNDCLOUD) song else fromSoundCloud(), false, dir, s.secureDns, song, progress)
        } catch (e: Exception) {
            if (e !is CancellationException) com.klipzu.app.data.Diagnostics.log("dj", "SoundCloud didn't have it: ${e.message}")
            throw e
        }
        suspend fun youTube(progress: (Int) -> Unit): SongSource.Got {
            if (!youTube.mayTry()) error(context.getString(R.string.dj_youtube_rests))
            val from = if (named || song.site == DjSong.Site.SOUNDCLOUD) fromMusic() else song
            return try {
                get(from, false, dir, s.secureDns, song, progress).also {
                    youTube.worked()
                    botGated = false
                }
            } catch (e: Exception) {
                if (e !is CancellationException) {
                    if (isYouTubeBotOrAuthError(e.message)) {
                        youTube.restNow()
                        botGated = true
                    } else {
                        youTube.failed()
                    }
                    com.klipzu.app.data.Diagnostics.log("dj", "YouTube refused a song: ${e.message}")
                }
                throw e
            }
        }
        // SoundCloud-first whenever the song is already on SoundCloud OR YouTube is bot-gated/resting.
        if (song.site == DjSong.Site.SOUNDCLOUD || youTube.resting || botGated) {
            return try {
                soundCloud(onProgress)
            } catch (scErr: Exception) {
                if (scErr is CancellationException) throw scErr
                if (!youTube.resting && !botGated && song.site == DjSong.Site.SOUNDCLOUD) {
                    Log.i("KlipzuDj", "SoundCloud failed, falling back to YouTube")
                    youTube(onProgress)
                } else {
                    throw scErr
                }
            }
        }
        // Two-phase YouTube -> SoundCloud failover:
        // Phase 1 (Extraction): allow up to 25s for yt-dlp Python startup + stream URL extraction.
        // Phase 2 (Transfer stall): only start the 10s stall timer AFTER the first media byte arrives.
        return fetchWithFailover(
            extractionTimeoutMs = YT_EXTRACTION_TIMEOUT_MS,
            transferStallMs = YT_TRANSFER_STALL_MS,
            tryYouTube = { onBytes ->
                youTube { p ->
                    if (p > 0) onBytes()
                    onProgress(p)
                }
            },
            trySoundCloud = {
                Log.i("KlipzuDj", "YouTube failed or stalled; checking verified SoundCloud failover")
                soundCloud(onProgress)
            },
            onYouTubeBotGated = {
                youTube.restNow()
                botGated = true
            },
        )
    }

    override val youTubeRests get() = youTube.resting
    override val youTubeBotGated get() = botGated

    override suspend fun resolveDirectStream(song: DjSong, video: Boolean): SongSource.StreamTarget? {
        if (video || song.site == DjSong.Site.LINK) return null
        val s = settings.current()
        if (s.wifiOnly && !Downloads.unmetered.value) return null
        val cacheKey = DjStreamCache.cacheKey(song.url, false)
        // Only resolve YouTube or SoundCloud direct progressive streams in < 6s (zero Python boot).
        val targetUrl = when (song.site) {
            DjSong.Site.SOUNDCLOUD -> song.url
            DjSong.Site.YOUTUBE -> if (youTube.resting || botGated) return null else song.url
            DjSong.Site.NAMED -> return null
            DjSong.Site.LINK -> return null
        }
        val sound = withTimeoutOrNull(FAST_RESOLVE_TIMEOUT_MS) {
            Engine.quickAudioStream(targetUrl, s.secureDns)
        } ?: return null
        // Progressive single-file streams (M4A / Opus / MP3 / MP4-18) play immediately via Media3 CacheDataSource.
        if (sound.pieces) return null
        return SongSource.StreamTarget(
            url = sound.url,
            cacheKey = cacheKey,
            title = song.title,
            artist = song.artist,
        )
    }

    /** Gets [song] and keeps it as [wanted], so it's found again the next time. */
    private suspend fun get(song: DjSong, video: Boolean, dir: File, dns: Boolean, wanted: DjSong, onProgress: (Int) -> Unit): SongSource.Got {
        val id = "dj-${song.url.hashCode()}-${System.nanoTime()}"
        val part = File(dir, id).apply { mkdirs() }
        fun keep(file: File, title: String, artist: String?): SongSource.Got {
            val base = name(wanted.url, video)
            val done = File(dir, "$base.${file.extension}")
            synchronized(keepLock) {
                dir.listFiles()?.forEach { f ->
                    if (f.isFile && f.nameWithoutExtension == base && f != file) f.delete()
                }
                if (!file.renameTo(done)) error(context.getString(R.string.dj_song_failed))
            }
            return SongSource.Got(done, title, artist)
        }
        try {
            if (song.site == DjSong.Site.SOUNDCLOUD) Engine.quickSound(song.url, null, part, dns, onProgress)?.let { return keep(it, song.title, song.artist) }
            val media = Engine.analyze(song.url, secureDns = dns, keep = false)
            if (song.site == DjSong.Site.YOUTUBE && !video) media.infoFile?.let { info ->
                Engine.quickSound(song.url, info, part, dns, onProgress)?.let { return keep(it, song.title, song.artist ?: media.uploader) }
            }
            // Prefer lightweight audio-only streams, falling back cleanly to progressive mp4 format 18 / HLS when DASH audio is hidden.
            val format = if (video) "b[height<=720][ext=mp4]/bv*[height<=720][vcodec^=avc]+ba[ext=m4a]/b[height<=720]/b" else DJ_AUDIO_FORMAT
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
        private val keepLock = Any()
        /** The same for every session: the site doesn't forget either. */
        private val youTube = SiteRest()
        @Volatile private var botGated = false
        private const val SEARCH_MS = 20_000L
        /** Tier-1 native Kotlin fast stream resolution budget (6s). */
        const val FAST_RESOLVE_TIMEOUT_MS = 6_000L
        /**
         * DJ audio stream selector: prefers fast m4a/opus audio-only, falling back cleanly to
         * progressive mp4 format 18 (AAC audio) or any playable stream with audio when YouTube hides DASH.
         */
        const val DJ_AUDIO_FORMAT = "bestaudio[ext=m4a]/bestaudio[acodec!=none]/18/best[acodec!=none]"
        /** Phase 1 (Tier-2 Extraction): allow up to 15s for yt-dlp stream URL resolution + first byte. */
        const val YT_EXTRACTION_TIMEOUT_MS = 15_000L
        /** Phase 2 (Transfer stall): abort only if 0 bytes/sec persists for 10s AFTER the first media byte arrives. */
        const val YT_TRANSFER_STALL_MS = 10_000L
        /** Backwards-compatible alias kept for callers/tests. */
        const val YT_STALL_TIMEOUT_MS = YT_TRANSFER_STALL_MS
        private val BOT_OR_AUTH_REGEX = Regex(
            "bot|login_required|sign in to confirm|403|forbidden|cookies|age-?restricted|confirm you.?re not",
            RegexOption.IGNORE_CASE,
        )

        fun isYouTubeBotOrAuthError(message: String?): Boolean =
            !message.isNullOrBlank() && BOT_OR_AUTH_REGEX.containsMatchIn(message)

        fun isYouTubeSignedIn(): Boolean =
            runCatching { SiteCookies.isSignedIn("https://m.youtube.com") }.getOrDefault(false)

        fun resetYouTubeRest() {
            youTube.reset()
            botGated = false
        }

        /**
         * Two-phase YouTube -> SoundCloud failover:
         * - Phase 1 (Extraction): waits up to [extractionTimeoutMs] (default 25s) for either completion
         *   or the first media byte (`onBytesReceived()`), never falsely killing slow Python startup.
         * - Phase 2 (Transfer stall): once the first byte arrives, resets a [transferStallMs] (default 10s)
         *   watchdog on every progress tick and only aborts if transfer stalls completely for [transferStallMs].
         * - Fails over immediately to [trySoundCloud] on bot-check / 403 / extraction timeout / transfer stall.
         */
        suspend fun <T> fetchWithFailover(
            extractionTimeoutMs: Long = YT_EXTRACTION_TIMEOUT_MS,
            transferStallMs: Long = YT_TRANSFER_STALL_MS,
            stallTimeoutMs: Long? = null,
            tryYouTube: suspend (onBytesReceived: () -> Unit) -> T,
            trySoundCloud: suspend () -> T,
            onYouTubeBotGated: () -> Unit = {},
        ): T = coroutineScope {
            val extractLimit = stallTimeoutMs ?: extractionTimeoutMs
            val transferLimit = stallTimeoutMs ?: transferStallMs
            val firstByte = CompletableDeferred<Unit>()
            val lastByteAt = java.util.concurrent.atomic.AtomicLong(0L)
            val ytJob = async {
                runCatching {
                    tryYouTube {
                        lastByteAt.set(System.nanoTime())
                        if (!firstByte.isCompleted) firstByte.complete(Unit)
                    }
                }.onFailure { if (it is CancellationException) throw it }
            }

            // Phase 1: wait for completion OR first media byte within extractLimit.
            val phase1Done = CompletableDeferred<Boolean>()
            val j1 = launch {
                ytJob.join()
                phase1Done.complete(true)
            }
            val j2 = launch {
                firstByte.await()
                phase1Done.complete(false)
            }
            val phase1 = withTimeoutOrNull(extractLimit) { phase1Done.await() }
            j1.cancel(); j2.cancel()

            if (phase1 == true) {
                // Completed during Phase 1 (fast success or fast error).
                val res = ytJob.await()
                if (res.isSuccess) return@coroutineScope res.getOrThrow()
                val err = res.exceptionOrNull()
                if (isYouTubeBotOrAuthError(err?.message)) onYouTubeBotGated()
                return@coroutineScope trySoundCloud()
            }

            if (phase1 == null) {
                // Extraction itself timed out with 0 bytes received.
                ytJob.cancel()
                return@coroutineScope trySoundCloud()
            }

            // Phase 2: bytes are flowing; only abort if no progress arrives for transferLimit.
            val watchdog = launch {
                val limitNs = transferLimit * 1_000_000L
                val pollMs = (transferLimit / 4L).coerceIn(25L, 500L)
                while (ytJob.isActive) {
                    delay(pollMs)
                    val idleNs = System.nanoTime() - lastByteAt.get()
                    if (idleNs >= limitNs && ytJob.isActive) {
                        ytJob.cancel(CancellationException("YouTube transfer stalled"))
                        break
                    }
                }
            }
            val finished = try {
                ytJob.await()
            } catch (_: CancellationException) {
                null
            } finally {
                watchdog.cancel()
            }
            if (finished != null && finished.isSuccess) return@coroutineScope finished.getOrThrow()
            val err = finished?.exceptionOrNull()
            if (isYouTubeBotOrAuthError(err?.message)) onYouTubeBotGated()
            trySoundCloud()
        }

        /**
         * What [own] gets. When it fails, or nothing moves within [patience] ms, [other] tries as well and the first
         * to succeed counts. When neither does, it says why [own] failed.
         */
        internal suspend fun <T> firstOf(patience: Long, own: suspend (moving: () -> Unit) -> T, other: suspend () -> T): T = coroutineScope {
            val moves = java.util.concurrent.atomic.AtomicBoolean(false)
            val a = async { runCatching { own { moves.set(true) } }.onFailure { if (it is CancellationException) throw it } }
            var first = withTimeoutOrNull(patience) { a.await() }
            if (first == null && moves.get()) first = a.await()
            first?.getOrNull()?.let { return@coroutineScope it }
            val b = async { runCatching { other() }.onFailure { if (it is CancellationException) throw it } }
            var got = if (first != null) b.await() else select { a.onAwait { it }; b.onAwait { it } }
            if (got.isFailure) got = if (first != null) first else { val x = a.await(); if (x.isSuccess) x else b.await().takeIf { it.isSuccess } ?: x }
            a.cancel(); b.cancel()
            got.getOrThrow()
        }

        fun name(url: String, video: Boolean): String =
            MessageDigest.getInstance("SHA-1").digest("$url $video".toByteArray()).joinToString("") { "%02x".format(it) }.take(24)
    }
}

/** Pipeline stages for live DJ track downloads so nothing silently hangs at 0%. */
enum class FetchStage { SEARCHING, FETCHING_STREAM, DOWNLOADING, ANALYZING_BEATS, READY, FAILED }

/** A song on its way from the internet. */
class Coming(val song: DjSong, internal val forSet: Boolean = false, val video: Boolean = false) {
    var percent by mutableStateOf(0)
        internal set
    var stage by mutableStateOf(FetchStage.SEARCHING)
        internal set
    var error by mutableStateOf<String?>(null)
        internal set
    internal var job: Job? = null

    fun statusLabel(): String = when (stage) {
        FetchStage.SEARCHING -> "Connecting..."
        FetchStage.FETCHING_STREAM -> "Finding best stream..."
        FetchStage.DOWNLOADING -> if (percent > 0) "$percent%" else "Finding best stream..."
        FetchStage.ANALYZING_BEATS -> "Analyzing beats..."
        FetchStage.READY -> "Ready"
        FetchStage.FAILED -> error?.take(48) ?: "Failed"
    }
}

/**
 * Strict single-track priority download lock: guarantees at most 1 download runs at a time,
 * prioritized Deck A (0) -> Deck B (1) -> Queue (2) -> Background (3), with polite YouTube pacing.
 */
internal class SequentialDownloadGate(
    private val youtubePaceMs: Long = YOUTUBE_PACE_MS,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
) {
    private class Waiter(val priority: Int, val seq: Long, val signal: CompletableDeferred<Unit>) : Comparable<Waiter> {
        override fun compareTo(other: Waiter): Int =
            if (priority != other.priority) priority.compareTo(other.priority) else seq.compareTo(other.seq)
    }

    private var busy = false
    private var seq = 0L
    private var lastYouTubeAt = 0L
    private val queue = PriorityQueue<Waiter>()

    suspend fun <T> withPermit(priority: Int, isYouTube: Boolean, block: suspend () -> T): T {
        val waiter: Waiter? = synchronized(this) {
            if (!busy) {
                busy = true
                null
            } else {
                Waiter(priority, seq++, CompletableDeferred()).also { queue.add(it) }
            }
        }
        if (waiter != null) {
            try {
                waiter.signal.await()
            } catch (e: CancellationException) {
                val acquired = synchronized(this) { !queue.remove(waiter) }
                if (acquired) release()
                throw e
            }
        }
        try {
            if (isYouTube && youtubePaceMs > 0L) {
                val wait = synchronized(this) {
                    val elapsed = clock() - lastYouTubeAt
                    if (lastYouTubeAt > 0L && elapsed in 0 until youtubePaceMs) youtubePaceMs - elapsed else 0L
                }
                if (wait > 0L) delay(wait)
                synchronized(this) { lastYouTubeAt = clock() }
            }
            return block()
        } finally {
            release()
        }
    }

    private fun release() {
        while (true) {
            val next = synchronized(this) {
                val n = queue.poll()
                if (n == null) busy = false
                n
            } ?: return
            if (next.signal.complete(Unit)) return
        }
    }

    companion object {
        const val PRIORITY_DECK_A = 0
        const val PRIORITY_DECK_B = 1
        const val PRIORITY_QUEUE = 2
        const val PRIORITY_BACKGROUND = 3
        const val YOUTUBE_PACE_MS = 600L
    }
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
    private val youtubePaceMs: Long = SequentialDownloadGate.YOUTUBE_PACE_MS,
    private val ytExtractionMs: Long = EngineSongs.YT_EXTRACTION_TIMEOUT_MS,
    private val ytTransferStallMs: Long = EngineSongs.YT_TRANSFER_STALL_MS,
) {
    private val app = context.applicationContext
    private val dir = File(app.cacheDir, "dj_songs")
    private val gate = SequentialDownloadGate(youtubePaceMs)

    /** True when the user has signed into YouTube inside Klipzu's built-in browser. */
    var youTubeSignedIn by mutableStateOf(EngineSongs.isYouTubeSignedIn())
        private set

    /** True when YouTube is currently bot-gated or resting. */
    val youTubeNeedsSignIn: Boolean
        get() = !youTubeSignedIn && (source.youTubeBotGated || source.youTubeRests)

    fun refreshYouTubeSession() {
        val signedIn = EngineSongs.isYouTubeSignedIn()
        if (signedIn && !youTubeSignedIn) {
            EngineSongs.resetYouTubeRest()
        }
        youTubeSignedIn = signedIn
    }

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
    private val starters = DjStarters(app)
    private var preparing: Job? = null

    /**
     * Keeps a song ready on the phone for each of [moods], so a tap starts one at once instead of after a search and
     * a download. All of them on Wi-Fi; with mobile data only the ones you used last.
     */
    fun prepare(moods: List<String>, freely: () -> Boolean = { Downloads.unmetered.value }) {
        if (preparing?.isActive == true) return
        preparing = scope.launch {
            delay(PREPARE_AFTER_MS)
            val last = starters.recent
            for (wish in (last + moods).distinct()) {
                if (wish.startsWith("http", true)) continue
                if (!freely() && wish !in last.take(PREPARE_ON_DATA)) continue
                suspend fun ready() = withContext(Dispatchers.IO) { starters.of(wish, false).any { it.url != lastFirst && savedFile(it, false) != null } }
                if (ready()) continue
                try {
                    val songs = source.suggest(wish).take(KNOWN_BEST).shuffled().ifEmpty {
                        DjChoice.fitted(source.searchForSet(wish, false, 20), wish).filter { DjChoice.fitsSet(it, wish) && DjChoice.quality(it, wish) >= 0f }.sortedByDescending { DjChoice.rank(it, wish) }
                    }
                    for (s in songs.filter { it.url != lastFirst }.take(PREPARE_TRIES)) {
                        if (prepareOne(s)) {
                            starters.add(wish, false, s)
                            Log.i("KlipzuDj", "ready to start: $wish")
                            break
                        }
                    }
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                }
            }
        }
    }

    /**
     * Whatever you're waiting for comes first, and so do a mix and a recording: fetching and listening keep the phone
     * so busy that the beats could drift apart.
     */
    private fun needed() = starting || mixer.recording || mixer.decks.all { it.isPlaying } || mixer.decks.any { it.coming != null } ||
        mixer.queue.isEmpty() && playing != null

    /** Gets [song] ready while the phone has nothing better to do, and starts over when it was interrupted. */
    private suspend fun prepareOne(song: DjSong): Boolean {
        var got: Boolean? = null
        while (got == null) {
            while (needed()) delay(500)
            got = coroutineScope {
                val work = async {
                    runCatching {
                        withTimeoutOrNull(FETCH_MS) {
                            fetch(song, false, {}, {}, true, SequentialDownloadGate.PRIORITY_BACKGROUND)
                        }
                    }.getOrNull() != null
                }
                while (work.isActive && !needed()) delay(PREPARE_LOOK_MS)
                if (work.isActive) { work.cancel(); null } else work.await()
            }
        }
        return got
    }

    /** Finds songs for you to choose from. [early] gets those that are there already, while slower sites are still busy. */
    suspend fun search(words: String, video: Boolean, early: (List<DjSong>) -> Unit = {}): List<DjSong> {
        val key = "pick:${words.trim().lowercase()}" to video
        searches[key]?.takeIf { SystemClock.elapsedRealtime() - it.first < KEEP_SEARCH_MS }?.let { return it.second }
        return source.search(words.trim(), video, 20, early).also { if (it.any { s -> s.site != DjSong.Site.NAMED }) searches[key] = SystemClock.elapsedRealtime() to it }
    }

    private suspend fun fetch(
        song: DjSong,
        video: Boolean,
        onProgress: (Int) -> Unit,
        onStage: (FetchStage) -> Unit,
        fromSet: Boolean,
        priority: Int,
    ): DjTrack {
        val isYouTube = song.site == DjSong.Site.YOUTUBE || (song.site == DjSong.Site.NAMED && !source.youTubeRests)
        val began = SystemClock.elapsedRealtime()
        // Release SequentialDownloadGate immediately after network transfer finishes so Deck B prefetches while Deck A analyzes beats.
        val (got, wasSaved) = gate.withPermit(priority, isYouTube) {
            downloadOnly(song, video, onProgress, onStage)
        }
        return finishFetch(song, video, got, wasSaved, fromSet, began, onStage)
    }

    private suspend fun fetchUngated(song: DjSong, video: Boolean, fromSet: Boolean): DjTrack {
        val began = SystemClock.elapsedRealtime()
        val (got, wasSaved) = downloadOnly(song, video, {}, {})
        return finishFetch(song, video, got, wasSaved, fromSet, began) {}
    }

    private suspend fun finishFetch(
        song: DjSong,
        video: Boolean,
        got: SongSource.Got,
        wasSaved: Boolean,
        fromSet: Boolean,
        began: Long,
        onStage: (FetchStage) -> Unit,
    ): DjTrack {
        val uri = Uri.fromFile(got.file)
        val there = SystemClock.elapsedRealtime()
        onStage(FetchStage.ANALYZING_BEATS)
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
        // The microphone of a phone doesn't hear the bass. Someone's own choice is played whatever it sounds like.
        if (fromSet && !song.studio && song.site != DjSong.Site.LINK && info.thin && !DjChoice.wantsFilmed(playing.orEmpty()) && DjStyle.of(song.title, song.artist, playing, null).loud) {
            Log.i("KlipzuDj", "sounds like a phone recording: bass at ${info.depth} dB")
            error(app.getString(R.string.dj_song_failed))
        }
        Log.i("KlipzuDj", "got a song from ${song.site} in ${there - began} ms${if (wasSaved) " (saved before)" else ""}, listened for ${SystemClock.elapsedRealtime() - there} ms")
        tidy()
        onStage(FetchStage.READY)
        return DjTrack(uri, got.title, got.artist, video, info, fromSet, glance = first?.second == false)
    }

    private suspend fun downloadOnly(
        song: DjSong,
        video: Boolean,
        onProgress: (Int) -> Unit,
        onStage: (FetchStage) -> Unit = {},
    ): Pair<SongSource.Got, Boolean> {
        onStage(FetchStage.FETCHING_STREAM)
        val saved = withContext(Dispatchers.IO) {
            dir.mkdirs()
            savedFile(song, video)
                ?.also { it.setLastModified(System.currentTimeMillis()) }
        }
        if (saved != null) {
            onProgress(100)
            return SongSource.Got(saved, song.title, song.artist) to true
        }
        // EngineSongs already runs two-phase fetchWithFailover (YouTube -> SoundCloud) internally;
        // do NOT wrap it in an identical outer timeout that would kill SoundCloud failover mid-flight.
        val needsOuterGuard = source !is EngineSongs && song.site == DjSong.Site.YOUTUBE && !video && (ytExtractionMs > 0L || ytTransferStallMs > 0L)
        val got = if (needsOuterGuard) {
            coroutineScope {
                val firstByte = CompletableDeferred<Unit>()
                val lastByteAt = java.util.concurrent.atomic.AtomicLong(0L)
                val task = async {
                    source.fetch(song, video, dir) { p ->
                        if (p > 0) {
                            lastByteAt.set(System.nanoTime())
                            if (!firstByte.isCompleted) firstByte.complete(Unit)
                        }
                        scope.launch {
                            if (p > 0) onStage(FetchStage.DOWNLOADING)
                            onProgress(p)
                        }
                    }
                }
                var timedOutReason: String? = null
                val guard = launch {
                    if (ytExtractionMs > 0L) {
                        val gotFirst = withTimeoutOrNull(ytExtractionMs) { firstByte.await(); true }
                        if (gotFirst == null && task.isActive) {
                            timedOutReason = "YouTube extraction timed out"
                            task.cancel(CancellationException(timedOutReason))
                            return@launch
                        }
                    } else {
                        firstByte.await()
                    }
                    if (ytTransferStallMs > 0L) {
                        val limitNs = ytTransferStallMs * 1_000_000L
                        val pollMs = (ytTransferStallMs / 4L).coerceIn(25L, 500L)
                        while (task.isActive) {
                            delay(pollMs)
                            if (System.nanoTime() - lastByteAt.get() >= limitNs && task.isActive) {
                                timedOutReason = "YouTube transfer stalled"
                                task.cancel(CancellationException(timedOutReason))
                                break
                            }
                        }
                    }
                }
                try {
                    task.await()
                } catch (e: CancellationException) {
                    val reason = timedOutReason
                    if (reason != null) throw IllegalStateException(reason, e)
                    throw e
                } finally {
                    guard.cancel()
                }
            }
        } else {
            source.fetch(song, video, dir) { p ->
                scope.launch {
                    if (p > 0) onStage(FetchStage.DOWNLOADING)
                    onProgress(p)
                }
            }
        }
        return got to false
    }

    private fun savedFile(song: DjSong, video: Boolean): File? =
        EngineSongs.name(song.url, video).let { name -> dir.listFiles()?.firstOrNull { it.isFile && it.nameWithoutExtension == name } }

    /** Gets [song] and puts it on deck [d]. Another choice for that deck replaces it. */
    fun load(d: Deck, song: DjSong, video: Boolean, onFailed: (String) -> Unit) {
        d.fetching?.cancel()
        val c = Coming(song, forSet = false, video = video)
        d.coming = c
        val priority = if (d === mixer.a) SequentialDownloadGate.PRIORITY_DECK_A else SequentialDownloadGate.PRIORITY_DECK_B
        d.fetching = scope.launch {
            try {
                // Fast Deck A Play-While-Caching path: start playing within 1-2s via Media3 CacheDataSource
                // while bytes stream into local 500MB LRU SimpleCache and beat analysis runs asynchronously.
                if (d === mixer.a && !video) {
                    val existing = withContext(Dispatchers.IO) { savedFile(song, false) }
                    if (existing == null) {
                        c.stage = FetchStage.FETCHING_STREAM
                        val stream = runCatching { source.resolveDirectStream(song, false) }.getOrNull()
                        if (stream != null && d.coming === c) {
                            c.stage = FetchStage.READY
                            c.percent = 100
                            d.coming = null
                            val track = DjTrack(
                                uri = Uri.parse(stream.url),
                                title = stream.title,
                                artist = stream.artist,
                                isVideo = false,
                                info = null,
                                fromSet = false,
                                cacheKey = stream.cacheKey,
                            )
                            mixer.load(d, track)
                            return@launch
                        }
                    }
                }
                val track = fetch(song, video, { c.percent = it }, { c.stage = it }, false, priority)
                if (d.coming === c) { d.coming = null; mixer.load(d, track) }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                val msg = e.message ?: app.getString(R.string.dj_song_failed)
                if (d.coming === c) d.coming = null
                onFailed(msg)
            }
        }
    }

    fun wanted(song: DjSong) = coming.any { it.song.url == song.url }

    /** Gets [song] for Up next, or forgets it again. */
    fun toggleNext(song: DjSong, video: Boolean, onFailed: (String) -> Unit) {
        val existing = coming.firstOrNull { it.song.url == song.url }
        if (existing != null) {
            skipComing(existing)
            return
        }
        val c = Coming(song, forSet = false, video = video)
        coming += c
        launchComing(c, onFailed)
    }

    private fun launchComing(c: Coming, onFailed: (String) -> Unit) {
        c.job?.cancel()
        c.error = null
        c.percent = 0
        c.stage = FetchStage.SEARCHING
        c.job = scope.launch {
            try {
                val track = fetch(c.song, c.video, { c.percent = it }, { c.stage = it }, false, SequentialDownloadGate.PRIORITY_QUEUE)
                if (coming.remove(c)) mixer.enqueue(track)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                val msg = e.message ?: app.getString(R.string.dj_song_failed)
                c.stage = FetchStage.FAILED
                c.error = msg
                onFailed(msg)
            }
        }
    }

    /** Retries a stalled or failed item in [coming] without hanging at 0%. */
    fun retryComing(c: Coming, onFailed: (String) -> Unit = {}) {
        if (c !in coming) return
        launchComing(c, onFailed)
    }

    /** Cancels and removes a queued/downloading item from [coming]. */
    fun skipComing(c: Coming) {
        c.job?.cancel()
        coming.remove(c)
    }

    /** Plays a set made from [words] ("80s party", an artist, a link) until you stop it. */
    fun start(words: String, video: Boolean) {
        val wish = words.trim()
        if (wish.isEmpty()) return
        stop()
        playing = wish
        starting = true
        starters.asked(wish)
        problem = null
        mixer.queue.removeAll { it.fromSet }
        mixer.onlyQueue = true
        mixer.wish = wish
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

    /** Whether the DJ is still busy getting the next song while nothing is left to play. */
    val waiting: Boolean get() = playing != null && !starting && mixer.queue.isEmpty() && mixer.decks.none { it.isPlaying }

    /** Rotating multi-seed searches per genre so launching the same genre consecutively hits fresh queries. */
    private fun ideas(wish: String, seedIdx: Int): List<String> {
        if (wish.startsWith("http", true)) return listOf(wish)
        val sub = DjVibes.subSeeds(wish)
        val rotated = if (sub.size > 1) sub.drop(seedIdx % sub.size) + sub.take(seedIdx % sub.size) else sub
        val primary = rotated.firstOrNull() ?: wish
        val rest = rotated.drop(1)
        val generic = listOf("songs", "hits", "remix", "party", "best of", "club mix", "viral", "new")
            .filter { !wish.contains(it, true) }
            .map { "$wish $it" }
        // First session starts on the canonical vibe query; subsequent launches lead with a rotated sub-seed to bypass 3h search cache.
        val head = if (seedIdx == 0) {
            listOf(PLAYLISTS + wish, wish, PLAYLISTS + primary, primary)
        } else {
            listOf(PLAYLISTS + primary, primary, PLAYLISTS + wish, wish)
        }
        return (head + rest + generic).distinctBy { it.lowercase() }
    }

    /** Keeps songs coming until you stop it. Returns why it couldn't. */
    private suspend fun keepGoing(wish: String, video: Boolean): String = coroutineScope {
        val began = SystemClock.elapsedRealtime()
        val history = mixer.playHistory
        val seeds = DjVibes.subSeeds(wish)
        val seedIdx = history.nextSeedIndex(wish, seeds.size)
        val seen = ArrayList<DjSong>()
        val pool = ArrayList<DjSong>()
        /** Songs that played, the longest ago first. */
        val good = ArrayDeque<DjSong>()
        /** What is known about those, by their address (bounded LRU so marathon sets never leak memory). */
        val played = object : LinkedHashMap<String, DjTrack>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, DjTrack>?): Boolean = size > 64
        }
        val asked = HashSet<String>()
        val all = ideas(wish, seedIdx)
        val words = ArrayDeque(all)
        /** Songs known by name that couldn't be had, since the last one that could. */
        var unnamed = 0
        var lastProblem = app.getString(R.string.dj_set_nothing, wish)
        /** The one song you asked for, once it's known that you meant one. What follows is like it. */
        var star: DjSong? = null
        /** Not known yet whether you meant one song. */
        var open = DjChoice.mayBeSong(wish)
        val answers = ArrayList<DjSong>()
        fun add(found: List<DjSong>) {
            found.forEach { s ->
                if (star?.let { DjChoice.sameName(it, s) } == true) return@forEach
                if (s.site == DjSong.Site.LINK || DjChoice.fitsSet(s, wish) && DjChoice.quality(s, wish) >= 0f && seen.none { DjChoice.same(it, s) }) {
                    pool += s; seen += s
                }
            }
            // Partition into fresh/unplayed (shuffled for cross-session variety), timeless older favorites, and 6h hard-skipped.
            val hardSkipped = ArrayList<DjSong>()
            val olderFavorites = ArrayList<DjSong>()
            val fresh = ArrayList<DjSong>()
            for (s in pool) {
                if (star != null && s.url == star?.url) {
                    fresh.add(0, s)
                } else if (history.isHardSkipped(s.title, s.artist, s.url)) {
                    hardSkipped += s
                } else if (history.recencyPenalty(s.title, s.artist, s.url) > 0f) {
                    olderFavorites += s
                } else {
                    fresh += s
                }
            }
            // On repeat sessions or once history exists, shuffle fresh candidates within quality tiers for cross-session variety.
            val shuffleFresh = seedIdx > 0 || history.size > 0
            val freshOrdered = if (shuffleFresh) {
                val freshTop = fresh.filter { DjChoice.rank(it, wish) >= 7 }.shuffled()
                val freshMid = fresh.filter { DjChoice.rank(it, wish) < 7 }.shuffled()
                freshTop + freshMid
            } else {
                fresh.sortedByDescending { DjChoice.rank(it, wish) }
            }
            val favOrdered = olderFavorites.sortedBy { history.recencyPenalty(it.title, it.artist, it.url) }
            val blended = ArrayList<DjSong>(pool.size)
            var fi = 0; var ti = 0
            while (fi < freshOrdered.size || ti < favOrdered.size) {
                repeat(3) { if (fi < freshOrdered.size) blended += freshOrdered[fi++] }
                if (ti < favOrdered.size) blended += favOrdered[ti++]
            }
            // Hard-skipped (<6h) songs sit at the very back, used ONLY if zero fresh alternatives exist.
            blended += if (shuffleFresh) hardSkipped.shuffled() else hardSkipped
            pool.clear()
            pool.addAll(blended)
        }
        // Cached starters: exclude 6h hard-skipped songs and the previous session's opener so consecutive launches stay fresh.
        val before = starters.of(wish, video)
        val cachedBefore = withContext(Dispatchers.IO) {
            before.filter { s ->
                (open || (!history.isLastOpener(wish, s.title, s.artist) && !history.isHardSkipped(s.title, s.artist, s.url))) &&
                    savedFile(s, video) != null
            }
        }
        add(cachedBefore)
        val known = source.suggest(wish)
        val freshKnown = known.filter { !history.isHardSkipped(it.title, it.artist, it.url) && !history.isLastOpener(wish, it.title, it.artist) }.shuffled()
        val olderKnown = known.filter { it !in freshKnown }.shuffled()
        add(freshKnown + olderKnown)
        val liked = HashSet<String>()
        val looking = ArrayList<Job>()
        /** Plays [song] first, and then what goes well with it instead of more songs that are called the same. */
        fun begin(song: DjSong) {
            open = false
            star = song
            pool.clear(); seen.clear(); words.clear()
            pool += song.copy(fit = 9); seen += song
            liked += song.url
            Log.i("KlipzuDj", "one song was meant, from ${song.site}")
            looking += launch {
                add(source.like(song))
                // Nobody knows: songs people play with this artist, and others by the artist.
                if (pool.size < LOW) add(DjVibes.like(song.title, song.artist.orEmpty()).shuffled().map { DjSong.named(it.title, it.artist).copy(fit = 1) })
                if (pool.size < LOW) song.artist?.let { words += listOf(it, "$it songs") }
            }
        }
        fun decide(found: List<DjSong>, last: Boolean) {
            if (!open) return
            answers += found
            if (DjChoice.isArtist(answers, wish) && !DjVibes.isTitle(wish)) { open = false; return }
            val song = DjChoice.meant(answers, wish, !last)
            if (song != null) begin(song) else if (last) open = false
        }
        // You asked for this before, and it's still on the phone: one song, or several when it wasn't the name of one.
        if (open && pool.isNotEmpty()) DjChoice.meant(pool, wish, before.size > 1).let { if (it != null) begin(it) else open = false }
        suspend fun look(what: String) {
            if (what.startsWith(PLAYLISTS)) return source.playlists(what.removePrefix(PLAYLISTS)).let { if (star == null) add(it) }
            // Songs with the same name aren't what should follow it.
            if (star != null && what == wish) return
            fun came(found: List<DjSong>, last: Boolean) {
                if (what == wish) decide(found, last)
                if (what != wish || star == null) add(DjChoice.fitted(found, wish))
            }
            val knownSearch = searches[what to video]?.takeIf { SystemClock.elapsedRealtime() - it.first < KEEP_SEARCH_MS }?.second
            if (knownSearch != null) return came(knownSearch, true)
            try {
                val found = source.searchForSet(what, video, 30) { came(it, false) }
                if (found.isNotEmpty()) searches[what to video] = SystemClock.elapsedRealtime() to found
                came(found, true)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                lastProblem = e.message ?: lastProblem
            }
        }
        var lookedAt = 0L
        val getting = ArrayList<Job>()
        var failed = 0
        var ytStalled = false
        var restUntil = 0L
        var rests = 0
        var chosen = false
        while (isActive) {
            val now = SystemClock.elapsedRealtime()
            looking.removeAll { !it.isActive }
            getting.removeAll { !it.isActive }
            // More like the songs that went well, for as long as the party lasts. They fit better than a search for words.
            if (pool.size < LOW && (star != null || words.size < all.size - 1) && looking.isEmpty() && !wish.startsWith("http", true)) {
                good.lastOrNull { it.url !in liked }?.let { s -> liked += s.url; looking += launch { add(source.like(s)) } }
            }
            // The best known songs aren't always to be had: then anything that suits will do.
            val scarce = starting && unnamed >= AT_START && pool.count { it.site != DjSong.Site.NAMED } < AT_START ||
                source.youTubeRests && !video && pool.none { it.site == DjSong.Site.SOUNDCLOUD }
            // The next search doesn't wait for a slow one: running out of songs is worse than one question too many.
            if ((pool.size < LOW || scarce) && words.isNotEmpty() && (looking.isEmpty() || looking.size < 2 && (starting || now - lookedAt > SLOW_MS))) {
                lookedAt = now
                val what = words.removeFirst()
                if (asked.add(what.lowercase())) looking += launch { look(what) }
                continue
            }
            // Whether you named a song or an artist decides what plays, so the best site gets a moment to say it.
            if (open && starting && looking.isNotEmpty() && now - began < NAME_MS) { delay(30); continue }
            if (open) decide(emptyList(), true)
            // Only songs with the words in their title so far: a moment for the playlists, which know what you mean.
            if (starting && looking.isNotEmpty() && now - began < MEANING_MS && pool.none { it.fit > 0 }) { delay(50); continue }
            if (starting && !chosen && pool.isNotEmpty()) {
                chosen = true
                Log.i("KlipzuDj", "songs found after ${now - began} ms (seed=$seedIdx)")
                // Prefer a fresh (non-hard-skipped, non-repeat-opener) cached song for instant start when available.
                val here = pool.toList().let { allSongs -> withContext(Dispatchers.IO) { allSongs.filter { savedFile(it, video) != null } } }
                if (star == null) {
                    here.filter { s ->
                        s.url != lastFirst &&
                            !history.isLastOpener(wish, s.title, s.artist) &&
                            !history.isHardSkipped(s.title, s.artist, s.url)
                    }.randomOrNull()?.let { pool.remove(it); pool.add(0, it) }
                }
            }
            // The next song won't come in time: rather one again that is still on the phone than silence.
            if (!starting && mixer.runningOut) {
                val nowPath = mixer.leading().track?.uri?.path
                val waiting = mixer.decks.mapNotNull { it.track?.uri?.path }
                val here = (good + starters.of(wish, video)).distinctBy { it.url }.let { allSongs ->
                    withContext(Dispatchers.IO) { allSongs.mapNotNull { s -> savedFile(s, video)?.path?.takeIf { it != nowPath }?.let { s to it } } }
                }
                // The one that played just before only when there's no other.
                val again = (here.firstOrNull { it.second !in waiting } ?: here.firstOrNull())?.first
                if (again != null) try {
                    // Not in line behind downloads that may never finish, and without listening to it once more.
                    val track = played[again.url] ?: fetchUngated(again, video, true)
                    good.removeAll { it.url == again.url }
                    good += again
                    if (mixer.runningOut) { mixer.queue += track; Log.i("KlipzuDj", "a song again, for lack of others") }
                } catch (e: Exception) { if (e is CancellationException) throw e }
            }
            // Strict single-track sequential prefetch: download strictly 1 track at a time
            // (active Deck A first -> next Deck B -> then queued track ahead) so residential IPs aren't bot-flagged.
            while (!(starting && coming.any { it.song.url == star?.url }) && failed < GIVE_UP && now >= restUntil && pool.isNotEmpty() && getting.isEmpty() && mixer.queue.count { it.fromSet } + getting.size < AHEAD) {
                // Avoid queuing the same artist back-to-back or within the recent window when other artists are in the pool.
                val busyArtists = buildSet {
                    mixer.recentArtists().forEach { add(it.lowercase()) }
                    mixer.decks.mapNotNull { it.track?.artist?.trim()?.lowercase() }.forEach { add(it) }
                    mixer.queue.mapNotNull { it.artist?.trim()?.lowercase() }.forEach { add(it) }
                    coming.mapNotNull { it.song.artist?.trim()?.lowercase() }.forEach { add(it) }
                }
                fun freshArtist(s: DjSong) = s.artist.isNullOrBlank() || s.artist.trim().lowercase() !in busyArtists
                fun freshOpener(s: DjSong) = !starting || star != null || !history.isLastOpener(wish, s.title, s.artist)
                // Prefer SoundCloud when YouTube is resting, bot-gated, or stalled.
                val next = if ((source.youTubeRests || source.youTubeBotGated || ytStalled) && !video && star == null && pool.any { it.site == DjSong.Site.SOUNDCLOUD }) {
                    pool.indexOfFirst { it.site == DjSong.Site.SOUNDCLOUD && freshArtist(it) && freshOpener(it) }
                        .takeIf { it >= 0 } ?: pool.indexOfFirst { it.site == DjSong.Site.SOUNDCLOUD }
                } else if (unnamed >= AT_START && pool.any { it.site != DjSong.Site.NAMED }) {
                    pool.indexOfFirst { it.site != DjSong.Site.NAMED && freshArtist(it) && freshOpener(it) }
                        .takeIf { it >= 0 } ?: pool.indexOfFirst { it.site != DjSong.Site.NAMED }
                } else if (!starting) {
                    pool.indexOfFirst(::freshArtist).takeIf { it >= 0 } ?: 0
                } else {
                    pool.indexOfFirst { s -> freshArtist(s) && freshOpener(s) }
                        .takeIf { it >= 0 } ?: 0
                }
                if (next < 0) break
                val c = Coming(pool.removeAt(next), forSet = true, video = video)
                coming += c
                val priority = when {
                    starting || mixer.a.track == null -> SequentialDownloadGate.PRIORITY_DECK_A
                    mixer.b.track == null -> SequentialDownloadGate.PRIORITY_DECK_B
                    else -> SequentialDownloadGate.PRIORITY_QUEUE
                }
                val job = launch {
                    try {
                        // One download that hangs must not keep the others waiting.
                        val track = withTimeoutOrNull(FETCH_MS) {
                            fetch(c.song, video, { c.percent = it }, { c.stage = it }, true, priority)
                        } ?: error(app.getString(R.string.dj_slow_internet))
                        mixer.queue += track
                        mixer.optimizeQueue()
                        good += c.song
                        played[c.song.url] = track
                        if (star == null || c.song.url == star?.url) starters.add(wish, video, c.song)
                        failed = 0; rests = 0; unnamed = 0
                        problem = null
                        if (starting) {
                            starting = false
                            lastFirst = c.song.url
                            history.recordOpener(wish, c.song.title, c.song.artist)
                            mixer.startSet()
                            Log.i("KlipzuDj", "first song after ${SystemClock.elapsedRealtime() - began} ms")
                        }
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        if (c.song.site == DjSong.Site.YOUTUBE) ytStalled = true
                        Log.i("KlipzuDj", "skipped ${c.song.site}: ${e.message}")
                        com.klipzu.app.data.Diagnostics.log("dj", "skipped a ${c.song.site.label} song: ${e.message}")
                        lastProblem = e.message ?: lastProblem
                        if (lastProblem == app.getString(R.string.dj_wifi_only)) {
                            failed = GIVE_UP
                        } else if (c.song.site == DjSong.Site.NAMED && unnamed < 2 * AT_START) unnamed++ else failed++
                        // Smart auto-skip: silently skip dead tracks while the set still has queued music.
                        if (!starting && mixer.queue.isEmpty() && unnamed + failed >= GIVE_UP - 1) problem = lastProblem
                    } finally {
                        coming.remove(c)
                    }
                }
                c.job = job
                getting += job
            }
            if (failed >= GIVE_UP) {
                // At the start you're waiting for an answer. Later the internet may only be away for a while.
                if (starting || ++rests > RESTS) return@coroutineScope lastProblem
                problem = lastProblem
                failed = 0
                restUntil = now + REST_MS * rests
                Log.i("KlipzuDj", "waiting before trying again: $lastProblem")
            }
            if (pool.isEmpty() && looking.isEmpty() && getting.isEmpty() && words.isEmpty()) {
                if (starting) return@coroutineScope lastProblem
                if (wish.startsWith("http", true) || good.size < 2) {
                    // Nothing else to be found: Auto DJ goes on with your own music.
                    return@coroutineScope app.getString(R.string.dj_set_over)
                }
                // Everything played: from the top, the longest ago first. They're still on the phone.
                if (mixer.queue.isEmpty()) { Log.i("KlipzuDj", "playing the set again"); pool += good; good.clear() }
            }
            delay(100)
        }
        lastProblem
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
        /** With fewer songs than this to choose from, it's time to search for more. */
        const val LOW = 6
        /** Marks an idea to look for in playlists instead of by its words. */
        const val PLAYLISTS = "playlists:"
        const val PREPARE_AFTER_MS = 2_000L
        const val PREPARE_ON_DATA = 3
        const val PREPARE_TRIES = 3
        const val PREPARE_LOOK_MS = 200L
        /** How long to wait for a site that knows whether you named a song. */
        const val NAME_MS = 1_800L
        const val MEANING_MS = 2_500L
        const val KNOWN_BEST = 12
        const val SLOW_MS = 4_000L
        const val FETCH_MS = 90_000L
        const val REST_MS = 15_000L
        const val RESTS = 6
        const val AT_START = 3
        const val AHEAD = 4
        const val GIVE_UP = 6
        const val KEEP_BYTES = 600L * 1024 * 1024
    }
}
