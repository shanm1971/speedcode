package com.shannon.slowdowndetector.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val LightColors = lightColorScheme(
    primary = Color(0xFF1B3A4B),
    onPrimary = Color.White,
    secondary = Color(0xFF0F6E6A),
    background = Color(0xFFF7F4EF),
    surface = Color(0xFFFFFCF8),
    surfaceVariant = Color(0xFFE7E1D8),
    error = Color(0xFF9B2C2C),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF9ED0C8),
    onPrimary = Color(0xFF06201E),
    secondary = Color(0xFFF4C95D),
    background = Color(0xFF10181C),
    surface = Color(0xFF182328),
    surfaceVariant = Color(0xFF243238),
)

@Composable
fun SlowdownTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors,
        content = content,
    )
}
