package com.aleksejeei.amini.presentation.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val DarkColors = darkColorScheme(
    primary = Color(0xFF24BFD9),
    onPrimary = Color(0xFF05262D),
    primaryContainer = Color(0xFF123C47),
    onPrimaryContainer = Color(0xFFB9EEFA),
    secondary = Color(0xFF8EA7B7),
    onSecondary = Color(0xFF0B1820),
    secondaryContainer = Color(0xFF22313C),
    onSecondaryContainer = Color(0xFFD4E5EF),
    tertiary = Color(0xFF7EDBC8),
    onTertiary = Color(0xFF06231F),
    surface = Color(0xFF121B23),
    onSurface = Color(0xFFE8F0F4),
    surfaceContainerLowest = Color(0xFF081016),
    surfaceContainerLow = Color(0xFF0F1820),
    surfaceContainer = Color(0xFF142029),
    surfaceContainerHigh = Color(0xFF1A2832),
    surfaceContainerHighest = Color(0xFF22313C),
    surfaceVariant = Color(0xFF1E2B35),
    onSurfaceVariant = Color(0xFF96A8B4),
    background = Color(0xFF0B1319),
    onBackground = Color(0xFFE8F0F4),
    outline = Color(0xFF34444F),
    error = Color(0xFFF2B8B5),
    onError = Color(0xFF3B0A08),
    errorContainer = Color(0xFF5C1F1B),
    onErrorContainer = Color(0xFFFFDAD6),
)

@Composable
fun AminiTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkColors,
        typography = Typography(),
        content = content,
    )
}
