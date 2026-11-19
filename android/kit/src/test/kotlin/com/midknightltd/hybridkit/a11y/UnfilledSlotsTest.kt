package com.midknightltd.hybridkit.a11y

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** A string slot nobody filled ("{language}") must never reach a screen; the same rule as web and iPhone. */
class UnfilledSlotsTest {
    @Test fun findsEachNamedSlotOnceAndNotCodeBraces() {
        assertEquals(listOf("{language}", "{customer_name}"), UnfilledSlots.find("Copy in {language}, for {customer_name} and {language}"))
        assertEquals(emptyList(), UnfilledSlots.find("{a: 1} {} {1} { language } Done"))
    }

    @Test fun aScreenWithASlotInItsTextOrLabelsFailsNamingTheScreen() {
        val e = assertFailsWith<AssertionError> { UnfilledSlots.assertNone(listOf("Copy", "Copy in {language}"), "S18 copy") }
        assertTrue(e.message!!.startsWith("S18 copy shows the unfilled slot \"{language}\""), e.message)
        assertEquals(listOf("S15: shows the unfilled slot \"{lang_name}\""), UnfilledSlots.faults(listOf("Pick {lang_name}"), "S15"))
        UnfilledSlots.assertNone(listOf("Copy in Spanish", "Name"), "S18")
    }
}
