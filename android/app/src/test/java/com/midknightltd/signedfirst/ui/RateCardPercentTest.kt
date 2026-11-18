package com.midknightltd.signedfirst.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.midknightltd.signedfirst.data.BusinessRecord
import com.midknightltd.signedfirst.data.saveBusiness
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.logic.TestShared
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import kotlin.test.assertEquals

/** Spec 3.15: the rate card shows the saved markup and tax as they are (0 stays 0, 14.5 stays 14.5), and Save keeps them. */
@RunWith(RobolectricTestRunner::class)
class RateCardPercentTest {
    @get:Rule val rule = createComposeRule()

    @Before fun setUp() {
        TestShared.install()
        RuntimeEnvironment.setQualifiers("w360dp-h640dp-xxhdpi")
    }

    @Test fun saveWithNoChangeKeepsAZeroMarkupAndADecimalTax() {
        val w = DebugWorld(CoroutineScope(SupervisorJob() + Dispatchers.Main))
        runBlocking { w.core.start() }
        w.core.saveBusiness(BusinessRecord(businessName = "Apex Renos", currency = "CAD", taxLabel = "HST", taxBp = 1450L, markupBp = 0L, tradeRates = mapOf("electrical" to 9500L)))
        rule.setContent { RateCardScreen(w.core) {} }
        rule.onNodeWithTag("btn:rates-save").performScrollTo().performClick()
        rule.waitForIdle()
        val b = w.core.business!!
        assertEquals(0L, b.markupBp)
        assertEquals(1450L, b.taxBp)
    }
}
