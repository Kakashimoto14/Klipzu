package com.klipzu.app.dj

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.os.Process
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.concurrent.thread
import kotlin.math.abs

/**
 * Plays the mix on one more speaker, next to the one Android plays it on: the phone's own beside a Bluetooth one,
 * for example. Android never plays an app on two Bluetooth speakers unless the phone itself can.
 *
 * The decks put their sound on a timeline where you hear it, as for a recording, so this only has to play that
 * timeline on time. A Bluetooth speaker is a quarter of a second late, which gives this one time to get the sound first.
 */
class SecondSpeaker(context: Context) {
    private val app = context.applicationContext

    /** The speaker that plays along, by its id, or null. */
    var playing by mutableStateOf<Int?>(null)
        private set
    /** How much later (ms) this speaker should sound, for when the two are not quite together. */
    @Volatile var later = 0
    @Volatile private var run: MixRecorder.Run? = null
    private var playThread: Thread? = null
    @Volatile private var activeTrack: AudioTrack? = null

    fun run(): MixRecorder.Run? = run

    internal fun write(source: MixTimeline.Source, pcm: FloatArray, frames: Int, channels: Int, rate: Int, volume: Float) {
        val r = run ?: return
        r.timeline.write(source, pcm, frames, channels, rate, volume, r.now())
    }

    /** False when the phone won't. */
    fun start(device: AudioDeviceInfo): Boolean {
        stop()
        val timeline = MixTimeline()
        val rate = timeline.rate
        val format = AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build()
        val size = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(rate / 20 * 4)
        val track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(format).setBufferSizeInBytes(size).setTransferMode(AudioTrack.MODE_STREAM).build()
        }.getOrNull()
        if (track == null || track.state != AudioTrack.STATE_INITIALIZED || !track.setPreferredDevice(device)) { track?.release(); return false }
        val began = System.nanoTime()
        val r = MixRecorder.Run(timeline) { ((System.nanoTime() - began) * 1e-9 * rate).toLong() }
        run = r
        activeTrack = track
        playing = device.id
        playThread = thread(name = "second-speaker") {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            try { play(track, r) { began + (it * 1e9 / rate).toLong() } } catch (e: Exception) { Log.w("KlipzuDj", "the second speaker stopped", e) } finally {
                if (activeTrack === track) activeTrack = null
                runCatching { track.stop() }
                track.release()
            }
        }
        return true
    }

    private fun play(track: AudioTrack, r: MixRecorder.Run, timeOf: (Long) -> Long) {
        val rate = r.timeline.rate
        val block = rate / 100
        val silence = ShortArray(block * 2)
        val pcmBuf = ShortArray(block * 2)
        val stamp = AudioTimestamp()
        /** Frames of the timeline taken, and frames given to the speaker. */
        var taken = r.now() + rate / 20
        var given = 0L
        r.timeline.discardTo(taken)
        track.play()
        var next = 0
        while (run === r) {
            if (++next % 25 == 0 && track.getTimestamp(stamp) && stamp.framePosition > 0) {
                // The frame that is given now will be heard when everything before it has been.
                val heardAt = stamp.nanoTime + ((given - stamp.framePosition) * 1e9 / rate).toLong()
                val off = ((heardAt - timeOf(taken)) * 1e-9 * rate).toLong() - later * rate / 1000L
                if (abs(off) > rate / 80) {
                    // Too late: leave a bit out. Too early: wait a bit.
                    if (off > 0) { taken += off; r.timeline.discardTo(taken) } else {
                        var wait = -off
                        while (wait > 0 && run === r) { val n = minOf(wait, block.toLong()).toInt(); track.write(silence, 0, n * 2); given += n; wait -= n }
                    }
                }
            }
            taken += block
            val written = r.timeline.takeInto(pcmBuf, taken)
            if (written > 0) {
                if (track.write(pcmBuf, 0, written) < 0) break
                given += written / 2
            }
        }
    }

    fun stop() {
        run = null
        playing = null
        val tr = activeTrack
        activeTrack = null
        runCatching { tr?.stop() }
        val t = playThread
        playThread = null
        if (t != null && t !== Thread.currentThread()) {
            t.interrupt()
            // Avoid blocking the Main UI thread with Thread.join; the audio thread exits cleanly on run == null.
            if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
                runCatching { t.join(150) }
            }
        }
    }
}
