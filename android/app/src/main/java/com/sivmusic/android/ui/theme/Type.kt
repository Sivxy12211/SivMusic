package com.sivmusic.android.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.sp
import com.sivmusic.android.R

/** Outfit for reading copy, Oxanium for display/headings — the same pairing as desktop Siv Aurora. */
val OutfitFamily = FontFamily(
    Font(R.font.outfit_regular, FontWeight.Normal),
    Font(R.font.outfit_medium, FontWeight.Medium),
    Font(R.font.outfit_semibold, FontWeight.SemiBold),
    Font(R.font.outfit_bold, FontWeight.Bold),
)

val OxaniumFamily = FontFamily(
    Font(R.font.oxanium_semibold, FontWeight.SemiBold),
    Font(R.font.oxanium_bold, FontWeight.Bold),
    Font(R.font.oxanium_extrabold, FontWeight.ExtraBold),
)

private val TrimmedLineHeight = LineHeightStyle(
    alignment = LineHeightStyle.Alignment.Center,
    trim = LineHeightStyle.Trim.None,
)

private fun style(
    family: FontFamily,
    weight: FontWeight,
    size: Int,
    lineHeight: Int,
    letterSpacing: Double,
) = TextStyle(
    fontFamily = family,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = lineHeight.sp,
    letterSpacing = letterSpacing.sp,
    lineHeightStyle = TrimmedLineHeight,
)

val SivTypography = Typography(
    displayLarge = style(OxaniumFamily, FontWeight.ExtraBold, 44, 52, -0.5),
    displayMedium = style(OxaniumFamily, FontWeight.Bold, 36, 44, -0.4),
    displaySmall = style(OxaniumFamily, FontWeight.Bold, 30, 38, -0.3),
    headlineLarge = style(OxaniumFamily, FontWeight.Bold, 28, 36, -0.2),
    headlineMedium = style(OxaniumFamily, FontWeight.Bold, 24, 32, -0.15),
    headlineSmall = style(OxaniumFamily, FontWeight.SemiBold, 21, 28, -0.1),
    titleLarge = style(OxaniumFamily, FontWeight.SemiBold, 20, 26, 0.0),
    titleMedium = style(OutfitFamily, FontWeight.SemiBold, 16, 22, 0.0),
    titleSmall = style(OutfitFamily, FontWeight.SemiBold, 14, 20, 0.05),
    bodyLarge = style(OutfitFamily, FontWeight.Normal, 16, 24, 0.0),
    bodyMedium = style(OutfitFamily, FontWeight.Normal, 14, 20, 0.02),
    bodySmall = style(OutfitFamily, FontWeight.Normal, 12, 18, 0.03),
    labelLarge = style(OutfitFamily, FontWeight.SemiBold, 14, 20, 0.03),
    labelMedium = style(OutfitFamily, FontWeight.Medium, 12, 16, 0.05),
    labelSmall = style(OutfitFamily, FontWeight.Medium, 11, 14, 0.06),
)
