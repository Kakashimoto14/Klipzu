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

/** Category grouping for the Universal 10-band EQ preset chips. */
@Serializable
enum class PresetCategory(val label: String) {
    ALL("All"),
    CLUB_BASS("Club & Bass"),
    GENRES("Genres"),
    DEVICES_UTILITY("Devices & Utility"),
}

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
    /** Key or short explanation of the curve. */
    val about: String = "",
    /** Category chip for browsing presets cleanly. */
    val category: PresetCategory = PresetCategory.GENRES,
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
    /** Core 10 built-in presets + custom presets (kept for backward compatibility). */
    val all: List<MixerPreset> get() = Presets.builtIn + custom
    /** Full 25 curated non-tin-can presets + custom user presets. */
    val allCurated: List<MixerPreset> get() = Presets.catalog + custom
    val selected: MixerPreset? get() = allCurated.firstOrNull { it.id == presetId }?.takeIf { it.matches(params) }
}

/**
 * Curated non-"tin can" 10-band EQ curves (`31 Hz – 16 kHz`). Every band stays within ±6 dB,
 * zero harsh 1–2 kHz nasal spikes (<= +1.2 dB), and automatic negative preamp compensation keeps peaks clean.
 */
object Presets {
    const val FLAT = "flat"
    private fun p(
        id: String,
        name: String,
        category: PresetCategory,
        about: String,
        vararg b: Float,
        bass: Float = 0f,
        treble: Float = 0f,
        vocal: Float = 0f,
    ) = MixerPreset(id, name, b.toList(), bass, treble, vocal, builtIn = true, about = about, category = category)

    // Core 10 built-in presets (preserving exact IDs & count for existing tests)
    //                                                                                 31     62    125    250    500     1k     2k     4k     8k    16k
    val builtIn = listOf(
        p(FLAT,         "Flat (Reference)",       PresetCategory.CLUB_BASS,       "Pure untouched reference curve.",                                    0f,    0f,    0f,    0f,    0f,    0f,    0f,    0f,    0f,    0f),
        p("deep_bass",  "Club Sub / Deep Bass",   PresetCategory.CLUB_BASS,       "Deep club sub-bass punch with clean carved low-mids.",             4.5f,  4.0f,  2.0f, -1.5f, -0.5f,    0f,    0f,  0.5f,  1.5f,  1.5f),
        p("rnb",        "R&B Smooth",             PresetCategory.GENRES,          "Silky sub warmth and airy high sheen for smooth R&B.",             1.5f,  3.0f,  2.0f, -1.0f,    0f,    0f,    0f,  1.0f,  1.5f,  2.0f),
        p("vocal",      "Vocal Clarity",          PresetCategory.DEVICES_UTILITY, "Lifts vocal presence cleanly without nasal 1–2 kHz harshness.",   -0.5f,    0f,    0f, -1.5f,    0f,  0.5f,  1.0f,  2.0f,  1.5f,  0.5f),
        p("hiphop",     "Hip-Hop / Trap",         PresetCategory.GENRES,          "Heavy 808 sub extension with crisp hi-hat sparkle.",               5.0f,  4.0f,  1.5f, -1.0f, -0.5f,    0f,  0.5f,  1.0f,  2.5f,  2.0f),
        p("electronic", "EDM / Festival",         PresetCategory.GENRES,          "Big-room sub impact and bright festival air.",                     4.5f,  3.5f,  1.0f, -1.5f, -1.0f,    0f,  0.5f,  1.5f,  3.0f,  3.0f),
        p("rock",       "Rock / Live",            PresetCategory.GENRES,          "Punchy kick & guitar clarity with live stage presence.",           2.5f,  2.0f,  1.0f, -1.0f, -0.5f,  0.5f,  1.0f,  2.0f,  2.0f,  1.5f),
        p("acoustic",   "Acoustic",               PresetCategory.GENRES,          "Natural warm body and delicate string shimmer.",                   1.5f,  2.0f,  1.5f, -0.5f,    0f,    0f,  0.5f,  1.0f,  1.5f,  1.0f),
        p("late_night", "Late Night / Loudness",  PresetCategory.DEVICES_UTILITY, "Fletcher-Munson loudness contour for full low-volume listening.",  3.0f,  2.5f,  1.0f, -0.5f,    0f,    0f,    0f,  0.5f,  2.0f,  2.5f),
        p("phone_spk",  "Phone Speaker Boost",    PresetCategory.DEVICES_UTILITY, "Protects tiny speakers from sub rumble while lifting clarity.",   -3.5f, -2.0f,  1.0f, -1.0f,  0.5f,  0.5f,  1.0f,  2.0f,  1.5f,  0.5f),
    )

    private val extended = listOf(
        // Club & Bass
        p("budots_fiesta",      "Budots / Fiesta Bass",  PresetCategory.CLUB_BASS,       "Pinoy fiesta sound-system bounce with tight sub and crisp tops.",  4.8f,  4.2f,  2.2f, -1.5f, -0.5f,    0f,  0.5f,  1.5f,  2.5f,  2.0f),
        p("sound_system",       "Sound System / PA",     PresetCategory.CLUB_BASS,       "Chest-thumping PA low end with controlled midrange.",              4.0f,  4.5f,  2.0f, -1.0f, -0.5f,  0.5f,  0.5f,  1.5f,  2.0f,  1.5f),
        p("dubstep_sub",        "Dubstep Sub-Monster",   PresetCategory.CLUB_BASS,       "Maximum sub-bass rumble with scooped mud and bright top.",         5.2f,  4.2f,  1.5f, -2.0f, -1.0f,    0f,  0.5f,  1.5f,  2.5f,  2.5f),
        // Genres
        p("deep_house",         "Deep House",            PresetCategory.GENRES,          "Warm rolling sub-bass and smooth silky club highs.",               4.0f,  3.5f,  2.0f, -1.0f, -0.5f,    0f,    0f,  1.0f,  2.0f,  2.0f),
        p("reggaeton_dembow",   "Reggaeton / Dembow",    PresetCategory.GENRES,          "Punchy dembow kick/snare pocket with clean vocal space.",          4.0f,  4.0f,  2.2f, -1.0f, -0.5f,  0.5f,  0.5f,  1.5f,  2.0f,  1.5f),
        p("afrobeats_amapiano", "Afrobeats / Amapiano",  PresetCategory.GENRES,          "Log-drum sub weight with warm groove and crisp shakers.",          4.5f,  3.5f,  2.0f, -0.5f,    0f,    0f,  0.5f,  1.5f,  2.0f,  1.5f),
        p("opm_ballad",         "OPM Ballad / Warm",     PresetCategory.GENRES,          "Rich warm acoustic low-end with intimate heartfelt vocals.",       1.0f,  2.0f,  1.5f,  0.5f,    0f,  0.5f,  1.0f,  1.5f,  1.5f,  1.0f),
        p("kpop_crisp",         "K-Pop Crisp",           PresetCategory.GENRES,          "Tight pop sub-punch with sparkling polished vocal highs.",         3.0f,  2.5f,  1.0f, -1.0f,    0f,  0.5f,  1.0f,  2.0f,  2.5f,  2.5f),
        p("anime_jpop",         "Anime / J-Pop",         PresetCategory.GENRES,          "Energetic bass drive and crisp bright synth/vocal detail.",        2.5f,  2.0f,  1.0f, -0.5f,    0f,  0.5f,  1.0f,  2.0f,  2.5f,  2.0f),
        p("lofi_chill",         "Lo-Fi Chill",           PresetCategory.GENRES,          "Cozy warm low-end with gently rolled-off vintage highs.",          2.0f,  2.5f,  2.0f,  0.5f, -0.5f, -0.5f, -0.5f, -1.0f, -1.5f, -2.5f),
        p("jazz",               "Jazz",                  PresetCategory.GENRES,          "Natural upright bass warmth and airy cymbal shimmer.",             1.5f,  2.0f,  1.0f,  0.5f, -0.5f,    0f,  0.5f,  1.0f,  1.5f,  1.5f),
        p("classical",          "Classical",             PresetCategory.GENRES,          "Open orchestral dynamics with delicate string air.",               1.0f,  1.5f,  0.5f,    0f, -0.5f,    0f,  0.5f,  1.0f,  2.0f,  2.5f),
        // Devices & Utility
        p("podcast_voice",      "Podcast / Clear Voice", PresetCategory.DEVICES_UTILITY, "Trims rumble and mud so spoken voices stay effortless.",          -2.5f, -1.5f, -0.5f, -1.5f,  0.5f,  0.5f,  1.0f,  2.5f,  1.5f,    0f),
        p("earbuds_iem",        "Earbuds / IEM Bass",    PresetCategory.DEVICES_UTILITY, "Adds deep sub body and smooth air tailored for in-ear monitors.",  3.5f,  3.0f,  1.5f, -1.0f, -0.5f,    0f,  0.5f,  1.0f,  1.5f,  2.0f),
        p("car_audio",          "Car Audio",             PresetCategory.DEVICES_UTILITY, "Cuts cabin boom around 250 Hz while lifting sub and sparkle.",     3.5f,  2.5f,  0.5f, -1.5f, -0.5f,  0.5f,  0.5f,  1.5f,  2.0f,  2.0f),
    )

    /** Full catalog of 25 curated non-tin-can presets ordered cleanly by category. */
    val catalog: List<MixerPreset> = run {
        val byId = (builtIn + extended).associateBy { it.id }
        listOf(
            // Club & Bass (5)
            FLAT, "deep_bass", "budots_fiesta", "sound_system", "dubstep_sub",
            // Genres (14)
            "rnb", "hiphop", "electronic", "deep_house", "reggaeton_dembow", "afrobeats_amapiano",
            "opm_ballad", "kpop_crisp", "anime_jpop", "lofi_chill", "rock", "acoustic", "jazz", "classical",
            // Devices & Utility (6)
            "vocal", "podcast_voice", "phone_spk", "earbuds_iem", "car_audio", "late_night",
        ).mapNotNull { byId[it] }
    }

    fun byCategory(category: PresetCategory): List<MixerPreset> =
        if (category == PresetCategory.ALL) catalog else catalog.filter { it.category == category }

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
                _state.drop(1).debounce(400).collect { s -> runCatching { f.writeText(encode(s)) } }
            }
        }
    }

    /** Encodes a [MixerState] to JSON for local persistence. */
    fun encode(state: MixerState): String = json.encodeToString(MixerState.serializer(), state)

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
        val preset = MixerPreset(
            id = UUID.randomUUID().toString(),
            name = name.trim().take(40).ifEmpty { "Preset" },
            bands = p.bands,
            bassDb = p.bassDb,
            trebleDb = p.trebleDb,
            vocal = p.vocal,
            builtIn = false,
            about = "Custom EQ curve",
            category = PresetCategory.ALL,
        )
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
