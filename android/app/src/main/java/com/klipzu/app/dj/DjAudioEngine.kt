package com.klipzu.app.dj

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.PresetReverb
import android.media.audiofx.Virtualizer
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Pure equal-power crossfader & DJ math helpers (100% JVM-testable).
 */
object DjMath {
    /**
     * Equal-power crossfade gains for [crossfader] in `0f..1f` (`0f` = full Deck A, `1f` = full Deck B).
     * Keeps perceived loudness constant across center mix (`cos(pi/4) = sin(pi/4) ≈ 0.707`, sum of squares = 1.0).
     */
    fun equalPowerGains(crossfader: Float): Pair<Float, Float> {
        val x = crossfader.coerceIn(0f, 1f)
        val angle = x * (PI / 2.0)
        return cos(angle).toFloat() to sin(angle).toFloat()
    }

    /** Estimates BPM from a rolling list of tap timestamps in milliseconds. */
    fun bpmFromTaps(tapsMs: List<Long>): Int? {
        if (tapsMs.size < 2) return null
        val intervals = tapsMs.zipWithNext { a, b -> b - a }.filter { it in 220L..2000L }
        if (intervals.isEmpty()) return null
        val avgMs = intervals.average()
        return (60_000.0 / avgMs).toInt().coerceIn(45, 220)
    }
}

/** Hardware DSP effect rack bound to a deck's ExoPlayer `audioSessionId`. */
@Suppress("DEPRECATION")
class DeckEffectRack {
    private var sessionId: Int = 0
    private var bassBoost: BassBoost? = null
    private var equalizer: Equalizer? = null
    private var virtualizer: Virtualizer? = null
    private var reverb: PresetReverb? = null

    fun attach(audioSessionId: Int) {
        if (audioSessionId == 0 || audioSessionId == sessionId) return
        release()
        sessionId = audioSessionId
        runCatching {
            bassBoost = BassBoost(0, audioSessionId).apply { enabled = true }
        }
        runCatching {
            equalizer = Equalizer(0, audioSessionId).apply { enabled = true }
        }
        runCatching {
            virtualizer = Virtualizer(0, audioSessionId).apply { enabled = true }
        }
        runCatching {
            reverb = PresetReverb(0, audioSessionId).apply {
                preset = PresetReverb.PRESET_NONE
                enabled = false
            }
        }
    }

    fun applySettings(
        bassStrength: Float,       // 0f..1f
        virtualizerStrength: Float, // 0f..1f
        lowDb: Float,              // -1f..1f
        midDb: Float,              // -1f..1f
        highDb: Float,             // -1f..1f
        reverbPreset: Short,       // PresetReverb.PRESET_*
    ) {
        runCatching {
            bassBoost?.let { bb ->
                val v = (bassStrength.coerceIn(0f, 1f) * 1000f).toInt().toShort()
                bb.enabled = v > 0
                if (bb.strengthSupported) bb.setStrength(v)
            }
        }
        runCatching {
            virtualizer?.let { vz ->
                val v = (virtualizerStrength.coerceIn(0f, 1f) * 1000f).toInt().toShort()
                vz.enabled = v > 0
                if (vz.strengthSupported) vz.setStrength(v)
            }
        }
        runCatching {
            equalizer?.let { eq ->
                val bands = eq.numberOfBands.toInt()
                if (bands > 0) {
                    val range = eq.bandLevelRange
                    val minLv = range[0].toInt()
                    val maxLv = range[1].toInt()
                    for (b in 0 until bands) {
                        val norm = when {
                            b == 0 -> lowDb
                            b == bands - 1 -> highDb
                            bands >= 5 && b == 1 -> lowDb * 0.65f + midDb * 0.35f
                            bands >= 5 && b == bands - 2 -> highDb * 0.65f + midDb * 0.35f
                            else -> midDb
                        }.coerceIn(-1f, 1f)
                        val level = if (norm >= 0f) (norm * maxLv).toInt() else (-norm * minLv).toInt()
                        eq.setBandLevel(b.toShort(), level.coerceIn(minLv, maxLv).toShort())
                    }
                }
            }
        }
        runCatching {
            reverb?.let { rv ->
                rv.preset = reverbPreset
                rv.enabled = reverbPreset != PresetReverb.PRESET_NONE
            }
        }
    }

    fun release() {
        runCatching { bassBoost?.release() }; bassBoost = null
        runCatching { equalizer?.release() }; equalizer = null
        runCatching { virtualizer?.release() }; virtualizer = null
        runCatching { reverb?.release() }; reverb = null
        sessionId = 0
    }
}

/** Synthesizes crisp offline 16-bit PCM party SFX pads via AudioTrack (zero external assets). */
object PartySfx {
    enum class Pad(val label: String, val tag: String) {
        AIRHORN("Airhorn", "HYPE"),
        SUB_DROP("Sub Drop", "808"),
        RISER("Riser", "BUILD"),
        LASER("Laser", "ZAP"),
        SCRATCH("Scratch", "VINYL"),
        SIREN("Dub Siren", "PARTY"),
        KICK("Club Kick", "BOOM"),
        CLAP("Crowd Clap", "SNAP"),
    }

    private const val SAMPLE_RATE = 44_100
    private val cache = HashMap<Pad, ShortArray>()

    fun trigger(scope: CoroutineScope, pad: Pad, volume: Float = 0.85f) {
        scope.launch(Dispatchers.Default) {
            val pcm = synchronized(cache) { cache.getOrPut(pad) { synthesize(pad) } }
            val minBuf = AudioTrack.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            ).coerceAtLeast(pcm.size * 2)
            val track = runCatching {
                AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(SAMPLE_RATE)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .setBufferSizeInBytes(maxOf(minBuf, pcm.size * 2))
                    .build()
            }.getOrNull() ?: return@launch

            runCatching {
                track.setVolume(volume.coerceIn(0f, 1f))
                track.write(pcm, 0, pcm.size)
                track.play()
                val durationMs = (pcm.size * 1000L) / SAMPLE_RATE + 120L
                Thread.sleep(durationMs)
                track.stop()
                track.release()
            }.onFailure { runCatching { track.release() } }
        }
    }

    private fun synthesize(pad: Pad): ShortArray = when (pad) {
        Pad.AIRHORN -> buildPcm(0.95) { t, dur ->
            val env = (t / 0.02).coerceAtMost(1.0) * ((dur - t) / 0.14).coerceIn(0.0, 1.0)
            // Classic reggae/DJ airhorn detuned brass cluster
            val f1 = 440.0; val f2 = 554.37; val f3 = 659.25; val f4 = 885.0
            val raw = saw(f1 * t) * 0.34 + saw(f2 * t) * 0.28 + saw(f3 * t) * 0.22 + saw(f4 * t) * 0.16
            raw * env * 0.78
        }
        Pad.SUB_DROP -> buildPcm(1.25) { t, dur ->
            val freq = 125.0 * exp(-2.4 * t) + 34.0
            val phase = 2.0 * PI * (34.0 * t + (125.0 / 2.4) * (1.0 - exp(-2.4 * t)))
            val env = (t / 0.01).coerceAtMost(1.0) * exp(-2.1 * t) * ((dur - t) / 0.05).coerceIn(0.0, 1.0)
            sin(phase) * env * 0.95
        }
        Pad.RISER -> buildPcm(1.5) { t, dur ->
            val p = t / dur
            val freq = 160.0 + 1650.0 * p * p
            val env = p * ((dur - t) / 0.06).coerceIn(0.0, 1.0)
            (saw(freq * t) * 0.5 + sin(2.0 * PI * freq * 0.5 * t) * 0.35 + (Random.nextDouble() * 2 - 1) * 0.15 * p) * env * 0.72
        }
        Pad.LASER -> buildPcm(0.45) { t, _ ->
            val freq = 2400.0 * exp(-8.5 * t) + 180.0
            val env = exp(-5.0 * t)
            sin(2.0 * PI * freq * t) * env * 0.85
        }
        Pad.SCRATCH -> buildPcm(0.42) { t, dur ->
            val env = (t / 0.015).coerceAtMost(1.0) * ((dur - t) / 0.04).coerceIn(0.0, 1.0)
            val mod = sin(2.0 * PI * 9.5 * t)
            val freq = 520.0 + 460.0 * mod
            (saw(freq * t) * 0.65 + (Random.nextDouble() * 2 - 1) * 0.18) * env * 0.75
        }
        Pad.SIREN -> buildPcm(1.1) { t, dur ->
            val env = (t / 0.03).coerceAtMost(1.0) * ((dur - t) / 0.12).coerceIn(0.0, 1.0)
            val freq = 720.0 + 360.0 * sin(2.0 * PI * 4.5 * t)
            sin(2.0 * PI * freq * t) * env * 0.76
        }
        Pad.KICK -> buildPcm(0.32) { t, _ ->
            val f = 150.0 * exp(-24.0 * t) + 46.0
            val env = exp(-9.5 * t)
            val click = if (t < 0.008) (Random.nextDouble() * 2 - 1) * 0.4 else 0.0
            (sin(2.0 * PI * f * t) * env + click) * 0.95
        }
        Pad.CLAP -> buildPcm(0.30) { t, _ ->
            val burst = if (t < 0.012 || (t in 0.022..0.034) || (t in 0.044..0.056)) 1.0 else exp(-16.0 * (t - 0.056).coerceAtLeast(0.0))
            (Random.nextDouble() * 2.0 - 1.0) * burst * 0.72
        }
    }

    private fun saw(cycles: Double): Double = 2.0 * (cycles - kotlin.math.floor(cycles + 0.5))

    private fun buildPcm(durationSec: Double, sampleAt: (Double, Double) -> Double): ShortArray {
        val count = (SAMPLE_RATE * durationSec).toInt()
        val out = ShortArray(count)
        for (i in 0 until count) {
            val t = i.toDouble() / SAMPLE_RATE
            val v = sampleAt(t, durationSec).coerceIn(-0.98, 0.98)
            out[i] = (v * Short.MAX_VALUE).toInt().toShort()
        }
        return out
    }
}

/** Represents a real Android audio input or output device (Phone Mic, Bluetooth/EarPods, Wired, USB). */
data class AudioEndpoint(
    val id: Int,
    val name: String,
    val typeLabel: String,
    val isBluetooth: Boolean,
    val deviceInfo: AudioDeviceInfo,
)

/**
 * Live Party Microphone Router:
 * - Enumerates all connected input mics (Phone built-in, Bluetooth EarPods/AirPods/Headsets, Wired, USB)
 *   and active speaker outputs, updating dynamically via [AudioDeviceCallback].
 * - Routes chosen mic via [AudioRecord.setPreferredDevice] (with Bluetooth SCO / communication routing
 *   when a Bluetooth mic/EarPods is picked) to real-time speaker output with adjustable gain, echo,
 *   VU meter level, and auto-ducking signal!
 */
class PartyMicRouter(private val context: Context, private val scope: CoroutineScope) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val _inputs = MutableStateFlow<List<AudioEndpoint>>(emptyList())
    val inputs: StateFlow<List<AudioEndpoint>> = _inputs

    private val _outputs = MutableStateFlow<List<AudioEndpoint>>(emptyList())
    val outputs: StateFlow<List<AudioEndpoint>> = _outputs

    private val _selectedInputId = MutableStateFlow<Int?>(null)
    val selectedInputId: StateFlow<Int?> = _selectedInputId

    private val _active = MutableStateFlow(false)
    val active: StateFlow<Boolean> = _active

    private val _micLevel = MutableStateFlow(0f)
    val micLevel: StateFlow<Float> = _micLevel

    private val _speaking = MutableStateFlow(false)
    val speaking: StateFlow<Boolean> = _speaking

    @Volatile var micGain: Float = 1.4f
    @Volatile var micEcho: Float = 0.25f

    private var loopJob: Job? = null

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) = refreshDevices()
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) = refreshDevices()
    }

    fun startMonitoringDevices() {
        refreshDevices()
        runCatching { audioManager.registerAudioDeviceCallback(deviceCallback, null) }
    }

    fun stopMonitoringDevices() {
        stopMic()
        runCatching { audioManager.unregisterAudioDeviceCallback(deviceCallback) }
    }

    fun refreshDevices() {
        val rawIn = audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)
        val parsedIn = rawIn
            .filter { it.type in SUPPORTED_INPUT_TYPES }
            .distinctBy { it.id }
            .map { info ->
                AudioEndpoint(
                    id = info.id,
                    name = friendlyName(info, isInput = true),
                    typeLabel = typeBadge(info.type),
                    isBluetooth = isBluetoothType(info.type),
                    deviceInfo = info,
                )
            }
            .sortedBy { inputSortPriority(it.deviceInfo.type) }
        _inputs.value = parsedIn

        if (_selectedInputId.value == null || parsedIn.none { it.id == _selectedInputId.value }) {
            _selectedInputId.value = parsedIn.firstOrNull()?.id
        }

        val rawOut = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        _outputs.value = rawOut
            .filter { it.type in SUPPORTED_OUTPUT_TYPES }
            .distinctBy { it.id }
            .map { info ->
                AudioEndpoint(
                    id = info.id,
                    name = friendlyName(info, isInput = false),
                    typeLabel = typeBadge(info.type),
                    isBluetooth = isBluetoothType(info.type),
                    deviceInfo = info,
                )
            }
            .sortedBy { outputSortPriority(it.deviceInfo.type) }
    }

    fun selectInput(endpointId: Int) {
        _selectedInputId.value = endpointId
        if (_active.value) {
            stopMic()
            startMic()
        }
    }

    @SuppressLint("MissingPermission")
    fun startMic(): Boolean {
        if (_active.value) return true
        refreshDevices()
        val chosen = _inputs.value.firstOrNull { it.id == _selectedInputId.value } ?: _inputs.value.firstOrNull()

        // Enable Bluetooth SCO / communication routing if user picked a Bluetooth headset / EarPods mic
        if (chosen?.isBluetooth == true) {
            enableBluetoothMicRoute(chosen.deviceInfo)
        } else {
            disableBluetoothMicRoute()
        }

        val sampleRate = if (chosen?.isBluetooth == true) 16_000 else 44_100
        val minRecBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(2048)

        val audioSource = if (chosen?.isBluetooth == true) {
            MediaRecorder.AudioSource.VOICE_COMMUNICATION
        } else {
            MediaRecorder.AudioSource.MIC
        }

        val recorder = runCatching {
            AudioRecord.Builder()
                .setAudioSource(audioSource)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(sampleRate)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                        .build()
                )
                .setBufferSizeInBytes(minRecBuf * 2)
                .build()
        }.getOrNull() ?: return false

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { recorder.release() }
            return false
        }
        chosen?.deviceInfo?.let { runCatching { recorder.setPreferredDevice(it) } }

        val minPlayBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(2048)

        val player = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(sampleRate)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(minPlayBuf * 2)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }.getOrNull() ?: run {
            runCatching { recorder.release() }
            return false
        }

        // Prefer external Bluetooth A2DP speaker / wired speaker for party output when available
        _outputs.value.firstOrNull {
            it.deviceInfo.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                it.deviceInfo.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                it.deviceInfo.type == AudioDeviceInfo.TYPE_WIRED_HEADSET
        }?.let { out ->
            runCatching { player.setPreferredDevice(out.deviceInfo) }
        }

        _active.value = true
        loopJob = scope.launch(Dispatchers.IO) {
            val chunk = ShortArray(512)
            val delaySamples = (sampleRate * 0.16).toInt().coerceAtLeast(1024)
            val echoRing = FloatArray(delaySamples)
            var ringIdx = 0
            var quietHold = 0
            try {
                recorder.startRecording()
                player.play()
                while (isActive && _active.value) {
                    val n = recorder.read(chunk, 0, chunk.size)
                    if (n <= 0) continue
                    val gain = micGain.coerceIn(0f, 3f)
                    val echoMix = micEcho.coerceIn(0f, 0.7f)
                    var sumSq = 0.0
                    for (i in 0 until n) {
                        val dry = (chunk[i].toFloat() / 32768f) * gain
                        val delayed = echoRing[ringIdx]
                        val wet = dry + delayed * echoMix
                        echoRing[ringIdx] = (dry + delayed * (echoMix * 0.55f)).coerceIn(-0.95f, 0.95f)
                        ringIdx = (ringIdx + 1) % delaySamples
                        // Soft clip limiter to prevent feedback harshness
                        val outF = (wet / (1f + abs(wet) * 0.35f)).coerceIn(-0.96f, 0.96f)
                        sumSq += (dry * dry).toDouble()
                        chunk[i] = (outF * Short.MAX_VALUE).toInt().toShort()
                    }
                    val rms = sqrt(sumSq / n).toFloat().coerceIn(0f, 1f)
                    val level = (rms * 3.2f).coerceIn(0f, 1f)
                    _micLevel.value = level
                    if (level > 0.12f) {
                        quietHold = 18
                        _speaking.value = true
                    } else if (quietHold > 0) {
                        quietHold--
                        if (quietHold == 0) _speaking.value = false
                    }
                    player.write(chunk, 0, n)
                }
            } catch (_: Throwable) {
                // Clean exit on stop or device unplug
            } finally {
                _micLevel.value = 0f
                _speaking.value = false
                runCatching { recorder.stop(); recorder.release() }
                runCatching { player.stop(); player.release() }
            }
        }
        return true
    }

    fun stopMic() {
        _active.value = false
        loopJob?.cancel()
        loopJob = null
        _micLevel.value = 0f
        _speaking.value = false
        disableBluetoothMicRoute()
    }

    private fun enableBluetoothMicRoute(device: AudioDeviceInfo) {
        runCatching {
            if (Build.VERSION.SDK_INT >= 31) {
                val comm = audioManager.availableCommunicationDevices.firstOrNull {
                    it.id == device.id || isBluetoothType(it.type)
                }
                if (comm != null) audioManager.setCommunicationDevice(comm)
            } else {
                @Suppress("DEPRECATION")
                run {
                    audioManager.startBluetoothSco()
                    audioManager.isBluetoothScoOn = true
                }
            }
        }
    }

    private fun disableBluetoothMicRoute() {
        runCatching {
            if (Build.VERSION.SDK_INT >= 31) {
                audioManager.clearCommunicationDevice()
            } else {
                @Suppress("DEPRECATION")
                run {
                    audioManager.isBluetoothScoOn = false
                    audioManager.stopBluetoothSco()
                }
            }
        }
    }

    private fun friendlyName(info: AudioDeviceInfo, isInput: Boolean): String {
        val raw = info.productName?.toString()?.trim()?.takeIf { it.isNotBlank() && !it.equals(Build.MODEL, true) }
        return when (info.type) {
            AudioDeviceInfo.TYPE_BUILTIN_MIC -> "Phone built-in mic"
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Phone speaker"
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> raw?.let { "$it (Bluetooth Mic)" } ?: "Bluetooth EarPods / Headset"
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> raw?.let { "$it (Bluetooth Speaker)" } ?: "Bluetooth Speaker / EarPods"
            AudioDeviceInfo.TYPE_WIRED_HEADSET -> raw ?: if (isInput) "Wired Headset Mic" else "Wired Headset"
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> raw ?: "Wired Headphones"
            AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET -> raw ?: if (isInput) "USB Microphone" else "USB Audio Output"
            else -> {
                if (Build.VERSION.SDK_INT >= 31 && info.type == AudioDeviceInfo.TYPE_BLE_HEADSET) {
                    raw?.let { "$it (LE Audio)" } ?: "Bluetooth LE EarPods"
                } else {
                    raw ?: if (isInput) "External Mic" else "External Speaker"
                }
            }
        }
    }

    private fun typeBadge(type: Int): String = when {
        type == AudioDeviceInfo.TYPE_BUILTIN_MIC || type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "BUILT-IN"
        isBluetoothType(type) -> "BLUETOOTH"
        type == AudioDeviceInfo.TYPE_WIRED_HEADSET || type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "WIRED"
        type == AudioDeviceInfo.TYPE_USB_DEVICE || type == AudioDeviceInfo.TYPE_USB_HEADSET -> "USB"
        else -> "AUDIO"
    }

    private fun isBluetoothType(type: Int): Boolean {
        if (type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP) return true
        if (Build.VERSION.SDK_INT >= 31 && (type == AudioDeviceInfo.TYPE_BLE_HEADSET || type == AudioDeviceInfo.TYPE_BLE_SPEAKER)) return true
        return false
    }

    private fun inputSortPriority(type: Int): Int = when {
        isBluetoothType(type) -> 0
        type == AudioDeviceInfo.TYPE_USB_DEVICE || type == AudioDeviceInfo.TYPE_USB_HEADSET -> 1
        type == AudioDeviceInfo.TYPE_WIRED_HEADSET -> 2
        type == AudioDeviceInfo.TYPE_BUILTIN_MIC -> 3
        else -> 4
    }

    private fun outputSortPriority(type: Int): Int = when {
        type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> 0
        Build.VERSION.SDK_INT >= 31 && (type == AudioDeviceInfo.TYPE_BLE_SPEAKER || type == AudioDeviceInfo.TYPE_BLE_HEADSET) -> 0
        type == AudioDeviceInfo.TYPE_USB_HEADSET || type == AudioDeviceInfo.TYPE_USB_DEVICE -> 1
        type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || type == AudioDeviceInfo.TYPE_WIRED_HEADSET -> 2
        type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> 3
        else -> 4
    }

    companion object {
        private val SUPPORTED_INPUT_TYPES: Set<Int> = buildSet {
            add(AudioDeviceInfo.TYPE_BUILTIN_MIC)
            add(AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
            add(AudioDeviceInfo.TYPE_WIRED_HEADSET)
            add(AudioDeviceInfo.TYPE_USB_DEVICE)
            add(AudioDeviceInfo.TYPE_USB_HEADSET)
            if (Build.VERSION.SDK_INT >= 31) add(AudioDeviceInfo.TYPE_BLE_HEADSET)
        }

        private val SUPPORTED_OUTPUT_TYPES: Set<Int> = buildSet {
            add(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
            add(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
            add(AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
            add(AudioDeviceInfo.TYPE_WIRED_HEADPHONES)
            add(AudioDeviceInfo.TYPE_WIRED_HEADSET)
            add(AudioDeviceInfo.TYPE_USB_DEVICE)
            add(AudioDeviceInfo.TYPE_USB_HEADSET)
            if (Build.VERSION.SDK_INT >= 31) {
                add(AudioDeviceInfo.TYPE_BLE_HEADSET)
                add(AudioDeviceInfo.TYPE_BLE_SPEAKER)
            }
        }
    }
}
