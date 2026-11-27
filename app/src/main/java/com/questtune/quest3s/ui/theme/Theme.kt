package com.questtune.quest3s.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val QuestDarkColors = darkColorScheme(
    primary = Color(0xFF22D3EE),
    onPrimary = Color(0xFF06202A),
    primaryContainer = Color(0xFF0E3A4A),
    onPrimaryContainer = Color(0xFFA5F3FC),
    secondary = Color(0xFF38BDF8),
    onSecondary = Color(0xFF082032),
    tertiary = Color(0xFFF59E0B),
    onTertiary = Color(0xFF2B1900),
    background = Color(0xFF0B111B),
    onBackground = Color(0xFFE2E8F0),
    surface = Color(0xFF131C2B),
    onSurface = Color(0xFFE2E8F0),
    surfaceVariant = Color(0xFF1D293B),
    onSurfaceVariant = Color(0xFF94A3B8),
    error = Color(0xFFF87171),
    onError = Color(0xFF3B0A0A),
    outline = Color(0xFF334155)
)

@Composable
fun QuestTuneTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = QuestDarkColors,
        content = content
    )
}
