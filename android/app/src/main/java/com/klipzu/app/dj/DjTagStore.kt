package com.klipzu.app.dj

import android.content.Context
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Persists a <= 3.0s custom DJ Producer Voice Tag at `filesDir/dj/producer_tag.wav`
 * and pre-decodes it into an immutable [FloatArray] off the audio thread so [LiveRemixDsp]
 * triggers it with zero disk I/O and zero heap allocations on the audio thread.
 */
object DjTagStore {
    const val SAMPLE_RATE = 44100
    const val MAX_SECONDS = 3.0f
    const val MAX_SAMPLES = (SAMPLE_RATE * MAX_SECONDS).toInt()
    private const val FILE_NAME = "producer_tag.wav"

    fun tagFile(context: Context): File = File(File(context.filesDir, "dj").apply { mkdirs() }, FILE_NAME)

    fun hasTag(context: Context): Boolean = tagFile(context).let { it.exists() && it.length() > 44L }

    fun delete(context: Context) {
        tagFile(context).delete()
    }

    /** Saves [pcm] (clamped to <= 3.0s) with optional [preset] voice FX into [file]. */
    fun savePcm(file: File, pcm: FloatArray, preset: MicPreset = MicPreset.CLUB_REVERB, sampleRate: Int = SAMPLE_RATE): FloatArray {
        val capped = if (pcm.size > MAX_SAMPLES) pcm.copyOf(MAX_SAMPLES) else pcm.copyOf()
        val processed = applyTagPreset(capped, preset, sampleRate)
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeBytes(encodeWav(processed, sampleRate))
        if (!tmp.renameTo(file)) {
            file.writeBytes(tmp.readBytes())
            tmp.delete()
        }
        return processed
    }

    /** Pre-decodes saved tag WAV into an immutable [FloatArray] (capped <= 3.0s) off the audio thread. */
    fun loadPcm(file: File): FloatArray? {
        if (!file.exists() || file.length() <= 44L) return null
        return runCatching { decodeWav(file.readBytes()) }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    /** Applies clean club voice FX ([MicPreset]) to a recorded producer tag off the audio thread. */
    fun applyTagPreset(samples: FloatArray, preset: MicPreset, sampleRate: Int = SAMPLE_RATE): FloatArray {
        if (samples.isEmpty() || preset == MicPreset.CLEAN) return samples.copyOf()
        val out = samples.copyOf()
        when (preset) {
            MicPreset.CLEAN -> Unit
            MicPreset.CLUB_REVERB -> {
                val taps = intArrayOf((sampleRate * 0.031f).toInt(), (sampleRate * 0.053f).toInt(), (sampleRate * 0.089f).toInt())
                val gains = floatArrayOf(0.32f, 0.22f, 0.14f)
                for (i in out.indices) {
                    var wet = 0f
                    for (t in taps.indices) {
                        val idx = i - taps[t]
                        if (idx >= 0) wet += samples[idx] * gains[t]
                    }
                    out[i] = tanh((samples[i] + wet).toDouble()).toFloat()
                }
            }
            MicPreset.SLAPBACK_ECHO -> {
                val d1 = (sampleRate * 0.135f).toInt()
                val d2 = (sampleRate * 0.270f).toInt()
                for (i in out.indices) {
                    val e1 = if (i >= d1) samples[i - d1] * 0.42f else 0f
                    val e2 = if (i >= d2) samples[i - d2] * 0.22f else 0f
                    out[i] = tanh((samples[i] + e1 + e2).toDouble()).toFloat()
                }
            }
            MicPreset.MEGAPHONE -> {
                // Band-limited radio crunch (400 Hz HP + 3.2 kHz LP + soft drive)
                var lp = 0f
                var hp = 0f
                val lpA = 1f - exp((-2.0 * PI * 3200.0 / sampleRate).toFloat())
                val hpA = 1f - exp((-2.0 * PI * 420.0 / sampleRate).toFloat())
                for (i in out.indices) {
                    val x = samples[i]
                    hp += (x - hp) * hpA
                    val band = x - hp
                    lp += (band - lp) * lpA
                    out[i] = tanh((lp * 2.4f).toDouble()).toFloat()
                }
            }
        }
        return out
    }

    /** Synthesizes a crisp default 0.45s "Klipzu" vocal-chime tag when user hasn't recorded a mic tag yet. */
    fun synthesizeDefaultTag(sampleRate: Int = SAMPLE_RATE): FloatArray {
        val len = (sampleRate * 0.45f).toInt()
        val out = FloatArray(len)
        for (i in 0 until len) {
            val t = i.toFloat() / sampleRate
            val env = exp(-t * 6.5f) * (1f - exp(-t * 90f))
            val sweep = 520f + 420f * exp(-t * 10f)
            out[i] = (sin(2.0 * PI * sweep * t) * 0.55 + sin(2.0 * PI * (sweep * 1.5f) * t) * 0.25).toFloat() * env
        }
        return out
    }

    fun encodeWav(pcm: FloatArray, sampleRate: Int = SAMPLE_RATE): ByteArray {
        val dataSize = pcm.size * 2
        val buf = ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray(Charsets.US_ASCII))
        buf.putInt(36 + dataSize)
        buf.put("WAVE".toByteArray(Charsets.US_ASCII))
        buf.put("fmt ".toByteArray(Charsets.US_ASCII))
        buf.putInt(16)
        buf.putShort(1) // PCM
        buf.putShort(1) // Mono
        buf.putInt(sampleRate)
        buf.putInt(sampleRate * 2)
        buf.putShort(2)
        buf.putShort(16)
        buf.put("data".toByteArray(Charsets.US_ASCII))
        buf.putInt(dataSize)
        for (s in pcm) {
            val v = (s.coerceIn(-1f, 1f) * 32767f).toInt().toShort()
            buf.putShort(v)
        }
        return buf.array()
    }

    fun decodeWav(bytes: ByteArray): FloatArray {
        if (bytes.size <= 44) return FloatArray(0)
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val count = ((bytes.size - 44) / 2).coerceAtMost(MAX_SAMPLES)
        val out = FloatArray(count)
        bb.position(44)
        for (i in 0 until count) {
            out[i] = bb.short.toFloat() / 32768f
        }
        return out
    }
}
