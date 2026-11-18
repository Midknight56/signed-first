package com.midknightltd.signedfirst.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import com.midknightltd.signedfirst.data.DraftRun
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.logic.TestShared
import com.midknightltd.signedfirst.logic.fmtPercent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Spec 3.8 totals and note, as web has them (web/src/ui/screens/draft.tsx:315 to :394): the markup and tax rows name
 * their percent ("HST 13%"); the pencil makes the introduction a field, a failing introduction says "Leave out numbers
 * and prices. The app adds them.", and a saved one is "Typed by you"; a running draft counts its seconds and says
 * "That took a while. Trying once more." while it retries.
 */
@RunWith(RobolectricTestRunner::class)
class PriceCardTotalsTest {
    @get:Rule val rule = createComposeRule()

    @Before fun setUp() = TestShared.install()

    private fun world() = DebugWorld(CoroutineScope(SupervisorJob() + Dispatchers.Main)).also { Seed.ready(it.core); kotlinx.coroutines.runBlocking { it.core.start() } }

    @Test fun theTaxAndMarkupRowsNameTheirPercent() {
        val w = world()
        val d = Seed.draft(w.core)
        val r = w.core.workspace.value.orders[d.id]!!.rates
        rule.setContent { SignedApp(w.core, ScreenDest.PriceCard(d.id)) }
        rule.onNodeWithText("${r.taxLabel} ${fmtPercent(r.taxBp)}").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Markup ${fmtPercent(r.markupBp)}", substring = true).performScrollTo().assertIsDisplayed()
    }

    @Test fun aTypedIntroductionIsCheckedAndSavedAsTyped() {
        val w = world()
        val d = Seed.draft(w.core)
        rule.setContent { SignedApp(w.core, ScreenDest.PriceCard(d.id)) }
        rule.onNodeWithTag("btn:card-editIntro").performScrollTo().performClick()
        rule.onNodeWithTag("field:intro").performTextClearance()
        rule.onNodeWithTag("field:intro").performTextInput("Adds 2 pot lights for 300 dollars")
        rule.onNodeWithTag("btn:intro-save").performClick()
        rule.onNodeWithText("Leave out numbers and prices. The app adds them.").assertIsDisplayed()
        rule.onNodeWithTag("field:intro").performTextClearance()
        rule.onNodeWithTag("field:intro").performTextInput("Adds pot lights in the hall")
        rule.onNodeWithTag("btn:intro-save").performClick()
        rule.waitForIdle()
        val note = w.core.workspace.value.orders[d.id]!!.note!!
        assertEquals("Adds pot lights in the hall", note.intro)
        assertEquals("TYPED", note.introSource)
        assertTrue(note.text.startsWith("Adds pot lights in the hall"))
    }

    @Test fun aRunningDraftCountsItsSecondsAndSaysWhenItTriesOnceMore() {
        val w = world()
        val d = Seed.draft(w.core)
        val now = w.core.env.clock.nowMs()
        w.core.setDraftRun(d.id, DraftRun(DraftRun.Phase.Running(onDevice = true, retrying = true), d.draftRevision, now - 5_000L))
        rule.setContent { SignedApp(w.core, ScreenDest.PriceCard(d.id)) }
        val text = rule.onNodeWithTag("card-seconds").fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)?.joinToString("") ?: ""
        assertTrue(Regex("""^\d+ s$""").matches(text), "seconds shown as '$text'")
        assertTrue(text.removeSuffix(" s").toInt() >= 5)
        rule.onNodeWithText("That took a while. Trying once more.").assertIsDisplayed()
        assertEquals(0, rule.onAllNodes(hasText("Trying another cloud model.")).fetchSemanticsNodes().size)
    }
}
