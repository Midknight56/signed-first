package com.midknightltd.signedfirst.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Spec 3.8 controls, as web has them (web/src/ui/screens/draft.tsx:248 to :312): "Client said no" and "Delete draft"
 * ask first; a "Check price" line asks "Is $15.00 for one right?" with "Yes" and "Change it"; dropped lines show
 * "1 line left out. It was not in your words." with "Add it anyway" and "Leave it out"; "Start again from the ask"
 * opens Ask with the words filled in.
 */
@RunWith(RobolectricTestRunner::class)
class PriceCardSheetsTest {
    @get:Rule val rule = createComposeRule()

    @Before fun setUp() = TestShared.install()

    private fun world() = DebugWorld(CoroutineScope(SupervisorJob() + Dispatchers.Main)).also { Seed.ready(it.core); kotlinx.coroutines.runBlocking { it.core.start() } }

    private fun count(text: String) = rule.onAllNodes(hasText(text)).fetchSemanticsNodes().size

    @Test fun clientSaidNoAsksFirstAndGoBackKeepsTheDraft() {
        val w = world()
        val d = Seed.draft(w.core)
        rule.setContent { SignedApp(w.core, ScreenDest.PriceCard(d.id)) }
        rule.onNodeWithTag("btn:card-decline").performScrollTo().performClick()
        rule.onNodeWithText("Mark this extra as refused by the client?").assertIsDisplayed()
        rule.onNodeWithText("Go back").performClick()
        rule.waitForIdle()
        assertEquals("draft", w.core.workspace.value.orders[d.id]!!.status)
        rule.onNodeWithTag("btn:card-decline").performScrollTo().performClick()
        rule.onNodeWithText("Yes, client said no").performClick()
        rule.waitForIdle()
        assertEquals("declined", w.core.workspace.value.orders[d.id]!!.status)
    }

    @Test fun deleteDraftAsksFirstAndKeepKeepsIt() {
        val w = world()
        val d = Seed.draft(w.core)
        rule.setContent { SignedApp(w.core, ScreenDest.PriceCard(d.id)) }
        rule.onNodeWithTag("btn:card-deleteDraft").performScrollTo().performClick()
        rule.onNodeWithText("Delete this draft?").assertIsDisplayed()
        rule.onNodeWithText("Keep").performClick()
        rule.waitForIdle()
        assertTrue(d.id in w.core.workspace.value.orders)
        rule.onNodeWithTag("btn:card-deleteDraft").performScrollTo().performClick()
        rule.onNodeWithTag("btn:confirm-yes").performClick()
        rule.waitForIdle()
        assertNull(w.core.workspace.value.orders[d.id])
    }

    @Test fun aCheckPriceLineAsksIsThePriceRightAndYesConfirmsIt() {
        val w = world()
        val d = Seed.draft(w.core)
        val item = w.core.workspace.value.book["t-potlight"]!!
        w.core.save({ it.copy(book = it.book + (item.id to item.copy(confirmed = false))) })
        w.core.saveOrder(w.core.workspace.value.orders[d.id]!!, bumpRevision = false)
        assertTrue("confirm" in w.core.workspace.value.orders[d.id]!!.lines.first().needs)
        rule.setContent { SignedApp(w.core, ScreenDest.PriceCard(d.id)) }
        rule.onNodeWithText("Check price").performScrollTo().performClick()
        rule.onNodeWithText("Is ${com.midknightltd.signedfirst.logic.fmtMoney(item.unitPriceCents, item.currency)} for one right?").assertIsDisplayed()
        rule.onNodeWithText("Change it").assertIsDisplayed()
        rule.onNodeWithText("Yes").performClick()
        rule.waitForIdle()
        assertTrue(w.core.workspace.value.book["t-potlight"]!!.confirmed)
    }

    @Test fun droppedLinesCanBeAddedAnyway() {
        val w = world()
        val d = Seed.draft(w.core)
        w.core.saveOrder(d.copy(droppedLines = listOf("move the outlet by the door")), bumpRevision = false)
        rule.setContent { SignedApp(w.core, ScreenDest.PriceCard(d.id)) }
        rule.onNodeWithText("1 line left out. It was not in your words.").performScrollTo().performClick()
        rule.onNodeWithText("Leave it out").assertIsDisplayed()
        rule.onNodeWithText("Add it anyway").performClick()
        rule.waitForIdle()
        val o = w.core.workspace.value.orders[d.id]!!
        assertTrue(o.lines.any { it.work == "move the outlet by the door" })
        assertTrue(o.droppedLines.isNullOrEmpty())
        assertEquals(0, count("1 line left out. It was not in your words."))
    }

    @Test fun startAgainOpensAskWithTheWordsFilledIn() {
        val w = world()
        val d = Seed.draft(w.core)
        rule.setContent { SignedApp(w.core, ScreenDest.PriceCard(d.id)) }
        rule.onNodeWithTag("btn:card-startAgain").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText(d.ask).assertIsDisplayed()
    }
}
