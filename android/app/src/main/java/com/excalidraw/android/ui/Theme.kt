package com.excalidraw.android.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val ExcalidrawIndigo = Color(0xFF6965DB)
private val ExcalidrawIndigoLight = Color(0xFFE0DFFF)
private val ExcalidrawIndigoDark = Color(0xFF403E6A)

private val LightColors = lightColorScheme(
    primary = ExcalidrawIndigo,
    onPrimary = Color.White,
    primaryContainer = ExcalidrawIndigoLight,
    onPrimaryContainer = Color(0xFF1B1B1F),
    surface = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFF3F3F8),
    onSurface = Color(0xFF1E1E1E),
    onSurfaceVariant = Color(0xFF5C5C68),
    outlineVariant = Color(0xFFE2E2EA),
    error = Color(0xFFE03131)
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFA8A5FF),
    onPrimary = Color(0xFF16152B),
    primaryContainer = ExcalidrawIndigoDark,
    onPrimaryContainer = Color(0xFFEAE8FF),
    surface = Color(0xFF1E1E24),
    surfaceContainer = Color(0xFF26262E),
    onSurface = Color(0xFFF1F1F5),
    onSurfaceVariant = Color(0xFFA6A6B4),
    outlineVariant = Color(0xFF383844),
    error = Color(0xFFFF6B6B)
)

@Composable
fun ExcalidrawAndroidTheme(
    darkTheme: Boolean,
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content
    )
}
