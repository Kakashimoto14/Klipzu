package com.klipzu.app.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowInsetsControllerCompat
import com.klipzu.app.data.ThemeMode

object Brand {
    val Lime = Color(0xFFC6FF4A)
    val Mint = Color(0xFF3EE6B8)
    val Ink = Color(0xFF0A0D10)
    val gradient = Brush.linearGradient(listOf(Color(0xFFD2FF5E), Mint))
}

/** Calibrated obsidian hardware tokens shared by DJ Party Studio, Video Editor, Watermark Studio, and Player. */
object StudioColors {
    val canvas = Color(0xFF0B0D12)
    val surface = Color(0xFF131722)
    val control = Color(0xFF1C2230)
    val well = Color(0xFF080A0F)
    val border = Color(0xFF2A3244)
    val text = Color(0xFFF2F4F8)
    val muted = Color(0xFF9AA7B4)
    val deckA = Color(0xFF00E5FF)
    val deckB = Color(0xFFFFAB00)
    val live = Color(0xFFFF3B5C)
    val sync = Color(0xFF22C55E)
    val onAccent = Color(0xFF0B0D12)
}

/** Enforces tabular numerals (`tnum`) so BPM, timers, percentages, speeds, and file sizes never jitter. */
fun TextStyle.tabular(): TextStyle = copy(fontFeatureSettings = "tnum")

private val Dark = darkColorScheme(
    primary = Brand.Lime,
    onPrimary = Brand.Ink,
    primaryContainer = Color(0xFF23300A),
    onPrimaryContainer = Color(0xFFE0FFA0),
    secondary = Brand.Mint,
    onSecondary = Brand.Ink,
    secondaryContainer = Color(0xFF0E3028),
    onSecondaryContainer = Color(0xFFB2F7E3),
    background = StudioColors.canvas,
    onBackground = StudioColors.text,
    surface = StudioColors.canvas,
    onSurface = StudioColors.text,
    surfaceVariant = Color(0xFF1A1F2B),
    onSurfaceVariant = StudioColors.muted,
    surfaceContainerLowest = StudioColors.well,
    surfaceContainerLow = StudioColors.surface,
    surfaceContainer = Color(0xFF171C28),
    surfaceContainerHigh = StudioColors.control,
    surfaceContainerHighest = Color(0xFF242B3B),
    outline = Color(0xFF5E6A7D),
    outlineVariant = StudioColors.border,
    error = Color(0xFFFF7B72),
    onError = Brand.Ink,
    errorContainer = Color(0xFF351615),
    onErrorContainer = Color(0xFFFFDAD5),
)

private val Light = lightColorScheme(
    primary = Color(0xFF2E6F40),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD9F7D6),
    onPrimaryContainer = Color(0xFF0D2814),
    secondary = Color(0xFF006A55),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD2F7EA),
    onSecondaryContainer = Color(0xFF002019),
    background = Color(0xFFF4F6F9),
    onBackground = Color(0xFF101318),
    surface = Color(0xFFF4F6F9),
    onSurface = Color(0xFF101318),
    surfaceVariant = Color(0xFFE6EAF0),
    onSurfaceVariant = Color(0xFF525B6B),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF8FAFC),
    surfaceContainer = Color(0xFFF0F3F8),
    surfaceContainerHigh = Color(0xFFE8ECF3),
    surfaceContainerHighest = Color(0xFFDFE4EE),
    outline = Color(0xFF6B7484),
    outlineVariant = Color(0xFFE1E6EE),
    error = Color(0xFFC62828),
    onError = Color.White,
    errorContainer = Color(0xFFFDECEC),
    onErrorContainer = Color(0xFF690005),
)

private val KlipzuType = Typography(
    displaySmall = TextStyle(fontSize = 32.sp, lineHeight = 38.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.8).sp),
    headlineLarge = TextStyle(fontSize = 26.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
    headlineSmall = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp),
    titleLarge = TextStyle(fontSize = 19.sp, lineHeight = 25.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.1).sp),
    titleSmall = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 15.sp, lineHeight = 22.sp, fontWeight = FontWeight.Normal),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Normal),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 17.sp, fontWeight = FontWeight.Normal),
    labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.2.sp),
    labelSmall = TextStyle(fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.3.sp),
)

private val KlipzuShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/** Spacing steps used across screens, so every screen aligns to the same 4dp/8dp grid. */
object Space {
    val xs = 4.dp
    val s = 8.dp
    val m = 12.dp
    val l = 16.dp
    val xl = 20.dp
    val xxl = 32.dp
    /** Horizontal padding of a screen's content on compact phones. */
    val screen = 16.dp
}

/** Subtle 1dp hairline border shared by cards and grouped containers. */
@Composable
fun hairlineBorder(alpha: Float = 0.7f): BorderStroke {
    val color = MaterialTheme.colorScheme.outlineVariant
    return remember(color, alpha) { BorderStroke(1.dp, color.copy(alpha = alpha)) }
}

/** Mint as the main color instead of lime (Settings > Look > Accent). */
private fun ColorScheme.withMint(dark: Boolean): ColorScheme = if (dark) copy(
    primary = Brand.Mint, onPrimary = Brand.Ink, primaryContainer = Color(0xFF0E3028), onPrimaryContainer = Color(0xFFB2F7E3),
    secondary = Brand.Lime, onSecondary = Brand.Ink, secondaryContainer = Color(0xFF23300A), onSecondaryContainer = Color(0xFFE0FFA0),
) else copy(
    primary = Color(0xFF006A55), onPrimary = Color.White, primaryContainer = Color(0xFFD2F7EA), onPrimaryContainer = Color(0xFF002019),
    secondary = Color(0xFF3A6600), onSecondary = Color.White, secondaryContainer = Color(0xFFE6F8BD), onSecondaryContainer = Color(0xFF172B00),
)

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
fun KlipzuTheme(mode: ThemeMode, dynamic: Boolean, accent: com.klipzu.app.data.Accent = com.klipzu.app.data.Accent.LIME, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
    }
    val context = LocalContext.current
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = view.context.findActivity()?.window ?: return@SideEffect
            val controller = WindowInsetsControllerCompat(window, view)
            controller.isAppearanceLightStatusBars = !dark
            controller.isAppearanceLightNavigationBars = !dark
        }
    }
    val scheme: ColorScheme = when {
        dynamic && Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> if (accent == com.klipzu.app.data.Accent.MINT) Dark.withMint(true) else Dark
        else -> if (accent == com.klipzu.app.data.Accent.MINT) Light.withMint(false) else Light
    }
    MaterialTheme(colorScheme = scheme, typography = KlipzuType, shapes = KlipzuShapes, content = content)
}
