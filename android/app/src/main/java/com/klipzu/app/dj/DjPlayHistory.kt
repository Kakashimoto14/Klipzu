package com.klipzu.app.dj

import java.io.File

/**
 * Persistent cross-session play-history ledger and per-vibe seed rotation store.
 * Atomic file writes (temp + rename) keep it safe across restarts without touching Room schema.
 * Pure Kotlin (no android.jar/org.json stubs), 100% unit-testable.
 */
internal class DjPlayHistory(
    private val file: File? = null,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    data class Entry(
        val canonicalKey: String,
        val trackId: String,
        val vibeKey: String,
        val playedAtMs: Long,
    )

    private val entries = ArrayDeque<Entry>()
    private val seedCursors = HashMap<String, Int>()
    private val lastOpeners = HashMap<String, String>()

    init {
        load()
    }

    val size: Int @Synchronized get() = entries.size

    /** Records an actually-played (on-air) track into the rolling 300-entry ledger and persists atomically. */
    @Synchronized
    fun recordPlayed(
        title: String,
        artist: String?,
        trackId: String,
        vibeKey: String = "",
        isOpener: Boolean = false,
        nowMs: Long = clock(),
    ) {
        val key = canonicalKey(title, artist)
        if (key.isEmpty()) return
        entries.removeAll { it.canonicalKey == key }
        entries.addLast(Entry(key, trackId, normalizeVibe(vibeKey), nowMs))
        while (entries.size > MAX_ENTRIES) entries.removeFirst()
        if (isOpener && vibeKey.isNotBlank()) {
            lastOpeners[normalizeVibe(vibeKey)] = key
        }
        save()
    }

    /** Records the opening track of a vibe session so the next session never starts with the same opener. */
    @Synchronized
    fun recordOpener(vibeKey: String, title: String, artist: String?) {
        val normVibe = normalizeVibe(vibeKey)
        val key = canonicalKey(title, artist)
        if (normVibe.isEmpty() || key.isEmpty()) return
        lastOpeners[normVibe] = key
        save()
    }

    /** Canonical key of the last opening track for [vibeKey], or null. */
    @Synchronized
    fun lastOpener(vibeKey: String): String? = lastOpeners[normalizeVibe(vibeKey)]

    /** Returns true if `(title, artist)` was the opening track of the previous session for [vibeKey]. */
    @Synchronized
    fun isLastOpener(vibeKey: String, title: String, artist: String?): Boolean {
        val prev = lastOpeners[normalizeVibe(vibeKey)] ?: return false
        return prev == canonicalKey(title, artist)
    }

    /**
     * Advances and persists the per-vibe sub-seed rotation cursor so launching the same genre
     * consecutively starts from a different era/mood sub-seed and discovery offset.
     */
    @Synchronized
    fun nextSeedIndex(vibeKey: String, seedCount: Int): Int {
        if (seedCount <= 1) return 0
        val normVibe = normalizeVibe(vibeKey)
        val cur = seedCursors[normVibe] ?: 0
        val idx = cur.mod(seedCount)
        seedCursors[normVibe] = (idx + 1).mod(seedCount)
        save()
        return idx
    }

    /** Milliseconds elapsed since `(title, artist)` or [trackId] was last played on-air, or null if never played. */
    @Synchronized
    fun ageMs(title: String, artist: String?, trackId: String? = null, nowMs: Long = clock()): Long? {
        val key = canonicalKey(title, artist)
        var latest = -1L
        for (e in entries) {
            if ((key.isNotEmpty() && e.canonicalKey == key) || (!trackId.isNullOrEmpty() && e.trackId == trackId)) {
                if (e.playedAtMs > latest) latest = e.playedAtMs
            }
        }
        return if (latest >= 0L) (nowMs - latest).coerceAtLeast(0L) else null
    }

    /** True when the track was played within the last 6 hours (hard skip when fresh alternatives exist). */
    @Synchronized
    fun isHardSkipped(title: String, artist: String?, trackId: String? = null, nowMs: Long = clock()): Boolean {
        val age = ageMs(title, artist, trackId, nowMs) ?: return false
        return age < HARD_SKIP_MS
    }

    /**
     * Recency score penalty for [SetlistOptimizer] and queue ranking:
     * - Played < 6h: heavy penalty (+1.20f, plus hard-skipped whenever unplayed alternatives exist).
     * - Played 6h..48h: +0.55f so fresh tracks win first.
     * - Played 48h..7d: +0.25f moderate freshness bias.
     * - Older than 7d or unplayed: 0f.
     */
    @Synchronized
    fun recencyPenalty(title: String, artist: String?, trackId: String? = null, nowMs: Long = clock()): Float {
        val age = ageMs(title, artist, trackId, nowMs) ?: return 0f
        return when {
            age < HARD_SKIP_MS -> 1.20f
            age < HEAVY_PENALTY_MS -> 0.55f
            age < MODERATE_PENALTY_MS -> 0.25f
            else -> 0f
        }
    }

    @Synchronized
    fun size(): Int = entries.size

    private fun load() {
        val f = file ?: return
        if (!f.isFile) return
        runCatching {
            for (line in f.readLines()) {
                if (line.isEmpty()) continue
                val parts = line.split('\t')
                when (parts.firstOrNull()) {
                    "E" -> if (parts.size >= 5) {
                        val key = unesc(parts[1])
                        if (key.isNotEmpty()) {
                            entries.addLast(
                                Entry(
                                    canonicalKey = key,
                                    trackId = unesc(parts[2]),
                                    vibeKey = unesc(parts[3]),
                                    playedAtMs = parts[4].toLongOrNull() ?: 0L,
                                )
                            )
                        }
                    }
                    "C" -> if (parts.size >= 3) {
                        val k = unesc(parts[1])
                        val v = parts[2].toIntOrNull()
                        if (k.isNotEmpty() && v != null) seedCursors[k] = v
                    }
                    "O" -> if (parts.size >= 3) {
                        val k = unesc(parts[1])
                        val v = unesc(parts[2])
                        if (k.isNotEmpty() && v.isNotEmpty()) lastOpeners[k] = v
                    }
                }
            }
            while (entries.size > MAX_ENTRIES) entries.removeFirst()
        }
    }

    private fun save() {
        val f = file ?: return
        runCatching {
            f.parentFile?.mkdirs()
            val sb = StringBuilder(entries.size * 64 + 128)
            for (e in entries) {
                sb.append("E\t").append(esc(e.canonicalKey))
                    .append('\t').append(esc(e.trackId))
                    .append('\t').append(esc(e.vibeKey))
                    .append('\t').append(e.playedAtMs).append('\n')
            }
            for ((k, v) in seedCursors) {
                sb.append("C\t").append(esc(k)).append('\t').append(v).append('\n')
            }
            for ((k, v) in lastOpeners) {
                sb.append("O\t").append(esc(k)).append('\t').append(esc(v)).append('\n')
            }
            val tmp = File(f.parentFile, "${f.name}.tmp")
            tmp.writeText(sb.toString())
            if (!tmp.renameTo(f)) {
                tmp.copyTo(f, overwrite = true)
                tmp.delete()
            }
        }
    }

    private fun esc(s: String): String = s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", "")

    private fun unesc(s: String): String {
        val out = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (s[i + 1]) {
                    't' -> out.append('\t')
                    'n' -> out.append('\n')
                    '\\' -> out.append('\\')
                    else -> out.append(s[i + 1])
                }
                i += 2
            } else {
                out.append(c)
                i++
            }
        }
        return out.toString()
    }

    companion object {
        const val MAX_ENTRIES = 300
        const val HARD_SKIP_MS = 6L * 3_600_000L
        const val HEAVY_PENALTY_MS = 48L * 3_600_000L
        const val MODERATE_PENALTY_MS = 7L * 24L * 3_600_000L

        private val bracketJunk = Regex(
            "[\\[(][^\\])]*(official|video|audio|lyric|lyrics|hd|4k|hq|mv|visualizer|visualiser|remaster|remastered|topic|explicit|clean|version)[^\\])]*[\\])]",
            RegexOption.IGNORE_CASE,
        )
        private val trailingJunk = Regex(
            "\\b(official music video|official video|official audio|official lyric video|lyric video|lyrics|visualizer|visualiser|remastered|remaster|hd|4k|hq|mv)\\b",
            RegexOption.IGNORE_CASE,
        )
        private val artistTopic = Regex("\\s*-\\s*topic$", RegexOption.IGNORE_CASE)
        private val nonWord = Regex("[^\\p{L}\\p{N}]+")

        fun normalizeVibe(vibe: String): String =
            vibe.trim().lowercase().replace(nonWord, " ").trim()

        /**
         * Canonical `artist|title` deduplication key that strips YouTube/SoundCloud upload tags
         * (`(Official Video)`, `[Lyrics]`, `HD`, `MV`, `Remastered`, `- Topic`, punctuation) so
         * different uploads of the exact same song never bypass the 6h/48h freshness cooldown.
         */
        fun canonicalKey(title: String, artist: String?): String {
            var cleanArtist = artist.orEmpty().trim().replace(artistTopic, "")
            var cleanTitle = title.trim()
                .replace(bracketJunk, " ")
                .replace(trailingJunk, " ")
            // Handle "Artist - Song Title" format when artist metadata is blank or duplicated in title.
            val dashParts = cleanTitle.split(" - ", " – ", " — ", limit = 2)
            if (dashParts.size == 2) {
                val left = dashParts[0].trim()
                val right = dashParts[1].trim()
                if (cleanArtist.isBlank()) {
                    cleanArtist = left
                    cleanTitle = right
                } else if (norm(left) == norm(cleanArtist)) {
                    cleanTitle = right
                }
            }
            val normTitle = norm(cleanTitle)
            val normArtist = norm(cleanArtist)
            return if (normArtist.isEmpty()) normTitle else "$normArtist|$normTitle"
        }

        private fun norm(s: String): String =
            s.lowercase().replace(nonWord, " ").trim()
    }
}
