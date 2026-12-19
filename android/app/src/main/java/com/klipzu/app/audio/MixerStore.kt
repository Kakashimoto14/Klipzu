package com.klipzu.app.audio

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/** A named starting point for the mixer. Built-in presets can't be renamed or deleted. */
@Serializable
data class MixerPreset(
    val id: String,
    val name: String,
    val bands: List<Float>,
    val bassDb: Float = 0f,
    val trebleDb: Float = 0f,
    val vocal: Float = 0f,
    val builtIn: Boolean = false,
    /** Key of a short explanation (built-in presets) or empty. */
    val about: String = "",
) {
    fun applyTo(p: MixerParams) = p.copy(bands = bands, bassDb = bassDb, trebleDb = trebleDb, vocal = vocal).clamped()
    fun matches(p: MixerParams) = p.bands == bands && p.bassDb == bassDb && p.trebleDb == trebleDb && p.vocal == vocal
}

/** Everything the mixer saves: the live settings, your presets, and which preset was picked. */
@Serializable
data class MixerState(
    val params: MixerParams = MixerParams(),
    val presetId: String? = Presets.FLAT,
    val custom: List<MixerPreset> = emptyList(),
) {
    val all: List<MixerPreset> get() = Presets.builtIn + custom
    val selected: MixerPreset? get() = all.firstOrNull { it.id == presetId }?.takeIf { it.matches(params) }
}

/**
 * Starting points, not "the best sound" for every pair of headphones. Each band stays within ±6 dB and the whole curve within about 8 dB, so
 * nothing distorts, and the automatic level keeps the loudest part where it was.
 */
object Presets {
    const val FLAT = "flat"
    private fun p(id: String, vararg b: Float, bass: Float = 0f, treble: Float = 0f, vocal: Float = 0f) =
        MixerPreset(id, id, b.toList(), bass, treble, vocal, builtIn = true, about = id)

    //                    31   62  125  250  500   1k   2k   4k   8k  16k
    val builtIn = listOf(
        p(FLAT,          0f,  0f,  0f,  0f,  0f,  0f,  0f,  0f,  0f,  0f),
        p("bass",        5f,  4f,  3f,  1f,  0f,  0f,  0f,  0f,  0f,  0f),
        p("deep_bass",   5f,  4f,  2f,  0f, -1f,  0f,  0f,  0f,  0f,  0f, bass = 2f),
        p("balanced",    2f,  1.5f, 1f, 0f, -0.5f, 0f, 0.5f, 1f, 1.5f, 1f),
        p("vocal",      -2f, -1f,  0f,  1f,  2f,  3f,  3f,  2f,  0f, -1f),
        p("speech",     -6f, -4f, -2f,  0f,  1f,  3f,  4f,  3f,  0f, -2f, vocal = 0.5f),
        p("acoustic",    2f,  2f,  1f,  0f,  1f,  1f,  2f,  2f,  1.5f, 1f),
        p("classical",   3f,  2f,  1f,  0f,  0f,  0f, -1f,  0f,  2f,  3f),
        p("jazz",        2f,  2f,  1f,  1.5f, -1f, -1f, 0f,  1f,  2f,  2f),
        p("rock",        4f,  3f,  1f, -1f, -2f,  0f,  2f,  3f,  3f,  3f),
        p("pop",        -1f,  1f,  2f,  3f,  2f,  0f, -1f, -1f,  1f,  1f),
        p("electronic",  5f,  4f,  1f,  0f, -2f,  1f,  0f,  1f,  4f,  4f),
        p("hiphop",      5f,  4f,  2f,  2f, -1f, -1f,  1f,  0f,  1f,  2f),
        p("treble",      0f,  0f,  0f,  0f,  0f,  1f,  2f,  3f,  4f,  4f),
    )

    fun flat(): MixerPreset = builtIn.first()
}

/** What the audio pipeline last told the mixer, so the screen can say when it can't act. */
data class MixerStatus(val formatSupported: Boolean = true, val format: String = "")

/** Holds the mixer's settings in memory for the audio thread, and saves them to mixer.json. */
@OptIn(FlowPreview::class)
object MixerStore {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(MixerState())
    val state: StateFlow<MixerState> = _state
    private val _status = MutableStateFlow(MixerStatus())
    val status: StateFlow<MixerStatus> = _status
    @Volatile private var file: File? = null

    /** What the audio thread reads for every buffer. */
    @Volatile var live: MixerParams = MixerParams()
        private set

    /** Loads the saved mixer (once) and starts saving changes. Safe to call often. */
    fun init(context: Context) {
        if (file != null) return
        synchronized(this) {
            if (file != null) return
            val f = File(context.applicationContext.filesDir, "mixer.json")
            decode(runCatching { f.readText() }.getOrNull())?.let { set(it) }
            file = f
            scope.launch {
                _state.drop(1).debounce(400).collect { s -> runCatching { f.writeText(json.encodeToString(MixerState.serializer(), s)) } }
            }
        }
    }

    /** Reads a saved mixer; anything broken or out of range comes back safe (or null). */
    fun decode(text: String?): MixerState? = text?.let {
        runCatching { json.decodeFromString(MixerState.serializer(), it) }.getOrNull()
    }?.let { s ->
        s.copy(
            params = s.params.clamped(),
            custom = s.custom.filter { !it.builtIn && it.id.isNotBlank() }.map { it.copy(bands = MixerParams(bands = it.bands).clamped().bands, name = it.name.take(40)) },
        )
    }

    private fun set(s: MixerState) {
        live = s.params
        _state.value = s
    }

    fun update(change: (MixerState) -> MixerState) = synchronized(this) {
        val next = change(_state.value).let { it.copy(params = it.params.clamped()) }
        set(next)
    }

    fun setEnabled(on: Boolean) = update { it.copy(params = it.params.copy(enabled = on)) }
    fun setParams(p: MixerParams) = update { it.copy(params = p) }
    fun choose(preset: MixerPreset) = update { it.copy(params = preset.applyTo(it.params).copy(enabled = true), presetId = preset.id) }

    /** Back to neutral: flat bands, no tone, centred, preamp 0. Keeps on/off and presets. */
    fun reset() = update {
        it.copy(params = MixerParams(enabled = it.params.enabled, autoLevel = it.params.autoLevel), presetId = Presets.FLAT)
    }

    fun saveAs(name: String): MixerPreset {
        val p = _state.value.params
        val preset = MixerPreset(UUID.randomUUID().toString(), name.trim().take(40).ifEmpty { "Preset" }, p.bands, p.bassDb, p.trebleDb, p.vocal)
        update { it.copy(custom = it.custom + preset, presetId = preset.id) }
        return preset
    }

    fun rename(id: String, name: String) = update { s ->
        s.copy(custom = s.custom.map { if (it.id == id) it.copy(name = name.trim().take(40).ifEmpty { it.name }) else it })
    }

    fun duplicate(preset: MixerPreset, name: String) = update { s ->
        val copy = preset.copy(id = UUID.randomUUID().toString(), name = name.trim().take(40).ifEmpty { preset.name }, builtIn = false, about = "")
        s.copy(custom = s.custom + copy, presetId = copy.id, params = copy.applyTo(s.params))
    }

    fun delete(id: String) = update { s ->
        s.copy(custom = s.custom.filterNot { it.id == id }, presetId = if (s.presetId == id) null else s.presetId)
    }

    internal fun report(status: MixerStatus) { if (_status.value != status) _status.value = status }

    /** For tests: start from a known state without a file. */
    internal fun resetForTest(s: MixerState = MixerState()) { file = null; set(s) }
}
