package com.klipzu.app.download

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import com.klipzu.app.data.SavedFile
import java.io.File

/** Puts finished files where the gallery and music apps can see them. */
object MediaSaver {
    fun mimeOf(file: File): String =
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase())
            ?: when (file.extension.lowercase()) {
                "mkv" -> "video/x-matroska"; "opus" -> "audio/opus"; "m4a" -> "audio/mp4"
                else -> "application/octet-stream"
            }

    fun save(context: Context, file: File, displayName: String = file.name): SavedFile {
        val mime = mimeOf(file)
        val (folder, collection) = when {
            mime.startsWith("video/") -> Environment.DIRECTORY_MOVIES to
                if (Build.VERSION.SDK_INT >= 29) MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) else null
            mime.startsWith("audio/") -> Environment.DIRECTORY_MUSIC to
                if (Build.VERSION.SDK_INT >= 29) MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) else null
            mime.startsWith("image/") -> Environment.DIRECTORY_PICTURES to
                if (Build.VERSION.SDK_INT >= 29) MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) else null
            else -> Environment.DIRECTORY_DOWNLOADS to
                if (Build.VERSION.SDK_INT >= 29) MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) else null
        }
        val size = file.length()

        if (Build.VERSION.SDK_INT >= 29 && collection != null) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/Klipzu")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(collection, values) ?: error("Couldn't save to your phone's storage.")
            try {
                resolver.openOutputStream(uri)!!.use { out -> file.inputStream().use { it.copyTo(out, 1 shl 16) } }
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            } catch (t: Throwable) {
                resolver.delete(uri, null, null)
                throw t
            }
            file.delete()
            return SavedFile(uri.toString(), displayName, mime, size)
        }

        @Suppress("DEPRECATION")
        val dir = File(Environment.getExternalStoragePublicDirectory(folder), "Klipzu").apply { mkdirs() }
        var dest = File(dir, displayName)
        var n = 1
        while (dest.exists()) dest = File(dir, "${file.nameWithoutExtension} ($n).${file.extension}").also { n++ }
        file.copyTo(dest)
        file.delete()
        MediaScannerConnection.scanFile(context, arrayOf(dest.absolutePath), arrayOf(mime), null)
        val uri: Uri = FileProvider.getUriForFile(context, "${context.packageName}.files", dest)
        return SavedFile(uri.toString(), dest.name, mime, size)
    }

    fun delete(context: Context, file: SavedFile) {
        runCatching { context.contentResolver.delete(Uri.parse(file.uri), null, null) }
    }
}
