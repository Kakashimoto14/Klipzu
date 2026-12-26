package com.klipzu.app.dj

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.mutableStateListOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** A sound you brought in yourself. [loops]: it goes on until you stop it. */
data class MySound(val id: String, val name: String, val file: File, val ms: Long, val loops: Boolean = false) {
    /** Too long or large for Android's 1 MB SoundPool buffer: the pad starts it via SoundTape and stops it again. */
    val long get() = loops || ms > 5_000 || file.length() > 950_000L
}

/** Your own sounds for the pads. Klipzu keeps a copy of each, so they stay when the original is gone. */
class MySounds(private val dir: File) {
    private val index = File(dir, "list.json")
    val all = mutableStateListOf<MySound>()
    @Volatile private var loaded = false

    fun loadAsync(scope: CoroutineScope) {
        if (loaded) return
        loaded = true
        scope.launch {
            val found = withContext(io) { readIndex() }
            if (found.isNotEmpty() && all.isEmpty()) all.addAll(found)
        }
    }

    private fun readIndex(): List<MySound> = runCatching {
        if (!index.exists()) return emptyList()
        val list = JSONArray(index.readText())
        buildList {
            for (i in 0 until list.length()) list.getJSONObject(i).let {
                val id = it.getString("id")
                val file = File(dir, "$id.wav")
                if (file.exists()) add(MySound(id, it.getString("name"), file, it.getLong("ms"), it.optBoolean("loops")))
            }
        }
    }.onFailure { Log.w("KlipzuDj", "the list of sounds can't be read", it) }.getOrDefault(emptyList())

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
        val f = sound.file
        ioScope.launch { runCatching { f.delete() } }
        save()
    }

    private fun save() {
        val snapshot = all.toList()
        ioScope.launch {
            val list = JSONArray()
            snapshot.forEach { list.put(JSONObject().put("id", it.id).put("name", it.name).put("ms", it.ms).put("loops", it.loops)) }
            runCatching {
                dir.mkdirs()
                val new = File(dir, "list.new")
                new.writeText(list.toString())
                check(new.renameTo(index))
            }.onFailure { Log.w("KlipzuDj", "the list of sounds can't be saved", it) }
        }
    }

    internal companion object {
        private const val MAX_SEC = 180
        @OptIn(ExperimentalCoroutinesApi::class)
        private val io = Dispatchers.IO.limitedParallelism(1)
        private val ioScope = CoroutineScope(SupervisorJob() + io)

        /**
         * Writes [sound] to [file] as a WAV, without the silence around it and as loud as the other pads.
         * Spools decoded PCM to a temporary file on pass 1 instead of relying on [SoundSource.rewind],
         * which can drift or fail on VBR/SAF streams. Gives its length in ms.
         */
        fun copy(sound: SoundSource, file: File): Long {
            val meter = SoundMeter()
            val spool = File.createTempFile("klipzu_snd_", ".pcm", file.parentFile)
            var rate = 0
            var channels = 1
            var read = 0L
            try {
                DataOutputStream(BufferedOutputStream(FileOutputStream(spool), 32_768)).use { rawOut ->
                    val maxFrames = Long.MAX_VALUE
                    while (true) {
                        val pcm = sound.next() ?: break
                        if (rate == 0) {
                            rate = sound.rate
                            channels = sound.channels
                        }
                        meter.feed(pcm, channels, rate)
                        val bytes = ByteBuffer.allocate(pcm.size * 4).order(ByteOrder.LITTLE_ENDIAN)
                        bytes.asFloatBuffer().put(pcm)
                        rawOut.write(bytes.array())
                        read += pcm.size / channels
                        if (read > MAX_SEC.toLong() * rate || read >= maxFrames) break
                    }
                }
                if (meter.from < 0 || rate <= 0) return 0
                val gain = meter.gain()
                // A little air around it, so nothing is clipped off.
                val from = (meter.from - rate / 200).coerceAtLeast(0)
                val to = minOf(meter.to + rate / 20, from + MAX_SEC.toLong() * rate, read)
                if (to <= from) return 0
                val fadeIn = (rate * 0.008f).coerceAtLeast(1f)
                val fadeOut = (rate / 100).coerceAtLeast(1).toFloat()
                var frames = 0L
                val frameBytes = channels * 4L
                val chunkFrames = 4096
                val rawBuf = ByteArray(chunkFrames * channels * 4)
                val floatBuf = FloatArray(chunkFrames * channels)
                val wavBuf = ByteBuffer.allocate(chunkFrames * channels * 2).order(ByteOrder.LITTLE_ENDIAN)
                RandomAccessFile(file, "rw").use { out ->
                    out.setLength(0)
                    out.write(ByteArray(44))
                    BufferedInputStream(FileInputStream(spool), 32_768).use { rawIn ->
                        var skip = from * frameBytes
                        while (skip > 0) {
                            val skipped = rawIn.skip(skip)
                            if (skipped <= 0) break
                            skip -= skipped
                        }
                        var here = from
                        val dis = DataInputStream(rawIn)
                        while (here < to) {
                            val want = minOf(chunkFrames.toLong(), to - here).toInt()
                            val nBytes = want * channels * 4
                            dis.readFully(rawBuf, 0, nBytes)
                            ByteBuffer.wrap(rawBuf, 0, nBytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(floatBuf, 0, want * channels)
                            wavBuf.clear()
                            for (f in 0 until want) {
                                val pos = here + f
                                val envIn = ((pos - from + 1) / fadeIn).coerceAtMost(1f)
                                val envOut = ((to - pos) / fadeOut).coerceAtMost(1f)
                                val g = gain * minOf(envIn, envOut)
                                for (c in 0 until channels) {
                                    wavBuf.putShort((floatBuf[f * channels + c] * g * 32767f).toInt().coerceIn(-32768, 32767).toShort())
                                }
                            }
                            out.write(wavBuf.array(), 0, wavBuf.position())
                            here += want
                            frames += want
                        }
                    }
                    out.seek(0)
                    out.write(header(frames * channels * 2, rate, channels))
                }
                return frames * 1000 / rate
            } finally {
                spool.delete()
            }
        }

        private fun header(bytes: Long, rate: Int, channels: Int) = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt((36 + bytes).toInt()); put("WAVE".toByteArray())
            put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(channels.toShort())
            putInt(rate); putInt(rate * channels * 2); putShort((channels * 2).toShort()); putShort(16)
            put("data".toByteArray()); putInt(bytes.toInt())
        }.array()
    }
}
