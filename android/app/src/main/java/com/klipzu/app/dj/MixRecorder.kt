package com.klipzu.app.dj

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.util.Log
import com.klipzu.app.audio.PeakLimiter
import com.klipzu.app.download.MediaSaver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

/**
 * Adds up sounds that arrive from different places at their own pace (two decks, the mic, the pads) into
 * one stereo recording. Pure, so it's unit tested; all times are frames since the recording began.
 */
class MixTimeline(val rate: Int = 48_000) {
    /** One thing that makes sound. Its pieces are placed right after each other for as long as it keeps up. */
    class Source {
        internal var pos = 0L
        internal var fresh = true
        internal var gain = -1f
        /** Where the next output frame falls between input frames, for sounds with another sample rate. */
        internal var phase = 0.0
        internal var lastL = 0f
        internal var lastR = 0f
    }

    private val size = rate * 4
    private val ring = FloatArray(size * 2)
    private var read = 0L
    private val limiter = PeakLimiter(rate)
    /** A source starts this far ahead, about as long as a deck's own buffer, so a late piece leaves no hole. */
    private val lead = rate / 10L

    /** The source stopped or jumped: its next piece starts at the current time again. */
    @Synchronized fun restart(source: Source) { source.fresh = true }

    @Synchronized fun write(source: Source, pcm: FloatArray, frames: Int, channels: Int, srcRate: Int, gain: Float, now: Long) {
        if (frames <= 0 || srcRate <= 0) return
        if (source.fresh || source.pos < now) {
            source.pos = now + lead
            source.fresh = false
            source.phase = 0.0
            source.lastL = pcm[0]
            source.lastR = pcm[if (channels >= 2) 1 else 0]
        }
        val from = if (source.gain < 0f) gain else source.gain
        source.gain = gain
        val step = srcRate.toDouble() / rate
        var x = source.phase // 0 is the last frame of the previous piece, 1 the first of this one
        while (x < frames) {
            val i = x.toInt()
            val f = (x - i).toFloat()
            val aL = if (i == 0) source.lastL else pcm[(i - 1) * channels]
            val aR = if (i == 0) source.lastR else pcm[(i - 1) * channels + if (channels >= 2) 1 else 0]
            val bL = pcm[i * channels]
            val bR = pcm[i * channels + if (channels >= 2) 1 else 0]
            val g = from + (gain - from) * (x / frames).toFloat()
            if (source.pos >= read && source.pos < read + size) {
                val o = ((source.pos % size) * 2).toInt()
                ring[o] += (aL + (bL - aL) * f) * g
                ring[o + 1] += (aR + (bR - aR) * f) * g
            }
            source.pos++
            x += step
        }
        source.phase = x - frames
        source.lastL = pcm[(frames - 1) * channels]
        source.lastR = pcm[(frames - 1) * channels + if (channels >= 2) 1 else 0]
    }

    /** The finished sound up to [now], as 16-bit stereo. */
    @Synchronized fun take(now: Long): ShortArray {
        val frames = (now - read).coerceIn(0, size.toLong()).toInt()
        val out = ShortArray(frames * 2)
        for (f in 0 until frames) {
            val o = ((read % size) * 2).toInt()
            val l = ring[o]; val r = ring[o + 1]
            ring[o] = 0f; ring[o + 1] = 0f
            val g = limiter.next(max(abs(l), abs(r)))
            out[f * 2] = (l * g * 32767f).toInt().coerceIn(-32768, 32767).toShort()
            out[f * 2 + 1] = (r * g * 32767f).toInt().coerceIn(-32768, 32767).toShort()
            read++
        }
        return out
    }
}

/** Records the mix as it plays and saves it as an .m4a in Music/Klipzu. */
class MixRecorder(context: Context) {
    private val app = context.applicationContext

    private class Run(val timeline: MixTimeline, val startNs: Long) {
        @Volatile var stop = false
        fun now() = ((System.nanoTime() - startNs) * 1e-9 * timeline.rate).toLong()
    }

    @Volatile private var run: Run? = null
    private var job: Job? = null
    val recording get() = run != null
    /** How far the recording is. */
    fun nowMs() = run?.let { it.now() * 1000 / it.timeline.rate } ?: 0L

    /** Adds sound to the recording, if there is one. Any thread. */
    fun write(source: MixTimeline.Source, pcm: FloatArray, frames: Int, channels: Int, rate: Int, gain: Float) {
        val r = run ?: return
        r.timeline.write(source, pcm, frames, channels, rate, gain, r.now())
    }

    fun restart(source: MixTimeline.Source) { run?.timeline?.restart(source) }

    /** [done] gets the saved file, or null if it couldn't be saved. It's called on the main thread. */
    fun start(sources: List<MixTimeline.Source>, done: (MediaSaver.Saved?) -> Unit) {
        if (run != null) return
        val r = Run(MixTimeline(), System.nanoTime())
        sources.forEach { r.timeline.restart(it); it.gain = -1f }
        run = r
        // Not tied to the screen: a recording is still saved when you close DJ Studio.
        job = saving.launch {
            val saved = runCatching {
                val dir = File(app.cacheDir, "dj_mix").apply { mkdirs() }
                // Left behind if the phone stopped Klipzu while it was recording.
                dir.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 3_600_000 }?.forEach { it.delete() }
                val name = "DJ Mix ${SimpleDateFormat("yyyy-MM-dd HH.mm.ss", Locale.US).format(Date())}.m4a"
                val file = File(dir, name)
                val writer = AacWriter(file, r.timeline.rate)
                try {
                    while (!r.stop) {
                        delay(100)
                        writer.write(r.timeline.take(r.now()))
                    }
                } finally {
                    writer.finish()
                }
                MediaSaver.save(app, file, name)
            }.onFailure { Log.w("KlipzuDj", "couldn't record the mix", it) }.getOrNull()
            if (run === r) run = null
            launch(Dispatchers.Main) { done(saved) }
        }
    }

    fun stop() {
        run?.stop = true
        run = null
    }

    private companion object { val saving = CoroutineScope(SupervisorJob() + Dispatchers.IO) }
}

/** Writes 16-bit stereo sound to an .m4a file. */
private class AacWriter(file: File, private val rate: Int) {
    private val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
    private val muxer: MediaMuxer
    private val info = MediaCodec.BufferInfo()
    private var track = -1
    private var frames = 0L

    init {
        try {
            codec.configure(
                MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, 2).apply {
                    setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                    setInteger(MediaFormat.KEY_BIT_RATE, 192_000)
                },
                null, null, MediaCodec.CONFIGURE_FLAG_ENCODE,
            )
            codec.start()
            muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        } catch (t: Throwable) {
            codec.release()
            throw t
        }
    }

    fun write(pcm: ShortArray) {
        var at = 0
        while (at < pcm.size) {
            val i = codec.dequeueInputBuffer(10_000)
            if (i >= 0) {
                val buf = codec.getInputBuffer(i)!!.order(ByteOrder.nativeOrder()).asShortBuffer()
                val n = minOf(buf.remaining(), pcm.size - at) / 2 * 2
                buf.put(pcm, at, n)
                codec.queueInputBuffer(i, 0, n * 2, frames * 1_000_000 / rate, 0)
                at += n
                frames += n / 2
            }
            drain(false)
        }
    }

    private fun drain(toEnd: Boolean) {
        var idle = 0
        while (true) {
            val o = codec.dequeueOutputBuffer(info, if (toEnd) 10_000 else 0)
            when {
                o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> { track = muxer.addTrack(codec.outputFormat); muxer.start() }
                o >= 0 -> {
                    if (info.size > 0 && track >= 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        muxer.writeSampleData(track, codec.getOutputBuffer(o)!!, info)
                    }
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
                !toEnd || ++idle > 200 -> return
            }
        }
    }

    fun finish() {
        try {
            var i = codec.dequeueInputBuffer(10_000)
            while (i < 0) { drain(false); i = codec.dequeueInputBuffer(10_000) }
            codec.queueInputBuffer(i, 0, 0, frames * 1_000_000 / rate, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            drain(true)
            if (track >= 0) muxer.stop()
        } finally {
            runCatching { codec.stop() }
            codec.release()
            muxer.release()
        }
    }
}
