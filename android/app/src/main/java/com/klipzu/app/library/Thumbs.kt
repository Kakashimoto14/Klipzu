package com.klipzu.app.library

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.LruCache
import android.util.Size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** Small thumbnails for the library, made on a background thread and kept in memory. */
object Thumbs {
    private val cache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val missing = HashSet<String>()
    // A few at a time so scrolling a big grid doesn't flood the disk.
    private val gate = Semaphore(4)

    /** True when no thumbnail could be made for [uri] (often a format the phone can't preview; the file can still be fine). */
    fun failed(uri: Uri): Boolean = synchronized(missing) { missing.any { it.startsWith("$uri@") } }

    suspend fun load(context: Context, uri: Uri, kind: LocalMedia.Kind, px: Int = 320): Bitmap? {
        val key = "$uri@$px"
        cache.get(key)?.let { return it }
        synchronized(missing) { if (key in missing) return null }
        return gate.withPermit {
            withContext(Dispatchers.IO) {
                val bmp = runCatching { make(context, uri, kind, px) }.getOrNull()
                if (bmp != null) cache.put(key, bmp) else synchronized(missing) { missing += key }
                bmp
            }
        }
    }

    private fun make(context: Context, uri: Uri, kind: LocalMedia.Kind, px: Int): Bitmap? {
        if (Build.VERSION.SDK_INT >= 29) {
            runCatching { return context.contentResolver.loadThumbnail(uri, Size(px, px), null) }
        }
        return when (kind) {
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
                    val frame = getFrameAtTime(1_000_000) ?: return null
                    val scale = px.toFloat() / maxOf(frame.width, frame.height)
                    if (scale < 1f) Bitmap.createScaledBitmap(frame, (frame.width * scale).toInt(), (frame.height * scale).toInt(), true) else frame
                } finally { runCatching { release() } }
            }
            LocalMedia.Kind.AUDIO -> MediaMetadataRetriever().run {
                try {
                    setDataSource(context, uri)
                    embeddedPicture?.let { bytes ->
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = 2 })
                    }
                } finally { runCatching { release() } }
            }
        }
    }
}

@Composable
fun rememberThumb(uri: Uri, kind: LocalMedia.Kind, px: Int = 320): ImageBitmap? {
    val context = LocalContext.current
    val state = produceState<ImageBitmap?>(null, uri, px) {
        value = Thumbs.load(context, uri, kind, px)?.asImageBitmap()
    }
    return state.value
}
