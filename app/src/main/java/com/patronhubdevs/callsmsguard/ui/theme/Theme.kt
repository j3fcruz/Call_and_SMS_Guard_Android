package com.patronhubdevs.callsmsguard.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Navy/blue security palette. Light and dark follow the system setting. */
private val LightColors = lightColorScheme(
    primary = Color(0xFF1F4E8C), onPrimary = Color.White,
    primaryContainer = Color(0xFFD6E3FF), onPrimaryContainer = Color(0xFF001B3E),
    secondary = Color(0xFF3D5A80), onSecondary = Color.White,
    secondaryContainer = Color(0xFFDDE8F7), onSecondaryContainer = Color(0xFF0B1F36),
    background = Color(0xFFF7F9FD), onBackground = Color(0xFF181C22),
    surface = Color(0xFFF7F9FD), onSurface = Color(0xFF181C22),
    surfaceVariant = Color(0xFFE0E6F0), onSurfaceVariant = Color(0xFF41474F),
    surfaceContainerLow = Color(0xFFF0F4FA), surfaceContainer = Color(0xFFEAF0F8),
    surfaceContainerHigh = Color(0xFFE3EAF4), surfaceContainerHighest = Color(0xFFDCE4F0),
    outline = Color(0xFF707883), error = Color(0xFFBA1A1A), onError = Color.White,
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFA9C7FF), onPrimary = Color(0xFF05305F),
    primaryContainer = Color(0xFF1D4676), onPrimaryContainer = Color(0xFFD6E3FF),
    secondary = Color(0xFFB4C8E6), onSecondary = Color(0xFF1E3350),
    secondaryContainer = Color(0xFF2B4468), onSecondaryContainer = Color(0xFFDDE8F7),
    background = Color(0xFF0B1626), onBackground = Color(0xFFE1E5EE),
    surface = Color(0xFF0B1626), onSurface = Color(0xFFE1E5EE),
    surfaceVariant = Color(0xFF263449), onSurfaceVariant = Color(0xFFC2CAD6),
    surfaceContainerLow = Color(0xFF101D31), surfaceContainer = Color(0xFF14233A),
    surfaceContainerHigh = Color(0xFF1B2B44), surfaceContainerHighest = Color(0xFF22344F),
    outline = Color(0xFF8B94A1), error = Color(0xFFFFB4AB), onError = Color(0xFF690005),
)

@Composable
fun GuardTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (darkTheme) DarkColors else LightColors, content = content)
}
