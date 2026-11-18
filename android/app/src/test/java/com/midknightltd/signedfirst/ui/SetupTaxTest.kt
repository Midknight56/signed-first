package com.midknightltd.signedfirst.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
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

/** Setup saves the tax rate from the tax box and the markup from the markup box (the tax once took the markup). */
@RunWith(RobolectricTestRunner::class)
class SetupTaxTest {
    @get:Rule val rule = createComposeRule()

    @Before fun setUp() {
        TestShared.install()
        RuntimeEnvironment.setQualifiers("w360dp-h640dp-xxhdpi")
    }

    @Test fun setupSavesTheTaxBoxAsTheTaxAndTheMarkupBoxAsTheMarkup() {
        val w = DebugWorld(CoroutineScope(SupervisorJob() + Dispatchers.Main))
        runBlocking { w.core.start() }
        rule.setContent { SetupScreen(w.core, fromSettings = false) {} }
        rule.onNodeWithTag("field:businessName").performTextInput("Apex Renos")
        rule.onNodeWithTag("btn:setup-save").performScrollTo().performClick()
        rule.waitForIdle()
        val b = w.core.business!!
        // The boxes start at 15 % markup and 13 % tax.
        assertEquals(1500L, b.markupBp)
        assertEquals(1300L, b.taxBp)
    }
}
