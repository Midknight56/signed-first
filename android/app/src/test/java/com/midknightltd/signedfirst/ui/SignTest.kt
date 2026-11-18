package com.midknightltd.signedfirst.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import com.midknightltd.signedfirst.data.approveDetails
import com.midknightltd.signedfirst.data.beginSigning
import com.midknightltd.signedfirst.data.saveOrder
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
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Spec 3.10 Sign, as web has it (web/src/ui/screens/sign.tsx Sign): the frozen snapshot (intro, total, "+1 day", the
 * lines with their materials), the approval sentence after the lines, the name filled with the client's, "Sign here",
 * Clear that really clears, "This replaces ...", "The change was edited.", "No signal. Signing still works." and
 * "This could not be saved. Try again." with the strokes kept.
 */
@RunWith(RobolectricTestRunner::class)
class SignTest {
    @get:Rule val rule = createComposeRule()

    @Before fun setUp() = TestShared.install()

    private fun world(online: Boolean = true) =
        DebugWorld(CoroutineScope(SupervisorJob() + Dispatchers.Main), online = online).also { Seed.ready(it.core); runBlocking { it.core.start() } }

    private fun open(w: DebugWorld): String {
        val d = Seed.draft(w.core)
        w.core.approveDetails(d)
        val s = w.core.beginSigning(w.core.workspace.value.orders[d.id]!!)!!
        rule.setContent { SignedApp(w.core, ScreenDest.Sign(s)) }
        return d.id
    }

    private fun count(text: String) = rule.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().size

    private fun draw() {
        repeat(3) { i ->
            rule.onNodeWithTag("signature-pad").performScrollTo().performTouchInput {
                swipe(Offset(width * (0.1f + 0.25f * i), height * 0.6f), Offset(width * (0.3f + 0.25f * i), height * 0.4f), 300)
            }
        }
    }

    @Test fun showsTheFrozenChangeOrderAndTheNameIsTheClients() {
        val w = world()
        open(w)
        val snap = w.core.workspace.value.orders.values.first()
        assertTrue(count(snap.note!!.text.take(30)) > 0, "the introduction")
        assertTrue(count("+1 day") > 0)
        assertTrue(count("Pot light fixture, LED 4 inch x 2") > 0, "materials are shown")
        assertTrue(count("I approve the work, supplies, price change and days shown here.") > 0)
        assertTrue(count("Dana Whitfield") > 0, "the name is filled")
        rule.onNodeWithText("Sign here").assertExists()
        rule.onNodeWithContentDescription("Signature box. Draw your signature.").assertExists()
    }

    @Test fun clearEmptiesTheBoxAndTheStrokesDoNotComeBack() {
        val w = world()
        open(w)
        rule.onNodeWithTag("check:declared").performScrollTo().performClick()
        draw()
        rule.onNodeWithTag("btn:sign-accept").performScrollTo().assertIsEnabled()
        rule.onNodeWithTag("btn:sign-clear").performScrollTo().performClick()
        rule.onNodeWithText("Sign here").assertExists()
        rule.onNodeWithTag("btn:sign-accept").assertIsNotEnabled()
        rule.onNodeWithTag("signature-pad").performScrollTo().performTouchInput { swipe(Offset(width * 0.1f, height * 0.5f), Offset(width * 0.2f, height * 0.5f), 100) }
        rule.onNodeWithTag("btn:sign-accept").assertIsNotEnabled()
    }

    @Test fun anEditedDraftClosesTheScreen() {
        val w = world()
        val id = open(w)
        val o = w.core.workspace.value.orders[id]!!
        w.core.saveOrder(o.copy(lines = o.lines.map { it.copy(work = "Changed") }))
        rule.waitForIdle()
        rule.onNodeWithText("The change was edited. Please read it again.").assertIsDisplayed()
    }

    @Test fun noSignalSaysSigningStillWorks() {
        val w = world(online = false)
        open(w)
        assertTrue(count("No signal. Signing still works.") > 0)
    }

    @Test fun aFailedSaveSaysSoAndKeepsTheStrokes() {
        val w = world()
        val id = open(w)
        rule.onNodeWithTag("check:declared").performScrollTo().performClick()
        draw()
        w.store.failWrites = true
        rule.onNodeWithTag("btn:sign-accept").performScrollTo().performClick()
        rule.waitForIdle()
        assertTrue(count("This could not be saved. Try again.") > 0)
        assertEquals("draft", w.core.workspace.value.orders[id]!!.status)
        rule.onNodeWithTag("btn:sign-accept").assertIsEnabled()
    }
}
