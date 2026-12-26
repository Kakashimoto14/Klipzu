package com.klipzu.app.dj

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.mutableStateListOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** A sound you brought in yourself. [loops]: it goes on until you stop it. */
data class MySound(val id: String, val name: String, val file: File, val ms: Long, val loops: Boolean = false) {
    /** Too long to just fire: the pad starts it, and stops it again. */
    val long get() = loops || ms > 6_000
}

/** Your own sounds for the pads. Klipzu keeps a copy of each, so they stay when the original is gone. */
class MySounds(private val dir: File) {
    private val index = File(dir, "list.json")
    val all = mutableStateListOf<MySound>()

    init {
        runCatching {
            if (!index.exists()) return@runCatching
            val list = JSONArray(index.readText())
            for (i in 0 until list.length()) list.getJSONObject(i).let {
                val id = it.getString("id")
                val file = File(dir, "$id.wav")
                if (file.exists()) all += MySound(id, it.getString("name"), file, it.getLong("ms"), it.optBoolean("loops"))
            }
        }.onFailure { Log.w("KlipzuDj", "the list of sounds can't be read", it) }
    }

    /** False when the phone can't read the sound of [uri], or there is none. */
    suspend fun add(context: Context, uri: Uri, name: String): Boolean {
        val made = withContext(Dispatchers.IO) {
            dir.mkdirs()
            val id = "s" + System.currentTimeMillis().toString(36) + (0..999).random()
            val file = File(dir, "$id.wav")
            try {
                val ms = SoundReader { it.setDataSource(context, uri, null) }.use { copy(it, file) }
                if (ms > 0) MySound(id, name.trim().ifEmpty { "Sound" }.take(40), file, ms) else null
            } catch (e: Exception) {
                Log.w("KlipzuDj", "a sound can't be brought in", e)
                null
            }.also { if (it == null) file.delete() }
        } ?: return false
        all += made
        save()
        return true
    }

    fun change(sound: MySound, name: String = sound.name, loops: Boolean = sound.loops) {
        val i = all.indexOfFirst { it.id == sound.id }
        if (i < 0) return
        all[i] = all[i].copy(name = name.trim().ifEmpty { sound.name }.take(40), loops = loops)
        save()
    }

    fun remove(sound: MySound) {
        if (!all.removeAll { it.id == sound.id }) return
        sound.file.delete()
        save()
    }

    private fun save() {
        val list = JSONArray()
        all.forEach { list.put(JSONObject().put("id", it.id).put("name", it.name).put("ms", it.ms).put("loops", it.loops)) }
        runCatching {
            dir.mkdirs()
            val new = File(dir, "list.new")
            new.writeText(list.toString())
            check(new.renameTo(index))
        }.onFailure { Log.w("KlipzuDj", "the list of sounds can't be saved", it) }
    }

    internal companion object {
        private const val MAX_SEC = 180

        /** Writes [sound] to [file] as a WAV, without the silence around it and as loud as the other pads. Gives its length in ms. */
        fun copy(sound: SoundSource, file: File): Long {
            val meter = SoundMeter()
            var read = 0L
            while (true) {
                val pcm = sound.next() ?: break
                meter.feed(pcm, sound.channels, sound.rate)
                read += pcm.size / sound.channels
                if (read > MAX_SEC * sound.rate) break
            }
            if (meter.from < 0) return 0
            val gain = meter.gain()
            val rate = sound.rate
            val channels = sound.channels
            // A little air around it, so nothing is clipped off.
            val from = (meter.from - rate / 200).coerceAtLeast(0)
            val to = minOf(meter.to + rate / 20, from + MAX_SEC * rate)
            val fade = rate / 100
            sound.rewind()
            var at = 0L
            var frames = 0L
            RandomAccessFile(file, "rw").use { out ->
                out.setLength(0)
                out.write(ByteArray(44))
                while (at < to) {
                    val pcm = sound.next() ?: break
                    val n = pcm.size / channels
                    val b = ByteBuffer.allocate(pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN)
                    for (f in 0 until n) {
                        val here = at + f
                        if (here < from || here >= to) continue
                        val g = gain * minOf(1f, (to - here) / fade.toFloat())
                        for (c in 0 until channels) b.putShort((pcm[f * channels + c] * g * 32767f).toInt().coerceIn(-32768, 32767).toShort())
                        frames++
                    }
                    out.write(b.array(), 0, b.position())
                    at += n
                }
                out.seek(0)
                out.write(header(frames * channels * 2, rate, channels))
            }
            return frames * 1000 / rate
        }

        private fun header(bytes: Long, rate: Int, channels: Int) = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt((36 + bytes).toInt()); put("WAVE".toByteArray())
            put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(channels.toShort())
            putInt(rate); putInt(rate * channels * 2); putShort((channels * 2).toShort()); putShort(16)
            put("data".toByteArray()); putInt(bytes.toInt())
        }.array()
    }
}
