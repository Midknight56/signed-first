package com.midknightltd.signedfirst.ui

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import com.midknightltd.signedfirst.data.ClauseRecord
import com.midknightltd.signedfirst.data.PriceBookRecord
import com.midknightltd.signedfirst.data.saveClause
import com.midknightltd.signedfirst.data.savePriceItem
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.logic.ClauseCard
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
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Parity row A15 (spec 3.13 to 3.16), as web has it (web/src/ui/screens/book.tsx, more.tsx Clause): the row lines, the
 * item's Kind switch, hours and minutes, Materials for one, its errors and its delete confirm, the rate card's note,
 * Currency and errors, and the clause's counter, dropped and removed lines, Remove, the match tick and Clear.
 */
@RunWith(RobolectricTestRunner::class)
class BookParityTest {
    @get:Rule val rule = createComposeRule()

    @Before fun setUp() = TestShared.install()

    private fun world(ready: Boolean = true) =
        DebugWorld(CoroutineScope(SupervisorJob() + Dispatchers.Main)).also { if (ready) Seed.ready(it.core); runBlocking { it.core.start() } }

    private fun count(text: String) = rule.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().size

    @Test fun bookRowsSayTimeAndMaterialsAndEach() {
        val w = world()
        w.core.savePriceItem(PriceBookRecord(kind = "task", currency = "CAD", name = "Hang a door", trade = "carpentry", minutesPerUnit = 90, unitPriceCents = 1500, confirmed = false))
        w.core.savePriceItem(PriceBookRecord(kind = "material", currency = "CAD", name = "Door slab", unitPriceCents = 3400, confirmed = true))
        rule.setContent { SignedApp(w.core, ScreenDest.PriceBook) }
        rule.waitForIdle()
        assertTrue(count("1 h 30 min each, ${Fmt.money(1500, "CAD")} materials") > 0, "task row")
        assertTrue(count("${Fmt.money(3400, "CAD")} each") > 0, "material row")
    }

    @Test fun itemEditHasKindHoursMaterialsErrorsAndAsksBeforeDelete() {
        val w = world()
        w.core.savePriceItem(PriceBookRecord(kind = "task", currency = "CAD", name = "Hang a door", trade = "carpentry", minutesPerUnit = 90, unitPriceCents = 1500, confirmed = true))
        val id = w.core.workspace.value.book.values.first { it.name == "Hang a door" }.id
        rule.setContent { SignedApp(w.core, ScreenDest.PriceItemEdit(id)) }
        rule.waitForIdle()
        assertTrue(count("Kind") > 0)
        assertTrue(count("Materials for one") > 0)
        assertTrue(count("Hours") > 0 && count("Minutes") > 0)
        rule.onNodeWithTag("field:itemName").performTextClearance()
        rule.onNodeWithTag("btn:item-save").performScrollTo().performClick()
        rule.waitForIdle()
        assertTrue(count("Give it a name.") > 0)
        rule.onNodeWithTag("btn:item-delete").performScrollTo().performClick()
        rule.onNodeWithText("Delete this from your price book?").assertExists()
        rule.onNodeWithText("Keep").performClick()
        rule.waitForIdle()
        assertTrue(w.core.workspace.value.book.containsKey(id))
    }

    @Test fun rateCardHasTheNoteCurrencyAndTheNoRateError() {
        val w = world()
        rule.setContent { SignedApp(w.core, ScreenDest.RateCard) }
        rule.waitForIdle()
        assertTrue(count("Changes apply to drafts and new extras. Signed extras keep their prices.") > 0)
        assertTrue(count("Currency") > 0)
        for (t in w.core.workspace.value.business!!.tradeRates.keys) rule.onNodeWithTag("field:rate:$t").performScrollTo().performTextClearance()
        rule.onNodeWithTag("btn:rates-save").performScrollTo().performClick()
        rule.waitForIdle()
        assertTrue(count("Set a rate for one trade or more.") > 0)
    }

    @Test fun rateCardWithNoBusinessSaysLoading() {
        val w = world(ready = false)
        rule.setContent { SignedApp(w.core, ScreenDest.RateCard) }
        rule.waitForIdle()
        assertTrue(count("Loading saved values") > 0)
    }

    @Test fun clauseHasCounterDroppedRemoveTickAndClear() {
        val w = world()
        val text = "Changes must be in writing and signed before the work starts."
        w.core.saveClause(
            ClauseRecord(
                text = text,
                cards = listOf(ClauseCard(kind = "written_order", quote = "in writing"), ClauseCard(kind = "signed_before_work", quote = "signed before the work starts")),
                dropped = 2,
                status = "read",
                source = "IN_CLOUD",
            ),
        )
        rule.setContent { SignedApp(w.core, ScreenDest.ContractClause) }
        rule.waitForIdle()
        assertTrue(count("${text.length}/6000") > 0, "counter")
        assertTrue(count("2 cards left out. The quote was not in your clause.") > 0, "dropped")
        rule.onNodeWithTag("btn:clause-remove-0").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(1, w.core.workspace.value.clause!!.cards.size)
        assertTrue(count("Some requirements were removed.") > 0, "removed")
        rule.onNodeWithTag("check:clause-match").performScrollTo().performClick()
        rule.waitForIdle()
        assertTrue(w.core.workspace.value.clause!!.let { it.reviewedRevision == it.draftRevision })
        rule.onNodeWithTag("btn:clause-clear").performScrollTo().performClick()
        rule.onNodeWithText("Clear the clause and its cards?").assertExists()
        rule.onNodeWithTag("btn:confirm-yes").performClick()
        rule.waitForIdle()
        assertEquals("", w.core.workspace.value.clause?.text ?: "")
        assertEquals(0, w.core.workspace.value.clause?.cards?.size ?: 0)
    }
}
