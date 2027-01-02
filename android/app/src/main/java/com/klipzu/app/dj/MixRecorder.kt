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
import kotlinx.coroutines.channels.Channel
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
        /** Where its last piece went: a source that is new here starts at the current time. */
        internal var home: MixTimeline? = null
        internal var pos = 0L
        internal var fresh = true
        /** Its place was measured ([place]), so it isn't guessed from the time its pieces arrive. */
        internal var placed = false
        internal var gain = -1f
        /** Where the next output frame falls between input frames, for sounds with another sample rate. */
        internal var phase = 0.0
        internal var lastL = 0f
        internal var lastR = 0f
    }

    /** Long enough for a whole short sound at once, see [PartySfxBoard]. */
    private val size = rate * 12
    private val ring = FloatArray(size * 2)
    private var read = 0L
    private val limiter = PeakLimiter(rate)
    /** A source starts this far ahead, about as long as a deck's own buffer, so a late piece leaves no hole. */
    private val lead = rate / 10L

    /** The source stopped or jumped: its next piece starts at the current time again. */
    @Synchronized fun restart(source: Source) { source.fresh = true }

    /** The next piece of the source starts at [at]. */
    @Synchronized fun place(source: Source, at: Long) {
        source.home = this
        source.pos = at
        source.fresh = false
        source.placed = true
        source.phase = 1.0
    }

    @Synchronized fun write(source: Source, pcm: FloatArray, frames: Int, channels: Int, srcRate: Int, gain: Float, now: Long) {
        if (frames <= 0 || srcRate <= 0) return
        if (source.home !== this) { source.home = this; source.fresh = true; source.gain = -1f }
        if (source.fresh || !source.placed && source.pos < now) {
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

    /** Writes up to [out].size/2 frames of finished 16-bit stereo sound up to [now] into [out], returning shorts written. */
    @Synchronized fun takeInto(out: ShortArray, now: Long): Int {
        val avail = (now - read).coerceIn(0, size.toLong()).toInt()
        val frames = minOf(avail, out.size / 2)
        for (f in 0 until frames) {
            val o = ((read % size) * 2).toInt()
            val l = ring[o]; val r = ring[o + 1]
            ring[o] = 0f; ring[o + 1] = 0f
            val g = limiter.next(max(abs(l), abs(r)))
            out[f * 2] = (l * g * 32767f).toInt().coerceIn(-32768, 32767).toShort()
            out[f * 2 + 1] = (r * g * 32767f).toInt().coerceIn(-32768, 32767).toShort()
            read++
        }
        return frames * 2
    }

    /** Discards frames up to [now] without allocating. */
    @Synchronized fun discardTo(now: Long) {
        val frames = (now - read).coerceIn(0, size.toLong()).toInt()
        for (f in 0 until frames) {
            val o = ((read % size) * 2).toInt()
            ring[o] = 0f; ring[o + 1] = 0f
            read++
        }
    }

    /** The finished sound up to [now], as 16-bit stereo. */
    @Synchronized fun take(now: Long): ShortArray {
        val frames = (now - read).coerceIn(0, size.toLong()).toInt()
        val out = ShortArray(frames * 2)
        takeInto(out, now)
        return out
    }
}

/**
 * Puts a deck in the recording where you hear it. A phone takes a different time to start sounding on every play
 * and jump, so the sound is held back until the player has measured where it is. Runs on the player's thread.
 */
class DeckFeed(private val run: () -> MixRecorder.Run?) {
    private class Piece(val pcm: FloatArray, val frames: Int, val channels: Int, val rate: Int, val gain: Float)

    private val source = MixTimeline.Source()
    private val held = ArrayList<Piece>()
    private var last: MixRecorder.Run? = null
    private var holding = true
    private var speed = 1f
    private var playing = false
    /** Song time (µs) at the last jump, or -1 when it isn't known yet, and how much of the song came out since. */
    private var start = -1L
    private var out = 0.0
    /** Recording frames given to the timeline or held, and where in the recording number 0 would be. */
    private var frames = 0.0
    private var zero = 0L
    private var since = 0L
    private var heldFrom = 0.0
    private var lastReading = 0L
    private val readings = ArrayList<Long>()

    private fun hold(now: Long) {
        holding = true
        since = now
        heldFrom = frames
        held.clear()
        readings.clear()
    }

    private fun current(): MixRecorder.Run? {
        val r = run()
        if (r !== last) { last = r; hold(r?.now() ?: 0) }
        return r
    }

    /** Puts what was held back in the recording. */
    private fun letGo(r: MixRecorder.Run, first: Long) {
        zero = first - heldFrom.toLong()
        r.timeline.place(source, first)
        for (p in held) r.timeline.write(source, p.pcm, p.frames, p.channels, p.rate, p.gain, 0)
        held.clear()
        holding = false
    }

    /** Stops waiting for a measurement: about as long as a deck's own buffer. */
    private fun guess(r: MixRecorder.Run) { if (holding && held.isNotEmpty()) letGo(r, since + r.timeline.rate / 10) }

    fun onSpeed(to: Float) { speed = to }

    /** The player threw away its sound: what comes next is from somewhere else in the song. */
    fun onJump() {
        start = -1
        out = 0.0
        val r = current() ?: return
        if (playing) guess(r)
        hold(r.now())
    }

    fun onSong(us: Long) { if (start < 0) start = us }

    fun onPlay() {
        if (playing) return
        playing = true
        val r = current() ?: return
        // What was made ready while paused is heard from now on.
        if (held.isEmpty()) hold(r.now()) else since = r.now()
    }

    fun onPause() {
        if (!playing) return
        current()?.let(::guess)
        playing = false
        readings.clear()
    }

    fun onPcm(pcm: FloatArray, n: Int, channels: Int, rate: Int, gain: Float) {
        out += n * 1e6 / rate * speed
        val r = current() ?: return
        frames += n.toDouble() * r.timeline.rate / rate
        if (!holding) { r.timeline.write(source, pcm, n, channels, rate, gain, 0); return }
        if (held.isEmpty()) since = r.now()
        held += Piece(pcm.copyOf(n * channels), n, channels, rate, gain)
        if (playing && r.now() - since > r.timeline.rate) guess(r)
    }

    /** [us] of the song is heard now. */
    fun onHeard(us: Long) {
        val r = current() ?: return
        val now = r.now()
        val ms = r.timeline.rate / 1000
        // The first readings after a start are the least exact.
        if (!playing || start < 0 || us <= start || now - since < 200 * ms || now - lastReading in 0 until 40 * ms) return
        lastReading = now
        readings += (now + (start + out - us) / speed * r.timeline.rate / 1e6 - frames).toLong()
        if (readings.size < 9) return
        val at = readings.sorted()[readings.size / 2]
        readings.clear()
        if (holding) {
            letGo(r, at + heldFrom.toLong())
        } else if (abs(at - zero) > 20 * ms) {
            // The phone fell behind and the sound broke off for a moment.
            zero = at
            r.timeline.place(source, at + frames.toLong())
        }
    }
}

/** Records the mix as it plays and saves it as an .m4a in Music/Klipzu. */
class MixRecorder(context: Context) {
    private val app = context.applicationContext

    class Run(internal val timeline: MixTimeline, private val clock: () -> Long) {
        /** When the recording was stopped, or -1. */
        @Volatile internal var end = -1L
        internal val chapters = ArrayList<TrackChapter>()
        /** Frames since the recording began. */
        fun now() = clock()
    }

    @Volatile private var run: Run? = null
    /** The recording that is being made, if any. */
    fun run(): Run? = run
    private var job: Job? = null
    val recording get() = run != null
    /** How far the recording is. */
    fun nowMs() = run?.let { it.now() * 1000 / it.timeline.rate } ?: 0L

    @Volatile var lastChapters: List<TrackChapter> = emptyList()
        private set

    /** Logs a track change timestamp into the active recording's chapter list. */
    fun recordChapter(title: String, artist: String = "", bpm: Int = 0, key: String = "") {
        val r = run ?: return
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty()) return
        val atMs = (r.now() * 1000L / r.timeline.rate).coerceAtLeast(0L)
        synchronized(r.chapters) {
            val prev = r.chapters.lastOrNull()
            if (prev != null && prev.title.equals(cleanTitle, ignoreCase = true) && prev.artist.equals(artist.trim(), ignoreCase = true)) {
                return
            }
            r.chapters += TrackChapter(
                title = cleanTitle,
                artist = artist.trim(),
                startedAtMs = if (r.chapters.isEmpty()) 0L else atMs,
                bpm = bpm.toFloat(),
                key = key,
            )
        }
    }

    fun chaptersSnapshot(): List<TrackChapter> {
        val r = run ?: return lastChapters
        return synchronized(r.chapters) { r.chapters.toList() }
    }

    /** Adds sound to the recording, if there is one. Any thread. */
    fun write(source: MixTimeline.Source, pcm: FloatArray, frames: Int, channels: Int, rate: Int, gain: Float) {
        val r = run ?: return
        r.timeline.write(source, pcm, frames, channels, rate, gain, r.now())
    }

    fun restart(source: MixTimeline.Source) { run?.timeline?.restart(source) }

    /** [done] gets the saved file, or null if it couldn't be saved. It's called on the main thread. */
    fun start(sources: List<MixTimeline.Source>, done: (MediaSaver.Saved?) -> Unit) {
        if (run != null) return
        val timeline = MixTimeline()
        val began = System.nanoTime()
        val r = Run(timeline) { ((System.nanoTime() - began) * 1e-9 * timeline.rate).toLong() }
        sources.forEach { r.timeline.restart(it); it.gain = -1f }
        run = r
        // Not tied to the screen: a recording is still saved when you close DJ Studio.
        job = saving.launch {
            val saved = runCatching {
                val dir = File(app.cacheDir, "dj_mix").apply { mkdirs() }
                // Left behind if the phone stopped Klipzu while it was recording.
                dir.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 3_600_000 }?.forEach { it.delete() }
                val baseName = "DJ Mix ${SimpleDateFormat("yyyy-MM-dd HH.mm.ss", Locale.US).format(Date())}"
                val name = "$baseName.m4a"
                val file = File(dir, name)
                val writer = AacWriter(file, r.timeline.rate)
                try {
                    // Bounded buffer prevents OOM if the hardware AAC encoder stalls while still smoothing spikes.
                    val pieces = Channel<ShortArray>(64)
                    val taking = launch {
                        try {
                            while (r.end < 0) {
                                delay(100)
                                // Not up to now: a deck that just started still has to be put in place.
                                if (r.end < 0) pieces.send(r.timeline.take(r.now() - r.timeline.rate * 3 / 2))
                            }
                            // One take is never more than the timeline holds.
                            do { val last = r.timeline.take(r.end); pieces.send(last) } while (last.isNotEmpty())
                        } finally {
                            pieces.close()
                        }
                    }
                    try { for (p in pieces) writer.write(p) } finally { taking.cancel() }
                } catch (t: Throwable) {
                    runCatching { writer.finish() }
                    file.delete()
                    throw t
                }
                writer.finish()
                val recordedChapters = synchronized(r.chapters) { r.chapters.toList() }
                lastChapters = recordedChapters
                if (recordedChapters.isNotEmpty()) {
                    runCatching {
                        val chaptersDir = File(app.filesDir, "dj/chapters").apply { mkdirs() }
                        File(chaptersDir, "$baseName.chapters.txt").writeText(
                            YouTubeChapters.format(recordedChapters),
                            Charsets.UTF_8,
                        )
                    }
                }
                MediaSaver.save(app, file, name).also { if (it == null) file.delete() }
            }.onFailure { Log.w("KlipzuDj", "couldn't record the mix", it) }.getOrNull()
            if (run === r) run = null
            launch(Dispatchers.Main) { done(saved) }
        }
    }

    fun stop() {
        run?.let { it.end = it.now() }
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
        var idle = 0
        while (at < pcm.size) {
            val i = codec.dequeueInputBuffer(10_000)
            if (i >= 0) {
                idle = 0
                val buf = codec.getInputBuffer(i)!!.order(ByteOrder.nativeOrder()).asShortBuffer()
                val n = minOf(buf.remaining(), pcm.size - at) / 2 * 2
                buf.put(pcm, at, n)
                codec.queueInputBuffer(i, 0, n * 2, frames * 1_000_000 / rate, 0)
                at += n
                frames += n / 2
            } else if (++idle > 200) {
                throw IllegalStateException("AAC encoder stalled while writing")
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
            var tries = 0
            while (i < 0 && ++tries <= 200) { drain(false); i = codec.dequeueInputBuffer(10_000) }
            if (i >= 0) {
                codec.queueInputBuffer(i, 0, 0, frames * 1_000_000 / rate, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                drain(true)
            }
            if (track >= 0 && frames > 0) runCatching { muxer.stop() }
        } finally {
            runCatching { codec.stop() }
            codec.release()
            muxer.release()
        }
    }
}
