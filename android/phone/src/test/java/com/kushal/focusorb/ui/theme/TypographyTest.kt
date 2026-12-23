package com.kushal.focusorb.ui.theme

import androidx.compose.ui.text.TextStyle
import org.junit.Assert.assertTrue
import org.junit.Test

class TypographyTest {
    /** Compose can only animate between styles of the same unit. Mixing them crashed the Sync details. */
    @Test
    fun everyStyleMeasuresLetterSpacingInSp() {
        val styles: List<TextStyle> = with(Typography) {
            listOf(displayLarge, displayMedium, displaySmall, headlineLarge, headlineMedium, headlineSmall,
                titleLarge, titleMedium, titleSmall, bodyLarge, bodyMedium, bodySmall,
                labelLarge, labelMedium, labelSmall)
        }
        styles.forEach { assertTrue("$it", it.letterSpacing.isSp && it.lineHeight.isSp) }
    }
}
