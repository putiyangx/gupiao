package com.example.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

// Tonghuashun-Inspired Classic Light Financial Palette
val ObsidianBg = Color(0xFFF4F5F7)       // Market canvas light cool gray
val TerminalSlate = Color(0xFFFFFFFF)    // Pure white cards, bars & chart surfaces
val MidnightSteel = Color(0xFFF0F2F6)    // Soft mist pill & chip container
val ElevatedCardBg = Color(0xFFF8F9FB)   // Elevated secondary panel
val HairlineBorder = Color(0xFFE4E7EE)   // Crisp light divider & border

// Primary & Secondary Brand Accents
val TerminalAmber = Color(0xFFE62E2D)    // Classic Tonghuashun Crimson Red
val TerminalAmberDim = Color(0x16E62E2D) // Soft blush red highlight
val CyanSignal = Color(0xFF2563EB)       // Cobalt blue (intraday curve & AI accents)
val CyanSignalDim = Color(0x142563EB)    // Soft sky blue tint

// Text Hierarchy
val TextPrimary = Color(0xFF1A1D24)
val TextSecondary = Color(0xFF5D6575)
val TextMuted = Color(0xFF8C95A4)

// Semantic Market Colors (High-contrast on white)
val CrimsonUp = Color(0xFFE62E2D)
val CrimsonTint = Color(0x16E62E2D)
val EmeraldDown = Color(0xFF0A9B55)
val EmeraldTint = Color(0x160A9B55)
val FlatNeutral = Color(0xFF7A8394)
val FlatTint = Color(0x167A8394)

// Technical Indicator Line Colors (High-contrast on white)
val Ma5Color = Color(0xFFE68A00)
val Ma10Color = Color(0xFF2563EB)
val Ma20Color = Color(0xFF9333EA)
val AvgPriceYellow = Color(0xFFE69900)

@Immutable
data class MarketColorPalette(
    val redUpGreenDown: Boolean = true,
) {
    val upColor: Color
        get() = if (redUpGreenDown) CrimsonUp else EmeraldDown

    val upTint: Color
        get() = if (redUpGreenDown) CrimsonTint else EmeraldTint

    val downColor: Color
        get() = if (redUpGreenDown) EmeraldDown else CrimsonUp

    val downTint: Color
        get() = if (redUpGreenDown) EmeraldTint else CrimsonTint

    fun colorForChange(change: Double): Color = when {
        change > 0.0001 -> upColor
        change < -0.0001 -> downColor
        else -> FlatNeutral
    }

    fun tintForChange(change: Double): Color = when {
        change > 0.0001 -> upTint
        change < -0.0001 -> downTint
        else -> FlatTint
    }
}

val LocalMarketColors = staticCompositionLocalOf { MarketColorPalette(redUpGreenDown = true) }
