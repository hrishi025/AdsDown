package com.adblockvpn.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.adblockvpn.app.data.ThemeMode

object Brand {
    val Teal = Color(0xFF2DD4BF)
    val Indigo = Color(0xFF6366F1)
    val Mint = Color(0xFF34D399)
    val Coral = Color(0xFFF43F5E)
    val Amber = Color(0xFFF59E0B)
    val Violet = Color(0xFF8B5CF6)
    val Ink = Color(0xFF0B0F17)
    val SurfaceDark = Color(0xFF121826)
    val SurfaceDarker = Color(0xFF182033)
}

/** Colors outside the Material scheme: semantic states and hero gradients. */
@Immutable
data class ExtendedColors(
    val blocked: Color,
    val allowed: Color,
    val warning: Color,
    val heroOn: Brush,
    val heroOff: Brush,
    val accent: Brush,
    val cardBorder: Color,
    val chartRequests: Color,
    val chartBlocked: Color,
    val muted: Color,
    val ad: Color = Color(0xFFFB7185),
    val tracker: Color = Brand.Violet,
    val threat: Color = Brand.Amber,
)

private val DarkScheme = darkColorScheme(
    primary = Brand.Teal,
    onPrimary = Color(0xFF00271C),
    primaryContainer = Color(0xFF0D3B30),
    onPrimaryContainer = Color(0xFFB8FFE8),
    secondary = Brand.Indigo,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFF16284A),
    onSecondaryContainer = Color(0xFFD6E4FF),
    tertiary = Brand.Violet,
    background = Brand.Ink,
    onBackground = Color(0xFFE8ECF5),
    surface = Brand.SurfaceDark,
    onSurface = Color(0xFFE8ECF5),
    surfaceVariant = Brand.SurfaceDarker,
    onSurfaceVariant = Color(0xFF9AA6C0),
    surfaceContainerLowest = Color(0xFF060A14),
    surfaceContainerLow = Brand.SurfaceDark,
    surfaceContainer = Brand.SurfaceDarker,
    surfaceContainerHigh = Color(0xFF1D2840),
    surfaceContainerHighest = Color(0xFF1D2840),
    outline = Color(0xFF2A3550),
    outlineVariant = Color(0xFF1E2840),
    error = Brand.Coral,
    onError = Color(0xFF3B0012),
    errorContainer = Color(0xFF3A1220),
    onErrorContainer = Color(0xFFFFD9E0),
)

private val LightScheme = lightColorScheme(
    primary = Color(0xFF0B9C77),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFCFF7EA),
    onPrimaryContainer = Color(0xFF00382A),
    secondary = Color(0xFF2563EB),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDCE7FF),
    onSecondaryContainer = Color(0xFF0B2A66),
    tertiary = Color(0xFF7C3AED),
    background = Color(0xFFF4F6FB),
    onBackground = Color(0xFF0E1526),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF0E1526),
    surfaceVariant = Color(0xFFEDF1F8),
    onSurfaceVariant = Color(0xFF5B6680),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF8FAFD),
    surfaceContainer = Color(0xFFF1F4FA),
    surfaceContainerHigh = Color(0xFFEAEFF7),
    surfaceContainerHighest = Color(0xFFE3E9F3),
    outline = Color(0xFFCAD3E3),
    outlineVariant = Color(0xFFE1E7F1),
    error = Color(0xFFE11D48),
    onError = Color.White,
    errorContainer = Color(0xFFFFE4EA),
    onErrorContainer = Color(0xFF5B0019),
)

private val DarkExtended = ExtendedColors(
    blocked = Brand.Coral,
    allowed = Brand.Mint,
    warning = Brand.Amber,
    heroOn = Brush.linearGradient(listOf(Brand.Teal, Brand.Indigo)),
    heroOff = Brush.linearGradient(listOf(Brand.SurfaceDark, Brand.SurfaceDarker)),
    accent = Brush.linearGradient(listOf(Brand.Teal, Brand.Indigo)),
    cardBorder = Color(0x1AFFFFFF),
    chartRequests = Color(0xFF2B3A5C),
    chartBlocked = Brand.Coral,
    muted = Color(0xFF6E7A96),
)

private val LightExtended = ExtendedColors(
    blocked = Color(0xFFE11D48),
    allowed = Color(0xFF0B9C77),
    warning = Color(0xFFD97706),
    heroOn = Brush.linearGradient(listOf(Brand.Teal, Brand.Indigo)),
    heroOff = Brush.linearGradient(listOf(Color(0xFF64748B), Color(0xFF475569))),
    accent = Brush.linearGradient(listOf(Brand.Teal, Brand.Indigo)),
    cardBorder = Color(0x14000000),
    chartRequests = Color(0xFFD5DEEC),
    chartBlocked = Color(0xFFF43F5E),
    muted = Color(0xFF8792AA),
)

val LocalExtendedColors = staticCompositionLocalOf { DarkExtended }

private val AppTypography = Typography().run {
    copy(
        displaySmall = displaySmall.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
        headlineLarge = headlineLarge.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
        headlineMedium = headlineMedium.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.25).sp),
        headlineSmall = headlineSmall.copy(fontWeight = FontWeight.SemiBold),
        titleLarge = titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = titleMedium.copy(fontWeight = FontWeight.SemiBold),
        labelLarge = labelLarge.copy(fontWeight = FontWeight.SemiBold),
    )
}

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

/** Big numeric style for counters. */
val NumberStyle = TextStyle(fontWeight = FontWeight.Bold, fontSize = 26.sp, letterSpacing = (-0.5).sp)

@Composable
fun AppTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
    }
    val scheme: ColorScheme = if (dark) DarkScheme else LightScheme
    CompositionLocalProvider(LocalExtendedColors provides if (dark) DarkExtended else LightExtended) {
        MaterialTheme(colorScheme = scheme, typography = AppTypography, shapes = AppShapes, content = content)
    }
}

val MaterialTheme.extended: ExtendedColors
    @Composable get() = LocalExtendedColors.current
