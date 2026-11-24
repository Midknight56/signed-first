package com.midknightltd.signedfirst.ui

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontListFontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.ResourceFont
import com.midknightltd.signedfirst.R
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// The redesign's type: titles in Barlow Condensed 600, everything else in Barlow, from fonts bundled in the app
// (res/font), so the look is the same with no signal and on every phone.
class FacesTest {
    private fun fonts(family: FontFamily?): Map<FontWeight, Int> {
        assertTrue(family is FontListFontFamily, "expected a bundled font family, got $family")
        return family.fonts.associate { it.weight to (it as ResourceFont).resId }
    }

    @Test fun titlesUseBarlowCondensed() {
        for (style in listOf(Type.title, Type.titleLarge, Type.backMark)) {
            assertEquals(R.font.barlow_condensed_semibold, fonts(style.fontFamily)[FontWeight.SemiBold])
        }
    }

    @Test fun bodyTextUsesBarlowAtEachWeight() {
        val body = fonts(Type.body.fontFamily)
        assertEquals(R.font.barlow_regular, body[FontWeight.Normal])
        assertEquals(R.font.barlow_medium, body[FontWeight.Medium])
        assertEquals(R.font.barlow_semibold, body[FontWeight.SemiBold])
        for (style in listOf(Type.heading, Type.bodyStrong, Type.small, Type.label, Type.money, Type.moneyLarge, Type.chip)) {
            assertEquals(body, fonts(style.fontFamily), "every non title style uses Barlow")
        }
    }
}
