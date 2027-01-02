package com.klipzu.app.dj

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.AutoMode
import androidx.compose.material.icons.rounded.BluetoothAudio
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.Celebration
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Loop
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.Mood
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SentimentVerySatisfied
import androidx.compose.material.icons.rounded.Speaker
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.TheaterComedy
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.klipzu.app.R
import com.klipzu.app.ui.Format
import com.klipzu.app.ui.theme.Space
import com.klipzu.app.ui.theme.tabular
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** What the console needs from its screen. */
@Immutable
class DjActions(
    val back: () -> Unit,
    val pick: (Deck) -> Unit,
    val addToQueue: () -> Unit,
    val toggleMic: () -> Unit,
    val toggleRecord: () -> Unit,
    val say: (Int) -> Unit,
    /** Picks sound files for the pads. */
    val bringSounds: () -> Unit,
    /** They are being read. */
    val bringing: Boolean,
    val exportMixVideo: (() -> Unit)? = null,
    val midiDevice: String? = null,
    val midiLearn: Boolean = false,
    val toggleMidiLearn: (() -> Unit)? = null,
    val openYouTubeSignIn: (() -> Unit)? = null,
)

/** Clean 6-slot bottom action dock (Tricks consolidated into Remix; Mic & Output in dedicated sheet). */
private enum class DjDockTab(val label: Int, val icon: ImageVector) {
    QUEUE(R.string.dj_tab_queue, Icons.AutoMirrored.Rounded.QueueMusic),
    AUTO(R.string.dj_tab_auto, Icons.Rounded.AutoMode),
    REMIX(R.string.dj_remix, Icons.Rounded.GraphicEq),
    FX(R.string.dj_tab_fx_short, Icons.Rounded.Equalizer),
    PADS(R.string.dj_tab_pads, Icons.Rounded.GridView),
    LOOPS(R.string.dj_tab_loops, Icons.Rounded.Loop),
}

private enum class SheetLevel { CLOSED, HALF, FULL }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DjConsole(mixer: DjMixer, online: DjOnline, actions: DjActions, onStage: () -> Unit) {
    var activeTab by rememberSaveable { mutableStateOf<DjDockTab?>(null) }
    var sheetLevel by rememberSaveable { mutableStateOf(SheetLevel.CLOSED) }
    var landscapeTab by rememberSaveable { mutableStateOf(DjDockTab.AUTO) }
    var showAudioSheet by rememberSaveable { mutableStateOf(false) }

    val playing by remember(mixer) { derivedStateOf { mixer.a.isPlaying || mixer.b.isPlaying } }
    val hasCoPilot by remember(mixer) { derivedStateOf { mixer.coPilot != null } }
    val hasAnyDeck by remember(mixer) {
        derivedStateOf { mixer.a.track != null || mixer.b.track != null || mixer.a.coming != null || mixer.b.coming != null }
    }
    KeepMoving(mixer, playing)

    BackHandler(enabled = sheetLevel != SheetLevel.CLOSED && !showAudioSheet) {
        if (sheetLevel == SheetLevel.FULL) sheetLevel = SheetLevel.HALF
        else { sheetLevel = SheetLevel.CLOSED; activeTab = null }
    }

    val wide = LocalConfiguration.current.let { it.screenWidthDp > it.screenHeightDp }

    Surface(Modifier.fillMaxSize(), color = DjColors.background, contentColor = DjColors.text) {
        BoxWithConstraints(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().displayCutoutPadding()) {
            if (wide) {
                val roomy = maxHeight >= 480.dp
                val scroll = key(landscapeTab) { rememberScrollState() }
                Column(Modifier.fillMaxSize().padding(horizontal = Space.s), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Header(mixer, actions, onStage, compact = true, onOpenAudio = { showAudioSheet = true })
                    Waves(mixer, if (!hasAnyDeck) 20 else if (roomy) 48 else 32)
                    Row(Modifier.fillMaxWidth().weight(1f).padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DeckPanel(mixer.a, mixer, actions, Modifier.weight(0.84f).fillMaxHeight(), DeckSize.FILL)
                        Column(Modifier.weight(1.32f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            BottomActionDock(
                                selected = landscapeTab,
                                queueCount = mixer.queue.size,
                                onSelect = { landscapeTab = it },
                                compact = true,
                            )
                            Column(Modifier.fillMaxWidth().weight(1f).panel().verticalScroll(scroll)) {
                                DockSheetBody(landscapeTab, mixer, online, actions)
                            }
                            if (hasCoPilot) CoPilotBar(mixer)
                            MixRow(mixer, actions)
                        }
                        DeckPanel(mixer.b, mixer, actions, Modifier.weight(0.84f).fillMaxHeight(), DeckSize.FILL)
                    }
                }
            } else {
                // Clean 3-Tier Mobile Booth:
                // Tier 1: Compact studio header + dual stacked RGB waveforms
                // Tier 2: Proportioned Deck A & B cards (or compact live transport while tool sheet is open) + MixRow
                // Tier 3: Fixed 6-slot bottom action dock opening a smooth 55% / 88% expandable tool sheet
                val totalH = maxHeight
                val small = totalH < 700.dp
                val sheetOpen = sheetLevel != SheetLevel.CLOSED && activeTab != null
                val sheetFraction by animateFloatAsState(
                    targetValue = when (sheetLevel) {
                        SheetLevel.CLOSED -> 0f
                        SheetLevel.HALF -> 0.56f
                        SheetLevel.FULL -> 0.86f
                    },
                    animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
                    label = "djSheetFraction",
                )

                Column(
                    Modifier.fillMaxSize().padding(horizontal = Space.screen),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Header(mixer, actions, onStage, compact = sheetLevel == SheetLevel.FULL, onOpenAudio = { showAudioSheet = true })

                    if (!sheetOpen) {
                        Waves(mixer, when { !hasAnyDeck -> 24; small -> 40; hasCoPilot -> 44; else -> 54 })
                        Row(
                            Modifier.fillMaxWidth().weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            val size = if (small) DeckSize.SMALL else DeckSize.NORMAL
                            DeckPanel(mixer.a, mixer, actions, Modifier.weight(1f).fillMaxHeight(), size)
                            DeckPanel(mixer.b, mixer, actions, Modifier.weight(1f).fillMaxHeight(), size)
                        }
                        if (hasCoPilot) CoPilotBar(mixer)
                        MixRow(mixer, actions)
                    } else {
                        if (sheetLevel == SheetLevel.HALF) {
                            // Keep live dual-deck transport & MixRow visible above the 55% sheet
                            if (hasAnyDeck) Waves(mixer, if (small) 24 else 30)
                            CompactDualDeckStrip(mixer, actions)
                            if (hasCoPilot) CoPilotBar(mixer)
                            MixRow(mixer, actions)
                        }
                        // Spacious expandable tool sheet
                        val openTab = activeTab!!
                        val sheetScroll = key(openTab) { rememberScrollState() }
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .heightIn(min = totalH * (sheetFraction * 0.65f))
                                .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 12.dp, bottomEnd = 12.dp))
                                .background(DjColors.panel)
                                .border(1.dp, DjColors.line, RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 12.dp, bottomEnd = 12.dp)),
                        ) {
                            SheetHeaderBar(
                                title = stringResource(openTab.label),
                                level = sheetLevel,
                                onToggleExpand = {
                                    sheetLevel = if (sheetLevel == SheetLevel.FULL) SheetLevel.HALF else SheetLevel.FULL
                                },
                                onDragDelta = { dy ->
                                    if (dy < -28f) sheetLevel = SheetLevel.FULL
                                    else if (dy > 28f) {
                                        if (sheetLevel == SheetLevel.FULL) sheetLevel = SheetLevel.HALF
                                        else { sheetLevel = SheetLevel.CLOSED; activeTab = null }
                                    }
                                },
                                onClose = { sheetLevel = SheetLevel.CLOSED; activeTab = null },
                            )
                            HorizontalDivider(color = DjColors.line)
                            AnimatedContent(targetState = openTab, modifier = Modifier.weight(1f), label = "djSheetTab") { tab ->
                                Column(Modifier.fillMaxSize().verticalScroll(sheetScroll)) {
                                    DockSheetBody(tab, mixer, online, actions)
                                }
                            }
                        }
                    }

                    // Tier 3: Fixed 6-slot Bottom Action Dock
                    BottomActionDock(
                        selected = if (sheetOpen) activeTab else null,
                        queueCount = mixer.queue.size,
                        onSelect = { tapped ->
                            if (activeTab == tapped && sheetLevel != SheetLevel.CLOSED) {
                                sheetLevel = SheetLevel.CLOSED
                                activeTab = null
                            } else {
                                activeTab = tapped
                                if (sheetLevel == SheetLevel.CLOSED) sheetLevel = SheetLevel.HALF
                            }
                        },
                        modifier = Modifier.padding(bottom = 6.dp),
                    )
                }
            }
        }
    }

    if (showAudioSheet) {
        ModalBottomSheet(
            onDismissRequest = { showAudioSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = DjColors.background,
            contentColor = DjColors.text,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.86f)
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = Space.l),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = Space.screen, vertical = Space.xs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.dj_audio_output), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    IconButton({ showAudioSheet = false }) {
                        Icon(Icons.Rounded.Close, stringResource(R.string.dj_close_sheet), tint = DjColors.quiet)
                    }
                }
                HorizontalDivider(color = DjColors.line)
                MicPanel(mixer, actions)
            }
        }
    }
}

@Composable
private fun SheetHeaderBar(
    title: String,
    level: SheetLevel,
    onToggleExpand: () -> Unit,
    onDragDelta: (Float) -> Unit,
    onClose: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .pointerInput(level) {
                var drag = 0f
                detectVerticalDragGestures(
                    onDragStart = { drag = 0f },
                    onDragEnd = { onDragDelta(drag) },
                ) { change, dy ->
                    change.consume()
                    drag += dy
                }
            }
            .padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Box(
            Modifier.width(36.dp).height(4.dp).clip(CircleShape).background(DjColors.line),
        )
        Spacer(Modifier.weight(0.5f))
        IconButton(onToggleExpand) {
            Icon(
                if (level == SheetLevel.FULL) Icons.Rounded.KeyboardArrowDown else Icons.Rounded.KeyboardArrowUp,
                stringResource(if (level == SheetLevel.FULL) R.string.dj_collapse_sheet else R.string.dj_expand_sheet),
                tint = DjColors.quiet,
            )
        }
        IconButton(onClose) {
            Icon(Icons.Rounded.Close, stringResource(R.string.dj_close_sheet), tint = DjColors.quiet)
        }
    }
}

@Composable
private fun BottomActionDock(
    selected: DjDockTab?,
    queueCount: Int,
    onSelect: (DjDockTab) -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val accent = MaterialTheme.colorScheme.primary
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(DjColors.panel)
            .border(1.dp, DjColors.line, RoundedCornerShape(16.dp))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DjDockTab.entries.forEach { tab ->
            val on = tab == selected
            val labelText = stringResource(tab.label)
            Column(
                Modifier
                    .weight(1f)
                    .heightIn(min = if (compact) 48.dp else 54.dp)
                    .clip(ControlShape)
                    .background(if (on) accent else Color.Transparent)
                    .selectable(on, role = Role.Tab) { onSelect(tab) }
                    .padding(horizontal = 2.dp, vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
            ) {
                Box(contentAlignment = Alignment.TopEnd) {
                    Icon(
                        tab.icon,
                        contentDescription = null,
                        modifier = Modifier.size(if (compact) 18.dp else 20.dp),
                        tint = if (on) DjColors.onAccent else DjColors.quiet,
                    )
                    if (tab == DjDockTab.QUEUE && queueCount > 0 && !on) {
                        Box(
                            Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(accent),
                        )
                    }
                }
                Text(
                    labelText,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                    color = if (on) DjColors.onAccent else DjColors.quiet,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun DockSheetBody(tab: DjDockTab, mixer: DjMixer, online: DjOnline, actions: DjActions) = when (tab) {
    DjDockTab.QUEUE -> QueuePanel(mixer, online, actions)
    DjDockTab.AUTO -> AutoDjPanel(mixer, online, actions)
    DjDockTab.REMIX -> RemixPanel(mixer)
    DjDockTab.FX -> FxPanel(mixer)
    DjDockTab.PADS -> PadsPanel(mixer, actions)
    DjDockTab.LOOPS -> Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        for (d in mixer.decks) LoopsPanel(d, mixer, actions.say, Modifier.weight(1f))
    }
}

/** Compact live dual-deck transport strip shown above the 55% expandable tool sheet. */
@Composable
private fun CompactDualDeckStrip(mixer: DjMixer, actions: DjActions) {
    Row(
        Modifier.fillMaxWidth().panel(radius = 12.dp).padding(6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CompactDeckChip(mixer.a, mixer, actions, Modifier.weight(1f))
        CompactDeckChip(mixer.b, mixer, actions, Modifier.weight(1f))
    }
}

@Composable
private fun CompactDeckChip(d: Deck, mixer: DjMixer, actions: DjActions, modifier: Modifier) {
    val tapToChoose = stringResource(R.string.dj_tap_load)
    val empty = d.track == null && d.coming == null
    Row(
        modifier
            .heightIn(min = 48.dp)
            .clip(ControlShape)
            .background(DjColors.control)
            .border(1.dp, if (d.isPlaying) d.accent.copy(alpha = 0.7f) else Color.Transparent, ControlShape)
            .clickable(role = Role.Button) { actions.pick(d) }
            .semantics { if (empty) contentDescription = tapToChoose }
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(if (d.isPlaying) d.accent else DjColors.well)
                .clickable(role = Role.Button) {
                    if (d.track == null) actions.pick(d) else mixer.togglePlay(d)
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (d.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                contentDescription = stringResource(if (d.isPlaying) R.string.pause else R.string.music_play),
                modifier = Modifier.size(18.dp),
                tint = if (d.isPlaying) DjColors.onAccent else d.accent,
            )
        }
        Column(Modifier.weight(1f)) {
            Text(
                d.coming?.let { "${it.song.title} (${it.statusLabel()})" } ?: d.track?.title ?: "+ ${stringResource(R.string.dj_pick_song)}",
                style = MaterialTheme.typography.labelMedium,
                color = if (d.track != null || d.coming != null) DjColors.text else d.accent,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (d.track != null && d.bpm > 0f) {
                Text(
                    String.format(Locale.US, "%s · %.1f BPM", d.id, d.liveBpm),
                    style = MaterialTheme.typography.labelSmall.tabular(),
                    color = DjColors.quiet,
                    maxLines = 1,
                )
            } else {
                Text(
                    stringResource(R.string.dj_deck, d.id),
                    style = MaterialTheme.typography.labelSmall,
                    color = DjColors.quiet,
                    maxLines = 1,
                )
            }
        }
    }
}

/** Moves the waveforms with every frame while something plays, and keeps the screen on. */
@Composable
private fun KeepMoving(mixer: DjMixer, playing: Boolean) {
    val view = LocalView.current
    LaunchedEffect(playing) {
        view.keepScreenOn = playing
        while (playing) withFrameMillis { mixer.refresh() }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Header(mixer: DjMixer, actions: DjActions, onStage: () -> Unit, compact: Boolean, onOpenAudio: () -> Unit) {
    val outputs by mixer.mic.outputs.collectAsState()
    val micOn by mixer.mic.active.collectAsState()
    Row(
        Modifier.fillMaxWidth().heightIn(min = if (compact) 48.dp else 52.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        IconButton(actions.back) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.back)) }
        val outputName = listOfNotNull(
            outputs.firstOrNull { it.id == mixer.output } ?: outputs.firstOrNull(),
            outputs.firstOrNull { it.id == mixer.speaker.playing },
        ).distinct().joinToString(" + ") { it.name }.ifEmpty { stringResource(R.string.dj_phone_speaker) }
        val outputsDesc = stringResource(R.string.dj_outputs)
        Row(
            Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .clip(ControlShape)
                .clickable(onClickLabel = outputsDesc, role = Role.Button, onClick = onOpenAudio)
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(Icons.Rounded.Speaker, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.dj_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!compact) Text(outputName, style = MaterialTheme.typography.labelSmall, color = DjColors.quiet, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (mixer.decks.any { it.track?.isVideo == true }) {
            IconButton(onStage) { Icon(Icons.Rounded.Fullscreen, stringResource(R.string.dj_stage_fullscreen)) }
        }
        RecordButton(mixer, actions)
        val micName = stringResource(if (micOn) R.string.dj_mic_stop else R.string.dj_mic_start)
        Box(
            Modifier
                .heightIn(min = 48.dp)
                .clip(CircleShape)
                .combinedClickable(role = Role.Button, onClick = actions.toggleMic, onLongClick = onOpenAudio)
                .semantics { contentDescription = micName },
            contentAlignment = Alignment.Center,
        ) {
            Surface(shape = CircleShape, color = if (micOn) DjColors.live else DjColors.control, contentColor = if (micOn) Color.White else DjColors.text) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(if (micOn) Icons.Rounded.Mic else Icons.Rounded.MicOff, null, Modifier.size(18.dp))
                    Text(stringResource(R.string.dj_mic), style = MaterialTheme.typography.labelMedium, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun RecordButton(mixer: DjMixer, actions: DjActions) {
    var time by remember { mutableStateOf("") }
    LaunchedEffect(mixer.recording) {
        while (mixer.recording) { time = Format.durationMs(mixer.recordedMs()); delay(500) }
    }
    val name = stringResource(
        when { mixer.recording -> R.string.dj_record_stop; mixer.savingRecording -> R.string.dj_record_saving; else -> R.string.dj_record }
    )
    Box(
        Modifier
            .heightIn(min = 48.dp)
            .clip(CircleShape)
            .clickable(enabled = !mixer.savingRecording, role = Role.Button, onClick = actions.toggleRecord)
            .semantics { contentDescription = name },
        contentAlignment = Alignment.Center,
    ) {
        Surface(shape = CircleShape, color = if (mixer.recording) DjColors.live else DjColors.control, contentColor = if (mixer.recording) Color.White else DjColors.text) {
            Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(if (mixer.recording) Icons.Rounded.Stop else Icons.Rounded.FiberManualRecord, null, Modifier.size(18.dp), tint = if (mixer.recording) Color.White else DjColors.live)
                Text(if (mixer.recording) time else "REC", style = MaterialTheme.typography.labelMedium.tabular(), maxLines = 1)
            }
        }
    }
}

@Composable
private fun Waves(mixer: DjMixer, height: Int) {
    Column(Modifier.fillMaxWidth().panel(radius = 12.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
        for (d in mixer.decks) Box {
            Waveform(d, mixer, stringResource(R.string.dj_deck, d.id), Modifier.fillMaxWidth().height(height.dp))
            if (d.track != null || d.analyzing) {
                Text(
                    if (d.analyzing && d.bpm == 0f) "${d.id}  ${stringResource(R.string.dj_finding_beat)}" else d.id,
                    Modifier.padding(4.dp).clip(CircleShape).background(DjColors.background.copy(alpha = 0.85f)).padding(horizontal = 7.dp, vertical = 1.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = d.accent,
                    maxLines = 1,
                )
            }
        }
    }
}

private enum class DeckSize { NORMAL, SMALL, FILL }

@Composable
private fun DeckPanel(d: Deck, mixer: DjMixer, actions: DjActions, modifier: Modifier, size: DeckSize) {
    val fill = size == DeckSize.FILL
    val tapToChoose = stringResource(R.string.dj_tap_load)
    val coming = d.coming
    val track = d.track

    // ZERO GHOST STATE: Empty deck displays ONLY a clean centered "+ Pick Song" target with A/B badge.
    if (track == null && coming == null) {
        Box(
            modifier
                .panel(radius = 16.dp)
                .clickable(role = Role.Button) { actions.pick(d) }
                .semantics { contentDescription = tapToChoose }
                .padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .align(Alignment.TopStart)
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(d.accent.copy(alpha = 0.16f))
                    .border(1.dp, d.accent.copy(alpha = 0.45f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text(d.id, style = MaterialTheme.typography.labelLarge, color = d.accent, fontWeight = FontWeight.Black)
            }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    Modifier
                        .size(52.dp)
                        .clip(CircleShape)
                        .background(d.accent.copy(alpha = 0.14f))
                        .border(1.dp, d.accent.copy(alpha = 0.4f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Add, null, Modifier.size(28.dp), tint = d.accent)
                }
                Text(
                    stringResource(R.string.dj_pick_song),
                    style = MaterialTheme.typography.titleSmall,
                    color = DjColors.text,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        return
    }

    // Loading state (real live stage & byte-granular progress, zero frozen 0% state)
    if (track == null && coming != null) {
        Column(
            modifier.panel(d.accent.copy(alpha = 0.55f), radius = 16.dp).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(d.id, style = MaterialTheme.typography.titleSmall, color = d.accent, fontWeight = FontWeight.Black)
            Text(coming.song.title, style = MaterialTheme.typography.titleSmall, color = DjColors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(coming.statusLabel(), style = MaterialTheme.typography.labelMedium.tabular(), color = d.accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (coming.stage == FetchStage.DOWNLOADING && coming.percent > 0) {
                LinearProgressIndicator({ coming.percent / 100f }, Modifier.fillMaxWidth().height(4.dp).clip(CircleShape), color = d.accent, trackColor = DjColors.line, drawStopIndicator = {})
            } else {
                LinearProgressIndicator(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape), color = d.accent, trackColor = DjColors.line)
            }
            TextButton({ mixer.clearDeck(d) }, Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.cancel), color = DjColors.quiet)
            }
        }
        return
    }

    // Loaded Deck
    val deckTrack = track!!
    Column(
        modifier.panel(d.accent.takeIf { d.isPlaying }, radius = 16.dp).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clip(ControlShape)
                .background(DjColors.control)
                .clickable(role = Role.Button) { actions.pick(d) }
                .padding(start = 10.dp, end = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(d.id, style = MaterialTheme.typography.titleSmall, color = d.accent, fontWeight = FontWeight.Black)
            Column(Modifier.weight(1f)) {
                Text(deckTrack.title, style = MaterialTheme.typography.labelLarge, color = DjColors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!fill) deckTrack.artist?.takeIf { it.isNotBlank() }?.let {
                    Text(it, style = MaterialTheme.typography.labelSmall, color = DjColors.quiet, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (!d.isPlaying) {
                IconButton({ mixer.clearDeck(d) }) {
                    Icon(Icons.Rounded.Close, stringResource(R.string.dj_clear_deck, d.id), Modifier.size(18.dp), tint = DjColors.quiet)
                }
            } else {
                Icon(Icons.AutoMirrored.Rounded.QueueMusic, stringResource(R.string.dj_load_deck, d.id), Modifier.padding(end = 8.dp).size(18.dp), tint = DjColors.quiet)
            }
        }

        val platter = @Composable { m: Modifier ->
            BoxWithConstraints(m, contentAlignment = Alignment.Center) {
                Platter(d, mixer, stringResource(R.string.dj_platter, d.id), { actions.pick(d) }, Modifier.size(minOf(maxWidth, maxHeight)))
            }
        }
        val fader = @Composable {
            ChannelFader({ d.volume }, { d.volume = it }, { d.meter }, d.accent, stringResource(R.string.dj_volume, d.id), Modifier.width(44.dp).fillMaxHeight())
        }
        Row(
            Modifier.fillMaxWidth().weight(1f),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // Both faders on the inside, next to each other like on a hardware club mixer.
            if (d.id == "A") { platter(Modifier.weight(1f).fillMaxHeight()); fader() } else { fader(); platter(Modifier.weight(1f).fillMaxHeight()) }
        }

        DeckNumbers(d, mixer)
        StemPflRow(d, mixer)
        if (size == DeckSize.NORMAL) SongOverview(d, mixer, stringResource(R.string.dj_deck, d.id), Modifier.fillMaxWidth().height(20.dp))

        val deckHaptic = LocalHapticFeedback.current
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            DjButton(
                { deckHaptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); mixer.cue(d) },
                Modifier.weight(1f),
                stringResource(R.string.dj_cue),
            )
            DjButton(
                { mixer.togglePlay(d) },
                Modifier.weight(1.15f),
                icon = if (d.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                description = stringResource(if (d.isPlaying) R.string.pause else R.string.music_play),
                on = d.isPlaying,
                accent = d.accent,
            )
            DjButton(
                { deckHaptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); if (!mixer.sync(d)) actions.say(R.string.dj_sync_unknown) },
                Modifier.weight(1f),
                stringResource(R.string.dj_sync),
                on = d.synced,
                accent = d.accent,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun StemPflRow(d: Deck, mixer: DjMixer) {
    val haptic = LocalHapticFeedback.current
    Row(Modifier.fillMaxWidth().heightIn(min = 32.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        val stems = listOf(
            Triple(0, "VOC", (d.stemVocal > 0.5f) to Color(0xFF10B981)),
            Triple(1, "DRM", (d.stemDrum > 0.5f) to Color(0xFFFF6B35)),
            Triple(2, "BAS", (d.stemBass > 0.5f) to Color(0xFFEF4444)),
            Triple(3, "MEL", (d.stemMelody > 0.5f) to Color(0xFF60A5FA)),
        )
        stems.forEach { (idx, label, state) ->
            val (active, tint) = state
            Box(
                Modifier
                    .weight(1f)
                    .height(32.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (active) tint.copy(alpha = 0.22f) else DjColors.well)
                    .clickable(role = Role.Button) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        mixer.toggleStem(d, idx)
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(label, style = MaterialTheme.typography.labelSmall, color = if (active) tint else DjColors.quiet, fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }
        var showPflTip by remember { mutableStateOf(false) }
        Box(
            Modifier
                .size(32.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(if (d.pflCue && mixer.splitCue) d.accent else DjColors.control)
                .combinedClickable(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        mixer.togglePfl(d)
                    },
                    onLongClick = { showPflTip = true },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.Headphones, stringResource(R.string.dj_split_cue), Modifier.size(16.dp), tint = if (d.pflCue && mixer.splitCue) DjColors.onAccent else DjColors.quiet)
        }
        if (showPflTip) {
            AlertDialog(
                onDismissRequest = { showPflTip = false },
                title = { Text(stringResource(R.string.dj_split_cue)) },
                text = { Text(stringResource(R.string.dj_split_cue_guide)) },
                confirmButton = { TextButton(onClick = { showPflTip = false }) { Text(stringResource(android.R.string.ok)) } },
            )
        }
    }
}

@Composable
private fun CoPilotBar(mixer: DjMixer) {
    val cp = mixer.coPilot ?: return
    val haptic = LocalHapticFeedback.current
    val accent = MaterialTheme.colorScheme.primary
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp)
            .clip(ControlShape)
            .background(DjColors.panel)
            .border(1.dp, accent.copy(alpha = 0.35f), ControlShape)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(Icons.Rounded.AutoMode, null, Modifier.size(16.dp), tint = accent)
        val moveName = stringResource(cp.nextMix.label)
        val keySuffix = if (cp.nextTrackKey.isNotEmpty()) " (${cp.nextTrackKey})" else ""
        val target = if (cp.nextTrackTitle.isNotEmpty()) " → ${cp.nextTrackTitle}$keySuffix" else ""
        Text(
            "${cp.beatsUntilMix}b · $moveName$target",
            Modifier.weight(1f),
            style = MaterialTheme.typography.labelSmall.tabular(),
            color = DjColors.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        @Composable
        fun ActionChip(text: String, highlight: Boolean = false, onClick: () -> Unit) {
            Box(
                Modifier
                    .heightIn(min = 32.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (highlight) accent else DjColors.control)
                    .clickable(role = Role.Button) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onClick()
                    }
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(text, style = MaterialTheme.typography.labelSmall.tabular(), color = if (highlight) DjColors.onAccent else DjColors.text, fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }
        ActionChip(stringResource(R.string.dj_copilot_drop), highlight = true) { mixer.dropNow() }
        ActionChip(stringResource(R.string.dj_copilot_switch)) { mixer.switchNextMove() }
        ActionChip("+8B") { mixer.extendMixOut(8) }
    }
}

@Composable
private fun DeckNumbers(d: Deck, mixer: DjMixer) {
    val left by remember(d) { derivedStateOf { ((d.durMs - d.posMs) / 1000).coerceAtLeast(0) } }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
        Text(
            if (d.bpm > 0f) String.format(Locale.US, "%.1f", d.liveBpm) else "–",
            style = MaterialTheme.typography.titleMedium.tabular(),
            fontWeight = FontWeight.Bold,
            color = if (d.synced) d.accent else DjColors.text,
            maxLines = 1,
        )
        Text(" BPM", style = MaterialTheme.typography.labelSmall, color = DjColors.quiet, maxLines = 1)
        if (d.key != DjKey.UNKNOWN) {
            val name = DjKey.name(d.key)
            val fits = DjKey.fit(d.key, mixer.other(d).key)
            val spoken = stringResource(if (fits) R.string.dj_key_fits else R.string.dj_key_is, name)
            Text(
                " · $name",
                Modifier.semantics { contentDescription = spoken },
                style = MaterialTheme.typography.labelMedium.tabular(),
                color = if (fits) DjColors.fits else DjColors.quiet,
                maxLines = 1,
            )
        }
        Spacer(Modifier.weight(1f))
        if (d.durMs > 0) {
            val time = Format.durationMs(left * 1000)
            val name = stringResource(R.string.dj_time_left, time)
            Text("-$time", Modifier.semantics { contentDescription = name }, style = MaterialTheme.typography.labelMedium.tabular(), color = DjColors.quiet, maxLines = 1)
        }
    }
}

@Composable
private fun MixRow(mixer: DjMixer, actions: DjActions) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        CrossfaderSlider({ mixer.crossfader }, mixer::moveCrossfader, stringResource(R.string.dj_crossfader), Modifier.weight(1f).height(48.dp))
        Row(
            Modifier
                .heightIn(min = 48.dp)
                .clip(ControlShape)
                .background(if (mixer.mixing) MaterialTheme.colorScheme.primary else DjColors.control)
                .border(1.dp, if (mixer.mixing) MaterialTheme.colorScheme.primary else DjColors.line, ControlShape)
                .clickable(role = Role.Button) { if (!mixer.mixNow()) actions.say(R.string.dj_nothing_to_mix) }
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val tint = if (mixer.mixing) DjColors.onAccent else DjColors.text
            Icon(Icons.Rounded.AutoMode, null, Modifier.size(18.dp), tint = tint)
            Text(stringResource(if (mixer.mixing) R.string.dj_mixing else R.string.dj_auto_mix), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = tint, maxLines = 1)
        }
    }
}

// ---- Queue Sheet ----

@Composable
private fun QueuePanel(mixer: DjMixer, online: DjOnline, actions: DjActions) {
    val accent = MaterialTheme.colorScheme.primary
    val upcoming = mixer.coming
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "${stringResource(R.string.dj_up_next)} (${upcoming.size})",
                Modifier.weight(1f),
                style = MaterialTheme.typography.titleSmall.tabular(),
                color = DjColors.quiet,
            )
            DjButton(actions.addToQueue, Modifier.heightIn(min = 48.dp), stringResource(R.string.dj_add_songs), icon = Icons.Rounded.Add, on = true, accent = accent)
        }
        online.coming.forEach { c ->
            val failed = c.stage == FetchStage.FAILED
            Row(
                Modifier.fillMaxWidth().clip(ControlShape).background(DjColors.well).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (failed) {
                    Icon(Icons.Rounded.Refresh, null, Modifier.size(18.dp), tint = DjColors.live)
                } else {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                }
                Column(Modifier.weight(1f)) {
                    Text(c.song.title, style = MaterialTheme.typography.bodySmall, color = DjColors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        c.statusLabel(),
                        style = MaterialTheme.typography.labelSmall.tabular(),
                        color = if (failed) DjColors.live else accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton({ online.retryComing(c) { actions.say(R.string.dj_song_failed) } }) {
                    Icon(Icons.Rounded.Refresh, stringResource(R.string.dj_retry), Modifier.size(18.dp), tint = DjColors.text)
                }
                IconButton({ online.skipComing(c) }) {
                    Icon(Icons.Rounded.Close, stringResource(R.string.remove), Modifier.size(18.dp), tint = DjColors.quiet)
                }
            }
        }
        if (upcoming.isEmpty() && online.coming.isEmpty()) {
            Text(stringResource(R.string.dj_up_next_empty), Modifier.padding(vertical = Space.m), style = MaterialTheme.typography.bodyMedium, color = DjColors.quiet)
        } else {
            UpNext(mixer, upcoming)
        }
    }
}

// ---- Consolidated Remix + Tricks Sheet (Zero Duplication) ----

@Composable
private fun RemixPanel(mixer: DjMixer) {
    val haptic = LocalHapticFeedback.current
    fun tick() = haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    val playing = mixer.a.isPlaying || mixer.b.isPlaying
    val accent = MaterialTheme.colorScheme.primary
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PanelLabel(stringResource(R.string.dj_tab_tricks), color = accent)
        Trick.shown.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { t ->
                    DjButton(
                        { tick(); mixer.doTrick(t) },
                        Modifier.weight(1f).height(52.dp),
                        stringResource(t.button),
                        on = mixer.tricking == t,
                        accent = accent,
                        enabled = playing,
                    )
                }
            }
        }
        PanelLabel(stringResource(R.string.dj_genre_flip), color = accent)
        GenreFlip.entries.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { g ->
                    val on = mixer.genreFlip == g
                    DjButton({ tick(); mixer.selectGenreFlip(g) }, Modifier.weight(1f), stringResource(g.label), on = on, accent = accent)
                }
            }
        }
        PanelLabel(stringResource(R.string.dj_fader_chop), color = accent)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ChopPattern.entries.forEach { c ->
                val on = mixer.chopPattern == c
                DjButton({ tick(); mixer.selectChopPattern(c) }, Modifier.weight(1f), stringResource(c.label), on = on, accent = Color(0xFFFF6B35))
            }
        }
        HorizontalDivider(color = DjColors.line)
        SwitchRow(stringResource(R.string.dj_viral_mode), stringResource(R.string.dj_viral_mode_desc), mixer.viralRemixMode) {
            tick()
            mixer.toggleViralRemixMode()
        }
        SwitchRow(stringResource(R.string.dj_beat_layer), stringResource(R.string.dj_beat_layer_desc), mixer.beatLayer) {
            tick()
            mixer.toggleBeatLayer(it)
        }
        PanelLabel(stringResource(R.string.dj_endings))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Ending.entries.forEach { e ->
                DjButton(
                    { tick(); mixer.end(mixer.leading(), e) },
                    Modifier.weight(1f),
                    stringResource(e.label),
                    on = mixer.decks.any { it.ending == e },
                    accent = DjColors.live,
                    enabled = playing,
                )
            }
        }
        PanelLabel(stringResource(R.string.dj_fader_curve))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DjButton({ mixer.sharpFader = false }, Modifier.weight(1f), stringResource(R.string.dj_fader_smooth), on = !mixer.sharpFader, accent = accent)
            DjButton({ mixer.sharpFader = true }, Modifier.weight(1f), stringResource(R.string.dj_fader_sharp), on = mixer.sharpFader, accent = accent)
        }
        PanelLabel(stringResource(R.string.dj_producer_tag))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DjButton({ tick(); mixer.triggerProducerTag() }, Modifier.weight(1f), stringResource(R.string.dj_tag_fire), on = false, accent = accent)
            DjButton({ tick(); mixer.saveDefaultOrCustomTag() }, Modifier.weight(1f), stringResource(R.string.dj_tag_save), on = mixer.hasProducerTag, accent = accent)
        }
    }
}

// ---- Loops, cues, tempo and key ----

private val LoopSizes = listOf(2f, 4f, 8f, 16f)
private val RollSizes = listOf(0.25f to "1/4", 0.5f to "1/2", 1f to "1", 2f to "2")

@Composable
private fun LoopsPanel(d: Deck, mixer: DjMixer, say: (Int) -> Unit, modifier: Modifier) {
    val loaded = d.track != null
    val haptic = LocalHapticFeedback.current
    fun tick() = haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PanelLabel("${stringResource(R.string.dj_deck, d.id)} · ${stringResource(R.string.dj_hot_cues)}", color = d.accent)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            d.hotCues.take(4).forEachIndexed { i, at ->
                DjButton(
                    { tick(); mixer.hotCue(d, i) },
                    Modifier.weight(1f),
                    "${i + 1}",
                    description = stringResource(R.string.dj_hot_cue_n, i + 1),
                    on = at != null,
                    accent = d.accent,
                    enabled = loaded,
                    onLongClick = { tick(); mixer.clearHotCue(d, i) },
                )
            }
        }
        PanelLabel(stringResource(R.string.dj_loop_beats))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            LoopSizes.forEach { n ->
                val name = "${n.toInt()}"
                DjButton({ tick(); mixer.loop(d, n) }, Modifier.weight(1f), name, description = stringResource(R.string.dj_loop_n, name), on = d.loopBeats == n, accent = d.accent, enabled = d.isPlaying)
            }
        }
        PanelLabel(stringResource(R.string.dj_jump_beats))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(-16, -4, 4, 16).forEach { n ->
                val name = String.format(Locale.US, "%+d", n)
                DjButton({ tick(); mixer.jumpBeats(d, n) }, Modifier.weight(1f), name, description = stringResource(R.string.dj_jump_n, name), enabled = loaded)
            }
        }
        PanelLabel(stringResource(R.string.dj_roll))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            RollSizes.forEach { (n, name) ->
                TouchButton(
                    { tick(); mixer.holdRoll(d, n) }, { mixer.releaseRoll(d) }, Modifier.weight(1f), stringResource(R.string.dj_roll_n, name),
                    { if (it) d.accent else DjColors.control }, enabled = d.isPlaying,
                ) { on -> Text(name, style = MaterialTheme.typography.labelMedium.tabular(), fontWeight = FontWeight.Bold, color = if (on) DjColors.onAccent else DjColors.text) }
            }
        }
        val change = (d.speed - 1f) * 100
        Text(
            "${stringResource(R.string.dj_tempo)}  ${String.format(Locale.US, "%+.1f%%", if (abs(change) < 0.05f) 0f else change)}",
            style = MaterialTheme.typography.labelSmall.tabular(),
            color = DjColors.quiet,
            maxLines = 1,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            DjButton({ mixer.changeTempo(d, d.speed - 0.005f) }, Modifier.weight(1f), icon = Icons.Rounded.Remove, description = stringResource(R.string.dj_slower), enabled = loaded)
            DjButton({ mixer.changeTempo(d, 1f) }, Modifier.weight(1.2f), "0%", enabled = loaded && d.speed != 1f)
            DjButton({ mixer.changeTempo(d, d.speed + 0.005f) }, Modifier.weight(1f), icon = Icons.Rounded.Add, description = stringResource(R.string.dj_faster), enabled = loaded)
        }
        TempoSlider(d, mixer, loaded)
        Text(
            "${stringResource(R.string.dj_key)}  ${DjKey.name(d.key)}${if (d.pitch != 0) String.format(Locale.US, " (%+d)", d.pitch) else ""}",
            style = MaterialTheme.typography.labelSmall.tabular(),
            color = DjColors.quiet,
            maxLines = 1,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            DjButton({ mixer.setPitch(d, d.pitch - 1) }, Modifier.weight(1f), icon = Icons.Rounded.Remove, description = stringResource(R.string.dj_key_down), enabled = loaded)
            DjButton({ if (!mixer.matchKey(d)) say(R.string.dj_key_unknown) }, Modifier.weight(1.4f), stringResource(R.string.dj_key_match), on = DjKey.fit(d.key, mixer.other(d).key), accent = d.accent, enabled = loaded)
            DjButton({ mixer.setPitch(d, d.pitch + 1) }, Modifier.weight(1f), icon = Icons.Rounded.Add, description = stringResource(R.string.dj_key_up), enabled = loaded)
        }
        PanelLabel("BPM")
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            DjButton({ mixer.scaleBpm(d, 0.5f) }, Modifier.weight(1f), "÷2", enabled = d.bpm > 0f)
            DjButton({ tick(); mixer.tapBeat(d) }, Modifier.weight(1.2f), stringResource(R.string.dj_tap), enabled = loaded)
            DjButton({ mixer.scaleBpm(d, 2f) }, Modifier.weight(1f), "×2", enabled = d.bpm > 0f)
        }
    }
}

@Composable
private fun TempoSlider(d: Deck, mixer: DjMixer, enabled: Boolean) = DjSlider(d.speed, { mixer.changeTempo(d, (it * 200).roundToInt() / 200f) }, d.accent, stringResource(R.string.dj_tempo), 0.5f..2.0f, enabled)

@Composable
private fun DjSlider(value: Float, onChange: (Float) -> Unit, accent: Color, description: String, range: ClosedFloatingPointRange<Float> = 0f..1f, enabled: Boolean = true, modifier: Modifier = Modifier.fillMaxWidth()) {
    Slider(
        value.coerceIn(range), onChange, modifier.heightIn(min = 40.dp).semantics { contentDescription = description }, enabled = enabled, valueRange = range,
        colors = SliderDefaults.colors(thumbColor = accent, activeTrackColor = accent, inactiveTrackColor = DjColors.line),
    )
}

// ---- Effects ----

@Composable
private fun FxPanel(mixer: DjMixer) {
    // 0 = deck A, 1 = both, 2 = deck B
    var target by rememberSaveable { mutableStateOf(1) }
    val on = when (target) { 0 -> listOf(mixer.a); 2 -> listOf(mixer.b); else -> mixer.decks }
    val shown = on.first()
    val fx = shown.fx
    val accent = if (target == 1) MaterialTheme.colorScheme.primary else shown.accent
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(stringResource(R.string.dj_deck, "A"), stringResource(R.string.dj_both), stringResource(R.string.dj_deck, "B")).forEachIndexed { i, name ->
                DjButton({ target = i }, Modifier.weight(1f), name, on = target == i, accent = when (i) { 0 -> mixer.a.accent; 2 -> mixer.b.accent; else -> MaterialTheme.colorScheme.primary })
            }
        }
        PanelLabel(stringResource(R.string.dj_units))
        DjUnit.entries.chunked(4).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { u -> DjButton({ mixer.useUnit(on, if (shown.unit == u) null else u, shown.unitAmount) }, Modifier.weight(1f), stringResource(u.label), on = shown.unit == u, accent = accent) }
            }
        }
        LabeledSlider(stringResource(R.string.dj_unit_amount), shown.unitAmount, { mixer.useUnit(on, shown.unit, it) }, accent)
        fun edit(change: (DjFxParams) -> DjFxParams) = mixer.editFx(on, null, change)
        Row(Modifier.fillMaxWidth()) {
            val m = Modifier.weight(1f)
            KnobWithKill(stringResource(R.string.dj_fx_low), fx.low, fx.killLow, { v -> edit { it.copy(low = v) } }, { edit { it.copy(killLow = !fx.killLow) } }, accent, m)
            KnobWithKill(stringResource(R.string.dj_fx_mid), fx.mid, fx.killMid, { v -> edit { it.copy(mid = v) } }, { edit { it.copy(killMid = !fx.killMid) } }, accent, m)
            KnobWithKill(stringResource(R.string.dj_fx_high), fx.high, fx.killHigh, { v -> edit { it.copy(high = v) } }, { edit { it.copy(killHigh = !fx.killHigh) } }, accent, m)
            Column(m, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Knob(stringResource(R.string.dj_fx_filter), fx.filterSweep, { v -> edit { it.copy(filterSweep = v) } }, accent, min = -1f, size = 62.dp)
            }
        }
        Row(Modifier.fillMaxWidth()) {
            val m = Modifier.weight(1f)
            Knob(stringResource(R.string.dj_fx_echo), fx.echoWet, { v -> edit { it.copy(echoWet = v) } }, accent, m)
            Knob(stringResource(R.string.dj_fx_flanger), fx.flangerWet, { v -> edit { it.copy(flangerWet = v) } }, accent, m)
            Knob(stringResource(R.string.dj_fx_reverb), fx.reverbWet, { v -> edit { it.copy(reverbWet = v) } }, accent, m)
            Knob(stringResource(R.string.dj_fx_bass), fx.bassBoost, { v -> edit { it.copy(bassBoost = v) } }, accent, m)
            Knob(stringResource(R.string.dj_fx_wide), fx.spatialWidth, { v -> edit { it.copy(spatialWidth = v) } }, accent, m)
        }
        // Kaoss-style XY Touch FX Pad
        var xyMode by rememberSaveable { mutableStateOf(DjMixer.XyFxMode.FILTER_REVERB) }
        var xyLatched by rememberSaveable { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PanelLabel(stringResource(R.string.dj_xy_pad), Modifier.weight(1f))
            Chip(stringResource(R.string.dj_xy_latch), xyLatched, accent) {
                xyLatched = !xyLatched
                if (!xyLatched) on.forEach { mixer.applyXyFx(it, xyMode, 0.5f, 0f, false) }
            }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip(stringResource(R.string.dj_xy_filter_reverb), xyMode == DjMixer.XyFxMode.FILTER_REVERB, accent) { xyMode = DjMixer.XyFxMode.FILTER_REVERB }
            Chip(stringResource(R.string.dj_xy_echo_hpf), xyMode == DjMixer.XyFxMode.DOTTED_ECHO_HPF, accent) { xyMode = DjMixer.XyFxMode.DOTTED_ECHO_HPF }
            Chip(stringResource(R.string.dj_xy_flanger_sweep), xyMode == DjMixer.XyFxMode.FLANGER_SWEEP, accent) { xyMode = DjMixer.XyFxMode.FLANGER_SWEEP }
        }
        XyFxPad(
            mode = xyMode,
            latched = xyLatched,
            accent = accent,
            onTouch = { x, y, active -> on.forEach { mixer.applyXyFx(it, xyMode, x, y, active) } },
            modifier = Modifier.fillMaxWidth().height(132.dp),
        )
        HorizontalDivider(color = DjColors.line)
        PanelLabel(stringResource(R.string.dj_presets))
        SwitchRow(stringResource(R.string.dj_auto_sound), stringResource(R.string.dj_auto_sound_desc), mixer.autoSound, mixer::chooseSounds)
        TwoRows(DjPresets) { p ->
            val sel = on.all { it.preset == p.name }
            Chip(p.name, sel, accent) { mixer.editFx(on, p.name) { p.fx.copy(noVoice = it.noVoice) } }
        }
        PanelLabel(stringResource(R.string.dj_vibes))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Vibe.entries.forEach { v -> Chip(stringResource(v.label), mixer.vibe == v, MaterialTheme.colorScheme.primary) { mixer.changeVibe(v) } }
        }
        PanelLabel(stringResource(R.string.dj_stems_title))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            DjButton({ on.forEach { mixer.toggleStem(it, 0) } }, Modifier.weight(1f), "VOC", on = on.all { it.stemVocal > 0.5f }, accent = Color(0xFF10B981))
            DjButton({ on.forEach { mixer.toggleStem(it, 1) } }, Modifier.weight(1f), "DRM", on = on.all { it.stemDrum > 0.5f }, accent = Color(0xFFFF6B35))
            DjButton({ on.forEach { mixer.toggleStem(it, 2) } }, Modifier.weight(1f), "BAS", on = on.all { it.stemBass > 0.5f }, accent = Color(0xFFEF4444))
            DjButton({ on.forEach { mixer.toggleStem(it, 3) } }, Modifier.weight(1f), "MEL", on = on.all { it.stemMelody > 0.5f }, accent = Color(0xFF60A5FA))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val allKeyLock = on.all { it.keyLock }
            DjButton({ on.forEach { mixer.setKeyLock(it, !allKeyLock) } }, Modifier.weight(1f), stringResource(R.string.dj_key_lock), on = allKeyLock, accent = accent)
            DjButton({ mixer.toggleSplitCue() }, Modifier.weight(1f), stringResource(if (mixer.splitCue) R.string.dj_split_cue_on else R.string.dj_split_cue), on = mixer.splitCue, accent = MaterialTheme.colorScheme.primary)
        }
        SwitchRow(stringResource(R.string.dj_no_voice), stringResource(R.string.dj_no_voice_desc), fx.noVoice) { v -> mixer.lessVoice(on, v) }
    }
}

@Composable
private fun Chip(name: String, on: Boolean, accent: Color, onClick: () -> Unit) {
    Box(
        Modifier
            .heightIn(min = 48.dp)
            .clip(ControlShape)
            .background(if (on) accent else DjColors.control)
            .border(1.dp, if (on) accent else DjColors.line, ControlShape)
            .selectable(on, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(name, style = MaterialTheme.typography.labelMedium, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, color = if (on) DjColors.onAccent else DjColors.text, maxLines = 1)
    }
}

/** Many choices in two rows that scroll sideways together, so most of them show at once. */
@Composable
private fun <T> TwoRows(all: List<T>, item: @Composable (T) -> Unit) {
    Column(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        all.chunked((all.size + 1) / 2).forEach { row -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { row.forEach { item(it) } } }
    }
}

@Composable
private fun KnobWithKill(label: String, value: Float, killed: Boolean, onChange: (Float) -> Unit, onKill: () -> Unit, accent: Color, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Knob(label, value, onChange, accent, min = -1f, enabled = !killed)
        val kill = stringResource(R.string.dj_kill)
        DjButton(onKill, Modifier.width(64.dp), kill, description = "$kill: $label", on = killed, accent = DjColors.live)
    }
}

// ---- Pads (Crisp Material Vector Icons — Zero Raw Unicode Emoji) ----

private val PadColors = listOf(
    Color(0xFFFF6B6B), Color(0xFF00E5FF), Color(0xFFFFAB00), Color(0xFFE07BFF),
    Color(0xFF22C55E), Color(0xFFFF7AB6), Color(0xFF7CA8FF), Color(0xFFFFD740),
)

private fun padVectorIcon(pad: PartySfxBoard.Pad): ImageVector = when (pad) {
    PartySfxBoard.Pad.AIRHORN, PartySfxBoard.Pad.TRIPLE_HORN, PartySfxBoard.Pad.REAL_HORN, PartySfxBoard.Pad.TRUCK_HORN -> Icons.Rounded.Campaign
    PartySfxBoard.Pad.SIREN, PartySfxBoard.Pad.HARD_SIREN -> Icons.Rounded.NotificationsActive
    PartySfxBoard.Pad.SCRATCH -> Icons.Rounded.Album
    PartySfxBoard.Pad.REWIND, PartySfxBoard.Pad.REVERSE -> Icons.Rounded.FastRewind
    PartySfxBoard.Pad.RISER, PartySfxBoard.Pad.LASER, PartySfxBoard.Pad.SUB_DROP, PartySfxBoard.Pad.BIG_DROP, PartySfxBoard.Pad.IMPACT -> Icons.Rounded.Bolt
    PartySfxBoard.Pad.FIREWORKS, PartySfxBoard.Pad.CHEER, PartySfxBoard.Pad.APPLAUSE, PartySfxBoard.Pad.LETS_GO -> Icons.Rounded.Celebration
    else -> when (pad.group) {
        PartySfxBoard.Group.HYPE -> Icons.AutoMirrored.Rounded.VolumeUp
        PartySfxBoard.Group.LAUGH -> Icons.Rounded.SentimentVerySatisfied
        PartySfxBoard.Group.MEME -> Icons.Rounded.TheaterComedy
        PartySfxBoard.Group.SILLY -> Icons.Rounded.Mood
        PartySfxBoard.Group.TEASE -> Icons.Rounded.Favorite
        PartySfxBoard.Group.MOMENT -> Icons.Rounded.MusicNote
        PartySfxBoard.Group.MINE -> Icons.Rounded.GraphicEq
    }
}

private enum class PadMode { SFX, HOT_CUES, BEAT_JUMP, SLICER }

@Composable
private fun PadsPanel(mixer: DjMixer, actions: DjActions) {
    val pads = mixer.pads
    val haptic = LocalHapticFeedback.current
    fun tick() = haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    var padMode by rememberSaveable { mutableStateOf(PadMode.SFX) }
    var targetDeck by rememberSaveable { mutableStateOf(0) } // 0 = Leading, 1 = A, 2 = B
    var group by rememberSaveable { mutableStateOf(PartySfxBoard.Group.HYPE) }
    var changing by remember { mutableStateOf<MySound?>(null) }
    val accent = MaterialTheme.colorScheme.primary
    val deck = when (targetDeck) { 1 -> mixer.a; 2 -> mixer.b; else -> mixer.leading() }
    LaunchedEffect(group, pads.mine.all.map { it.id to it.loops }) { pads.prepare(group) }
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip(stringResource(R.string.dj_pad_mode_sfx), padMode == PadMode.SFX, accent) { padMode = PadMode.SFX }
            Chip(stringResource(R.string.dj_pad_mode_cues), padMode == PadMode.HOT_CUES, accent) { padMode = PadMode.HOT_CUES }
            Chip(stringResource(R.string.dj_pad_mode_jump), padMode == PadMode.BEAT_JUMP, accent) { padMode = PadMode.BEAT_JUMP }
            Chip(stringResource(R.string.dj_pad_mode_slicer), padMode == PadMode.SLICER, accent) { padMode = PadMode.SLICER }
        }
        if (padMode != PadMode.SFX) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Chip(stringResource(R.string.dj_lead_deck, deck.id), targetDeck == 0, deck.accent) { targetDeck = 0 }
                Chip(stringResource(R.string.dj_deck, "A"), targetDeck == 1, mixer.a.accent) { targetDeck = 1 }
                Chip(stringResource(R.string.dj_deck, "B"), targetDeck == 2, mixer.b.accent) { targetDeck = 2 }
                Chip(stringResource(R.string.dj_instant_doubles), false, accent) {
                    tick()
                    mixer.instantDoubles(deck)
                }
            }
        }
        when (padMode) {
            PadMode.HOT_CUES -> {
                val loaded = deck.track != null
                (0 until 8).chunked(4).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { i ->
                            val at = deck.hotCues.getOrNull(i)
                            val cueTitle = stringResource(R.string.dj_cue_n, i + 1)
                            val label = if (at != null) "$cueTitle · ${Format.durationMs(at)}" else cueTitle
                            DjButton(
                                { tick(); mixer.hotCue(deck, i) },
                                Modifier.weight(1f).height(58.dp),
                                label,
                                on = at != null,
                                accent = HotCueColors[i % HotCueColors.size],
                                enabled = loaded,
                                onLongClick = { tick(); mixer.clearHotCue(deck, i) },
                            )
                        }
                    }
                }
            }
            PadMode.BEAT_JUMP -> {
                val loaded = deck.track != null
                listOf(-8, -4, -1, 1, 4, 8).chunked(3).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { b ->
                            DjButton(
                                { tick(); mixer.jumpBeats(deck, b) },
                                Modifier.weight(1f).height(58.dp),
                                stringResource(R.string.dj_beats_delta, b),
                                on = false,
                                accent = deck.accent,
                                enabled = loaded,
                            )
                        }
                    }
                }
            }
            PadMode.SLICER -> {
                val loaded = deck.track != null && deck.bpm > 0f
                // Quantize to beat index via derivedStateOf so Slicer recomposes ~2Hz instead of 60Hz!
                val activeSlice by remember(deck) {
                    derivedStateOf {
                        if (deck.track != null && deck.bpm > 0f && deck.beatLength > 0f && deck.isPlaying) {
                            val anchor = deck.parts?.drop ?: deck.beatMs
                            kotlin.math.floor((deck.posMs - anchor) / deck.beatLength).toInt().mod(8)
                        } else -1
                    }
                }
                (0 until 8).chunked(4).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { slice ->
                            DjButton(
                                { tick(); mixer.sliceJump(deck, slice) },
                                Modifier.weight(1f).height(58.dp),
                                stringResource(R.string.dj_beat_n, slice + 1),
                                on = activeSlice == slice,
                                accent = HotCueColors[slice % HotCueColors.size],
                                enabled = loaded,
                            )
                        }
                    }
                }
            }
            PadMode.SFX -> {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PartySfxBoard.Group.entries.forEach { g -> Chip(stringResource(g.label), group == g, accent) { group = g } }
                }
                if (pads.anyOn) DjButton({ tick(); pads.stopAll() }, Modifier.fillMaxWidth(), stringResource(R.string.dj_pads_stop), icon = Icons.Rounded.Stop, on = true, accent = DjColors.live)
                if (group == PartySfxBoard.Group.MINE) {
                    Text(stringResource(if (pads.mine.all.isEmpty()) R.string.dj_mine_none else R.string.dj_mine_desc), style = MaterialTheme.typography.bodySmall, color = DjColors.quiet)
                    DjButton(actions.bringSounds, Modifier.fillMaxWidth(), stringResource(if (actions.bringing) R.string.dj_mine_adding else R.string.dj_mine_add), icon = Icons.Rounded.Add)
                }
                if (group == PartySfxBoard.Group.MINE) PadGrid(pads.mine.all) { i, s, m ->
                    PadButton({ tick(); pads.trigger(s) }, m, s.name, if (s.loops) Icons.Rounded.Repeat else Icons.Rounded.MusicNote, PadColors[i % PadColors.size], pads.isOn(s), stringResource(R.string.dj_mine_change)) { changing = s }
                } else PadGrid(PartySfxBoard.Pad.entries.filter { it.group == group }) { i, pad, m ->
                    PadButton({ tick(); pads.trigger(pad) }, m, pad.label, padVectorIcon(pad), PadColors[i % PadColors.size], pads.isOn(pad))
                }
                if (group == PartySfxBoard.Group.MOMENT || group == PartySfxBoard.Group.MINE)
                    SwitchRow(stringResource(R.string.dj_pads_lower), stringResource(R.string.dj_pads_lower_desc), pads.lowerMusic) { pads.lowerMusic = it }
                LabeledSlider(stringResource(R.string.dj_sfx), pads.volume, pads::setLoudness, accent)
            }
        }
    }
    changing?.let { s -> ChangeSound(pads, s) { changing = null } }
}

@Composable
private fun <T> PadGrid(all: List<T>, pad: @Composable (Int, T, Modifier) -> Unit) {
    val wide = 4
    all.withIndex().chunked(wide).forEach { row ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { (i, x) -> pad(i, x, Modifier.weight(1f).height(68.dp)) }
            repeat(wide - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

/** Name, repeat or remove one of your own sounds. */
@Composable
private fun ChangeSound(pads: PartySfxBoard, sound: MySound, onDone: () -> Unit) {
    var name by remember(sound.id) { mutableStateOf(sound.name) }
    var loops by remember(sound.id) { mutableStateOf(sound.loops) }
    var confirmRemove by remember(sound.id) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text(stringResource(R.string.dj_mine_change)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.m)) {
                OutlinedTextField(name, { name = it.take(40) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(R.string.dj_mine_name)) })
                SwitchRow(stringResource(R.string.dj_mine_loop), stringResource(R.string.dj_mine_loop_desc), loops) { loops = it }
                TextButton(
                    onClick = {
                        if (confirmRemove) { pads.remove(sound); onDone() } else confirmRemove = true
                    },
                ) {
                    Text(stringResource(if (confirmRemove) R.string.delete else R.string.remove), color = DjColors.live)
                }
            }
        },
        confirmButton = { TextButton({ pads.mine.change(sound, name, loops); onDone() }) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onDone) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun LabeledSlider(label: String, value: Float, onChange: (Float) -> Unit, accent: Color, range: ClosedFloatingPointRange<Float> = 0f..1f, shown: String = "${(value * 100).toInt()}%") {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, Modifier.width(92.dp), style = MaterialTheme.typography.labelMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        DjSlider(value, onChange, accent, label, range, modifier = Modifier.weight(1f))
        Text(shown, Modifier.width(44.dp), style = MaterialTheme.typography.labelSmall.tabular(), color = DjColors.quiet, maxLines = 1)
    }
}

// ---- Auto DJ ----

/** A mood to start a set with one tap: what is searched for, in the words of the internet. */
internal class Mood(val name: String, val words: String)

internal val Moods = listOf(
    Mood("Party", "party hits"), Mood("Sexy", "sexy dance"), Mood("Budots", "budots remix"), Mood("OPM", "OPM hits"), Mood("Hip-hop", "hip hop party"), Mood("Pop", "pop hits"),
    Mood("EDM", "EDM festival"), Mood("Jazz", "smooth jazz"), Mood("R&B", "r&b hits"),
    Mood("K-pop", "kpop dance"), Mood("80s", "80s hits"), Mood("Rock", "rock hits"), Mood("Reggae", "reggae remix"),
    Mood("House", "house music"), Mood("Inuman", "inuman"), Mood("Love", "love songs"), Mood("Acoustic", "acoustic covers"), Mood("Chill", "chill lofi"),
)

/** Say what you want to hear; specific songs show an interactive picker, vibes launch Vibe Radio. */
@Composable
private fun LiveDj(mixer: DjMixer, online: DjOnline, actions: DjActions) {
    var wish by rememberSaveable { mutableStateOf("") }
    var video by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var searchResults by remember { mutableStateOf<List<DjSong>>(emptyList()) }
    var searchError by remember { mutableStateOf<String?>(null) }
    val keyboard = LocalSoftwareKeyboardController.current
    val accent = MaterialTheme.colorScheme.primary

    LaunchedEffect(searchQuery, video) {
        if (searchQuery.isBlank()) {
            searchResults = emptyList()
            searchError = null
            searching = false
            return@LaunchedEffect
        }
        searching = true
        searchError = null
        searchResults = emptyList()
        val collected = ArrayList<DjSong>()
        fun merge(more: List<DjSong>) {
            collected.addAll(more)
            searchResults = DjChoice.rankSearchResults(searchQuery, collected.distinctBy { it.url }, limit = 10)
        }
        try {
            val all = online.search(searchQuery, video, ::merge)
            merge(all)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            searchError = e.message
        }
        searching = false
    }

    fun startRadio(words: String) {
        keyboard?.hide()
        searchQuery = ""
        online.start(words, video)
    }

    fun submitQuery(raw: String) {
        val q = raw.trim()
        if (q.isEmpty()) return
        keyboard?.hide()
        if (DjChoice.classifyIntent(q) == DjChoice.QueryIntent.SPECIFIC_SONG_OR_ARTIST) {
            searchQuery = q
        } else {
            startRadio(q)
        }
    }

    Text(stringResource(R.string.dj_live), style = MaterialTheme.typography.titleMedium)
    val playing = online.playing
    if (playing != null) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Icons.Rounded.Radio, null, tint = accent)
            Column(Modifier.weight(1f)) {
                Text(playing, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    stringResource(if (online.starting) R.string.dj_live_finding else if (online.waiting) R.string.dj_live_next else mixer.doing ?: R.string.dj_live_on),
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodySmall, color = accent,
                )
                if (mixer.autoSound && !online.starting) mixer.leading().preset?.let { Text(stringResource(R.string.dj_sound_is, it), style = MaterialTheme.typography.bodySmall, color = DjColors.quiet) }
            }
            DjButton(online::stop, Modifier.width(88.dp), stringResource(R.string.dj_live_stop))
        }
        online.problem?.let { Text(stringResource(R.string.dj_live_retry, it), style = MaterialTheme.typography.bodySmall, color = DjColors.live) }
    } else {
        OutlinedTextField(
            wish,
            { wish = it; if (it.isBlank()) searchQuery = "" },
            Modifier.fillMaxWidth(),
            singleLine = true,
            shape = CircleShape,
            placeholder = { Text(stringResource(R.string.dj_live_hint), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            leadingIcon = { Icon(Icons.Rounded.Search, null) },
            trailingIcon = {
                if (wish.isNotBlank()) {
                    IconButton({ submitQuery(wish) }) { Icon(Icons.Rounded.Search, stringResource(R.string.dj_live_start), tint = accent) }
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { submitQuery(wish) }, onGo = { submitQuery(wish) }),
        )
        if (searchQuery.isNotBlank()) {
            Column(
                Modifier.fillMaxWidth().clip(ControlShape).background(DjColors.well).padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DjButton(
                        { startRadio(searchQuery) },
                        Modifier.weight(1f),
                        stringResource(R.string.dj_vibe_radio_from, searchQuery),
                        icon = Icons.Rounded.Radio,
                        on = true,
                        accent = accent,
                    )
                    IconButton({ searchQuery = "" }) {
                        Icon(Icons.Rounded.Close, stringResource(R.string.cancel), tint = DjColors.quiet)
                    }
                }
                if (searching && searchResults.isEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text(stringResource(R.string.dj_searching), style = MaterialTheme.typography.bodySmall, color = DjColors.quiet)
                    }
                } else if (searchResults.isEmpty()) {
                    Text(searchError ?: stringResource(R.string.dj_set_nothing, searchQuery), style = MaterialTheme.typography.bodySmall, color = DjColors.quiet)
                } else {
                    searchResults.forEach { song ->
                        OnlineResultRow(
                            song = song,
                            video = video,
                            queued = online.wanted(song) || mixer.queue.any { it.title == song.title },
                            onDeckA = {
                                online.load(mixer.a, song, video) { actions.say(R.string.dj_song_failed) }
                                searchQuery = ""
                            },
                            onDeckB = {
                                online.load(mixer.b, song, video) { actions.say(R.string.dj_song_failed) }
                                searchQuery = ""
                            },
                            onQueue = {
                                online.toggleNext(song, video) { actions.say(R.string.dj_song_failed) }
                            },
                        )
                    }
                }
            }
        }
        TwoRows(Moods) { m ->
            DjButton({
                wish = m.words
                startRadio(m.words)
            }, Modifier.width(88.dp), m.name)
        }
        online.problem?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = DjColors.live) }
        SwitchRow(stringResource(R.string.dj_live_video), stringResource(R.string.dj_live_video_desc), video) { video = it }
    }
}

@Composable
private fun SwitchRow(title: String, about: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(on, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.m),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (about.isNotBlank()) Text(about, style = MaterialTheme.typography.bodySmall, color = DjColors.quiet, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Switch(on, null)
    }
}

@Composable
private fun AutoDjPanel(mixer: DjMixer, online: DjOnline, actions: DjActions) {
    val accent = MaterialTheme.colorScheme.primary
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        LiveDj(mixer, online, actions)
        HorizontalDivider(color = DjColors.line)
        SwitchRow(stringResource(R.string.dj_tab_auto), stringResource(R.string.dj_auto_desc), mixer.autoDj) { on ->
            if (!on) online.stop()
            if (!mixer.switchAutoDj(on)) actions.say(R.string.dj_auto_nothing)
        }
        SwitchRow(stringResource(R.string.dj_remix), stringResource(R.string.dj_remix_desc), mixer.remix) { mixer.remix = it }
        if (mixer.remix) SwitchRow(stringResource(R.string.dj_jokes), stringResource(R.string.dj_jokes_desc), mixer.jokes) { mixer.jokes = it }
        if (mixer.remix) {
            PanelLabel(stringResource(R.string.dj_energy))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                DjEnergy.entries.forEach { e -> DjButton({ mixer.changeEnergy(e) }, Modifier.weight(1f), stringResource(e.label), on = mixer.energy == e, accent = accent) }
            }
            PanelLabel(stringResource(R.string.dj_length))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SongLength.entries.forEach { l -> DjButton({ mixer.songLength = l }, Modifier.weight(1f), stringResource(l.label), on = mixer.songLength == l, accent = accent) }
            }
        }
        PanelLabel(stringResource(R.string.dj_mix_length))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(8, 16, 32, 64).forEach { n -> DjButton({ mixer.mixBeats = n }, Modifier.weight(1f), "$n", on = mixer.mixBeats == n, accent = accent) }
        }
        if (mixer.remix) {
            PanelLabel(stringResource(R.string.dj_persona_title))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DjPersona.entries.forEach { p ->
                    val label = when (p) {
                        DjPersona.CLUB_RESIDENT -> stringResource(R.string.dj_persona_club)
                        DjPersona.BATTLE_3STYLE -> stringResource(R.string.dj_persona_battle)
                        DjPersona.RNB_SELECTOR -> stringResource(R.string.dj_persona_rnb)
                        DjPersona.PINOY_FIESTA -> stringResource(R.string.dj_persona_fiesta)
                        DjPersona.WORKOUT_ESCALATOR -> stringResource(R.string.dj_persona_workout)
                    }
                    Chip(label, mixer.persona == p, accent) { mixer.changePersona(p) }
                }
            }
        }
    }
}

private val SongRowHeight = 60.dp

/** The songs that come next: drag one by its handle to another place, or tap it to play it now or next. */
@Composable
private fun UpNext(mixer: DjMixer, songs: List<DjTrack>) {
    val row = with(LocalDensity.current) { SongRowHeight.toPx() }
    val haptic = LocalHapticFeedback.current
    var held by remember { mutableStateOf<Long?>(null) }
    var moved by remember { mutableFloatStateOf(0f) }
    val now by rememberUpdatedState(songs)
    fun target(from: Int) = (from + (moved / row).roundToInt()).coerceIn(now.indices)
    val from = songs.indexOfFirst { it.uid == held }
    val to = if (from >= 0) target(from) else -1
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        songs.forEachIndexed { i, t ->
            key(t.uid) {
                val mine = i == from
                val aside by animateFloatAsState(if (from < 0 || mine) 0f else if (i in (from + 1)..to) -row else if (i in to until from) row else 0f, if (from < 0) snap() else spring(), label = "aside")
                var menu by remember { mutableStateOf(false) }
                val up = stringResource(R.string.dj_move_up)
                val down = stringResource(R.string.dj_move_down)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(SongRowHeight)
                        .zIndex(if (mine) 1f else 0f)
                        .graphicsLayer { translationY = if (mine) moved.coerceIn(-from * row, (now.lastIndex - from).coerceAtLeast(0) * row) else aside }
                        .clip(ControlShape)
                        .background(if (mine) DjColors.control else DjColors.well)
                        .semantics {
                            customActions = buildList {
                                if (i > 0) add(CustomAccessibilityAction(up) { mixer.arrange(t, i - 1); true })
                                if (i < songs.lastIndex) add(CustomAccessibilityAction(down) { mixer.arrange(t, i + 1); true })
                            }
                        },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.size(48.dp).pointerInput(t.uid) {
                            fun done() { held = null; moved = 0f }
                            detectVerticalDragGestures(
                                onDragStart = { held = t.uid; moved = 0f; haptic.performHapticFeedback(HapticFeedbackType.LongPress) },
                                onDragEnd = { val at = now.indexOfFirst { it.uid == held }; if (at >= 0) mixer.arrange(now[at], target(at)); done() },
                                onDragCancel = ::done,
                            ) { change, by -> change.consume(); moved += by }
                        },
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Rounded.DragHandle, stringResource(R.string.dj_drag, t.title), tint = DjColors.quiet) }
                    Column(Modifier.weight(1f).fillMaxHeight().clickable(role = Role.Button) { menu = true }, verticalArrangement = Arrangement.Center) {
                        Text(t.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val about = listOfNotNull(if (i == 0 && mixer.readied) stringResource(R.string.dj_ready) else null, t.artist).joinToString(" · ")
                        if (about.isNotEmpty()) Text(about, style = MaterialTheme.typography.bodySmall, color = DjColors.quiet, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem({ Text(stringResource(R.string.dj_play_now)) }, { menu = false; mixer.playNow(t) }, leadingIcon = { Icon(Icons.Rounded.PlayArrow, null) })
                            if (i > 0) DropdownMenuItem({ Text(stringResource(R.string.dj_play_next)) }, { menu = false; mixer.playNext(t) }, leadingIcon = { Icon(Icons.AutoMirrored.Rounded.QueueMusic, null) })
                            DropdownMenuItem({ Text(stringResource(R.string.remove)) }, { menu = false; mixer.drop(t) }, leadingIcon = { Icon(Icons.Rounded.Close, null) })
                        }
                    }
                    IconButton({ mixer.drop(t) }) { Icon(Icons.Rounded.Close, "${stringResource(R.string.remove)}: ${t.title}", tint = DjColors.quiet) }
                }
            }
        }
    }
}

// ---- Audio & Mic Sheet ----

@Composable
private fun MicLevelBar(mic: PartyMicRouter, accent: Color) {
    val level by mic.micLevel.collectAsState()
    Canvas(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape)) {
        drawRoundRect(DjColors.line, cornerRadius = CornerRadius(size.height / 2))
        val w = (size.width * level.coerceIn(0f, 1f))
        if (w > 0f) {
            drawRoundRect(if (level > 0.75f) DjColors.live else accent, size = Size(w, size.height), cornerRadius = CornerRadius(size.height / 2))
        }
    }
}

@Composable
private fun MicPanel(mixer: DjMixer, actions: DjActions) {
    val mic = mixer.mic
    val inputs by mic.inputs.collectAsState()
    val outputs by mic.outputs.collectAsState()
    val chosen by mic.selectedInputId.collectAsState()
    val on by mic.active.collectAsState()
    val speaking by mic.speaking.collectAsState()
    var gain by remember { mutableStateOf(mic.micGain) }
    var echo by remember { mutableStateOf(mic.micEcho) }
    var hall by remember { mutableStateOf(mic.micHall) }
    var style by remember { mutableStateOf(mic.style) }
    var pitch by remember { mutableStateOf(mic.micPitch) }
    var hear by remember { mutableStateOf(mic.hear) }
    var size by remember { mutableStateOf(mic.micSize) }
    val accent = MaterialTheme.colorScheme.primary
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            DjButton(actions.toggleMic, Modifier.width(140.dp), stringResource(if (on) R.string.dj_mic_stop else R.string.dj_mic_start), on = true, accent = if (on) DjColors.live else accent)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    stringResource(if (!on) R.string.dj_mic_off else if (speaking && mixer.autoDuck) R.string.dj_mic_voice else R.string.dj_mic_listening),
                    style = MaterialTheme.typography.labelSmall,
                    color = DjColors.quiet,
                )
                MicLevelBar(mic, accent)
            }
        }
        SwitchRow(stringResource(R.string.dj_mic_hear), stringResource(R.string.dj_mic_hear_desc), hear) { hear = it; mic.hear = it }
        val speakers = outputs.filter { it.deviceInfo.type != android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
        if (hear && speakers.size > 1) {
            PanelLabel(stringResource(R.string.dj_mic_plays_on))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip(stringResource(R.string.dj_with_music), mixer.voiceOutput == null, accent) { mixer.voiceOn(null) }
                speakers.forEach { s -> Chip(s.name, mixer.voiceOutput == s.id, accent) { mixer.voiceOn(s) } }
            }
        }
        PanelLabel(stringResource(R.string.dj_voices))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MicStyle.entries.forEach { s -> Chip(stringResource(s.label), style == s, accent) { mic.choose(s); style = s; echo = s.echo; hall = s.hall } }
        }
        PanelLabel(stringResource(R.string.dj_mic_fx_presets))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MicPreset.entries.forEach { p ->
                val pLabel = when (p) {
                    MicPreset.CLEAN -> stringResource(R.string.dj_mic_preset_clean)
                    MicPreset.CLUB_REVERB -> stringResource(R.string.dj_mic_preset_reverb)
                    MicPreset.SLAPBACK_ECHO -> stringResource(R.string.dj_mic_preset_slapback)
                    MicPreset.MEGAPHONE -> stringResource(R.string.dj_mic_preset_megaphone)
                }
                Chip(pLabel, mixer.micPreset == p, accent) { mixer.selectMicPreset(p) }
            }
        }
        if (mixer.lastRecordedMix != null && actions.exportMixVideo != null) {
            DjButton(actions.exportMixVideo, Modifier.fillMaxWidth(), stringResource(R.string.dj_export_mix_video), on = true, accent = accent)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Rounded.Usb, null, Modifier.size(18.dp), tint = if (actions.midiDevice != null) accent else DjColors.quiet)
            Text(
                actions.midiDevice?.let { stringResource(R.string.dj_midi_connected, it) } ?: stringResource(R.string.dj_midi_ready),
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = if (actions.midiDevice != null) DjColors.text else DjColors.quiet,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            actions.toggleMidiLearn?.let { toggle ->
                Chip(stringResource(R.string.dj_midi_learn), actions.midiLearn, accent, toggle)
            }
        }
        LabeledSlider(stringResource(R.string.dj_mic_gain), gain, { gain = it; mic.micGain = it }, accent, 0.2f..2.8f)
        LabeledSlider(stringResource(R.string.dj_mic_pitch), pitch, { pitch = it.roundToInt().toFloat(); mic.micPitch = pitch }, accent, -12f..12f, if (pitch > 0) "+${pitch.toInt()}" else "${pitch.toInt()}")
        LabeledSlider(stringResource(R.string.dj_mic_size), size, { size = if (abs(it) < 0.06f) 0f else it; mic.micSize = size }, accent, -1f..1f)
        LabeledSlider(stringResource(R.string.dj_mic_echo), echo, { echo = it; mic.micEcho = it }, accent, 0f..0.75f)
        LabeledSlider(stringResource(R.string.dj_mic_hall), hall, { hall = it; mic.micHall = it }, accent, 0f..1f)
        SwitchRow(stringResource(R.string.dj_duck), stringResource(R.string.dj_duck_desc), mixer.autoDuck) { mixer.autoDuck = it }
        HorizontalDivider(color = DjColors.line)
        PanelLabel(stringResource(R.string.dj_choose_mic))
        inputs.forEach { ep ->
            val picked = ep.id == chosen
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(ControlShape)
                    .background(if (picked) accent.copy(alpha = 0.14f) else DjColors.control)
                    .selectable(picked, role = Role.RadioButton) { mic.selectInput(ep.id) }
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val icon = when (ep.typeLabel) {
                    "BLUETOOTH" -> Icons.Rounded.BluetoothAudio
                    "WIRED" -> Icons.Rounded.Headphones
                    "USB" -> Icons.Rounded.Usb
                    else -> Icons.Rounded.PhoneAndroid
                }
                Icon(icon, null, Modifier.size(20.dp), tint = if (picked) accent else DjColors.quiet)
                Text(ep.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (picked) Icon(Icons.Rounded.CheckCircle, null, Modifier.size(20.dp), tint = accent)
            }
        }
        PanelLabel(stringResource(R.string.dj_outputs))
        Speakers(mixer, outputs, actions)
    }
}

/** Where the music comes out. Android plays it on the first; the others can play along. */
@Composable
private fun Speakers(mixer: DjMixer, outputs: List<AudioEndpoint>, actions: DjActions) {
    val speaker = mixer.speaker
    val all = outputs.filter { it.deviceInfo.type != android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
    val main = all.firstOrNull { it.id == mixer.output } ?: all.firstOrNull()
    val others = all.filter { it.id != main?.id }
    LaunchedEffect(all, main) { if (speaker.playing != null && others.none { it.id == speaker.playing }) speaker.stop() }
    if (all.size > 1) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        all.forEach { out -> Chip(out.name, out.id == main?.id, MaterialTheme.colorScheme.primary) { mixer.playOn(out) } }
    } else main?.let { Text(it.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    others.forEach { out ->
        SwitchRow(out.name, stringResource(R.string.dj_second_speaker), speaker.playing == out.id) { on ->
            if (!on) speaker.stop() else if (!speaker.start(out.deviceInfo)) actions.say(R.string.dj_second_failed)
        }
    }
    if (speaker.playing != null) {
        var later by remember { mutableStateOf(speaker.later) }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.dj_second_timing), Modifier.width(92.dp), style = MaterialTheme.typography.labelMedium, maxLines = 2)
            DjSlider(later.toFloat(), { later = (it / 10).roundToInt() * 10; speaker.later = later }, MaterialTheme.colorScheme.primary, stringResource(R.string.dj_second_timing), -300f..300f, modifier = Modifier.weight(1f))
            Text("$later ms", Modifier.width(54.dp), style = MaterialTheme.typography.labelSmall.tabular(), color = DjColors.quiet)
        }
    }
}

// ---- Party TV ----

/**
 * The videos of both decks full screen, faded by the crossfader in draw phase (zero 60Hz recomposition).
 */
@Composable
fun PartyStage(mixer: DjMixer, onTurn: () -> Unit, onClose: () -> Unit) {
    val playing by remember(mixer) { derivedStateOf { mixer.a.isPlaying || mixer.b.isPlaying } }
    var controls by rememberSaveable { mutableStateOf(true) }
    KeepMoving(mixer, playing)
    LaunchedEffect(controls, playing) { if (controls && playing) { delay(5_000); controls = false } }
    val hide = stringResource(R.string.dj_stage_controls)
    Box(Modifier.fillMaxSize().background(Color.Black).clickable(remember { MutableInteractionSource() }, null, onClickLabel = hide) { controls = !controls }) {
        val a = mixer.a.track?.isVideo == true
        val b = mixer.b.track?.isVideo == true
        if (a) DeckVideo(mixer.a, Modifier.fillMaxSize().graphicsLayer { alpha = if (b) 1f - mixer.crossfader else 1f }, whole = true)
        if (b) DeckVideo(mixer.b, Modifier.fillMaxSize().graphicsLayer { alpha = if (a) mixer.crossfader else 1f }, whole = true)
        if (!controls) return@Box
        Row(Modifier.align(Alignment.TopEnd).statusBarsPadding().displayCutoutPadding().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val round = Modifier.clip(CircleShape).background(Color.Black.copy(alpha = 0.6f))
            IconButton(onTurn, round) { Icon(Icons.Rounded.ScreenRotation, stringResource(R.string.dj_stage_turn), tint = Color.White) }
            IconButton(onClose, round) { Icon(Icons.Rounded.FullscreenExit, stringResource(R.string.exit_fullscreen), tint = Color.White) }
        }
        CrossfaderSlider(
            { mixer.crossfader },
            mixer::moveCrossfader,
            stringResource(R.string.dj_crossfader),
            Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .displayCutoutPadding()
                .padding(16.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.55f))
                .padding(horizontal = 16.dp)
                .fillMaxWidth()
                .height(52.dp),
        )
    }
}
