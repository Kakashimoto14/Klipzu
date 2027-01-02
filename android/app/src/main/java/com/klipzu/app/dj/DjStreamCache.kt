package com.klipzu.app.dj

import android.content.Context
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheEvictor
import androidx.media3.datasource.cache.CacheSpan
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.klipzu.app.net.NetClient
import java.io.File
import java.security.MessageDigest
import java.util.Comparator
import java.util.TreeSet
import java.util.concurrent.ConcurrentHashMap

/**
 * Size-bounded Media3 SimpleCache for instant DJ Play-While-Caching.
 *
 * - Default 500 MB LRU cap (configurable: 250 MB / 500 MB / 1 GB in Settings).
 * - Pins active Deck A & Deck B cache keys so LRU eviction NEVER removes a loaded/playing track.
 * - Exposes a safe copy helper for background beat-grid analysis without colliding with active playback.
 */
@OptIn(UnstableApi::class)
object DjStreamCache {
    private const val TAG = "KlipzuDjCache"
    const val DEFAULT_LIMIT_MB = 500
    val VALID_LIMITS_MB = listOf(250, 500, 1024)

    private val lock = Any()
    private val pinnedKeys = ConcurrentHashMap.newKeySet<String>()
    private var cache: SimpleCache? = null
    private var evictor: PinAwareLruEvictor? = null
    private var cacheDir: File? = null
    @Volatile private var limitBytes: Long = DEFAULT_LIMIT_MB * 1024L * 1024L

    /** Stable cache key for a remote DJ stream URL. */
    fun cacheKey(url: String, video: Boolean = false): String =
        MessageDigest.getInstance("SHA-1")
            .digest("dj-stream:$url:$video".toByteArray())
            .joinToString("") { "%02x".format(it) }
            .take(32)

    /** Pins [key] (e.g., active Deck A or Deck B) so LRU eviction will never delete it. */
    fun pin(key: String?) {
        if (!key.isNullOrBlank()) pinnedKeys.add(key)
    }

    /** Releases a previously pinned deck key. */
    fun unpin(key: String?) {
        if (!key.isNullOrBlank()) pinnedKeys.remove(key)
    }

    fun isPinned(key: String): Boolean = key in pinnedKeys

    /** Updates the max cache size (in MB) at runtime and immediately trims if above budget. */
    fun setLimitMb(context: Context, mb: Int) {
        val clamped = if (mb in VALID_LIMITS_MB) mb else DEFAULT_LIMIT_MB
        limitBytes = clamped * 1024L * 1024L
        synchronized(lock) {
            evictor?.updateMaxBytes(limitBytes)
            cache?.let { c -> evictor?.evictToLimit(c, 0L) }
        }
    }

    fun get(context: Context): SimpleCache {
        synchronized(lock) {
            cache?.let { return it }
            val app = context.applicationContext
            val dir = File(app.cacheDir, "dj_media_cache").apply { mkdirs() }
            cacheDir = dir
            val ev = PinAwareLruEvictor(limitBytes, pinnedKeys)
            evictor = ev
            val db = StandaloneDatabaseProvider(app)
            return SimpleCache(dir, ev, db).also { cache = it }
        }
    }

    /**
     * Media3 DataSource.Factory that serves local files normally and streams HTTP(S) audio
     * directly into [SimpleCache] while playing (1-2s start time, 0ms on cached replay).
     */
    fun dataSourceFactory(context: Context, userAgent: String? = null): DataSource.Factory {
        val upstream = OkHttpDataSource.Factory(NetClient.base).apply {
            if (!userAgent.isNullOrBlank()) setUserAgent(userAgent)
        }
        val localAndHttp = DefaultDataSource.Factory(context.applicationContext, upstream)
        val sc = get(context)
        return CacheDataSource.Factory()
            .setCache(sc)
            .setUpstreamDataSourceFactory(localAndHttp)
            .setCacheWriteDataSinkFactory(
                CacheDataSink.Factory()
                    .setCache(sc)
                    .setFragmentSize(2L * 1024 * 1024),
            )
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    /** True if [key] has contiguous cached bytes starting at offset 0. */
    fun hasCachedStart(context: Context, key: String, minBytes: Long = 64 * 1024L): Boolean {
        val c = synchronized(lock) { cache } ?: get(context)
        return runCatching { c.getCachedBytes(key, 0L, minBytes) >= minBytes }.getOrDefault(false)
    }

    /** Total cached bytes currently stored for [key]. */
    fun cachedBytes(context: Context, key: String): Long {
        val c = synchronized(lock) { cache } ?: get(context)
        return runCatching { c.getCachedSpans(key).sumOf { it.length } }.getOrDefault(0L)
    }

    /**
     * Copies contiguous cached spans starting from offset 0 into [dest] so background beat-grid
     * analysis (`TrackReader.analyze`) reads a stable snapshot without touching live ExoPlayer spans.
     * Returns total bytes copied, or 0 if no contiguous prefix is ready yet.
     */
    fun snapshotCachedPrefix(context: Context, key: String, dest: File, maxBytes: Long = Long.MAX_VALUE): Long {
        val c = synchronized(lock) { cache } ?: get(context)
        val spans = runCatching { c.getCachedSpans(key).sortedBy { it.position } }.getOrNull().orEmpty()
        if (spans.isEmpty()) return 0L
        var expectedPos = 0L
        var written = 0L
        dest.parentFile?.mkdirs()
        return runCatching {
            dest.outputStream().use { out ->
                val buf = ByteArray(32 * 1024)
                for (span in spans) {
                    if (!span.isCached || span.file == null) break
                    if (span.position > expectedPos) break
                    val skip = (expectedPos - span.position).coerceAtLeast(0L)
                    val avail = span.length - skip
                    if (avail <= 0L) continue
                    val toCopy = minOf(avail, maxBytes - written)
                    if (toCopy <= 0L) break
                    span.file!!.inputStream().use { input ->
                        if (skip > 0L) input.skip(skip)
                        var rem = toCopy
                        while (rem > 0L) {
                            val n = input.read(buf, 0, minOf(buf.size.toLong(), rem).toInt())
                            if (n <= 0) break
                            out.write(buf, 0, n)
                            rem -= n
                            written += n
                            expectedPos += n
                        }
                    }
                    if (written >= maxBytes) break
                }
            }
            written
        }.onFailure {
            Log.w(TAG, "snapshotCachedPrefix failed for $key: ${it.message}")
            dest.delete()
        }.getOrDefault(0L)
    }

    /** Current disk footprint across SimpleCache + legacy dj_songs folder (bytes). */
    fun totalSizeBytes(context: Context): Long {
        val mediaCacheSize = synchronized(lock) { cache?.cacheSpace }
            ?: dirSize(File(context.applicationContext.cacheDir, "dj_media_cache"))
        val legacySize = dirSize(File(context.applicationContext.cacheDir, "dj_songs"))
        return mediaCacheSize + legacySize
    }

    /** Evicts all unpinned entries in SimpleCache and clears the legacy dj_songs directory. */
    fun clearUnpinned(context: Context) {
        val app = context.applicationContext
        synchronized(lock) {
            cache?.let { c ->
                for (k in c.keys.toList()) {
                    if (k !in pinnedKeys) {
                        runCatching { c.removeResource(k) }
                    }
                }
            } ?: run {
                File(app.cacheDir, "dj_media_cache").deleteRecursively()
            }
        }
        File(app.cacheDir, "dj_songs").listFiles()?.forEach { f ->
            if (f.isFile) runCatching { f.delete() }
        }
    }

    private fun dirSize(dir: File): Long {
        if (!dir.exists()) return 0L
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    /**
     * LRU [CacheEvictor] that skips spans belonging to any key in [pinned] (active Deck A / Deck B).
     */
    internal class PinAwareLruEvictor(
        @Volatile private var maxBytes: Long,
        private val pinned: Set<String>,
    ) : CacheEvictor {
        private val leastRecentlyUsed = TreeSet<CacheSpan>(
            Comparator { lhs, rhs ->
                val diff = lhs.lastTouchTimestamp - rhs.lastTouchTimestamp
                if (diff == 0L) lhs.compareTo(rhs) else if (diff < 0L) -1 else 1
            },
        )
        private var currentSize = 0L

        fun updateMaxBytes(bytes: Long) {
            maxBytes = bytes.coerceAtLeast(64L * 1024 * 1024)
        }

        override fun requiresCacheSpanTouches(): Boolean = true

        override fun onCacheInitialized() = Unit

        override fun onStartFile(cache: Cache, key: String, position: Long, length: Long) {
            if (length != -1L) evictToLimit(cache, length)
        }

        override fun onSpanAdded(cache: Cache, span: CacheSpan) {
            leastRecentlyUsed.add(span)
            currentSize += span.length
            evictToLimit(cache, 0L)
        }

        override fun onSpanRemoved(cache: Cache, span: CacheSpan) {
            leastRecentlyUsed.remove(span)
            currentSize = (currentSize - span.length).coerceAtLeast(0L)
        }

        override fun onSpanTouched(cache: Cache, oldSpan: CacheSpan, newSpan: CacheSpan) {
            onSpanRemoved(cache, oldSpan)
            onSpanAdded(cache, newSpan)
        }

        fun evictToLimit(cache: Cache, requiredSpace: Long) {
            val budget = maxBytes
            if (currentSize + requiredSpace <= budget || leastRecentlyUsed.isEmpty()) return
            val candidates = leastRecentlyUsed.toList()
            for (span in candidates) {
                if (currentSize + requiredSpace <= budget) break
                if (span.key in pinned) continue
                runCatching { cache.removeSpan(span) }
            }
        }
    }
}
