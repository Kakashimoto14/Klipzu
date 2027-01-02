package com.klipzu.app.dj

import android.graphics.Paint
import android.view.LayoutInflater
import androidx.annotation.OptIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.klipzu.app.R
import com.klipzu.app.library.LocalMedia
import com.klipzu.app.library.rememberThumb
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** The console is always dark, unified with [com.klipzu.app.ui.theme.StudioColors]. */
internal object DjColors {
    val background = com.klipzu.app.ui.theme.StudioColors.canvas
    val panel = com.klipzu.app.ui.theme.StudioColors.surface
    val control = com.klipzu.app.ui.theme.StudioColors.control
    val well = com.klipzu.app.ui.theme.StudioColors.well
    val line = com.klipzu.app.ui.theme.StudioColors.border
    val text = com.klipzu.app.ui.theme.StudioColors.text
    val quiet = com.klipzu.app.ui.theme.StudioColors.muted
    val live = com.klipzu.app.ui.theme.StudioColors.live
    /** Keys that go together. */
    val fits = com.klipzu.app.ui.theme.StudioColors.sync
    val onAccent = com.klipzu.app.ui.theme.StudioColors.onAccent
}

internal val ControlShape = RoundedCornerShape(12.dp)

/** A square-ish console button: a label or an icon, lit in [accent] while [on]. */
@kotlin.OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun DjButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    icon: ImageVector? = null,
    description: String? = null,
    on: Boolean = false,
    accent: Color = DjColors.text,
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
) {
    Box(
        modifier
            .heightIn(min = 48.dp)
            .alpha(if (enabled) 1f else 0.4f)
            .clip(ControlShape)
            .background(if (on) accent else DjColors.control)
            .combinedClickable(enabled = enabled, role = Role.Button, onClick = onClick, onLongClick = onLongClick)
            .semantics { selected = on; description?.let { contentDescription = it } },
        contentAlignment = Alignment.Center,
    ) { ButtonFace(label, icon, if (on) DjColors.onAccent else DjColors.text) }
}

/** Acts the moment it's touched (a tap that waits for the finger to lift is late on the beat), and again on release. */
@Composable
internal fun TouchButton(
    onDown: () -> Unit,
    onUp: () -> Unit,
    modifier: Modifier,
    description: String,
    color: (pressed: Boolean) -> Color,
    enabled: Boolean = true,
    content: @Composable (pressed: Boolean) -> Unit,
) {
    var pressed by remember { mutableStateOf(false) }
    val down by rememberUpdatedState(onDown)
    val up by rememberUpdatedState(onUp)
    Box(
        modifier
            .heightIn(min = 48.dp)
            .alpha(if (enabled) 1f else 0.4f)
            .clip(ControlShape)
            .background(color(pressed))
            .semantics {
                role = Role.Button
                contentDescription = description
                onClick { down(); up(); true }
            }
            .pointerInput(enabled) {
                if (enabled) awaitEachGesture {
                    awaitFirstDown().consume()
                    pressed = true
                    down()
                    // Also when the finger slides off or the screen changes: a held loop must never get stuck.
                    try { waitForUpOrCancellation()?.consume() } finally { pressed = false; up() }
                }
            },
        contentAlignment = Alignment.Center,
    ) { Box(Modifier.clearAndSetSemantics { }) { content(pressed) } }
}

/**
 * A sound pad with a crisp vector icon (zero raw emoji). It sounds while the finger is still down,
 * while allowing clean scrolling. [onHold] is for holding it longer, named [hold].
 */
@Composable
internal fun PadButton(
    onTap: () -> Unit,
    modifier: Modifier,
    label: String,
    icon: ImageVector,
    accent: Color,
    on: Boolean = false,
    hold: String? = null,
    onHold: (() -> Unit)? = null,
) {
    var pressed by remember { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current
    val tap by rememberUpdatedState(onTap)
    val held by rememberUpdatedState(onHold)
    val lit = pressed || on
    val idleBg = remember(accent) { accent.copy(alpha = 0.16f) }
    val borderCol = remember(accent, lit) { if (lit) accent else accent.copy(alpha = 0.35f) }
    val fg = if (lit) DjColors.onAccent else DjColors.text
    Column(
        modifier
            .heightIn(min = 64.dp)
            .clip(ControlShape)
            .background(if (lit) accent else idleBg)
            .border(1.dp, borderCol, ControlShape)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = label
                selected = on
                onClick { tap(); true }
                if (onHold != null) onLongClick(hold) { onHold(); true }
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val first = awaitFirstDown()
                    // True: let go already. False: scrolling. Null: the finger rests on the pad.
                    val soon = withTimeoutOrNull(SCROLL_MS) {
                        var tapped: Boolean? = null
                        while (tapped == null) {
                            val c = awaitPointerEvent().changes.firstOrNull { it.id == first.id }
                            tapped = if (c == null || c.isConsumed || (c.position - first.position).getDistance() > viewConfiguration.touchSlop / 2) false else if (!c.pressed) true else null
                        }
                        tapped
                    }
                    if (soon == false) return@awaitEachGesture
                    if (held == null) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        tap()
                        if (soon == true) return@awaitEachGesture
                        pressed = true
                        try { waitForUpOrCancellation() } finally { pressed = false }
                    } else {
                        if (soon == true) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            tap()
                            return@awaitEachGesture
                        }
                        pressed = true
                        try {
                            val up = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) { waitForUpOrCancellation(); true }
                            if (up == null) {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                held?.invoke()
                                waitForUpOrCancellation()
                            } else {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                tap()
                            }
                        } finally { pressed = false }
                    }
                }
            }
            .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, Modifier.size(20.dp).clearAndSetSemantics { }, tint = if (lit) DjColors.onAccent else accent)
        Text(
            label,
            Modifier.clearAndSetSemantics { },
            color = fg,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (lit) FontWeight.Bold else FontWeight.Medium,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private const val SCROLL_MS = 45L

@Composable
private fun ButtonFace(label: String?, icon: ImageVector?, tint: Color) = Row(verticalAlignment = Alignment.CenterVertically) {
    if (icon != null) Icon(icon, null, Modifier.size(20.dp), tint = tint)
    if (label != null) {
        Text(label, Modifier.padding(horizontal = 4.dp), color = tint, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A knob from [min] to [max]. Drag up or down (or sideways); double-tap goes back to [rest]. */
@Composable
internal fun Knob(
    label: String,
    value: Float,
    onChange: (Float) -> Unit,
    accent: Color,
    modifier: Modifier = Modifier,
    min: Float = 0f,
    max: Float = 1f,
    rest: Float = 0f,
    enabled: Boolean = true,
    size: Dp = 50.dp,
) {
    val current by rememberUpdatedState(value)
    val change by rememberUpdatedState(onChange)
    val haptic = LocalHapticFeedback.current
    Column(
        modifier
            .alpha(if (enabled) 1f else 0.35f)
            .pointerInput(enabled, min, max) {
                if (!enabled) return@pointerInput
                val travel = 170.dp.toPx()
                var lastTap = 0L
                awaitEachGesture {
                    val first = awaitFirstDown()
                    first.consume()
                    var v = current
                    var moved = 0f
                    while (true) {
                        val e = awaitPointerEvent().changes.firstOrNull { it.id == first.id } ?: break
                        if (!e.pressed) break
                        val d = e.positionChange()
                        e.consume()
                        moved += abs(d.x) + abs(d.y)
                        val before = v
                        v = (v + (d.x - d.y) / travel * (max - min)).coerceIn(min, max)
                        if ((before - rest) * (v - rest) < 0) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        if (moved > viewConfiguration.touchSlop) change(v)
                    }
                    if (moved <= viewConfiguration.touchSlop) {
                        if (first.uptimeMillis - lastTap < viewConfiguration.doubleTapTimeoutMillis) { change(rest); lastTap = 0 } else lastTap = first.uptimeMillis
                    }
                }
            }
            .clearAndSetSemantics {
                contentDescription = label
                progressBarRangeInfo = ProgressBarRangeInfo(value, min..max)
                setProgress { change(it.coerceIn(min, max)); true }
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Canvas(Modifier.size(size)) {
            val w = 4.dp.toPx()
            val inset = Offset(w / 2, w / 2)
            val arc = Size(this.size.width - w, this.size.height - w)
            fun angle(v: Float) = 135f + 270f * (v - min) / (max - min)
            drawArc(DjColors.line, 135f, 270f, false, inset, arc, style = Stroke(w, cap = StrokeCap.Round))
            if (abs(value - rest) > 0.005f * (max - min)) drawArc(accent, angle(rest), angle(value) - angle(rest), false, inset, arc, style = Stroke(w, cap = StrokeCap.Round))
            val r = this.size.minDimension / 2 - w * 2
            drawCircle(DjColors.control, r)
            val a = angle(value) / 180f * PI.toFloat()
            drawLine(DjColors.text, center + Offset(cos(a), sin(a)) * (r * 0.4f), center + Offset(cos(a), sin(a)) * (r * 0.88f), 2.5.dp.toPx(), StrokeCap.Round)
        }
        Text(label, style = MaterialTheme.typography.labelSmall, color = DjColors.quiet, maxLines = 1, textAlign = TextAlign.Center)
    }
}

/** A channel fader standing up, with the deck's level beside it. Reads [value] & [level] in draw phase. */
@Composable
internal fun ChannelFader(value: () -> Float, onChange: (Float) -> Unit, level: () -> Float, accent: Color, description: String, modifier: Modifier = Modifier) {
    val change by rememberUpdatedState(onChange)
    val warnColor = remember { Color(0xFFFFD740) }
    Canvas(
        modifier
            .pointerInput(Unit) {
                val cap = 18.dp.toPx()
                fun at(y: Float) = (1f - (y - cap / 2) / (size.height - cap)).coerceIn(0f, 1f)
                awaitEachGesture {
                    val first = awaitFirstDown()
                    first.consume()
                    change(at(first.position.y))
                    while (true) {
                        val e = awaitPointerEvent().changes.firstOrNull { it.id == first.id } ?: break
                        if (!e.pressed) break
                        e.consume()
                        change(at(e.position.y))
                    }
                }
            }
            .semantics {
                contentDescription = description
                progressBarRangeInfo = ProgressBarRangeInfo(value(), 0f..1f)
                setProgress { change(it.coerceIn(0f, 1f)); true }
            },
    ) {
        val cap = 18.dp.toPx()
        val x = size.width * 0.36f
        val top = cap / 2
        val bottom = size.height - cap / 2
        drawLine(DjColors.line, Offset(x, top), Offset(x, bottom), 4.dp.toPx(), StrokeCap.Round)
        // Level: 10 lights.
        val lit = level()
        val seg = (size.height - 4.dp.toPx()) / 10
        val mw = 5.dp.toPx()
        for (i in 0 until 10) {
            val on = lit > i / 10f + 0.02f
            val c = if (i >= 9) DjColors.live else if (i >= 7) warnColor else accent
            drawRoundRect(if (on) c else DjColors.control, Offset(size.width - mw - 1.dp.toPx(), size.height - (i + 1) * seg), Size(mw, seg - 2.dp.toPx()), CornerRadius(2.dp.toPx()))
        }
        val y = bottom - (bottom - top) * value()
        val cw = 24.dp.toPx()
        drawRoundRect(DjColors.text, Offset(x - cw / 2, y - cap / 2), Size(cw, cap), CornerRadius(4.dp.toPx()))
        drawLine(DjColors.onAccent, Offset(x - cw / 2 + 4.dp.toPx(), y), Offset(x + cw / 2 - 4.dp.toPx(), y), 2.dp.toPx())
    }
}

/** From deck A to deck B, with a small stop in the middle. Reads [value] in draw phase (zero 60Hz recomposition). */
@Composable
internal fun CrossfaderSlider(value: () -> Float, onChange: (Float) -> Unit, description: String, modifier: Modifier = Modifier) {
    val change by rememberUpdatedState(onChange)
    val haptic = LocalHapticFeedback.current
    Canvas(
        modifier
            .heightIn(min = 48.dp)
            .pointerInput(Unit) {
                val cap = 34.dp.toPx()
                var last = -1f
                fun send(x: Float) {
                    var v = ((x - cap / 2) / (size.width - cap)).coerceIn(0f, 1f)
                    if (abs(v - 0.5f) < 0.025f) v = 0.5f
                    if (v != last && (v == 0f || v == 0.5f || v == 1f)) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    last = v
                    change(v)
                }
                awaitEachGesture {
                    val first = awaitFirstDown()
                    first.consume()
                    send(first.position.x)
                    while (true) {
                        val e = awaitPointerEvent().changes.firstOrNull { it.id == first.id } ?: break
                        if (!e.pressed) break
                        e.consume()
                        send(e.position.x)
                    }
                }
            }
            .semantics {
                contentDescription = description
                progressBarRangeInfo = ProgressBarRangeInfo(value(), 0f..1f)
                setProgress { change(it.coerceIn(0f, 1f)); true }
            },
    ) {
        val v = value()
        val cap = 34.dp.toPx()
        val left = cap / 2
        val span = size.width - cap
        val y = size.height / 2
        val w = 5.dp.toPx()
        val x = left + span * v
        drawLine(DjMixer.DECK_A.copy(alpha = 0.25f + 0.75f * (1f - v)), Offset(left, y), Offset(left + span / 2, y), w, StrokeCap.Round)
        drawLine(DjMixer.DECK_B.copy(alpha = 0.25f + 0.75f * v), Offset(left + span / 2, y), Offset(left + span, y), w, StrokeCap.Round)
        for (i in 0..10) {
            val tx = left + span * i / 10
            val h = (if (i % 5 == 0) 9 else 5).dp.toPx()
            drawLine(DjColors.line, Offset(tx, y + 8.dp.toPx()), Offset(tx, y + 8.dp.toPx() + h), 1.5.dp.toPx())
        }
        val h = minOf(size.height, 34.dp.toPx())
        drawRoundRect(DjColors.text, Offset(x - cap / 2, y - h / 2), Size(cap, h), CornerRadius(6.dp.toPx()))
        drawLine(DjColors.onAccent, Offset(x, y - h / 2 + 5.dp.toPx()), Offset(x, y + h / 2 - 5.dp.toPx()), 2.5.dp.toPx())
    }
}

/**
 * The song around the playhead, moving past it: loudness, the bass drawn brighter, beats, cues and the loop.
 * When the beat lines of both decks stand under each other, the decks are in time. Drag it to move the song.
 */
@Composable
internal fun Waveform(deck: Deck, mixer: DjMixer, description: String, modifier: Modifier = Modifier) {
    val soft = remember(deck.accent) { Paint().apply { isAntiAlias = false; color = deck.accent.copy(alpha = 0.42f).toArgb() } }
    val strong = remember(deck.accent) { Paint().apply { isAntiAlias = false; color = deck.accent.toArgb() } }
    val bassPaint = remember { Paint().apply { isAntiAlias = false; color = Color(0xFFFF6B35).toArgb() } }
    val midPaint = remember { Paint().apply { isAntiAlias = false; color = Color(0xFF10B981).copy(alpha = 0.78f).toArgb() } }
    val highPaint = remember { Paint().apply { isAntiAlias = false; color = Color(0xFF60A5FA).copy(alpha = 0.90f).toArgb() } }
    val loopTint = remember(deck.accent) { deck.accent.copy(alpha = 0.22f) }
    val beatLine = remember { Color.White.copy(alpha = 0.28f) }
    val lines = remember { arrayOf(FloatArray(0), FloatArray(0), FloatArray(0)) }
    Canvas(
        modifier
            .background(DjColors.well)
            .semantics { contentDescription = description }
            .pointerInput(deck) {
                detectHorizontalDragGestures(
                    onDragStart = { mixer.startScrub(deck) },
                    onDragEnd = { mixer.endScrub(deck) },
                    onDragCancel = { mixer.endScrub(deck) },
                ) { change, dx ->
                    change.consume()
                    mixer.scrubBy(deck, -dx / size.width * WINDOW_MS * deck.speed)
                }
            },
    ) {
        val mid = size.height / 2
        if (deck.track == null) {
            drawLine(DjColors.line, Offset(0f, mid), Offset(size.width, mid), 1.dp.toPx())
            return@Canvas
        }
        // Song time shown: more of a song that plays faster, so beats in time also look it.
        val window = WINDOW_MS * deck.speed
        val pos = deck.posMs.toFloat()
        val from = pos - window / 2
        fun x(ms: Float) = (ms - from) / window * size.width

        if (deck.looping) {
            val a = x(deck.loopStart.toFloat()); val b = x((deck.loopStart + deck.loopLength).toFloat())
            drawRect(loopTint, Offset(a, 0f), Size((b - a).coerceAtLeast(1f), size.height))
        }
        if (deck.bpm > 0f && deck.durMs > 0) {
            val beat = 60_000f / deck.bpm
            var t = deck.beatMs + kotlin.math.ceil((from - deck.beatMs) / beat) * beat
            while (t < from + window) {
                if (t in 0f..deck.durMs.toFloat()) drawLine(beatLine, Offset(x(t), 0f), Offset(x(t), size.height), 1.dp.toPx())
                t += beat
            }
        }
        val peaks = deck.peaks
        val bass = deck.bass
        val highs = deck.highs
        if (peaks != null && bass != null) {
            val step = 1000f / TrackInfo.PEAKS_PER_SECOND
            val first = (from / step).toInt().coerceAtLeast(0)
            val hasHighs = highs != null && highs.size >= minOf(peaks.size, bass.size)
            val last = ((from + window) / step).toInt().coerceAtMost(minOf(peaks.size, bass.size) - 1)
            val n = (last - first + 1).coerceAtLeast(0)
            if (lines[0].size < n * 4) {
                lines[0] = FloatArray(n * 4 + 256)
                lines[1] = FloatArray(n * 4 + 256)
                lines[2] = FloatArray(n * 4 + 256)
            }
            val w = (step / window * size.width * 0.72f).coerceAtLeast(1f)
            if (hasHighs) {
                // Zero-overdraw 3-color Pioneer CDJ / VirtualDJ waveform: each bar drawn once in its dominant band.
                var nMid = 0; var nBass = 0; var nHigh = 0
                val hiArr = highs!!
                for (i in 0 until n) {
                    val idx = first + i
                    val px = x(idx * step)
                    val pk = (peaks[idx].toInt() and 255)
                    val h = pk / 255f * mid * 0.94f + 1f
                    val bVal = bass[idx].toInt() and 255
                    val hVal = hiArr[idx].toInt() and 255
                    when {
                        bVal >= 135 && bVal >= hVal -> {
                            lines[1][nBass] = px; lines[1][nBass + 1] = mid - h; lines[1][nBass + 2] = px; lines[1][nBass + 3] = mid + h
                            nBass += 4
                        }
                        hVal >= 145 && hVal > bVal -> {
                            lines[2][nHigh] = px; lines[2][nHigh + 1] = mid - h; lines[2][nHigh + 2] = px; lines[2][nHigh + 3] = mid + h
                            nHigh += 4
                        }
                        else -> {
                            lines[0][nMid] = px; lines[0][nMid + 1] = mid - h; lines[0][nMid + 2] = px; lines[0][nMid + 3] = mid + h
                            nMid += 4
                        }
                    }
                }
                midPaint.strokeWidth = w; bassPaint.strokeWidth = w; highPaint.strokeWidth = w
                drawIntoCanvas {
                    if (nMid > 0) it.nativeCanvas.drawLines(lines[0], 0, nMid, midPaint)
                    if (nBass > 0) it.nativeCanvas.drawLines(lines[1], 0, nBass, bassPaint)
                    if (nHigh > 0) it.nativeCanvas.drawLines(lines[2], 0, nHigh, highPaint)
                }
            } else {
                for (i in 0 until n) {
                    val px = x((first + i) * step)
                    val h = (peaks[first + i].toInt() and 255) / 255f * mid * 0.94f + 1f
                    val l = (bass[first + i].toInt() and 255) / 255f * h
                    val o = i * 4
                    lines[0][o] = px; lines[0][o + 1] = mid - h; lines[0][o + 2] = px; lines[0][o + 3] = mid + h
                    lines[1][o] = px; lines[1][o + 1] = mid - l; lines[1][o + 2] = px; lines[1][o + 3] = mid + l
                }
                soft.strokeWidth = w; strong.strokeWidth = w
                drawIntoCanvas {
                    it.nativeCanvas.drawLines(lines[0], 0, n * 4, soft)
                    it.nativeCanvas.drawLines(lines[1], 0, n * 4, strong)
                }
            }
        } else {
            drawLine(DjColors.line, Offset(0f, mid), Offset(size.width, mid), 1.dp.toPx())
        }
        // Subtle Auto DJ cue markers (emerald = Mix-In, amber = Drop, coral = Mix-Out) beneath white hot cues.
        val parts = deck.parts
        val script = deck.script
        if (parts != null) {
            cuePip(x(script?.mixInMs ?: parts.mixInMs), CueMixInColor, CueMixInLine)
            cuePip(x(parts.drop), CueDropColor, CueDropLine)
            script?.mixOutMs?.let { cuePip(x(it), CueMixOutColor, CueMixOutLine) }
        }
        deck.hotCues.forEach { c -> if (c != null) marker(x(c.toFloat()), Color.White) }
        drawLine(Color.White, Offset(size.width / 2, 0f), Offset(size.width / 2, size.height), 2.dp.toPx())
    }
}

private val CueMixInColor = Color(0xFF34D399)
private val CueMixInLine = CueMixInColor.copy(alpha = 0.72f)
private val CueDropColor = Color(0xFFFBBF24)
private val CueDropLine = CueDropColor.copy(alpha = 0.72f)
private val CueMixOutColor = Color(0xFFFB7185)
private val CueMixOutLine = CueMixOutColor.copy(alpha = 0.72f)
private val OverviewQuietColor = DjColors.quiet.copy(alpha = 0.45f)
private val VinylGrooveColor = Color.White.copy(alpha = 0.05f)
private val VinylBodyColor = Color(0xFF14181E)

private fun DrawScope.marker(x: Float, color: Color) {
    if (x < 0 || x > size.width) return
    drawLine(color, Offset(x, 0f), Offset(x, size.height), 1.5.dp.toPx())
    drawCircle(color, 3.5.dp.toPx(), Offset(x, 3.5.dp.toPx()))
}

private fun DrawScope.cuePip(x: Float, color: Color, lineColor: Color) {
    if (x < 0 || x > size.width) return
    drawLine(lineColor, Offset(x, 0f), Offset(x, size.height), 1.5.dp.toPx())
    drawCircle(color, 2.2.dp.toPx(), Offset(x, size.height - 2.5.dp.toPx()))
}

/** The whole song, small. Tap to jump. */
@Composable
internal fun SongOverview(deck: Deck, mixer: DjMixer, description: String, modifier: Modifier = Modifier) {
    // In whole percents: screen readers would otherwise be told something new with every frame.
    val done by remember(deck) { derivedStateOf { if (deck.durMs > 0) (deck.posMs * 100 / deck.durMs).coerceIn(0, 100) / 100f else 0f } }
    val peaks = deck.peaks
    val durMs = deck.durMs
    val cache = remember { arrayOf<Any?>(null, 0L, 0, FloatArray(0)) }
    Canvas(
        modifier
            .clip(RoundedCornerShape(6.dp))
            .background(DjColors.well)
            .pointerInput(deck) { detectTapGestures { if (deck.durMs > 0) mixer.seek(deck, (it.x / size.width * deck.durMs).toLong()) } }
            .semantics {
                contentDescription = description
                progressBarRangeInfo = ProgressBarRangeInfo(done, 0f..1f)
                setProgress { if (deck.durMs > 0) mixer.seek(deck, (it * deck.durMs).toLong()); true }
            },
    ) {
        if (deck.track == null) return@Canvas
        val here = if (durMs > 0) deck.posMs.toFloat() / durMs * size.width else 0f
        val mid = size.height / 2
        val step = 3.dp.toPx()
        val count = ((size.width - step / 2) / step).toInt().coerceAtLeast(0)
        // While the song is still being read, the picture grows from the left.
        val total = if (durMs > 0) (durMs * TrackInfo.PEAKS_PER_SECOND / 1000f) else peaks?.size?.toFloat() ?: 0f
        if (peaks != null && total > 0 && count > 0) {
            var bars = cache[3] as FloatArray
            if (cache[0] !== peaks || cache[1] != durMs || cache[2] != count) {
                bars = FloatArray(count) { idx ->
                    val x = step / 2 + idx * step
                    val a = ((x - step / 2) / size.width * total).toInt()
                    val b = ((x + step / 2) / size.width * total).toInt().coerceAtLeast(a + 1)
                    var m = 0
                    for (i in a until minOf(b, peaks.size)) m = maxOf(m, peaks[i].toInt() and 255)
                    m / 255f
                }
                cache[0] = peaks; cache[1] = durMs; cache[2] = count; cache[3] = bars
            }
            val stroke = step * 0.6f
            for (idx in 0 until count) {
                val x = step / 2 + idx * step
                val h = bars[idx] * mid * 0.85f + 0.5f
                drawLine(if (x <= here) deck.accent else OverviewQuietColor, Offset(x, mid - h), Offset(x, mid + h), stroke)
            }
        }
        val parts = deck.parts
        val script = deck.script
        if (parts != null && durMs > 0) {
            cuePip((script?.mixInMs ?: parts.mixInMs) / durMs * size.width, CueMixInColor, CueMixInLine)
            cuePip(parts.drop / durMs * size.width, CueDropColor, CueDropLine)
            script?.mixOutMs?.let { cuePip(it / durMs * size.width, CueMixOutColor, CueMixOutLine) }
        }
        deck.hotCues.forEach { c -> if (c != null && durMs > 0) marker(c.toFloat() / durMs * size.width, Color.White) }
        if (durMs > 0) drawLine(Color.White, Offset(here, 0f), Offset(here, size.height), 2.dp.toPx())
    }
}

/** The record: cover art (or the video itself) in the middle. Tap to play or pause. Turn it to scratch while it plays, or to move through a song that is paused. */
@Composable
internal fun Platter(deck: Deck, mixer: DjMixer, description: String, onEmpty: () -> Unit, modifier: Modifier = Modifier) {
    val haptic = LocalHapticFeedback.current
    val empty by rememberUpdatedState(onEmpty)
    val track = deck.track
    val labelTint = remember(deck.accent, track == null) { deck.accent.copy(alpha = if (track == null) 0.25f else 0.85f) }
    Box(
        modifier
            .clip(CircleShape)
            .semantics {
                contentDescription = description
                role = Role.Button
                onClick { if (deck.track == null) empty() else mixer.togglePlay(deck); true }
            }
            .pointerInput(deck) {
                awaitEachGesture {
                    val first = awaitFirstDown()
                    first.consume()
                    val c = Offset(size.width / 2f, size.height / 2f)
                    var before = first.position
                    var turning = false
                    var scratching = false
                    var turned = 0f
                    var tap = true
                    try {
                        while (true) {
                            val e = awaitPointerEvent().changes.firstOrNull { it.id == first.id } ?: break
                            if (!e.pressed) break
                            e.consume()
                            if (!turning && (e.position - first.position).getDistance() > viewConfiguration.touchSlop) {
                                tap = false
                                if (deck.track != null) { turning = true; before = e.position; scratching = mixer.grab(deck); if (!scratching) mixer.startScrub(deck) }
                            }
                            if (turning) {
                                val p = before - c; val q = e.position - c
                                var turn = atan2(q.y, q.x) - atan2(p.y, p.x)
                                if (turn > PI) turn -= (2 * PI).toFloat()
                                if (turn < -PI) turn += (2 * PI).toFloat()
                                before = e.position
                                val ms = (turn / (2 * PI) * TURN_MS).toFloat()
                                turned += ms
                                if (scratching) mixer.scratch(deck, turned) else mixer.scrubBy(deck, ms)
                            }
                        }
                    } finally {
                        if (scratching) mixer.letGo(deck) else if (turning) mixer.endScrub(deck)
                    }
                    if (tap) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        if (deck.track == null) empty() else mixer.togglePlay(deck)
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val art = if (track != null && !track.isVideo) rememberThumb(track.uri, LocalMedia.Kind.AUDIO) else null
        Box(Modifier.fillMaxSize().graphicsLayer { rotationZ = (deck.posMs + deck.hand.toLong()).mod(TURN_MS.toLong()) / TURN_MS * 360f }) {
            Canvas(Modifier.fillMaxSize()) {
                val r = size.minDimension / 2
                drawCircle(VinylBodyColor, r)
                for (i in 0 until 6) drawCircle(VinylGrooveColor, r * (0.58f + i * 0.06f), style = Stroke(1.dp.toPx()))
                drawCircle(labelTint, r * 0.5f)
                // The mark that shows it turning.
                drawLine(DjColors.text, Offset(center.x, center.y - r * 0.9f), Offset(center.x, center.y - r * 0.62f), 3.dp.toPx(), StrokeCap.Round)
            }
            if (art != null) Image(art, null, Modifier.align(Alignment.Center).fillMaxSize(0.5f).clip(CircleShape), contentScale = ContentScale.Crop)
        }
        if (track?.isVideo == true) DeckVideo(deck, Modifier.fillMaxSize(0.86f).clip(CircleShape))
        else Canvas(Modifier.fillMaxSize()) { drawCircle(DjColors.background, size.minDimension * 0.03f) }
        Canvas(Modifier.fillMaxSize()) {
            val w = 3.dp.toPx()
            drawCircle(DjColors.line, size.minDimension / 2 - w / 2, style = Stroke(w))
            if (deck.durMs > 0) {
                drawArc(deck.accent, -90f, 360f * (deck.posMs.toFloat() / deck.durMs).coerceIn(0f, 1f), false, Offset(w / 2, w / 2), Size(size.width - w, size.height - w), style = Stroke(w))
            }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
internal fun DeckVideo(deck: Deck, modifier: Modifier, /** With bars around it if need be, instead of filling the space. */ whole: Boolean = false) {
    AndroidView(
        factory = {
            (LayoutInflater.from(it).inflate(R.layout.dj_video, null) as PlayerView).apply {
                if (whole) resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                player = deck.player
            }
        },
        onRelease = { it.player = null },
        modifier = modifier,
    )
}

@Composable
internal fun PanelLabel(text: String, modifier: Modifier = Modifier, color: Color = DjColors.quiet) =
    Text(text, modifier.fillMaxWidth(), style = MaterialTheme.typography.labelSmall, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)

/** Song time from one edge of the waveform to the other, at normal speed. */
private const val WINDOW_MS = 6_000f
/** One turn of a record at 33 rpm. */
private const val TURN_MS = 1_800f

/** A thin outline for the deck that is playing. */
internal fun Modifier.panel(accent: Color? = null, radius: Dp = 16.dp) = this
    .clip(RoundedCornerShape(radius))
    .background(DjColors.panel)
    .border(1.dp, accent?.copy(alpha = 0.55f) ?: DjColors.line.copy(alpha = 0.6f), RoundedCornerShape(radius))

/** Distinct vibrant palette for the 8 Hot Cue performance pads and waveform ticks. */
internal val HotCueColors = listOf(
    Color(0xFFEF4444), Color(0xFF38BDF8), Color(0xFFF59E0B), Color(0xFFC084FC),
    Color(0xFF22C55E), Color(0xFFEC4899), Color(0xFF6366F1), Color(0xFFEAB308),
)

/**
 * Kaoss-style XY Touch FX Pad: drag X to sweep filter/rate, Y to sweep wet/depth.
 * Smoothly releases on finger-up unless [latched] is enabled.
 */
@Composable
internal fun XyFxPad(
    mode: DjMixer.XyFxMode,
    latched: Boolean,
    accent: Color,
    onTouch: (x: Float, y: Float, active: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    var finger by remember { mutableStateOf<Offset?>(null) }
    val latestTouch by rememberUpdatedState(onTouch)
    val latestLatched by rememberUpdatedState(latched)
    val xLabel = when (mode) {
        DjMixer.XyFxMode.FILTER_REVERB -> "LPF  ◀  FILTER  ▶  HPF"
        DjMixer.XyFxMode.DOTTED_ECHO_HPF -> "DRY  ◀  HPF CUT  ▶  HIGH"
        DjMixer.XyFxMode.FLANGER_SWEEP -> "DEEP  ◀  JET SWEEP  ▶  BRIGHT"
    }
    val yLabel = when (mode) {
        DjMixer.XyFxMode.FILTER_REVERB -> "REVERB"
        DjMixer.XyFxMode.DOTTED_ECHO_HPF -> "3/4 ECHO"
        DjMixer.XyFxMode.FLANGER_SWEEP -> "FLANGER"
    }
    Box(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF0A0E14))
            .border(1.dp, if (finger != null) accent else DjColors.line, RoundedCornerShape(12.dp))
            .pointerInput(mode) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    val w = size.width.toFloat().coerceAtLeast(1f)
                    val h = size.height.toFloat().coerceAtLeast(1f)
                    fun report(pos: Offset) {
                        val nx = (pos.x / w).coerceIn(0f, 1f)
                        val ny = (1f - pos.y / h).coerceIn(0f, 1f)
                        finger = Offset(nx, 1f - ny)
                        latestTouch(nx, ny, true)
                    }
                    report(down.position)
                    while (true) {
                        val ev = awaitPointerEvent()
                        val change = ev.changes.firstOrNull { it.id == down.id }
                        if (change == null || !change.pressed) {
                            if (!latestLatched) {
                                finger = null
                                latestTouch(0.5f, 0f, false)
                            }
                            break
                        }
                        change.consume()
                        report(change.position)
                    }
                }
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val grid = Color.White.copy(alpha = 0.08f)
            for (i in 1..3) {
                val x = size.width * i / 4f
                val y = size.height * i / 4f
                drawLine(grid, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1f)
                drawLine(grid, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
            }
            finger?.let { pt ->
                val cx = pt.x * size.width
                val cy = pt.y * size.height
                drawLine(accent.copy(alpha = 0.35f), Offset(cx, 0f), Offset(cx, size.height), strokeWidth = 1.5f)
                drawLine(accent.copy(alpha = 0.35f), Offset(0f, cy), Offset(size.width, cy), strokeWidth = 1.5f)
                drawCircle(accent.copy(alpha = 0.22f), radius = 26.dp.toPx(), center = Offset(cx, cy))
                drawCircle(accent, radius = 9.dp.toPx(), center = Offset(cx, cy))
            }
        }
        Text(
            yLabel,
            Modifier.align(Alignment.TopStart).padding(8.dp),
            style = MaterialTheme.typography.labelSmall,
            color = accent.copy(alpha = 0.85f),
            fontWeight = FontWeight.Bold,
        )
        Text(
            xLabel,
            Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp),
            style = MaterialTheme.typography.labelSmall,
            color = DjColors.quiet,
        )
    }
}

