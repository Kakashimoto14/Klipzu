package com.klipzu.app.library

import android.content.ComponentCallbacks2
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.os.OperationCanceledException
import android.os.SystemClock
import android.util.LruCache
import android.util.Size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/** Small thumbnails for the library, made on a background thread and kept in memory. */
object Thumbs {
    private const val MISSING_TTL_MS = 30_000L
    private const val MAX_MISSING = 512

    private val cache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    /** Bounded LRU of transient thumbnail misses with TTL so temporary failures don't hide thumbs forever. */
    private val missing = object : LinkedHashMap<String, Long>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean = size > MAX_MISSING
    }
    // A few at a time so scrolling a big grid doesn't flood the disk.
    private val gate = Semaphore(4)

    private fun isMissing(key: String): Boolean = synchronized(missing) {
        val ts = missing[key] ?: return false
        if (SystemClock.elapsedRealtime() - ts < MISSING_TTL_MS) true
        else {
            missing.remove(key)
            false
        }
    }

    private fun markMissing(key: String) = synchronized(missing) {
        missing[key] = SystemClock.elapsedRealtime()
    }

    /** Synchronous memory cache lookup so Compose renders cached thumbnails on frame 1 without flicker. */
    fun peek(uri: Uri, px: Int = 320): Bitmap? = cache.get("$uri@$px")

    /** True when no thumbnail could be made for [uri] recently (often a format the phone can't preview). */
    fun failed(uri: Uri): Boolean = synchronized(missing) {
        val now = SystemClock.elapsedRealtime()
        val prefix = "$uri@"
        val iter = missing.entries.iterator()
        var found = false
        while (iter.hasNext()) {
            val e = iter.next()
            if (now - e.value >= MISSING_TTL_MS) iter.remove()
            else if (e.key.startsWith(prefix)) found = true
        }
        found
    }

    /** Trims thumbnail memory in response to Application.onTrimMemory(). */
    fun trimMemory(level: Int = ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
        when {
            level >= ComponentCallbacks2.TRIM_MEMORY_MODERATE -> {
                cache.evictAll()
                synchronized(missing) { missing.clear() }
            }
            level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> {
                cache.trimToSize(cache.maxSize() / 2)
            }
        }
    }

    suspend fun load(context: Context, uri: Uri, kind: LocalMedia.Kind, px: Int = 320): Bitmap? {
        val key = "$uri@$px"
        cache.get(key)?.let { return it }
        if (isMissing(key)) return null
        return gate.withPermit {
            cache.get(key)?.let { return@withPermit it }
            withContext(Dispatchers.IO) {
                var cancelled = false
                val bmp = try {
                    val quick = loadThumbnailCancellable(context, uri, px)
                    quick ?: makeFallback(context, uri, kind, px)
                } catch (e: CancellationException) {
                    cancelled = true
                    throw e
                } catch (_: OperationCanceledException) {
                    cancelled = true
                    null
                } catch (_: Throwable) {
                    null
                }
                if (bmp != null) {
                    cache.put(key, bmp)
                    synchronized(missing) { missing.remove(key) }
                } else if (!cancelled) {
                    markMissing(key)
                }
                bmp
            }
        }
    }

    private suspend fun loadThumbnailCancellable(context: Context, uri: Uri, px: Int): Bitmap? {
        if (Build.VERSION.SDK_INT < 29) return null
        return suspendCancellableCoroutine { cont ->
            val signal = CancellationSignal()
            cont.invokeOnCancellation { signal.cancel() }
            try {
                val bmp = context.contentResolver.loadThumbnail(uri, Size(px, px), signal)
                if (cont.isActive) cont.resume(bmp)
            } catch (e: OperationCanceledException) {
                if (cont.isActive) cont.cancel(CancellationException("Thumbnail load cancelled", e))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                if (cont.isActive) cont.resume(null)
            }
        }
    }

    private fun makeFallback(context: Context, uri: Uri, kind: LocalMedia.Kind, px: Int): Bitmap? = when (kind) {
        LocalMedia.Kind.IMAGE -> {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= px && bounds.outHeight / (sample * 2) >= px) sample *= 2
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
        }
        LocalMedia.Kind.VIDEO -> MediaMetadataRetriever().run {
            try {
                setDataSource(context, uri)
                if (Build.VERSION.SDK_INT >= 27) {
                    getScaledFrameAtTime(1_000_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, px, px)
                } else {
                    val frame = getFrameAtTime(1_000_000) ?: return null
                    val scale = px.toFloat() / maxOf(frame.width, frame.height).coerceAtLeast(1)
                    if (scale < 1f) {
                        val scaled = Bitmap.createScaledBitmap(
                            frame,
                            (frame.width * scale).toInt().coerceAtLeast(1),
                            (frame.height * scale).toInt().coerceAtLeast(1),
                            true,
                        )
                        if (scaled !== frame) frame.recycle()
                        scaled
                    } else frame
                }
            } finally { runCatching { release() } }
        }
        LocalMedia.Kind.AUDIO -> MediaMetadataRetriever().run {
            try {
                setDataSource(context, uri)
                embeddedPicture?.let { bytes ->
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    var sample = 1
                    while (bounds.outWidth / (sample * 2) >= px && bounds.outHeight / (sample * 2) >= px) sample *= 2
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
                }
            } finally { runCatching { release() } }
        }
    }
}

@Composable
fun rememberThumb(uri: Uri, kind: LocalMedia.Kind, px: Int = 320): ImageBitmap? {
    val context = LocalContext.current
    val initial = remember(uri, px) { Thumbs.peek(uri, px)?.asImageBitmap() }
    val state = produceState(initialValue = initial, key1 = uri, key2 = kind, key3 = px) {
        if (value == null) {
            value = Thumbs.load(context, uri, kind, px)?.asImageBitmap()
        }
    }
    return state.value
}
