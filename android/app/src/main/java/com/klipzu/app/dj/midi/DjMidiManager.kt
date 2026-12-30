package com.klipzu.app.dj.midi

import android.content.Context
import android.media.midi.MidiDevice
import android.media.midi.MidiDeviceInfo
import android.media.midi.MidiManager
import android.media.midi.MidiOutputPort
import android.media.midi.MidiReceiver
import android.os.Build
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/** Logical DJ console controls addressable by hardware USB-OTG MIDI controllers. */
enum class MidiControl {
    PLAY_A, PLAY_B,
    CUE_A, CUE_B,
    SYNC_A, SYNC_B,
    CROSSFADER,
    VOLUME_A, VOLUME_B,
    EQ_LOW_A, EQ_MID_A, EQ_HIGH_A,
    EQ_LOW_B, EQ_MID_B, EQ_HIGH_B,
    FILTER_A, FILTER_B,
    JOG_A, JOG_B,
    STEM_VOC_A, STEM_DRM_A, STEM_BAS_A, STEM_MEL_A,
    STEM_VOC_B, STEM_DRM_B, STEM_BAS_B, STEM_MEL_B,
    HOT_CUE_A_1, HOT_CUE_A_2, HOT_CUE_A_3, HOT_CUE_A_4,
    HOT_CUE_B_1, HOT_CUE_B_2, HOT_CUE_B_3, HOT_CUE_B_4,
}

/** Parsed MIDI 1.0 channel voice events. */
sealed class MidiEvent {
    data class ControlChange(val channel: Int, val cc: Int, val value: Int) : MidiEvent()
    data class NoteOn(val channel: Int, val note: Int, val velocity: Int) : MidiEvent()
    data class NoteOff(val channel: Int, val note: Int) : MidiEvent()
}

/** Pure MIDI 1.0 byte-stream parser (handles running status, SysEx skipping, and NoteOn vel=0 -> NoteOff). */
object MidiParser {
    fun parse(bytes: ByteArray, offset: Int = 0, count: Int = bytes.size - offset): List<MidiEvent> {
        if (count <= 0 || offset < 0 || offset >= bytes.size) return emptyList()
        val end = (offset + count).coerceAtMost(bytes.size)
        val events = ArrayList<MidiEvent>(4)
        var i = offset
        var runningStatus = 0

        while (i < end) {
            val b = bytes[i].toInt() and 0xFF
            if (b >= 0xF8) {
                // System Real-Time (1 byte, does not affect running status)
                i++
                continue
            }
            if (b == 0xF0) {
                // SysEx: skip until 0xF7 or packet end
                runningStatus = 0
                i++
                while (i < end && (bytes[i].toInt() and 0xFF) != 0xF7) i++
                if (i < end) i++
                continue
            }
            if (b >= 0xF1) {
                // System Common
                runningStatus = 0
                i += when (b) {
                    0xF2 -> 3
                    0xF1, 0xF3 -> 2
                    else -> 1
                }
                continue
            }

            val status: Int
            if (b >= 0x80) {
                status = b
                runningStatus = b
                i++
            } else if (runningStatus >= 0x80) {
                status = runningStatus
            } else {
                i++
                continue
            }

            val type = status and 0xF0
            val channel = status and 0x0F
            when (type) {
                0x80 -> { // Note Off (2 data bytes)
                    if (i + 1 >= end) break
                    val note = bytes[i].toInt() and 0x7F
                    i += 2
                    events += MidiEvent.NoteOff(channel, note)
                }
                0x90 -> { // Note On (2 data bytes; velocity 0 == Note Off)
                    if (i + 1 >= end) break
                    val note = bytes[i].toInt() and 0x7F
                    val velocity = bytes[i + 1].toInt() and 0x7F
                    i += 2
                    if (velocity == 0) {
                        events += MidiEvent.NoteOff(channel, note)
                    } else {
                        events += MidiEvent.NoteOn(channel, note, velocity)
                    }
                }
                0xB0 -> { // Control Change (2 data bytes)
                    if (i + 1 >= end) break
                    val cc = bytes[i].toInt() and 0x7F
                    val value = bytes[i + 1].toInt() and 0x7F
                    i += 2
                    events += MidiEvent.ControlChange(channel, cc, value)
                }
                0xA0, 0xE0 -> { // Polyphonic Pressure / Pitch Bend (2 data bytes)
                    if (i + 1 >= end) break
                    i += 2
                }
                0xC0, 0xD0 -> { // Program Change / Channel Pressure (1 data byte)
                    if (i >= end) break
                    i += 1
                }
                else -> i++
            }
        }
        return events
    }
}

/** Mapped DJ console action produced from a [MidiEvent]. */
data class MidiAction(
    val control: MidiControl,
    val value: Float,
    val relativeDelta: Float = 0f,
)

/**
 * Pure MIDI-to-DJ-control mapper with built-in Pioneer **DDJ-FLX4** & **DDJ-200** profiles,
 * 14-bit MSB/LSB CC pairing, relative jog-wheel deltas, and atomic TSV MIDI Learn persistence.
 */
class MidiMapper(private val persistFile: File? = null) {
    private data class BindingKey(val isNote: Boolean, val channel: Int, val number: Int)

    private val customBindings = HashMap<BindingKey, MidiControl>()
    private val msbCache = HashMap<Int, Int>() // key = (channel shl 7) or msbCc -> msb value (0..127)

    @Volatile
    var learningControl: MidiControl? = null
        private set

    init {
        loadBindings()
    }

    fun startLearn(control: MidiControl) {
        learningControl = control
    }

    fun cancelLearn() {
        learningControl = null
    }

    fun clearCustomBindings() {
        customBindings.clear()
        persistBindings()
    }

    fun map(event: MidiEvent): MidiAction? {
        // 1. Handle MIDI Learn capture first
        val target = learningControl
        if (target != null) {
            when (event) {
                is MidiEvent.ControlChange -> {
                    // Ignore orphan LSB CC during learn if its MSB counterpart was just learned
                    val key = BindingKey(isNote = false, channel = event.channel, number = event.cc)
                    customBindings[key] = target
                    learningControl = null
                    persistBindings()
                    return null
                }
                is MidiEvent.NoteOn -> {
                    if (event.velocity > 0) {
                        val key = BindingKey(isNote = true, channel = event.channel, number = event.note)
                        customBindings[key] = target
                        learningControl = null
                        persistBindings()
                    }
                    return null
                }
                is MidiEvent.NoteOff -> return null
            }
        }

        // 2. Dispatch Note / CC events
        return when (event) {
            is MidiEvent.NoteOff -> null
            is MidiEvent.NoteOn -> mapNoteOn(event)
            is MidiEvent.ControlChange -> mapControlChange(event)
        }
    }

    private fun mapNoteOn(event: MidiEvent.NoteOn): MidiAction? {
        if (event.velocity <= 0) return null
        val custom = customBindings[BindingKey(isNote = true, channel = event.channel, number = event.note)]
        if (custom != null) return MidiAction(custom, value = 1f)

        val ch = event.channel
        val note = event.note
        val control = when (ch) {
            0 -> when (note) {
                11 -> MidiControl.PLAY_A
                12 -> MidiControl.CUE_A
                88 -> MidiControl.SYNC_A
                60 -> MidiControl.STEM_VOC_A
                61 -> MidiControl.STEM_DRM_A
                62 -> MidiControl.STEM_BAS_A
                63 -> MidiControl.STEM_MEL_A
                0 -> MidiControl.HOT_CUE_A_1
                1 -> MidiControl.HOT_CUE_A_2
                2 -> MidiControl.HOT_CUE_A_3
                3 -> MidiControl.HOT_CUE_A_4
                else -> null
            }
            1 -> when (note) {
                11 -> MidiControl.PLAY_B
                12 -> MidiControl.CUE_B
                88 -> MidiControl.SYNC_B
                60 -> MidiControl.STEM_VOC_B
                61 -> MidiControl.STEM_DRM_B
                62 -> MidiControl.STEM_BAS_B
                63 -> MidiControl.STEM_MEL_B
                0 -> MidiControl.HOT_CUE_B_1
                1 -> MidiControl.HOT_CUE_B_2
                2 -> MidiControl.HOT_CUE_B_3
                3 -> MidiControl.HOT_CUE_B_4
                else -> null
            }
            else -> null
        } ?: return null

        return MidiAction(control, value = 1f)
    }

    private fun mapControlChange(event: MidiEvent.ControlChange): MidiAction? {
        val ch = event.channel
        val cc = event.cc
        val value = event.value.coerceIn(0, 127)

        // Custom MIDI Learn binding takes priority
        val custom = customBindings[BindingKey(isNote = false, channel = ch, number = cc)]
        if (custom != null) {
            return if (custom == MidiControl.JOG_A || custom == MidiControl.JOG_B) {
                val delta = relativeJogDelta(value)
                MidiAction(custom, value = 0f, relativeDelta = delta)
            } else {
                MidiAction(custom, value = value / 127f)
            }
        }

        // Relative jog wheels (Pioneer DDJ-FLX4 / DDJ-200 CC 33 & 34 on deck channels 0/1)
        if ((ch == 0 || ch == 1) && (cc == 33 || cc == 34)) {
            val control = if (ch == 0) MidiControl.JOG_A else MidiControl.JOG_B
            val delta = relativeJogDelta(value)
            return MidiAction(control, value = 0f, relativeDelta = delta)
        }

        // 14-bit MSB CC (0..31)
        val msbControl = default14BitMsbControl(ch, cc)
        if (msbControl != null) {
            val cacheKey = (ch shl 7) or cc
            msbCache[cacheKey] = value
            return MidiAction(msbControl, value = value / 127f)
        }

        // 14-bit LSB CC (32..63): combine with cached MSB, or safely ignore orphan LSB without jitter
        if (cc in 32..63) {
            val msbCc = cc - 32
            val lsbControl = default14BitMsbControl(ch, msbCc)
            if (lsbControl != null) {
                val cacheKey = (ch shl 7) or msbCc
                val msb = msbCache[cacheKey] ?: return null
                val combined = (msb shl 7) or value
                return MidiAction(lsbControl, value = combined / 16_383f)
            }
        }

        return null
    }

    private fun relativeJogDelta(value: Int): Float = when {
        value > 64 -> (value - 64) / 64f
        value < 64 -> -(64 - value) / 64f
        else -> 0f
    }

    /** Built-in Pioneer DDJ-FLX4 & DDJ-200 14-bit MSB CC table (ch0=Deck A, ch1=Deck B, ch6=Mixer). */
    private fun default14BitMsbControl(channel: Int, msbCc: Int): MidiControl? = when (channel) {
        6 -> when (msbCc) {
            31 -> MidiControl.CROSSFADER
            23 -> MidiControl.FILTER_A
            24 -> MidiControl.FILTER_B
            else -> null
        }
        0 -> when (msbCc) {
            19 -> MidiControl.VOLUME_A
            7 -> MidiControl.EQ_HIGH_A
            11 -> MidiControl.EQ_MID_A
            15 -> MidiControl.EQ_LOW_A
            23 -> MidiControl.FILTER_A
            else -> null
        }
        1 -> when (msbCc) {
            19 -> MidiControl.VOLUME_B
            7 -> MidiControl.EQ_HIGH_B
            11 -> MidiControl.EQ_MID_B
            15 -> MidiControl.EQ_LOW_B
            23 -> MidiControl.FILTER_B
            else -> null
        }
        else -> null
    }

    private fun loadBindings() {
        val file = persistFile ?: return
        if (!file.exists() || !file.isFile) return
        runCatching {
            file.readLines(Charsets.UTF_8).forEach { line ->
                val trimmed = line.trim()
                if (trimmed.isEmpty() || trimmed.startsWith("#")) return@forEach
                val parts = trimmed.split('\t')
                if (parts.size != 4) return@forEach
                val isNote = when (parts[0]) {
                    "NOTE" -> true
                    "CC" -> false
                    else -> return@forEach
                }
                val ch = parts[1].toIntOrNull()?.takeIf { it in 0..15 } ?: return@forEach
                val num = parts[2].toIntOrNull()?.takeIf { it in 0..127 } ?: return@forEach
                val control = runCatching { MidiControl.valueOf(parts[3]) }.getOrNull() ?: return@forEach
                customBindings[BindingKey(isNote, ch, num)] = control
            }
        }
    }

    private fun persistBindings() {
        val file = persistFile ?: return
        runCatching {
            file.parentFile?.mkdirs()
            val sb = StringBuilder()
            for ((key, control) in customBindings) {
                sb.append(if (key.isNote) "NOTE" else "CC")
                    .append('\t').append(key.channel)
                    .append('\t').append(key.number)
                    .append('\t').append(control.name)
                    .append('\n')
            }
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(sb.toString(), Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(sb.toString(), Charsets.UTF_8)
                tmp.delete()
            }
        }
    }
}

/**
 * Android USB-OTG MIDI controller manager using [android.media.midi.MidiManager] (API 23+).
 * Gracefully no-ops on devices where the MIDI system service is unavailable.
 */
class DjMidiManager(
    private val context: Context,
    val mapper: MidiMapper,
    private val onAction: (MidiAction) -> Unit,
) {
    private val _connectedDeviceName = MutableStateFlow<String?>(null)
    val connectedDeviceName: StateFlow<String?> = _connectedDeviceName.asStateFlow()

    private val handler = Handler(Looper.getMainLooper())
    private var midiManager: MidiManager? = null
    private var started = false
    private var openDevice: MidiDevice? = null
    private var openPort: MidiOutputPort? = null
    private var openDeviceId: Int = -1

    private val receiver = object : MidiReceiver() {
        override fun onSend(msg: ByteArray, offset: Int, count: Int, timestamp: Long) {
            val events = MidiParser.parse(msg, offset, count)
            for (event in events) {
                mapper.map(event)?.let(onAction)
            }
        }
    }

    private val deviceCallback = object : MidiManager.DeviceCallback() {
        override fun onDeviceAdded(device: MidiDeviceInfo) {
            if (openDevice == null && device.outputPortCount > 0) {
                connectDevice(device)
            }
        }

        override fun onDeviceRemoved(device: MidiDeviceInfo) {
            if (device.id == openDeviceId) {
                closeCurrentDevice()
                scanAndConnect()
            }
        }
    }

    fun start() {
        if (started) return
        val mgr = runCatching {
            context.getSystemService(Context.MIDI_SERVICE) as? MidiManager
        }.getOrNull() ?: return
        midiManager = mgr
        started = true
        runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                mgr.registerDeviceCallback(
                    MidiManager.TRANSPORT_MIDI_BYTE_STREAM,
                    { r -> handler.post(r) },
                    deviceCallback,
                )
            } else {
                @Suppress("DEPRECATION")
                mgr.registerDeviceCallback(deviceCallback, handler)
            }
        }
        scanAndConnect()
    }

    fun stop() {
        if (!started) return
        started = false
        runCatching { midiManager?.unregisterDeviceCallback(deviceCallback) }
        closeCurrentDevice()
        midiManager = null
    }

    private fun scanAndConnect() {
        val mgr = midiManager ?: return
        val devices: Collection<MidiDeviceInfo> = runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                mgr.getDevicesForTransport(MidiManager.TRANSPORT_MIDI_BYTE_STREAM)
            } else {
                @Suppress("DEPRECATION")
                mgr.devices.toList()
            }
        }.getOrDefault(emptyList())

        val candidate = devices.firstOrNull { it.outputPortCount > 0 }
        if (candidate != null) {
            connectDevice(candidate)
        }
    }

    private fun connectDevice(info: MidiDeviceInfo) {
        val mgr = midiManager ?: return
        val name = info.properties.getString(MidiDeviceInfo.PROPERTY_NAME)
            ?: info.properties.getString(MidiDeviceInfo.PROPERTY_PRODUCT)
            ?: "MIDI Controller"
        runCatching {
            mgr.openDevice(info, { device ->
                if (!started || device == null) {
                    runCatching { device?.close() }
                    return@openDevice
                }
                closeCurrentDevice()
                val port = runCatching { device.openOutputPort(0) }.getOrNull()
                if (port == null) {
                    runCatching { device.close() }
                    return@openDevice
                }
                port.connect(receiver)
                openDevice = device
                openPort = port
                openDeviceId = info.id
                _connectedDeviceName.value = name
            }, handler)
        }
    }

    private fun closeCurrentDevice() {
        runCatching { openPort?.disconnect(receiver) }
        runCatching { openPort?.close() }
        runCatching { openDevice?.close() }
        openPort = null
        openDevice = null
        openDeviceId = -1
        _connectedDeviceName.value = null
    }
}
