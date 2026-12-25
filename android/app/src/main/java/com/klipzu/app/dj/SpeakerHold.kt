package com.klipzu.app.dj

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioRouting
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import com.klipzu.app.data.Diagnostics

/**
 * Keeps the music on the speaker you chose. Android only holds on to a choice while something plays there, and every
 * jump and every new song is a new sound: in between, the phone would go back to the earbuds. So a sound of pure
 * silence plays on for as long as the DJ does. Main thread only.
 */
internal class SpeakerHold {
    private val main = Handler(Looper.getMainLooper())
    private var device: AudioDeviceInfo? = null
    private var track: AudioTrack? = null
    private var tries = 0

    /** Holds on to [to], or lets go with null. Cheap to call again and again. */
    fun keep(to: AudioDeviceInfo?) {
        if (to?.id == device?.id) return
        letGo()
        tries = 0
        device = to
        if (to != null) start(to)
    }

    private fun letGo() {
        main.removeCallbacksAndMessages(null)
        track?.let { runCatching { it.stop() }; it.release() }
        track = null
    }

    private fun start(to: AudioDeviceInfo) {
        val silence = ShortArray(RATE)
        track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(silence.size * 2).setTransferMode(AudioTrack.MODE_STATIC).build()
        }.getOrNull()?.also { t ->
            runCatching {
                t.write(silence, 0, silence.size)
                t.setLoopPoints(0, silence.size, -1)
                t.setPreferredDevice(to)
                t.addOnRoutingChangedListener(AudioRouting.OnRoutingChangedListener { moved(it.routedDevice) }, main)
                t.play()
            }
        }
    }

    /** The phone moved the sound. When that's not where you want it, ask again, but don't fight over it forever. */
    private fun moved(now: AudioDeviceInfo?) {
        val want = device ?: return
        if (now == null || now.id == want.id) return
        Diagnostics.log("dj", "the phone moved the music from speaker type ${want.type} to ${now.type}")
        if (tries++ >= TRIES) return
        main.removeCallbacksAndMessages(null)
        main.postDelayed({ if (device === want) { letGo(); start(want) } }, 400L * tries)
    }

    private companion object {
        const val RATE = 48_000
        const val TRIES = 5
    }
}
