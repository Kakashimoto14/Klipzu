package com.klipzu.app.audio

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Runs [MixerDsp] inside ExoPlayer's audio pipeline, so the mixer changes what Klipzu Music plays
 * (and nothing else on the phone). Reads [params] for every buffer, so changes are heard at once.
 *
 * 16-bit and float PCM are processed; any other encoding passes through untouched (the processor
 * reports itself inactive), so playback never fails because of the mixer.
 */
@OptIn(UnstableApi::class)
class MixerAudioProcessor(
    private val params: () -> MixerParams,
    private val onFormat: (MixerStatus) -> Unit = {},
) : BaseAudioProcessor() {
    private var dsp: MixerDsp? = null
    private var scratch = FloatArray(0)
    private var encoding = C.ENCODING_INVALID
    private var channels = 0
    private var sampleRate = 0

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val supported = inputAudioFormat.encoding == C.ENCODING_PCM_16BIT || inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        val bits = when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_16BIT -> "16-bit"; C.ENCODING_PCM_FLOAT -> "32-bit float"; C.ENCODING_PCM_24BIT -> "24-bit"
            C.ENCODING_PCM_32BIT -> "32-bit"; else -> "encoded"
        }
        onFormat(MixerStatus(supported, "${inputAudioFormat.sampleRate} Hz · ${inputAudioFormat.channelCount} ch · $bits"))
        if (!supported || inputAudioFormat.channelCount < 1 || inputAudioFormat.sampleRate <= 0) return AudioProcessor.AudioFormat.NOT_SET
        return inputAudioFormat
    }

    override fun onFlush() {
        val f = inputAudioFormat
        if (f == AudioProcessor.AudioFormat.NOT_SET) { dsp = null; return }
        if (dsp == null || channels != f.channelCount || encoding != f.encoding || sampleRate != f.sampleRate) {
            dsp = MixerDsp(f.sampleRate, f.channelCount)
            channels = f.channelCount
            encoding = f.encoding
            sampleRate = f.sampleRate
        } else {
            dsp?.reset()
        }
    }

    override fun onReset() {
        dsp = null
        scratch = FloatArray(0)
        encoding = C.ENCODING_INVALID
        channels = 0
        sampleRate = 0
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val size = inputBuffer.remaining()
        if (size == 0) return
        val out = replaceOutputBuffer(size)
        val p = params()
        val d = dsp
        if (d == null || !p.enabled || p.isNeutral) {
            // Off or flat: copy through untouched.
            out.put(inputBuffer)
            out.flip()
            return
        }
        d.configure(p)
        val bytesPerSample = if (encoding == C.ENCODING_PCM_FLOAT) 4 else 2
        val samples = size / bytesPerSample
        val frames = samples / channels
        if (scratch.size < samples) scratch = FloatArray(samples)
        val buf = scratch
        val input = inputBuffer.order(ByteOrder.nativeOrder())
        if (encoding == C.ENCODING_PCM_FLOAT) {
            for (i in 0 until samples) buf[i] = input.getFloat()
        } else {
            for (i in 0 until samples) buf[i] = input.getShort() / 32768f
        }
        d.process(buf, frames)
        if (encoding == C.ENCODING_PCM_FLOAT) {
            for (i in 0 until samples) out.putFloat(buf[i])
        } else {
            for (i in 0 until samples) out.putShort((buf[i] * 32767f).toInt().coerceIn(-32768, 32767).toShort())
        }
        // A partial sample at the end (never expected) is passed on as it was.
        while (input.hasRemaining()) out.put(input.get())
        out.flip()
    }
}
