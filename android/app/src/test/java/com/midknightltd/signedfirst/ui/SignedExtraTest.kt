package com.midknightltd.signedfirst.ui

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.midknightltd.signedfirst.data.MissedRecord
import com.midknightltd.signedfirst.data.SecondReaderRecord
import com.midknightltd.signedfirst.data.decline
import com.midknightltd.signedfirst.data.saveOrder
import com.midknightltd.signedfirst.logic.Stroke
import com.midknightltd.signedfirst.data.verify
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.logic.TestShared
import com.midknightltd.signedfirst.logic.daysPhrase
import com.midknightltd.signedfirst.logic.recordCode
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
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Spec 3.12 Signed extra, as web has it (web/src/ui/screens/sign.tsx SignedExtra): the status chip, the stamp with its
 * time, the record code and Verify, the lines, total, days and note, the signature, the checks strip, Share the PDF, and
 * an overflow with Replace and Void (Void asks Why with Void it and Keep it). Refused: Client said no, the lines and
 * totals, Share, and Make a new draft from this. Void: the reason and Replaced by. Also asked: Start a new extra for it.
 */
@RunWith(RobolectricTestRunner::class)
class SignedExtraTest {
    @get:Rule val rule = createComposeRule()

    @Before fun setUp() = TestShared.install()

    private fun world() =
        DebugWorld(CoroutineScope(SupervisorJob() + Dispatchers.Main)).also { Seed.ready(it.core); runBlocking { it.core.start() } }

    private fun count(text: String) = rule.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().size

    @Test fun aSignedExtraShowsTheRecordAndVerifies() {
        val w = world()
        val o = Seed.signed(w.core)
        val s = o.signature!!
        rule.setContent { SignedApp(w.core, ScreenDest.SignedExtra(o.id)) }
        rule.waitForIdle()
        val at = "${Fmt.timeText(s.signedAtDevice, s.signedZoneOffsetMinutes)}, ${Fmt.dateText(s.signedAtDevice)}"
        assertTrue(count("Signed $at") > 0, "status chip: Signed $at")
        assertTrue(count("Signed by Dana Whitfield") > 0)
        assertTrue(count("Record code ${recordCode(s.recordHash)}") > 0)
        assertTrue(count(o.lines.first().work) > 0, "the lines")
        assertTrue(count("Total") > 0 && count(Fmt.delta(o.totals.totalCents, o.rates.currency)) > 0, "the total row")
        assertTrue(count("Days added: ${daysPhrase(o.daysAdded)}") > 0, "the days")
        assertTrue(count(o.note!!.text.take(30)) > 0, "the note")
        rule.onNodeWithTag("btn:extra-verify").performScrollTo().performClick()
        assertTrue(count("Record matches.") > 0)
        assertTrue(count("It does not prove who signed.") > 0)
        rule.onNodeWithTag("btn:extra-more").performScrollTo().performClick()
        rule.onNodeWithText("Replace this extra").assertExists()
        rule.onNodeWithText("Void this extra").performClick()
        rule.onNodeWithText("Keep it").assertExists()
        rule.onNodeWithTag("field:voidWhy").performTextInput("Client changed their mind")
        rule.onNodeWithTag("btn:extra-confirmVoid").performClick()
        rule.waitForIdle()
        assertEquals("void", w.core.workspace.value.orders[o.id]!!.status)
        assertTrue(count("Void: Client changed their mind") > 0)
    }

    // H3 and V32 (spec 9.2, 9.8): the saved record with totalCents changed by 1 says "Record does not match.",
    // and so does a changed signer name, total or stroke on the order.
    @Test fun aRecordChangedByOneCentDoesNotMatch() {
        val w = world()
        val o = Seed.signed(w.core)
        assertTrue(w.core.verify(o), "the record as signed matches")
        val cents = o.totals.totalCents
        val text = o.signedCoreJson!!
        assertTrue(text.contains("\"totalCents\":$cents"), "the saved text holds the total")
        val changed = text.replace("\"totalCents\":$cents", "\"totalCents\":${cents + 1}")
        assertFalse(w.core.verify(o.copy(signedCoreJson = changed)), "the saved text with totalCents + 1")
        assertFalse(w.core.verify(o.copy(totals = o.totals.copy(totalCents = cents + 1))), "the order total + 1")
        val sig = o.signature!!
        assertFalse(w.core.verify(o.copy(signature = sig.copy(signerName = "Someone Else"))), "another signer")
        assertFalse(w.core.verify(o.copy(signature = sig.copy(strokes = listOf(Stroke(listOf(1, 2, 3)))))), "other strokes")

        assertTrue(w.core.saveOrder(o.copy(signedCoreJson = changed), bumpRevision = false))
        rule.setContent { SignedApp(w.core, ScreenDest.SignedExtra(o.id)) }
        rule.waitForIdle()
        rule.onNodeWithTag("btn:extra-verify").performScrollTo().performClick()
        assertTrue(count("Record does not match.") > 0)
        assertEquals(0, count("Record matches."))
    }

    @Test fun aRefusedExtraShowsWhenAndOffersANewDraft() {
        val w = world()
        val d = Seed.draft(w.core)
        w.core.decline(w.core.workspace.value.orders[d.id]!!)
        val o = w.core.workspace.value.orders[d.id]!!
        rule.setContent { SignedApp(w.core, ScreenDest.SignedExtra(o.id)) }
        rule.waitForIdle()
        assertTrue(count("Client said no, ") > 0)
        assertTrue(count(o.lines.first().work) > 0, "the lines")
        assertTrue(count("Total") > 0 && count(Fmt.delta(o.totals.totalCents, o.rates.currency)) > 0, "the total row")
        rule.onNodeWithTag("btn:extra-sharePdf").assertExists()
        rule.onNodeWithTag("btn:extra-more").performScrollTo().performClick()
        rule.onNodeWithText("Make a new draft from this").assertExists()
    }

    @Test fun aReplacedExtraNamesWhatReplacedIt() {
        val w = world()
        val o = Seed.signed(w.core)
        w.core.saveOrder(o.copy(status = "void", voidReason = "Bigger fixtures", replacedBy = "Change order 2"), bumpRevision = false)
        rule.setContent { SignedApp(w.core, ScreenDest.SignedExtra(o.id)) }
        rule.waitForIdle()
        assertTrue(count("Replaced by Change order 2") > 0)
    }

    @Test fun alsoAskedOnASignedExtraStartsANewExtra() {
        val w = world()
        val o = Seed.signed(w.core)
        w.core.saveOrder(o.copy(secondReader = SecondReaderRecord(status = "missed", forRevision = o.draftRevision, missed = listOf(MissedRecord("Dimmer switch", "and a dimmer")))), bumpRevision = false)
        rule.setContent { SignedApp(w.core, ScreenDest.SignedExtra(o.id)) }
        rule.waitForIdle()
        rule.onNodeWithText("Also asked: Dimmer switch").performScrollTo().performClick()
        rule.onNodeWithText("Start a new extra for it").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("field:askInput").assertExists()
        assertTrue(count("and a dimmer") > 0, "the ask is filled with the quote")
    }
}
