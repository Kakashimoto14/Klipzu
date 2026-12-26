package com.klipzu.app.engine

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/** A playlist, channel, album or multi-video post, listed (not yet looked up item by item). */
data class MediaCollection(
    val title: String,
    val uploader: String?,
    val entries: List<Entry>,
    /** The site's own count of items, when it says. */
    val totalCount: Int?,
    /** True when there may be more items than listed (the list stopped at the limit). */
    val hasMore: Boolean,
    /** "playlist", "channel", "post"... for the heading. */
    val kind: Kind,
) {
    enum class Kind { PLAYLIST, CHANNEL, POST }

    data class Entry(
        /** 1-based position in the list. */
        val index: Int,
        val id: String?,
        /** The item's own link; for videos inside a post, the post link plus [playlistIndex]. */
        val url: String,
        val title: String,
        val thumbnail: String?,
        val durationSec: Double?,
        val uploader: String?,
        val available: Boolean,
        /** Set for an item that has no link of its own: download it as item N of the list link. */
        val playlistIndex: Int?,
        /** A list inside the list (a channel's Videos or Shorts tab): opening it lists its items. */
        val isList: Boolean,
    )
}

object Collections {
    private val UNAVAILABLE_TITLES = Regex("^\\[(private|deleted|unavailable)[^\\]]*\\]$", RegexOption.IGNORE_CASE)

    /**
     * Reads a playlist-shaped yt-dlp answer (from --flat-playlist). Null when [root] isn't a list.
     * [limit] is how many items were asked for, to know if there may be more; [offset] is how many
     * came before this page.
     */
    fun parse(url: String, root: JsonObject, limit: Int = Int.MAX_VALUE, offset: Int = 0): MediaCollection? {
        if (root.str("_type") != "playlist") return null
        val raw = (root["entries"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
        val count = (root["playlist_count"] as? JsonPrimitive)?.intOrNull
        val entries = raw.mapIndexedNotNull { i, e ->
            val index = offset + i + 1
            val inline = e["formats"] != null
            val own = e.str("url")?.takeIf { it.startsWith("http") } ?: e.str("webpage_url")?.takeIf { it.startsWith("http") }
            val title = (e.str("title") ?: e.str("id") ?: "Item $index").replace(Regex("\\s+"), " ").trim()
            val availability = e.str("availability")
            val available = !UNAVAILABLE_TITLES.matches(title) &&
                availability !in setOf("private", "needs_auth", "subscriber_only", "premium_only")
            val type = e.str("_type")
            val ieKey = e.str("ie_key").orEmpty()
            val isList = type == "playlist" || ieKey.endsWith("Tab") || ieKey.contains("Playlist") ||
                (own != null && Regex("/(videos|shorts|streams|playlists|releases|podcasts)/?$|[?&]list=").containsMatchIn(own) && e["duration"] == null)
            val link = when {
                inline || own == null -> url
                else -> own
            }
            MediaCollection.Entry(
                index = index,
                id = e.str("id"),
                url = link,
                title = title,
                thumbnail = e.str("thumbnail") ?: (e["thumbnails"] as? JsonArray)?.lastOrNull()?.let { (it as? JsonObject)?.str("url") },
                durationSec = e.dbl("duration"),
                uploader = e.str("uploader") ?: e.str("channel"),
                available = available,
                playlistIndex = if (inline || own == null) index else null,
                isList = isList && !inline,
            )
        }
        val extractor = (root.str("extractor_key") ?: root.str("extractor")).orEmpty().lowercase()
        val kind = when {
            raw.isNotEmpty() && raw.all { it["formats"] != null } -> MediaCollection.Kind.POST
            "tab" in extractor || "channel" in extractor || "user" in extractor || root.str("channel_id") == root.str("id") -> MediaCollection.Kind.CHANNEL
            else -> MediaCollection.Kind.PLAYLIST
        }
        val listed = offset + entries.size
        return MediaCollection(
            title = (root.str("title") ?: root.str("id") ?: "Playlist").trim(),
            uploader = root.str("uploader") ?: root.str("channel"),
            entries = entries,
            totalCount = count,
            hasMore = raw.size >= limit && (count == null || count > listed),
            kind = kind,
        )
    }

    /** Items you can tick: available, and real items rather than lists inside the list. */
    fun selectable(c: MediaCollection): List<MediaCollection.Entry> = c.entries.filter { it.available && !it.isList }

    /** Adds a page from [Engine.collectionPage], skipping items already listed. */
    fun merge(a: MediaCollection, page: MediaCollection): MediaCollection {
        fun keyOf(e: MediaCollection.Entry): String = e.id ?: "${e.url}#${e.playlistIndex ?: e.index}"
        val seen = a.entries.map(::keyOf).toHashSet()
        val fresh = page.entries.filter { keyOf(it) !in seen }
        return a.copy(entries = a.entries + fresh, hasMore = page.hasMore && fresh.isNotEmpty(), totalCount = page.totalCount ?: a.totalCount)
    }
}
