package com.lwmade.browser.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import com.lwmade.browser.storage.ThemeMode

// Quiet, professional palette: deep slate-blue primary, restrained accents.
// Material 3 Expressive is used for layout/typography/motion defaults without
// the oversized rounding and playful shapes that would fight a utility browser.

private val LightScheme = lightColorScheme(
    primary = Color(0xFF28536B),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFCDE7F3),
    onPrimaryContainer = Color(0xFF062634),
    secondary = Color(0xFF4C616C),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD3E5EE),
    onSecondaryContainer = Color(0xFF0A1E27),
    tertiary = Color(0xFF5B5D7A),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFE1DFF9),
    onTertiaryContainer = Color(0xFF191A2E),
    background = Color(0xFFF7FAFC),
    onBackground = Color(0xFF141A1F),
    surface = Color(0xFFF7FAFC),
    onSurface = Color(0xFF141A1F),
    surfaceVariant = Color(0xFFE2E9ED),
    onSurfaceVariant = Color(0xFF40484E),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF410E0B),
)

private val DarkScheme = darkColorScheme(
    primary = Color(0xFF9ACBE0),
    onPrimary = Color(0xFF07303F),
    primaryContainer = Color(0xFF11495F),
    onPrimaryContainer = Color(0xFFCDE7F3),
    secondary = Color(0xFFB6CBD6),
    onSecondary = Color(0xFF20333D),
    secondaryContainer = Color(0xFF364954),
    onSecondaryContainer = Color(0xFFD3E5EE),
    tertiary = Color(0xFFC2C4E2),
    onTertiary = Color(0xFF2E2F47),
    tertiaryContainer = Color(0xFF464862),
    onTertiaryContainer = Color(0xFFE1DFF9),
    background = Color(0xFF0F1418),
    onBackground = Color(0xFFE1E8EC),
    surface = Color(0xFF0F1418),
    onSurface = Color(0xFFE1E8EC),
    surfaceVariant = Color(0xFF3C464D),
    onSurfaceVariant = Color(0xFFBFC9CE),
    error = Color(0xFFECB8B2),
    onError = Color(0xFF601410),
    errorContainer = Color(0xFF8C1D18),
    onErrorContainer = Color(0xFFF9DEDC),
)

// Deliberately modest rounding (spec §5: avoid excessively bubbly shapes).
private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(20.dp),
)

@Composable
fun LwmadeTheme(
    themeMode: ThemeMode,
    content: @Composable () -> Unit,
) {
    val dark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    MaterialTheme(
        colorScheme = if (dark) DarkScheme else LightScheme,
        typography = Typography(),
        shapes = AppShapes,
        content = content,
    )
}
