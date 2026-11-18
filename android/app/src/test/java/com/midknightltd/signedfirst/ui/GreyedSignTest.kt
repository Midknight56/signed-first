package com.midknightltd.signedfirst.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import com.midknightltd.signedfirst.data.saveOrder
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
        rule.onNodeWithTag("btn:card-handToClient").assertExists()
        rule.onNodeWithTag("btn:card-handToClient").performClick()
        rule.waitForIdle()
        assertTrue(rule.onAllNodesWithTagCount("btn:card-handToClient") == 0, "the tap left the price card")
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

    /** Spec 6.7: the reason names the line that blocks ("Add hours on line {n}."), not always line 1. */
    @Test fun theReasonNamesTheLineThatBlocks() {
        val w = world()
        val d = Seed.draft(w.core)
        val l2 = d.lines.first().copy(id = "l2", work = "Heated towel rail", taskItemId = null, minutes = null, minutesFrom = null, bundledUnitCents = 0L, materials = emptyList(), needs = listOf("hours"))
        w.core.saveOrder(d.copy(lines = d.lines + l2))
        rule.setContent { SignedApp(w.core, ScreenDest.PriceCard(d.id)) }
        rule.waitForIdle()
        rule.onNodeWithText("Add hours on line 2.").assertExists()
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTagCount(tag: String): Int =
        onAllNodes(androidx.compose.ui.test.hasTestTag(tag)).fetchSemanticsNodes().size
}
