package com.autivrtel.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val AutoIvrColors = lightColorScheme(
    primary = Color(0xFF1F6F5C),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD7F0E7),
    onPrimaryContainer = Color(0xFF0B2B24),
    secondary = Color(0xFF4E635B),
    onSecondary = Color.White,
    background = Color(0xFFF7FAF8),
    surface = Color.White,
    surfaceVariant = Color(0xFFE6EFEA),
    error = Color(0xFFB3261E),
)

@Composable
fun AutoIvrTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = AutoIvrColors,
        content = content,
    )
}
