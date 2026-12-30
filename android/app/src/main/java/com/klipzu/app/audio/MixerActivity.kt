package com.klipzu.app.audio

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.klipzu.app.R
import com.klipzu.app.data.AppSettings
import com.klipzu.app.data.Settings
import com.klipzu.app.music.MusicPlayer
import com.klipzu.app.ui.components.ConfirmDialog
import com.klipzu.app.ui.components.SectionHeader
import com.klipzu.app.ui.theme.KlipzuTheme
import com.klipzu.app.ui.theme.Space
import java.util.Locale
import kotlin.math.ln
import kotlin.math.roundToInt

/** The Audio Mixer: equalizer, tone, balance and presets for Klipzu Music. */
class MixerActivity : ComponentActivity() {
    companion object {
        fun start(context: Context) = context.startActivity(Intent(context, MixerActivity::class.java))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        MixerStore.init(this)
        MusicPlayer.connect(this)
        val settings = Settings(applicationContext)
        setContent {
            val s by settings.flow.collectAsState(initial = AppSettings())
            KlipzuTheme(s.theme, s.dynamicColor, s.accent) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    MixerScreen(onBack = ::finish)
                }
            }
        }
    }
}

@Composable
fun presetName(p: MixerPreset): String = if (p.name.isNotBlank() && p.name != p.id) p.name else if (!p.builtIn) p.name else stringResource(
    when (p.id) {
        "bass" -> R.string.mix_p_bass; "deep_bass" -> R.string.mix_p_deep_bass; "balanced" -> R.string.mix_p_balanced
        "rnb" -> R.string.mix_p_rnb; "late_night" -> R.string.mix_p_late_night; "phone_spk" -> R.string.mix_p_phone_spk
        "vocal" -> R.string.mix_p_vocal; "speech" -> R.string.mix_p_speech; "acoustic" -> R.string.mix_p_acoustic
        "classical" -> R.string.mix_p_classical; "jazz" -> R.string.mix_p_jazz; "rock" -> R.string.mix_p_rock
        "pop" -> R.string.mix_p_pop; "electronic" -> R.string.mix_p_electronic; "hiphop" -> R.string.mix_p_hiphop
        "treble" -> R.string.mix_p_treble; else -> R.string.mix_p_flat
    }
)

@Composable
private fun presetAbout(p: MixerPreset): String = when {
    !p.builtIn -> stringResource(R.string.mix_custom_about)
    p.about.isNotBlank() && p.about != p.id -> p.about
    else -> stringResource(
        when (p.id) {
            "bass" -> R.string.mix_a_bass; "deep_bass" -> R.string.mix_a_deep_bass; "balanced" -> R.string.mix_a_balanced
            "rnb" -> R.string.mix_a_rnb; "late_night" -> R.string.mix_a_late_night; "phone_spk" -> R.string.mix_a_phone_spk
            "vocal" -> R.string.mix_a_vocal; "speech" -> R.string.mix_a_speech; "acoustic" -> R.string.mix_a_acoustic
            "classical" -> R.string.mix_a_classical; "jazz" -> R.string.mix_a_jazz; "rock" -> R.string.mix_a_rock
            "pop" -> R.string.mix_a_pop; "electronic" -> R.string.mix_a_electronic; "hiphop" -> R.string.mix_a_hiphop
            "treble" -> R.string.mix_a_treble; else -> R.string.mix_a_flat
        }
    )
}

private fun db(v: Float) = String.format(Locale.US, "%+.1f dB", v)
private fun hz(f: Float) = if (f >= 1000) "${(f / 1000).let { if (it % 1f == 0f) it.toInt().toString() else it.toString() }} kHz" else "${f.toInt()} Hz"

@Composable
private fun MixerScreen(onBack: () -> Unit) {
    val state by MixerStore.state.collectAsState()
    val status by MixerStore.status.collectAsState()
    val globalEq by com.klipzu.app.eq.GlobalEqService.status.collectAsState()
    val now by MusicPlayer.state.collectAsState()
    val p = state.params
    var nameDialog by remember { mutableStateOf<NameDialog?>(null) }
    var confirmDelete by remember { mutableStateOf<MixerPreset?>(null) }
    var menu by remember { mutableStateOf(false) }
    var selectedCategory by remember { mutableStateOf(PresetCategory.ALL) }
    val context = LocalContext.current
    val selected = state.selected
    fun set(change: (MixerParams) -> MixerParams) = MixerStore.setParams(change(p))

    val isLandscape = androidx.compose.ui.platform.LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE

    val overviewAndTone: @Composable () -> Unit = {
        Card(Modifier.fillMaxWidth().padding(horizontal = Space.screen)) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = Space.m, vertical = Space.s),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.s),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.eq_global_toggle), style = MaterialTheme.typography.titleSmall)
                    val subtitle = when {
                        !globalEq.running -> stringResource(R.string.eq_global_desc)
                        globalEq.activeAppName != null -> stringResource(R.string.eq_global_active_on, globalEq.activeAppName!!)
                        else -> stringResource(R.string.eq_global_ready)
                    }
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(
                    checked = globalEq.running,
                    onCheckedChange = { on ->
                        if (on) {
                            if (!p.enabled) MixerStore.setEnabled(true)
                            com.klipzu.app.eq.GlobalEqService.start(context)
                        } else {
                            com.klipzu.app.eq.GlobalEqService.stop(context)
                        }
                    },
                )
            }
        }
        Text(
            stringResource(if (!p.enabled) R.string.mix_turn_on else if (now.hasMedia) R.string.mix_only_klipzu else R.string.mix_play_something),
            Modifier.padding(horizontal = Space.screen),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!status.formatSupported && p.enabled) {
            Card(Modifier.padding(Space.screen).fillMaxWidth()) {
                Text(stringResource(R.string.mix_unsupported, status.format), Modifier.padding(Space.l), style = MaterialTheme.typography.bodySmall)
            }
        }

        Curve(p, Modifier.padding(horizontal = Space.screen, vertical = Space.m).fillMaxWidth().height(120.dp))

        // Presets header + direct "+ Save Custom Preset" button
        Row(Modifier.padding(start = Space.screen, end = Space.s), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.mix_presets), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            TextButton(onClick = { nameDialog = NameDialog.Save }) {
                Text("+ Save Custom Preset", maxLines = 1)
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, stringResource(R.string.more)) }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.mix_save_as)) }, onClick = { menu = false; nameDialog = NameDialog.Save })
                    selected?.let { sel ->
                        DropdownMenuItem(text = { Text(stringResource(R.string.mix_duplicate)) }, onClick = { menu = false; nameDialog = NameDialog.Duplicate(sel) })
                        if (!sel.builtIn) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.mix_rename)) }, onClick = { menu = false; nameDialog = NameDialog.Rename(sel) })
                            DropdownMenuItem(text = { Text(stringResource(R.string.mix_delete)) }, onClick = { menu = false; confirmDelete = sel })
                        }
                    }
                    DropdownMenuItem(text = { Text(stringResource(R.string.mix_reset)) }, onClick = { menu = false; MixerStore.reset() })
                }
            }
        }
        // Category filter chips: All, Club & Bass, Genres, Devices & Utility
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Space.screen),
            horizontalArrangement = Arrangement.spacedBy(Space.xs),
        ) {
            PresetCategory.entries.forEach { cat ->
                FilterChip(
                    selected = selectedCategory == cat,
                    onClick = { selectedCategory = cat },
                    label = { Text(cat.label, maxLines = 1) },
                )
            }
        }
        // Curated presets + custom user presets
        val visiblePresets = remember(selectedCategory, state.custom) {
            val built = Presets.byCategory(selectedCategory)
            if (selectedCategory == PresetCategory.ALL) state.custom + built else built
        }
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Space.screen, vertical = Space.xs),
            horizontalArrangement = Arrangement.spacedBy(Space.s),
        ) {
            visiblePresets.forEach { preset ->
                FilterChip(
                    selected = selected?.id == preset.id,
                    onClick = { MixerStore.choose(preset) },
                    label = { Text(presetName(preset), maxLines = 1) },
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Space.screen, vertical = Space.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.s),
        ) {
            Text(
                selected?.let { presetAbout(it) } ?: stringResource(R.string.mix_custom_unsaved),
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (selected != null && !selected.builtIn) {
                TextButton(onClick = { confirmDelete = selected }) {
                    Text(stringResource(R.string.mix_delete))
                }
            }
        }
    }

    val eqBands: @Composable () -> Unit = {
        SectionHeader(stringResource(R.string.mix_eq))
        MixerDsp.BANDS_HZ.forEachIndexed { i, f ->
            LabeledSlider(
                label = hz(f), valueText = db(p.bands[i]), value = p.bands[i], range = -MixerDsp.MAX_BAND_DB..MixerDsp.MAX_BAND_DB, step = 0.5f,
                enabled = p.enabled,
            ) { v -> set { it.copy(bands = it.bands.toMutableList().also { b -> b[i] = v }) } }
        }
    }

    val toneAndOutput: @Composable () -> Unit = {
        SectionHeader(stringResource(R.string.mix_tone))
        LabeledSlider(stringResource(R.string.mix_bass), db(p.bassDb), p.bassDb, 0f..MixerDsp.MAX_TONE_DB, 0.5f, p.enabled) { v -> set { it.copy(bassDb = v) } }
        LabeledSlider(stringResource(R.string.mix_treble), db(p.trebleDb), p.trebleDb, 0f..MixerDsp.MAX_TONE_DB, 0.5f, p.enabled) { v -> set { it.copy(trebleDb = v) } }
        LabeledSlider(stringResource(R.string.mix_vocal), "${(p.vocal * 100).roundToInt()}%", p.vocal, 0f..1f, 0.05f, p.enabled) { v -> set { it.copy(vocal = v) } }

        SectionHeader(stringResource(R.string.mix_output))
        LabeledSlider(stringResource(R.string.mix_preamp), db(p.preampDb), p.preampDb, -MixerDsp.MAX_PREAMP_DB..MixerDsp.MAX_PREAMP_DB, 0.5f, p.enabled) { v -> set { it.copy(preampDb = v) } }
        val balanceText = when {
            p.balance < -0.01f -> stringResource(R.string.mix_left_n, (-p.balance * 100).roundToInt())
            p.balance > 0.01f -> stringResource(R.string.mix_right_n, (p.balance * 100).roundToInt())
            else -> stringResource(R.string.mix_centre)
        }
        LabeledSlider(stringResource(R.string.mix_balance), balanceText, p.balance, -1f..1f, 0.05f, p.enabled) { v -> set { it.copy(balance = v) } }
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Switch, enabled = p.enabled) { set { it.copy(autoLevel = !it.autoLevel) } }
                .padding(horizontal = Space.screen, vertical = Space.m),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(end = Space.m)) {
                Text(stringResource(R.string.mix_auto_level), style = MaterialTheme.typography.bodyLarge)
                Text(stringResource(R.string.mix_auto_level_desc), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = p.autoLevel, onCheckedChange = null, enabled = p.enabled)
        }
        Text(
            stringResource(R.string.mix_safety),
            Modifier.padding(horizontal = Space.screen, vertical = Space.s),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedButton(onClick = MixerStore::reset, modifier = Modifier.padding(horizontal = Space.screen).fillMaxWidth()) { Text(stringResource(R.string.mix_reset)) }
        if (status.format.isNotEmpty()) {
            Text(
                stringResource(R.string.mix_stream, status.format),
                Modifier.padding(horizontal = Space.screen, vertical = Space.s),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.back)) }
            Text(stringResource(R.string.mix_title), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            Switch(
                checked = p.enabled, onCheckedChange = MixerStore::setEnabled,
                modifier = Modifier.padding(end = Space.l).semantics { contentDescription = context.getString(R.string.mix_on) },
            )
        }
        if (isLandscape) {
            Row(Modifier.fillMaxSize()) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = Space.xxl)) {
                    overviewAndTone()
                    toneAndOutput()
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = Space.xxl)) {
                    eqBands()
                }
            }
        } else {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = Space.xxl)) {
                overviewAndTone()
                eqBands()
                toneAndOutput()
            }
        }
    }

    nameDialog?.let { d ->
        var text by remember(d) { mutableStateOf(if (d is NameDialog.Rename) d.preset.name else "") }
        AlertDialog(
            onDismissRequest = { nameDialog = null },
            title = { Text(stringResource(if (d is NameDialog.Rename) R.string.mix_rename else R.string.mix_name_preset)) },
            text = { OutlinedTextField(text, { text = it.take(40) }, singleLine = true, label = { Text(stringResource(R.string.mix_preset_name)) }) },
            confirmButton = {
                TextButton(enabled = text.isNotBlank(), onClick = {
                    when (d) {
                        NameDialog.Save -> MixerStore.saveAs(text)
                        is NameDialog.Rename -> MixerStore.rename(d.preset.id, text)
                        is NameDialog.Duplicate -> MixerStore.duplicate(d.preset, text)
                    }
                    nameDialog = null
                }) { Text(stringResource(R.string.save)) }
            },
            dismissButton = { TextButton(onClick = { nameDialog = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    confirmDelete?.let { preset ->
        ConfirmDialog(
            title = stringResource(R.string.mix_delete_title, preset.name),
            body = stringResource(R.string.mix_delete_body),
            confirm = stringResource(R.string.mix_delete),
            onConfirm = { MixerStore.delete(preset.id) },
            onDismiss = { confirmDelete = null },
        )
    }
}

private sealed interface NameDialog {
    data object Save : NameDialog
    data class Rename(val preset: MixerPreset) : NameDialog
    data class Duplicate(val preset: MixerPreset) : NameDialog
}

@Composable
private fun LabeledSlider(
    label: String, valueText: String, value: Float, range: ClosedFloatingPointRange<Float>, step: Float, enabled: Boolean,
    onChange: (Float) -> Unit,
) {
    Column(Modifier.padding(horizontal = Space.screen)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text(valueText, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        }
        // Continuous track (no tick marks, which crowd a small screen); values still snap to [step].
        Slider(
            value = value,
            onValueChange = { v -> onChange((v / step).roundToInt() * step) },
            valueRange = range,
            enabled = enabled,
            modifier = Modifier.semantics { contentDescription = label; stateDescription = valueText },
        )
    }
}

/** The combined response (what the sliders add up to), from 20 Hz to 20 kHz. */
@Composable
private fun Curve(p: MixerParams, modifier: Modifier) {
    val line = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.outlineVariant
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    val points = remember(p) {
        val n = 64
        val freqs = DoubleArray(n) { i -> 20.0 * Math.pow(1000.0, i / (n - 1.0)) }
        val dbs = MixerDsp.responseCurve(p, freqs)
        List(n) { i -> (ln(freqs[i] / 20.0) / ln(1000.0)).toFloat() to dbs[i] }
    }
    val description = stringResource(R.string.mix_curve_desc)
    Canvas(modifier.semantics { contentDescription = description }) {
        val range = 15f
        fun y(db: Float) = size.height / 2 - (db.coerceIn(-range, range) / range) * (size.height / 2)
        drawLine(grid, Offset(0f, y(0f)), Offset(size.width, y(0f)), strokeWidth = 1.dp.toPx())
        listOf(-12f, 12f).forEach { drawLine(grid.copy(alpha = 0.4f), Offset(0f, y(it)), Offset(size.width, y(it)), strokeWidth = 1.dp.toPx()) }
        val path = Path()
        points.forEachIndexed { i, (x, db) -> if (i == 0) path.moveTo(x * size.width, y(db)) else path.lineTo(x * size.width, y(db)) }
        drawPath(path, if (p.enabled) line else dim, style = Stroke(width = 2.5.dp.toPx()))
    }
}
