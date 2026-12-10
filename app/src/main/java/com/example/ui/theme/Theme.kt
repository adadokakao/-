package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val DarkColorScheme = darkColorScheme(
    primary = CinemaAmber,
    onPrimary = CinemaAmberDark,
    primaryContainer = CinemaAmberDark,
    onPrimaryContainer = CinemaAmberSoft,
    secondary = AudioTeal,
    onSecondary = Color(0xFF042622),
    secondaryContainer = AudioTealContainer,
    onSecondaryContainer = AudioTeal,
    tertiary = CinemaAmberSoft,
    background = ObsidianBg,
    onBackground = InkLight,
    surface = StudioSurface,
    onSurface = InkLight,
    surfaceVariant = StudioSurfaceVariant,
    onSurfaceVariant = InkMuted,
    surfaceContainerHigh = StudioSurfaceHigh,
    outline = StudioOutline,
    error = CoralError,
    onError = Color(0xFF3E060C),
    errorContainer = CoralErrorContainer,
    onErrorContainer = CoralError
)

private val LightColorScheme = lightColorScheme(
    primary = DaylightAmber,
    onPrimary = Color.White,
    primaryContainer = DaylightAmberContainer,
    onPrimaryContainer = Color(0xFF452400),
    secondary = DaylightTeal,
    onSecondary = Color.White,
    secondaryContainer = DaylightTealContainer,
    onSecondaryContainer = DaylightTeal,
    tertiary = CinemaAmber,
    background = DaylightBg,
    onBackground = DaylightInk,
    surface = DaylightSurface,
    onSurface = DaylightInk,
    surfaceVariant = DaylightSurfaceVariant,
    onSurfaceVariant = DaylightInkMuted,
    outline = DaylightOutline,
    error = Color(0xFFDC2626),
    onError = Color.White,
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D)
)

@Composable
fun CinePulseTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content
    )
}
