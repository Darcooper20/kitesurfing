package com.darcooper.kite.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Dark "deep water" palette: wind colours read best against a dark, low-saturation base. */
private val KiteColors = darkColorScheme(
    primary = Color(0xFF4FC3F7),
    onPrimary = Color(0xFF00344A),
    primaryContainer = Color(0xFF004C6B),
    onPrimaryContainer = Color(0xFFC5E7FF),
    secondary = Color(0xFF80CBC4),
    onSecondary = Color(0xFF003733),
    secondaryContainer = Color(0xFF1F4A47),
    onSecondaryContainer = Color(0xFFB7ECE6),
    tertiary = Color(0xFFFFB74D),
    onTertiary = Color(0xFF452B00),
    tertiaryContainer = Color(0xFF3D2E12),
    onTertiaryContainer = Color(0xFFFFDDB0),
    error = Color(0xFFFF6B6B),
    onError = Color(0xFF3B0A0A),
    errorContainer = Color(0xFF5A1A1A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF0B141B),
    onBackground = Color(0xFFE1E8ED),
    surface = Color(0xFF0B141B),
    onSurface = Color(0xFFE1E8ED),
    surfaceVariant = Color(0xFF1B2A35),
    onSurfaceVariant = Color(0xFF9FB3C1),
    surfaceContainerLowest = Color(0xFF081016),
    surfaceContainerLow = Color(0xFF101C25),
    surfaceContainer = Color(0xFF14212B),
    surfaceContainerHigh = Color(0xFF1B2A35),
    surfaceContainerHighest = Color(0xFF243643),
    outline = Color(0xFF41525E),
    outlineVariant = Color(0xFF2A3944),
)

@Composable
fun KiteTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = KiteColors, content = content)

/** Colours for the -2..+2 "how did it feel" scale. */
fun powerColor(power: Int): Color = when {
    power <= -2 -> Color(0xFF5C9DFF)
    power == -1 -> Color(0xFF7FD3E0)
    power == 0 -> Color(0xFF6DD49A)
    power == 1 -> Color(0xFFF6B33C)
    else -> Color(0xFFE8453C)
}
