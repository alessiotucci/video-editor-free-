package com.openfold.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val OpenFoldColors = darkColorScheme(
    primary = Color(0xFFD4F65A),
    onPrimary = Color(0xFF1B2400),
    primaryContainer = Color(0xFF33400A),
    onPrimaryContainer = Color(0xFFE4FF9A),
    secondary = Color(0xFFC2C8D4),
    onSecondary = Color(0xFF232831),
    secondaryContainer = Color(0xFF2B303B),
    onSecondaryContainer = Color(0xFFDDE3EF),
    background = Color(0xFF0E1014),
    onBackground = Color(0xFFE9EBEF),
    surface = Color(0xFF16191F),
    onSurface = Color(0xFFE9EBEF),
    surfaceVariant = Color(0xFF232832),
    onSurfaceVariant = Color(0xFFAAB2C0),
    outline = Color(0xFF4A5262),
    outlineVariant = Color(0xFF303744),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
)

@Composable
fun OpenFoldTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = OpenFoldColors,
        content = content,
    )
}
