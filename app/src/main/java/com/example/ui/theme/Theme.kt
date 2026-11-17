package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val ColorBorderMuted = Color(0xFFECEEF3)

private val TerminalLightColorScheme = lightColorScheme(
    primary = TerminalAmber,
    onPrimary = Color.White,
    primaryContainer = TerminalAmberDim,
    onPrimaryContainer = TerminalAmber,
    secondary = CyanSignal,
    onSecondary = Color.White,
    secondaryContainer = CyanSignalDim,
    onSecondaryContainer = CyanSignal,
    tertiary = Ma20Color,
    background = ObsidianBg,
    onBackground = TextPrimary,
    surface = TerminalSlate,
    onSurface = TextPrimary,
    surfaceVariant = MidnightSteel,
    onSurfaceVariant = TextSecondary,
    surfaceContainer = TerminalSlate,
    surfaceContainerHigh = MidnightSteel,
    surfaceContainerHighest = ElevatedCardBg,
    outline = HairlineBorder,
    outlineVariant = ColorBorderMuted,
    error = CrimsonUp,
    onError = Color.White
)

private val TerminalShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

@Composable
fun AShareTerminalTheme(
    redUpGreenDown: Boolean = true,
    content: @Composable () -> Unit,
) {
    val marketColors = MarketColorPalette(redUpGreenDown = redUpGreenDown)
    CompositionLocalProvider(LocalMarketColors provides marketColors) {
        MaterialTheme(
            colorScheme = TerminalLightColorScheme,
            typography = TerminalTypography,
            shapes = TerminalShapes,
            content = content
        )
    }
}
