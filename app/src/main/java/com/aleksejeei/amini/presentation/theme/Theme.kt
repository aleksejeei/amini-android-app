package com.aleksejeei.amini.presentation.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val LightColors = lightColorScheme(
    primary = Color(0xFF2D5DA6),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD8E4FF),
    onPrimaryContainer = Color(0xFF0B1E3E),
    secondary = Color(0xFF56616F),
    surface = Color(0xFFFCFCFF),
    surfaceVariant = Color(0xFFE7EBF2),
    background = Color(0xFFF7F8FB),
    error = Color(0xFFB3261E),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFA9C4FF),
    onPrimary = Color(0xFF06275B),
    primaryContainer = Color(0xFF24447F),
    onPrimaryContainer = Color(0xFFD8E4FF),
    secondary = Color(0xFFBEC6D4),
    surface = Color(0xFF111419),
    surfaceVariant = Color(0xFF252B34),
    background = Color(0xFF0D1117),
    error = Color(0xFFF2B8B5),
)

@Composable
fun AminiTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors,
        typography = Typography(),
        content = content,
    )
}
