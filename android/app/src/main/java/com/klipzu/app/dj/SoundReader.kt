package com.klipzu.app.dj

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Process
import android.util.Log
import java.io.Closeable
import java.nio.ByteOrder
import kotlin.concurrent.thread
import kotlin.math.abs

/** Sound that is read piece by piece. Not for the main thread. */
internal interface SoundSource : Closeable {
    /** Frames per second and 1 or 2 channels, known once the first piece was read. */
    val rate: Int
    val channels: Int
    /** The next piece, its channels interleaved, or null at the end. */
    fun next(): FloatArray?
    fun rewind()
}

/** A sound that is in memory already. */
internal class MemorySound(private val pcm: FloatArray, override val rate: Int = PartySfxBoard.SAMPLE_RATE) : SoundSource {
    override val channels = 1
    private var at = 0
    override fun next(): FloatArray? {
        if (at >= pcm.size) return null
        val end = minOf(at + rate / 20, pcm.size)
        return pcm.copyOfRange(at, end).also { at = end }
    }
    override fun rewind() { at = 0 }
    override fun close() {}
}

/** Reads the sound of any file the phone knows, also of a video. Throws when it can't. */
internal class SoundReader(open: (MediaExtractor) -> Unit) : SoundSource {
    private val extractor = MediaExtractor()
    private val codec: MediaCodec
    private val info = MediaCodec.BufferInfo()
    private var float = false
    /** Channels the file has; more than two are mixed down to one. */
    private var given = 1
    private var fed = false
    private var over = false
    override var rate = 0; private set
    override val channels get() = if (given == 2) 2 else 1

    init {
        var made: MediaCodec? = null
        try {
            open(extractor)
            val index = (0 until extractor.trackCount).first { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
            extractor.selectTrack(index)
            val format = extractor.getTrackFormat(index)
            learn(format)
            made = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            made.configure(format, null, null, 0)
            made.start()
        } catch (e: Throwable) {
            runCatching { made?.release() }
            extractor.release()
            throw e
        }
        codec = made
    }

    private fun learn(f: MediaFormat) {
        rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        given = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
        float = f.containsKey(MediaFormat.KEY_PCM_ENCODING) && f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
    }

    override fun next(): FloatArray? {
        var idle = 0
        while (!over && idle < 400) {
            while (!fed) {
                val i = codec.dequeueInputBuffer(0)
                if (i < 0) break
                val n = extractor.readSampleData(codec.getInputBuffer(i)!!, 0)
                fed = n < 0
                codec.queueInputBuffer(i, 0, n.coerceAtLeast(0), if (fed) 0 else extractor.sampleTime, if (fed) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                if (!fed) extractor.advance()
            }
            val o = codec.dequeueOutputBuffer(info, 5_000)
            if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) learn(codec.outputFormat)
            if (o < 0) { idle++; continue }
            idle = 0
            over = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
            val piece = if (info.size > 0) read(o) else null
            codec.releaseOutputBuffer(o, false)
            if (piece != null && piece.isNotEmpty()) return piece
        }
        return null
    }

    private var pcmBuf = FloatArray(0)
    private var monoBuf = FloatArray(0)

    private fun read(o: Int): FloatArray {
        val b = codec.getOutputBuffer(o)!!
        b.position(info.offset).limit(info.offset + info.size)
        b.order(ByteOrder.nativeOrder())
        val raw = if (float) {
            val n = info.size / 4
            val dst = if (pcmBuf.size == n) pcmBuf else FloatArray(n).also { pcmBuf = it }
            b.asFloatBuffer().get(dst)
            dst
        } else {
            val n = info.size / 2
            val s = b.asShortBuffer()
            val dst = if (pcmBuf.size == n) pcmBuf else FloatArray(n).also { pcmBuf = it }
            for (i in 0 until n) dst[i] = s.get(i) / 32768f
            dst
        }
        if (given <= 2) return raw
        val frames = raw.size / given
        val mono = if (monoBuf.size == frames) monoBuf else FloatArray(frames).also { monoBuf = it }
        for (f in 0 until frames) {
            var sum = 0f
            val base = f * given
            for (c in 0 until given) sum += raw[base + c]
            mono[f] = sum / given
        }
        return mono
    }

    override fun rewind() {
        extractor.seekTo(0, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
        codec.flush()
        fed = false
        over = false
    }

    override fun close() {
        runCatching { codec.stop() }
        codec.release()
        extractor.release()
    }
}

/**
 * Plays one sound of any length on the speaker you chose, over and over if it [loops], until it's over or [stop]
 * fades it out.
 */
internal class SoundTape(
    private val name: String,
    private val open: () -> SoundSource,
    private val loops: Boolean,
    /** Seconds the sound takes to go away on [stop]. */
    private val fade: Float,
    @Volatile var volume: Float,
    private val device: () -> AudioDeviceInfo?,
    private val inCall: () -> Boolean,
    /** Gets everything that is played, for the recording and the second speaker. */
    private val onPiece: (pcm: FloatArray, frames: Int, channels: Int, rate: Int, volume: Float) -> Unit,
    /** Not on the main thread. */
    private val onEnd: () -> Unit,
) {
    @Volatile private var leaving = false
    @Volatile private var cut = false

    /** Fades out, or with [now] breaks off. */
    fun stop(now: Boolean = false) { leaving = true; if (now) cut = true }

    fun start() = apply {
        thread(name = "dj-sound") {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            try { open().use(::play) } catch (e: Exception) { Log.w("KlipzuDj", "a sound didn't play", e) } finally { onEnd() }
        }
    }

    private fun play(sound: SoundSource) {
        var track: AudioTrack? = null
        var call = false
        var on: AudioDeviceInfo? = null
        var gain = 1f
        var shorts = ShortArray(0)
        var played = 0L
        try {
            while (!cut) {
                val pcm = sound.next() ?: if (loops && !leaving) { sound.rewind(); sound.next() ?: break } else break
                val rate = sound.rate
                val channels = sound.channels
                val out = track?.takeIf { call == inCall() && it.sampleRate == rate && it.channelCount == channels } ?: run {
                    track?.release()
                    call = inCall()
                    on = null
                    make(rate, channels, call).also { track = it; it.play() }
                }
                device().let { if (it != on) { on = it; out.setPreferredDevice(it) } }
                val frames = pcm.size / channels
                if (leaving) for (f in 0 until frames) {
                    gain = (gain - 1f / (fade * rate)).coerceAtLeast(0f)
                    for (c in 0 until channels) pcm[f * channels + c] *= gain
                }
                val v = volume.coerceIn(0f, 1f)
                if (shorts.size < pcm.size) shorts = ShortArray(pcm.size)
                for (i in pcm.indices) shorts[i] = (pcm[i] * v * 32767f).toInt().coerceIn(-32768, 32767).toShort()
                onPiece(pcm, frames, channels, rate, v)
                if (out.write(shorts, 0, pcm.size) < 0) break
                played += frames * 1000L / rate
                if (gain == 0f) break
            }
            // What was written last is still on its way out.
            track?.takeIf { !cut }?.let { it.stop(); Thread.sleep(it.bufferSizeInFrames * 1000L / it.sampleRate + 150) }
        } finally {
            track?.release()
            Log.i("KlipzuDj", "sound $name played for $played ms")
        }
    }

    private fun make(rate: Int, channels: Int, call: Boolean): AudioTrack {
        val mask = if (channels == 2) AudioFormat.CHANNEL_OUT_STEREO else AudioFormat.CHANNEL_OUT_MONO
        val size = maxOf(AudioTrack.getMinBufferSize(rate, mask, AudioFormat.ENCODING_PCM_16BIT), rate / 8 * 2 * channels)
        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(if (call) AudioAttributes.USAGE_VOICE_COMMUNICATION else AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
            )
            .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(mask).build())
            .setBufferSizeInBytes(size).setTransferMode(AudioTrack.MODE_STREAM).build()
    }
}

/** Finds out how loud a sound is, and where it begins and ends, so every imported sound fits the others. */
internal class SoundMeter {
    private var peak = 0f
    private var loudest = 0.0
    private var sum = 0.0
    private var count = 0
    private var frames = 0L
    /** The part that isn't silence, in frames. */
    var from = -1L; private set
    var to = 0L; private set

    fun feed(pcm: FloatArray, channels: Int, rate: Int) {
        val window = rate * 2 / 5
        for (f in 0 until pcm.size / channels) {
            var top = 0f
            for (c in 0 until channels) { val x = pcm[f * channels + c]; top = maxOf(top, abs(x)); sum += x * x / channels }
            if (top > SILENCE) { if (from < 0) from = frames; to = frames + 1 }
            peak = maxOf(peak, top)
            frames++
            if (++count == window) { loudest = maxOf(loudest, sum / window); sum = 0.0; count = 0 }
        }
    }

    /** How much louder to make it: as loud as the built-in sounds, but never distorted. */
    fun gain(): Float {
        val rms = kotlin.math.sqrt(maxOf(loudest, if (count > 0) sum / maxOf(count, 4_000) else 0.0)).toFloat()
        if (rms <= 0f || peak <= 0f) return 1f
        return minOf(LOUD / rms, 0.95f / peak).coerceAtMost(8f)
    }

    private companion object {
        const val SILENCE = 0.006f
        /** About -13 dB. */
        const val LOUD = 0.224f
    }
}
