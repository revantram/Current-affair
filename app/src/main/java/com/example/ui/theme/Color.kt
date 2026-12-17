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

// Crisp Clean White Theme (High Contrast)
val SlateSurfaceCard = Color(0xFFFFFFFF)      // Pure crisp white card
val SlateSurfaceElevated = Color(0xFFF1F5F9)  // Subtle clean container
val SlateGlassNav = Color(0xFFFCFDFF)         // Clean white bottom bar
val SlateGlassHighlight = Color(0xFFCBD5E1)   // Crisp visible top border
val SlateBorderSubtle = Color(0xFFD5DCE6)     // Clean Material hairline border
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
val SlateBgTop = Color(0xFFF4F6FA)            // Clean soft white backdrop
val SlateBgBottom = Color(0xFFFFFFFF)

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
    AppBackgroundTheme.OLED, AppBackgroundTheme.OCEAN, AppBackgroundTheme.AURORA -> AppPalette(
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
