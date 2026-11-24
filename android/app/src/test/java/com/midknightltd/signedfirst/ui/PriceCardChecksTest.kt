package com.midknightltd.signedfirst.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.midknightltd.signedfirst.data.MissedRecord
import com.midknightltd.signedfirst.data.SecondReaderRecord
import com.midknightltd.signedfirst.data.saveOrder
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
import kotlin.test.assertEquals

/**
 * Spec 3.8 item 8, checks strip, as web has it (web/src/ui/screens/draft.tsx:128 to :232, :402): "Check the details"
 * opens a sheet with each line's how many, unit, add or take off, hours from and who supplies, and the days, with
 * "These details are right", then reads "Details checked"; "Also asked: X" opens the quoted words with "Add it" and
 * "Not needed"; "Requirements found: n" opens each requirement with its quote and how it is shown, and "OK".
 */
@RunWith(RobolectricTestRunner::class)
class PriceCardChecksTest {
    @get:Rule val rule = createComposeRule()

    @Before fun setUp() = TestShared.install()

    private fun world() = DebugWorld(CoroutineScope(SupervisorJob() + Dispatchers.Main)).also { Seed.ready(it.core); kotlinx.coroutines.runBlocking { it.core.start() } }

    private fun count(text: String) = rule.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().size

    @Test fun checkTheDetailsOpensTheSheetAndTurnsIntoDetailsChecked() {
        val w = world()
        val d = Seed.draft(w.core)
        w.core.saveOrder(d.copy(detailsApprovedRevision = -1), bumpRevision = false)
        rule.setContent { SignedApp(w.core, ScreenDest.PriceCard(d.id)) }
        rule.onNodeWithText("Check the details").performScrollTo().performClick()
        for (t in listOf("How many", "Add or take off", "Hours from", "Who supplies it")) {
            assertEquals(true, count(t) > 0, "sheet shows $t")
        }
        rule.onNodeWithText("1. Pot light, install in finished ceiling").assertExists()
        rule.onNodeWithText("Pot light fixture, LED 4 inch").assertExists()
        rule.onNodeWithText("These details are right").performClick()
        rule.waitForIdle()
        val o = w.core.workspace.value.orders[d.id]!!
        assertEquals(o.draftRevision, o.detailsApprovedRevision)
        rule.onNodeWithText("Details checked").performScrollTo().assertIsDisplayed()
        assertEquals(0, count("Check the details"))
    }

    @Test fun backOnTheDetailsSheetChangesNothing() {
        val w = world()
        val d = Seed.draft(w.core)
        w.core.saveOrder(d.copy(detailsApprovedRevision = -1), bumpRevision = false)
        rule.setContent { SignedApp(w.core, ScreenDest.PriceCard(d.id)) }
        rule.onNodeWithText("Check the details").performScrollTo().performClick()
        rule.onNodeWithText("Back").performClick()
        rule.waitForIdle()
        assertEquals(-1, w.core.workspace.value.orders[d.id]!!.detailsApprovedRevision)
    }

    @Test fun alsoAskedOpensTheQuoteAndNotNeededMarksItSeen() {
        val w = world()
        val d = Seed.draft(w.core)
        val o = w.core.workspace.value.orders[d.id]!!
        w.core.saveOrder(o.copy(secondReader = SecondReaderRecord(status = "missed", forRevision = o.draftRevision, missed = listOf(MissedRecord("move the outlet", "and move the outlet by the door")))), bumpRevision = false)
        rule.setContent { SignedApp(w.core, ScreenDest.PriceCard(d.id)) }
        rule.onNodeWithText("Also asked: move the outlet").performScrollTo().performClick()
        rule.onNodeWithText("\"and move the outlet by the door\"").assertIsDisplayed()
        rule.onNodeWithText("Add it").assertIsDisplayed()
        rule.onNodeWithText("Not needed").performClick()
        rule.waitForIdle()
        assertEquals("seen", w.core.workspace.value.orders[d.id]!!.secondReader?.status)
    }

    @Test fun requirementsFoundOpensEachRequirementWithItsQuote() {
        val w = world()
        Seed.clause(w.core)
        val d = Seed.draft(w.core)
        w.core.saveOrder(w.core.workspace.value.orders[d.id]!!, bumpRevision = false)
        rule.setContent { SignedApp(w.core, ScreenDest.PriceCard(d.id)) }
        rule.onNodeWithText("Requirements found: 3").performScrollTo().performClick()
        // Redesign of 24 Nov 2026: the cards in the sheet have more room round their words, so the third quote sits below the fold; it is one scroll away.
        rule.onNodeWithText("\"No verbal agreements are binding\"").performScrollTo().assertIsDisplayed()
        assertEquals(true, count("Dates entered:") > 0, "the notice card shows how far apart the dates are")
        rule.onNodeWithText("OK").performClick()
        rule.waitForIdle()
        assertEquals(0, count("\"No verbal agreements are binding\""))
    }
}
