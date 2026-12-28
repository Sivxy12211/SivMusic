package com.sivmusic.android.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

/** Siv Aurora: deep-ink Aurora canvas with teal -> sky -> violet accents. Mirrors ui/src/routes/layout.css. */
object SivPalette {
    // Dark (Aurora)
    val AuroraBackground = Color(0xFF04060D)
    val AuroraCard = Color(0xFF0A0E16)
    val AuroraPopover = Color(0xFF0E131C)
    val AuroraForeground = Color(0xFFF0F4F9)
    val AuroraSecondary = Color(0xFF171C25)
    val AuroraMuted = Color(0xFF131720)
    val AuroraMutedForeground = Color(0xFF97A2B5)
    val AuroraBorder = Color(0xFF1D222B)
    val AuroraPrimary = Color(0xFF50E8C0)
    val AuroraOnPrimary = Color(0xFF090F1C)
    val AuroraRing = Color(0xFF30AFF8)
    val AuroraTeal = Color(0xFF50E8C0)
    val AuroraSky = Color(0xFF30AFF8)
    val AuroraViolet = Color(0xFF9475FF)
    val AuroraDestructive = Color(0xFFF84A54)

    // Light (Aurora Day) — primary tones darkened to hold >= 4.5:1 with white labels.
    val DayBackground = Color(0xFFF3F7FC)
    val DayCard = Color(0xFFFFFFFF)
    val DayForeground = Color(0xFF161F30)
    val DaySecondary = Color(0xFFE5ECF5)
    val DayMuted = Color(0xFFE8EDF5)
    val DayMutedForeground = Color(0xFF55647A)
    val DayBorder = Color(0xFFD8DFE8)
    val DayPrimary = Color(0xFF0070B5)
    val DayOnPrimary = Color(0xFFFAFAFA)
    val DayRing = Color(0xFF6DA3DA)
    val DayTeal = Color(0xFF009F86)
    val DaySky = Color(0xFF007CC7)
    val DayViolet = Color(0xFF7552DB)
    val DayDestructive = Color(0xFFC5000B)

    // Extra semantic roles outside Material's core set.
    val SuccessDark = Color(0xFF6FE39A)
    val SuccessLight = Color(0xFF1E7A45)
    val WarningDark = Color(0xFFF2C14E)
    val WarningLight = Color(0xFF8A5A00)
    val LiveRed = Color(0xFFFF4D5E)
}

enum class ThemeMode(val label: String) {
    SYSTEM("System"),
    LIGHT("Light"),
    DARK("Dark"),
}

/**
 * Accent presets. Each preset supplies primary/secondary/tertiary accents; neutrals stay on the
 * Aurora canvas (dark) or Aurora Day paper (light) so every preset keeps AA contrast.
 */
enum class AccentPreset(
    val label: String,
    val darkPrimary: Color,
    val darkSecondary: Color,
    val darkTertiary: Color,
    val lightPrimary: Color,
    val lightSecondary: Color,
    val lightTertiary: Color,
) {
    AURORA(
        label = "Aurora",
        darkPrimary = Color(0xFF50E8C0),
        darkSecondary = Color(0xFF30AFF8),
        darkTertiary = Color(0xFF9475FF),
        lightPrimary = Color(0xFF0070B5),
        lightSecondary = Color(0xFF007CC7),
        lightTertiary = Color(0xFF7552DB),
    ),
    SOLAR(
        label = "Solar",
        darkPrimary = Color(0xFFF5B845),
        darkSecondary = Color(0xFFFB864D),
        darkTertiary = Color(0xFFF75D59),
        lightPrimary = Color(0xFF915200),
        lightSecondary = Color(0xFFBD4D00),
        lightTertiary = Color(0xFFBA2B2E),
    ),
    ROSE(
        label = "Rose",
        darkPrimary = Color(0xFFFF88BC),
        darkSecondary = Color(0xFFCE83DE),
        darkTertiary = Color(0xFF937AF7),
        lightPrimary = Color(0xFFC63170),
        lightSecondary = Color(0xFF9A53AA),
        lightTertiary = Color(0xFF6B4EC7),
    ),
    FOREST(
        label = "Forest",
        darkPrimary = Color(0xFF66DA85),
        darkSecondary = Color(0xFF9AB04B),
        darkTertiary = Color(0xFF00ACA5),
        lightPrimary = Color(0xFF227C45),
        lightSecondary = Color(0xFF667900),
        lightTertiary = Color(0xFF007A75),
    ),
    OCEAN(
        label = "Ocean",
        darkPrimary = Color(0xFF2FD4EC),
        darkSecondary = Color(0xFF30AFF8),
        darkTertiary = Color(0xFF9475FF),
        lightPrimary = Color(0xFF006DA6),
        lightSecondary = Color(0xFF0086B0),
        lightTertiary = Color(0xFF6D48D1),
    ),
}

@Immutable
data class SivExtraColors(
    val auroraTeal: Color,
    val auroraSky: Color,
    val auroraViolet: Color,
    val success: Color,
    val warning: Color,
    val live: Color,
    val isDark: Boolean,
) {
    val auroraGradient: List<Color> = listOf(auroraTeal, auroraSky, auroraViolet)
}

fun buildDarkScheme(preset: AccentPreset): ColorScheme {
    val p = preset.darkPrimary
    val s = preset.darkSecondary
    val t = preset.darkTertiary
    val onP = onColorFor(p)
    val onS = onColorFor(s)
    val onT = onColorFor(t)
    return darkColorScheme(
        primary = p,
        onPrimary = onP,
        primaryContainer = p.copy(alpha = 0.22f).compositeOver(SivPalette.AuroraCard),
        onPrimaryContainer = blend(p, Color.White, 0.25f),
        inversePrimary = p,
        secondary = s,
        onSecondary = onS,
        secondaryContainer = s.copy(alpha = 0.22f).compositeOver(SivPalette.AuroraCard),
        onSecondaryContainer = blend(s, Color.White, 0.2f),
        tertiary = t,
        onTertiary = onT,
        tertiaryContainer = t.copy(alpha = 0.22f).compositeOver(SivPalette.AuroraCard),
        onTertiaryContainer = blend(t, Color.White, 0.2f),
        background = SivPalette.AuroraBackground,
        onBackground = SivPalette.AuroraForeground,
        surface = SivPalette.AuroraBackground,
        onSurface = SivPalette.AuroraForeground,
        surfaceVariant = SivPalette.AuroraCard,
        onSurfaceVariant = SivPalette.AuroraMutedForeground,
        surfaceTint = p,
        inverseSurface = SivPalette.AuroraForeground,
        inverseOnSurface = SivPalette.AuroraBackground,
        error = SivPalette.AuroraDestructive,
        onError = Color(0xFF2B0508),
        errorContainer = Color(0xFF3A0D12),
        onErrorContainer = Color(0xFFFFDAD9),
        outline = SivPalette.AuroraBorder,
        outlineVariant = Color(0xFF2A303B),
        scrim = Color(0xFF000000),
        surfaceBright = Color(0xFF1C222D),
        surfaceDim = SivPalette.AuroraBackground,
        surfaceContainerLowest = SivPalette.AuroraBackground,
        surfaceContainerLow = SivPalette.AuroraCard,
        surfaceContainer = Color(0xFF0D121B),
        surfaceContainerHigh = SivPalette.AuroraPopover,
        surfaceContainerHighest = Color(0xFF202631),
    )
}

fun buildLightScheme(preset: AccentPreset): ColorScheme {
    val p = preset.lightPrimary
    val s = preset.lightSecondary
    val t = preset.lightTertiary
    return lightColorScheme(
        primary = p,
        onPrimary = SivPalette.DayOnPrimary,
        primaryContainer = blend(p, Color.White, 0.86f),
        onPrimaryContainer = blend(p, Color.Black, 0.35f),
        inversePrimary = p,
        secondary = s,
        onSecondary = SivPalette.DayOnPrimary,
        secondaryContainer = blend(s, Color.White, 0.86f),
        onSecondaryContainer = blend(s, Color.Black, 0.35f),
        tertiary = t,
        onTertiary = SivPalette.DayOnPrimary,
        tertiaryContainer = blend(t, Color.White, 0.86f),
        onTertiaryContainer = blend(t, Color.Black, 0.35f),
        background = SivPalette.DayBackground,
        onBackground = SivPalette.DayForeground,
        surface = SivPalette.DayBackground,
        onSurface = SivPalette.DayForeground,
        surfaceVariant = SivPalette.DayMuted,
        onSurfaceVariant = SivPalette.DayMutedForeground,
        surfaceTint = p,
        inverseSurface = SivPalette.DayForeground,
        inverseOnSurface = SivPalette.DayBackground,
        error = SivPalette.DayDestructive,
        onError = Color.White,
        errorContainer = Color(0xFFFFDAD6),
        onErrorContainer = Color(0xFF410002),
        outline = Color(0xFF8792A3),
        outlineVariant = SivPalette.DayBorder,
        scrim = Color(0xFF000000),
        surfaceBright = Color.White,
        surfaceDim = Color(0xFFE2E7F0),
        surfaceContainerLowest = Color.White,
        surfaceContainerLow = Color(0xFFF8FAFD),
        surfaceContainer = SivPalette.DayBackground,
        surfaceContainerHigh = Color(0xFFEDF1F7),
        surfaceContainerHighest = Color(0xFFE7ECF4),
    )
}

private fun onColorFor(accent: Color): Color =
    if (accent.luminance() > 0.42f) Color(0xFF090F1C) else Color(0xFFFAFAFA)

private fun blend(from: Color, to: Color, fraction: Float): Color =
    Color(
        red = from.red + (to.red - from.red) * fraction,
        green = from.green + (to.green - from.green) * fraction,
        blue = from.blue + (to.blue - from.blue) * fraction,
        alpha = 1f,
    )

private fun Color.compositeOver(background: Color): Color {
    val a = alpha
    return Color(
        red = red * a + background.red * (1f - a),
        green = green * a + background.green * (1f - a),
        blue = blue * a + background.blue * (1f - a),
        alpha = 1f,
    )
}
