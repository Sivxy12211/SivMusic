package com.sivmusic.android.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext

@Composable
fun SivTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    accent: AccentPreset = AccentPreset.AURORA,
    dynamicColor: Boolean = false,
    reducedMotion: Boolean = false,
    content: @Composable () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val dark = when (themeMode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    val context = LocalContext.current
    val scheme = remember(dark, accent, dynamicColor) {
        when {
            dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
                if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            dark -> buildDarkScheme(accent)
            else -> buildLightScheme(accent)
        }
    }

    val motion = remember(reducedMotion) { SivMotionTokens(reduced = reducedMotion) }
    val extras = remember(dark, accent, scheme.primary) {
        val isPreset = dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        SivExtraColors(
            auroraTeal = when {
                isPreset -> scheme.primary
                dark -> accent.darkPrimary
                else -> accent.lightPrimary
            },
            auroraSky = when {
                isPreset -> scheme.secondary
                dark -> accent.darkSecondary
                else -> accent.lightSecondary
            },
            auroraViolet = when {
                isPreset -> scheme.tertiary
                dark -> accent.darkTertiary
                else -> accent.lightTertiary
            },
            success = if (dark) SivPalette.SuccessDark else SivPalette.SuccessLight,
            warning = if (dark) SivPalette.WarningDark else SivPalette.WarningLight,
            live = SivPalette.LiveRed,
            isDark = dark,
        )
    }

    CompositionLocalProvider(
        LocalReducedMotion provides reducedMotion,
        LocalSivMotion provides motion,
        LocalSivExtras provides extras,
    ) {
        MaterialTheme(
            colorScheme = scheme,
            typography = SivTypography,
            shapes = SivShapes,
            content = content,
        )
    }
}

val LocalSivExtras = androidx.compose.runtime.staticCompositionLocalOf {
    SivExtraColors(
        auroraTeal = SivPalette.AuroraTeal,
        auroraSky = SivPalette.AuroraSky,
        auroraViolet = SivPalette.AuroraViolet,
        success = SivPalette.SuccessDark,
        warning = SivPalette.WarningDark,
        live = SivPalette.LiveRed,
        isDark = true,
    )
}

/** Convenience accessor used across screens: `SivTheme.colors.success`. */
object SivThemeTokens {
    val colors: SivExtraColors
        @Composable get() = LocalSivExtras.current
}

@Composable
fun Color.contrastText(): Color =
    if (luminance() > 0.45f) Color(0xFF090F1C) else Color(0xFFFAFAFA)
