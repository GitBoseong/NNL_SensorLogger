package com.example.nll_sensortotext.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val DarkColorScheme = darkColorScheme(
        primary = Color(0xFF9DB4FF),
        secondary = Color(0xFF78D6C8),
        background = DarkBackground,
        surface = DarkSurface,
        surfaceVariant = Color(0xFF242832)
)

private val LightColorScheme = lightColorScheme(
        primary = Blue,
        secondary = Teal,
        background = Mist,
        surface = Color.White,
        surfaceVariant = BlueLight,
        onBackground = Ink,
        onSurface = Ink,
        outlineVariant = Line
)

@Composable
fun NLL_SensorToTextTheme(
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
