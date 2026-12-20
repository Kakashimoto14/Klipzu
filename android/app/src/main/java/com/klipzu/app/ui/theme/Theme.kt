package com.klipzu.app.ui.theme

import android.os.Build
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.klipzu.app.data.ThemeMode

object Brand {
    val Lime = Color(0xFFC6FF4A)
    val Mint = Color(0xFF3EE6B8)
    val Ink = Color(0xFF0E1014)
    val gradient = Brush.linearGradient(listOf(Color(0xFFD4FF5C), Mint))
}

private val Dark = darkColorScheme(
    primary = Brand.Lime,
    onPrimary = Brand.Ink,
    primaryContainer = Color(0xFF2B3A0B),
    onPrimaryContainer = Color(0xFFDDFF9A),
    secondary = Brand.Mint,
    onSecondary = Brand.Ink,
    secondaryContainer = Color(0xFF0F3A30),
    onSecondaryContainer = Color(0xFFA6F5DE),
    background = Color(0xFF0B0D10),
    onBackground = Color(0xFFEDEFF3),
    surface = Color(0xFF0B0D10),
    onSurface = Color(0xFFEDEFF3),
    surfaceVariant = Color(0xFF1F232A),
    onSurfaceVariant = Color(0xFFB3BAC5),
    surfaceContainerLowest = Color(0xFF08090B),
    surfaceContainerLow = Color(0xFF12151A),
    surfaceContainer = Color(0xFF161A20),
    surfaceContainerHigh = Color(0xFF1C2027),
    surfaceContainerHighest = Color(0xFF242932),
    outline = Color(0xFF3A404B),
    outlineVariant = Color(0xFF2A2F37),
    error = Color(0xFFFF8A80),
    onError = Brand.Ink,
    errorContainer = Color(0xFF3B1715),
    onErrorContainer = Color(0xFFFFDAD5),
)

private val Light = lightColorScheme(
    primary = Color(0xFF3F6A00),
    onPrimary = Color.White,
    primaryContainer = Brand.Lime,
    onPrimaryContainer = Brand.Ink,
    secondary = Color(0xFF006B56),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFB4F3DF),
    onSecondaryContainer = Color(0xFF002019),
    background = Color(0xFFF6F7F9),
    onBackground = Color(0xFF15181D),
    surface = Color(0xFFF6F7F9),
    onSurface = Color(0xFF15181D),
    surfaceVariant = Color(0xFFE3E6EB),
    onSurfaceVariant = Color(0xFF4A505B),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF0F2F5),
    surfaceContainer = Color(0xFFEAEDF1),
    surfaceContainerHigh = Color(0xFFE4E7EC),
    surfaceContainerHighest = Color(0xFFDDE1E7),
    outline = Color(0xFF8A919C),
    outlineVariant = Color(0xFFCDD2D9),
)

private val KlipzuType = Typography(
    displaySmall = TextStyle(fontSize = 34.sp, lineHeight = 38.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-1).sp),
    headlineSmall = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp),
    titleLarge = TextStyle(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
    titleSmall = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 16.sp),
    labelLarge = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold),
)

private val KlipzuShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/** Spacing steps used across screens, so every screen lines up the same way. */
object Space {
    val xs = 4.dp
    val s = 8.dp
    val m = 12.dp
    val l = 16.dp
    val xl = 20.dp
    val xxl = 28.dp
    /** Horizontal padding of a screen's content. */
    val screen = 20.dp
}

/** Mint as the main color instead of lime (Settings > Look > Accent). */
private fun ColorScheme.withMint(dark: Boolean): ColorScheme = if (dark) copy(
    primary = Brand.Mint, onPrimary = Brand.Ink, primaryContainer = Color(0xFF0F3A30), onPrimaryContainer = Color(0xFFA6F5DE),
    secondary = Brand.Lime, onSecondary = Brand.Ink, secondaryContainer = Color(0xFF2B3A0B), onSecondaryContainer = Color(0xFFDDFF9A),
) else copy(
    primary = Color(0xFF006B56), onPrimary = Color.White, primaryContainer = Color(0xFFB4F3DF), onPrimaryContainer = Color(0xFF002019),
    secondary = Color(0xFF3F6A00), onSecondary = Color.White, secondaryContainer = Brand.Lime, onSecondaryContainer = Brand.Ink,
)

@Composable
fun KlipzuTheme(mode: ThemeMode, dynamic: Boolean, accent: com.klipzu.app.data.Accent = com.klipzu.app.data.Accent.LIME, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
    }
    val context = LocalContext.current
    val scheme: ColorScheme = when {
        dynamic && Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> if (accent == com.klipzu.app.data.Accent.MINT) Dark.withMint(true) else Dark
        else -> if (accent == com.klipzu.app.data.Accent.MINT) Light.withMint(false) else Light
    }
    MaterialTheme(colorScheme = scheme, typography = KlipzuType, shapes = KlipzuShapes, content = content)
}
