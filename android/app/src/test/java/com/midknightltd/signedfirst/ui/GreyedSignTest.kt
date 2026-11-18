package com.midknightltd.signedfirst.ui

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.logic.TestShared
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import kotlin.test.assertTrue

/** A greyed Get it signed names what is missing, and a tap on the button or on the reason opens that place. */
@RunWith(RobolectricTestRunner::class)
class GreyedSignTest {
    @get:Rule val rule = createComposeRule()

    @Before fun setUp() {
        TestShared.install()
        RuntimeEnvironment.setQualifiers("w360dp-h640dp-xxhdpi")
    }

    private fun world() = DebugWorld(CoroutineScope(SupervisorJob() + Dispatchers.Main)).also { Seed.ready(it.core) }

    @Test fun theGreyedButtonStaysAndAnEmptyCardOpensANewLineOnATap() {
        val w = world()
        val b = Seed.blockerDraft(w.core)
        rule.setContent { SignedApp(w.core, ScreenDest.PriceCard(b.id)) }
        rule.waitForIdle()
        rule.onNodeWithTag("btn:card-handToClient").assertIsNotEnabled()
        rule.onNodeWithTag("sign-fix-button").performClick()
        rule.waitForIdle()
        assertTrue(rule.onAllNodesWithTagCount("sign-fix-button") == 0, "the tap left the price card")
    }

    @Test fun aTapOnTheReasonOpensTheSamePlace() {
        val w = world()
        val b = Seed.blockerDraft(w.core)
        rule.setContent { SignedApp(w.core, ScreenDest.PriceCard(b.id)) }
        rule.waitForIdle()
        rule.onNodeWithTag("sign-fix").performClick()
        rule.waitForIdle()
        assertTrue(rule.onAllNodesWithTagCount("sign-fix") == 0, "the tap left the price card")
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTagCount(tag: String): Int =
        onAllNodes(androidx.compose.ui.test.hasTestTag(tag)).fetchSemanticsNodes().size
}
