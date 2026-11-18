package com.midknightltd.signedfirst.ui

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.logic.TestShared
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Spec 3.2 Setup: markup and tax start at 0, the currency comes from the device region (NZ to NZD, a euro country to
 * EUR, anything else USD), no trade rate is filled in for the user, "Save and start" is off until the name is set and
 * one rate is above 0, and a percent keeps its decimals (14.5 % is 1450 basis points, as on web).
 */
@RunWith(RobolectricTestRunner::class)
class SetupTaxTest {
    @get:Rule val rule = createComposeRule()
    private val before = Locale.getDefault()

    @Before fun setUp() {
        TestShared.install()
        RuntimeEnvironment.setQualifiers("w360dp-h640dp-xxhdpi")
    }

    @After fun tearDown() = Locale.setDefault(before)

    private fun open(): DebugWorld {
        val w = DebugWorld(CoroutineScope(SupervisorJob() + Dispatchers.Main))
        runBlocking { w.core.start() }
        rule.setContent { SetupScreen(w.core, fromSettings = false) {} }
        return w
    }

    @Test fun setupStartsAtZeroWithTheRegionsCurrencyAndNoRatesFilledIn() {
        Locale.setDefault(Locale("en", "NZ"))
        val w = open()
        rule.onNodeWithTag("field:businessName").performTextInput("Apex Renos")
        rule.onNodeWithTag("btn:setup-save").performScrollTo().assertIsNotEnabled()
        rule.onNodeWithTag("field:rate:electrical").performScrollTo().performTextInput("95")
        rule.onNodeWithTag("btn:setup-save").performScrollTo().assertIsEnabled().performClick()
        rule.waitForIdle()
        val b = w.core.business!!
        assertEquals("NZD", b.currency)
        assertEquals(0L, b.markupBp)
        assertEquals(0L, b.taxBp)
        assertEquals(mapOf("electrical" to 9500L), b.tradeRates)
    }

    @Test fun theRegionPicksTheCurrencyAsSpecSaysElseUsd() {
        assertEquals("CAD", defaultCurrency("CA"))
        assertEquals("GBP", defaultCurrency("GB"))
        assertEquals("EUR", defaultCurrency("IE"))
        assertEquals("USD", defaultCurrency("JM"))
        assertTrue("NZD" in SETUP_CURRENCIES)
    }

    @Test fun setupSavesTheTaxBoxAsTheTaxAndTheMarkupBoxAsTheMarkupWithDecimals() {
        val w = open()
        rule.onNodeWithTag("field:businessName").performTextInput("Apex Renos")
        rule.onNodeWithTag("field:rate:carpentry").performScrollTo().performTextInput("75")
        rule.onNodeWithTag("field:markup").performScrollTo().performTextClearance()
        rule.onNodeWithTag("field:markup").performTextInput("15")
        rule.onNodeWithTag("field:taxRate").performScrollTo().performTextClearance()
        rule.onNodeWithTag("field:taxRate").performTextInput("14.5")
        rule.onNodeWithTag("btn:setup-save").performScrollTo().performClick()
        rule.waitForIdle()
        val b = w.core.business!!
        assertEquals(1500L, b.markupBp)
        assertEquals(1450L, b.taxBp)
    }

    @Test fun percentParsingMatchesWeb() {
        assertEquals(0L, parsePercentBp(""))
        assertEquals(1450L, parsePercentBp("14.5"))
        assertEquals(1497L, parsePercentBp("14.97"))
        assertEquals(1500L, parsePercentBp("15 %"))
        assertEquals(null, parsePercentBp("abc"))
    }
}
