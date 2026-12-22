package com.kushal.focusorb.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/** The one place to change the app's typeface. */
private val AppFont = FontFamily.Default

// Letters look further apart as they grow, so large sizes are tightened.
private fun style(size: Int, line: Int, weight: FontWeight, spacing: TextUnit = 0.em) =
    TextStyle(fontFamily = AppFont, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, letterSpacing = spacing)

val Typography = Typography(
    displayLarge = style(64, 72, FontWeight.Medium, (-0.02).em),
    displaySmall = style(40, 48, FontWeight.Medium, (-0.02).em),
    titleLarge = style(22, 28, FontWeight.Medium, (-0.01).em),
    titleMedium = style(16, 24, FontWeight.Medium),
    bodyLarge = style(16, 24, FontWeight.Normal),
    bodyMedium = style(14, 20, FontWeight.Normal),
    labelLarge = style(14, 20, FontWeight.Medium),
    labelMedium = style(12, 16, FontWeight.Medium)
)
