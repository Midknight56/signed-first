package com.midknightltd.signedfirst.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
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
import kotlin.test.assertTrue

/**
 * Spec 3.9 Line edit, as web has it (web/src/ui/screens/draft.tsx:424 to :560): the quoted words, "Add" and "Take off",
 * trades with a rate, "Usual job", how many with decimals, a unit picker, hours and minutes with their origin, the
 * materials list (price book price or "Price for one" with "Save to my price book"), "Delete this line?", "Done", and
 * the four inline errors. Saving an existing line keeps its materials and usual job (they were dropped).
 */
@RunWith(RobolectricTestRunner::class)
class LineEditTest {
    @get:Rule val rule = createComposeRule()

    @Before fun setUp() = TestShared.install()

    private fun world() = DebugWorld(CoroutineScope(SupervisorJob() + Dispatchers.Main)).also { Seed.ready(it.core); kotlinx.coroutines.runBlocking { it.core.start() } }

    private fun count(text: String) = rule.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().size

    @Test fun anExistingLineShowsItsWordsOriginAndBookPriceAndDoneKeepsItsMaterials() {
        val w = world()
        val d = Seed.draft(w.core)
        rule.setContent { SignedApp(w.core, ScreenDest.LineEdit(d.id, "l1")) }
        rule.onNodeWithText("From your words: \"2 pot lights in hall\"").assertIsDisplayed()
        assertTrue(count("From your price book") > 0)
        rule.onNodeWithText("\$34.00 each, from your price book", substring = true).performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("btn:line-done").performScrollTo().performClick()
        rule.waitForIdle()
        val l = w.core.workspace.value.orders[d.id]!!.lines.single()
        assertEquals("t-potlight", l.taskItemId)
        assertEquals(listOf("m-potlight-fixture"), l.materials.map { it.itemId })
        assertEquals("2 pot lights in hall", l.source)
        assertEquals(2000L, l.qtyMilli)
    }

    @Test fun takeOffAndDecimalsAreSaved() {
        val w = world()
        val d = Seed.draft(w.core)
        rule.setContent { SignedApp(w.core, ScreenDest.LineEdit(d.id, "l1")) }
        rule.onNodeWithTag("btn:line-take").performScrollTo().performClick()
        rule.onNodeWithTag("field:quantity").performScrollTo().performTextClearance()
        rule.onNodeWithTag("field:quantity").performTextInput("1.5")
        rule.onNodeWithTag("btn:line-done").performScrollTo().performClick()
        rule.waitForIdle()
        val l = w.core.workspace.value.orders[d.id]!!.lines.single()
        assertTrue(l.credit)
        assertEquals(1500L, l.qtyMilli)
    }

    @Test fun theInlineErrorsShowAndNothingIsSaved() {
        val w = world()
        val d = Seed.draft(w.core)
        rule.setContent { SignedApp(w.core, ScreenDest.LineEdit(d.id, "l1")) }
        rule.onNodeWithTag("field:work").performTextClearance()
        rule.onNodeWithTag("field:quantity").performScrollTo().performTextClearance()
        rule.onNodeWithTag("field:quantity").performTextInput("0")
        rule.onNodeWithTag("btn:line-done").performScrollTo().performClick()
        rule.waitForIdle()
        assertTrue(count("Say what the work is.") > 0)
        assertTrue(count("How many must be above 0.") > 0)
        assertEquals("Pot light, install in finished ceiling", w.core.workspace.value.orders[d.id]!!.lines.single().work)
    }

    @Test fun deleteLineAsksFirst() {
        val w = world()
        val d = Seed.draft(w.core)
        rule.setContent { SignedApp(w.core, ScreenDest.LineEdit(d.id, "l1")) }
        rule.onNodeWithTag("btn:line-delete").performScrollTo().performClick()
        rule.onNodeWithText("Delete this line?").assertIsDisplayed()
        rule.onNodeWithText("Keep").performClick()
        rule.waitForIdle()
        assertEquals(1, w.core.workspace.value.orders[d.id]!!.lines.size)
        rule.onNodeWithTag("btn:line-delete").performScrollTo().performClick()
        rule.onNodeWithTag("btn:confirm-yes").performClick()
        rule.waitForIdle()
        assertEquals(0, w.core.workspace.value.orders[d.id]!!.lines.size)
    }

    @Test fun aNewLineWithATypedMaterialSavesItToThePriceBook() {
        val w = world()
        val d = Seed.draft(w.core)
        rule.setContent { SignedApp(w.core, ScreenDest.LineEdit(d.id, null)) }
        rule.onNodeWithTag("field:work").performTextInput("Run new wire")
        rule.onNodeWithTag("btn:line-hours-plus").performScrollTo().performClick()
        rule.onNodeWithText("Typed by you").assertExists()
        rule.onNodeWithTag("btn:line-addMaterial").performScrollTo().performClick()
        rule.onNodeWithTag("field:material-0-name").performScrollTo().performTextInput("Copper wire roll")
        rule.onNodeWithTag("field:material-0-price").performScrollTo().performTextInput("4")
        rule.onNodeWithTag("box:material-0-save").performScrollTo().performClick()
        rule.onNodeWithTag("btn:line-done").performScrollTo().performClick()
        rule.waitForIdle()
        val l = w.core.workspace.value.orders[d.id]!!.lines.last()
        assertEquals("Run new wire", l.work)
        assertEquals(60L, l.minutes)
        assertEquals("typed", l.minutesFrom)
        assertEquals(400L, l.materials.single().unitPriceCents)
        assertTrue(w.core.workspace.value.book.values.any { it.name == "Copper wire roll" && it.unitPriceCents == 400L })
    }
}
