package com.lwmade.browser.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lwmade.browser.storage.ThemeMode

// Quiet slate identity, tightened for the revamp:
// - Neutrals are tinted toward the slate primary hue instead of pure gray.
// - A full tonal surface ramp (surfaceContainer*) lets screens group content
//   with tonal steps instead of shadowed cards everywhere.
// - Every text/background pair used by components clears WCAG AA (4.5:1 for
//   body text); see the contrast audit in the commit history.
// Material 3 provides layout/motion defaults; rounding stays deliberately
// modest so a utility browser does not read as a toy.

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
    surfaceDim = Color(0xFFD9E2E7),
    surfaceBright = Color(0xFFF7FAFC),
    surfaceContainerLowest = Color(0xFFFCFEFF),
    surfaceContainerLow = Color(0xFFEFF4F7),
    surfaceContainer = Color(0xFFE6EEF2),
    surfaceContainerHigh = Color(0xFFDEE7EC),
    surfaceContainerHighest = Color(0xFFD5DFE5),
    outline = Color(0xFF6D7982),
    outlineVariant = Color(0xFFC2CED5),
    inverseSurface = Color(0xFF26313A),
    inverseOnSurface = Color(0xFFEAF1F5),
    inversePrimary = Color(0xFF9ACBE0),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF410E0B),
    scrim = Color(0xFF000000),
)

private val DarkScheme = darkColorScheme(
    primary = Color(0xFF9ACBE0),
    onPrimary = Color(0xFF07303F),
    primaryContainer = Color(0xFF11495F),
    onPrimaryContainer = Color(0xFFCDE7F3),
    secondary = Color(0xFFB6CBD6),
    onSecondary = Color(0xFF20333D),
    tertiary = Color(0xFFC2C4E2),
    onTertiary = Color(0xFF2E2F47),
    secondaryContainer = Color(0xFF364954),
    onSecondaryContainer = Color(0xFFD3E5EE),
    tertiaryContainer = Color(0xFF464862),
    onTertiaryContainer = Color(0xFFE1DFF9),
    background = Color(0xFF0F1418),
    onBackground = Color(0xFFE1E8EC),
    surface = Color(0xFF0F1418),
    onSurface = Color(0xFFE1E8EC),
    surfaceVariant = Color(0xFF3C464D),
    onSurfaceVariant = Color(0xFFBFC9CE),
    surfaceDim = Color(0xFF0F1418),
    surfaceBright = Color(0xFF2B343B),
    surfaceContainerLowest = Color(0xFF090E11),
    surfaceContainerLow = Color(0xFF151C21),
    surfaceContainer = Color(0xFF192127),
    surfaceContainerHigh = Color(0xFF222B32),
    surfaceContainerHighest = Color(0xFF2D3840),
    outline = Color(0xFF8A969E),
    outlineVariant = Color(0xFF414D55),
    inverseSurface = Color(0xFFE1E8EC),
    inverseOnSurface = Color(0xFF192127),
    inversePrimary = Color(0xFF28536B),
    error = Color(0xFFECB8B2),
    onError = Color(0xFF601410),
    errorContainer = Color(0xFF8C1D18),
    onErrorContainer = Color(0xFFF9DEDC),
    scrim = Color(0xFF000000),
)

// One rounding system for the whole app. Buttons use `medium` (12dp) rather
// than the Material pill default; panels and cards use `large` (16dp);
// sheets and dialogs get `extraLarge` (28dp). Nothing goes fully round
// except avatars, icon medallions, and the snackbar (component defaults).
private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

// Deliberate type scale: hierarchy comes from weight steps (Semibold titles,
// Medium labels, Regular body) as much as from size. Tabular figures ("tnum")
// keep counts and stats from jittering as values change.
private val AppTypography = Typography(
    headlineMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 28.sp,
        lineHeight = 34.sp,
        letterSpacing = (-0.25).sp,
    ),
    headlineSmall = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 24.sp,
        lineHeight = 30.sp,
        letterSpacing = (-0.25).sp,
    ),
    titleLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.2).sp,
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 16.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.1.sp,
    ),
    titleSmall = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.1.sp,
    ),
    bodyLarge = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.15.sp,
    ),
    bodyMedium = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.25.sp,
        fontFeatureSettings = "tnum",
    ),
    bodySmall = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.4.sp,
        fontFeatureSettings = "tnum",
    ),
    labelLarge = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.1.sp,
        fontFeatureSettings = "tnum",
    ),
    labelMedium = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.5.sp,
        fontFeatureSettings = "tnum",
    ),
    labelSmall = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.5.sp,
        fontFeatureSettings = "tnum",
    ),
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
        typography = AppTypography,
        shapes = AppShapes,
        content = content,
    )
}
