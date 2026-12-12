package com.example.ui.theme

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import com.example.data.AppBackgroundTheme

// Primary Accents
val AccentRajasthan = Color(0xFFF59E0B)
val AccentNational = Color(0xFF22D3EE)
val AccentPrimary = Color(0xFF38BDF8)
val AccentPrimaryLight = Color(0xFF0369A1)

// Answer Highlight (Emerald)
val AnswerEmeraldDark = Color(0xFF34D399)
val AnswerEmeraldLight = Color(0xFF047857)

// Dark Surfaces (High-Contrast Solid Study Cards)
val DarkSurfaceCard = Color(0xF018181B)       // ~94% opacity solid crisp card
val DarkSurfaceElevated = Color(0xF5222226)   // ~96% opacity elevated control
val DarkGlassNav = Color(0xC4121216)          // Balanced frosted liquid glass bar
val DarkGlassHighlight = Color(0x38FFFFFF)    // Specular top sheen border
val DarkBorderSubtle = Color(0x22FFFFFF)
val DarkTextPrimary = Color(0xFFF8FAFC)
val DarkTextSecondary = Color(0xFFCBD5E1)
val DarkTextMuted = Color(0xFF94A3B8)

// Standard Comfortable Light Theme (Eye-Friendly Neutral Surfaces — No Blinding Glare)
val SlateSurfaceCard = Color(0xFFFAFBFD)      // 100% opaque soft off-white card
val SlateSurfaceElevated = Color(0xFFEDF1F7)  // Solid calm neutral container
val SlateGlassNav = Color(0xFFFDFDFE)         // 100% opaque clean bottom bar (no text bleed-through)
val SlateGlassHighlight = Color(0xFFCBD5E1)   // Crisp visible top border
val SlateBorderSubtle = Color(0xFFCFD8E3)     // Clean Material hairline border
val SlateTextPrimary = Color(0xFF111827)      // Deep crisp ink for titles & questions
val SlateTextSecondary = Color(0xFF273244)    // Strong readable dark slate for details
val SlateTextMuted = Color(0xFF4B5563)        // Clear medium-dark gray (never washed out)

// Theme Background Stops
val OledBlack = Color(0xFF000000)
val OceanTop = Color(0xFF0C2D48)
val OceanMid = Color(0xFF051320)
val OceanDeep = Color(0xFF02080F)
val AuroraTop = Color(0xFF1E1B4B)
val AuroraMid = Color(0xFF0F172A)
val AuroraDeep = Color(0xFF040711)
val SlateBgTop = Color(0xFFEBEFF5)            // Calm soft light-gray backdrop (no glare)
val SlateBgBottom = Color(0xFFE4E9F0)

data class AppPalette(
    val isDark: Boolean,
    val backgroundBrush: Brush,
    val solidBackground: Color,
    val surfaceCard: Color,
    val surfaceElevated: Color,
    val glassNavSurface: Color,
    val glassHighlightBorder: Color,
    val borderSubtle: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val accentRajasthan: Color,
    val accentNational: Color,
    val accentPrimary: Color,
    val answerGreen: Color
)

fun paletteForTheme(theme: AppBackgroundTheme): AppPalette = when (theme) {
    AppBackgroundTheme.OLED -> AppPalette(
        isDark = true,
        backgroundBrush = Brush.verticalGradient(listOf(OledBlack, OledBlack)),
        solidBackground = OledBlack,
        surfaceCard = DarkSurfaceCard,
        surfaceElevated = DarkSurfaceElevated,
        glassNavSurface = DarkGlassNav,
        glassHighlightBorder = DarkGlassHighlight,
        borderSubtle = DarkBorderSubtle,
        textPrimary = DarkTextPrimary,
        textSecondary = DarkTextSecondary,
        textMuted = DarkTextMuted,
        accentRajasthan = AccentRajasthan,
        accentNational = AccentNational,
        accentPrimary = AccentPrimary,
        answerGreen = AnswerEmeraldDark
    )
    AppBackgroundTheme.OCEAN -> AppPalette(
        isDark = true,
        backgroundBrush = Brush.verticalGradient(listOf(OceanTop, OceanMid, OceanDeep)),
        solidBackground = OceanDeep,
        surfaceCard = Color(0xF00B1F33),
        surfaceElevated = Color(0xF5122C46),
        glassNavSurface = Color(0xC2071828),
        glassHighlightBorder = Color(0x4038BDF8),
        borderSubtle = Color(0x2838BDF8),
        textPrimary = DarkTextPrimary,
        textSecondary = DarkTextSecondary,
        textMuted = DarkTextMuted,
        accentRajasthan = AccentRajasthan,
        accentNational = AccentNational,
        accentPrimary = AccentPrimary,
        answerGreen = AnswerEmeraldDark
    )
    AppBackgroundTheme.AURORA -> AppPalette(
        isDark = true,
        backgroundBrush = Brush.linearGradient(listOf(AuroraTop, AuroraMid, AuroraDeep)),
        solidBackground = AuroraDeep,
        surfaceCard = Color(0xF0151830),
        surfaceElevated = Color(0xF51E2242),
        glassNavSurface = Color(0xC4111428),
        glassHighlightBorder = Color(0x40A78BFA),
        borderSubtle = Color(0x28A78BFA),
        textPrimary = DarkTextPrimary,
        textSecondary = DarkTextSecondary,
        textMuted = DarkTextMuted,
        accentRajasthan = AccentRajasthan,
        accentNational = AccentNational,
        accentPrimary = AccentPrimary,
        answerGreen = AnswerEmeraldDark
    )
    AppBackgroundTheme.SLATE -> AppPalette(
        isDark = false,
        backgroundBrush = Brush.linearGradient(listOf(SlateBgTop, SlateBgBottom)),
        solidBackground = SlateBgTop,
        surfaceCard = SlateSurfaceCard,
        surfaceElevated = SlateSurfaceElevated,
        glassNavSurface = SlateGlassNav,
        glassHighlightBorder = SlateGlassHighlight,
        borderSubtle = SlateBorderSubtle,
        textPrimary = SlateTextPrimary,
        textSecondary = SlateTextSecondary,
        textMuted = SlateTextMuted,
        accentRajasthan = Color(0xFFB45309),
        accentNational = Color(0xFF0E7490),
        accentPrimary = AccentPrimaryLight,
        answerGreen = AnswerEmeraldLight
    )
}
