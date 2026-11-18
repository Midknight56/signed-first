package com.midknightltd.signedfirst.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.midknightltd.signedfirst.data.Core
import com.midknightltd.signedfirst.data.Features
import com.midknightltd.signedfirst.data.JobRecord
import com.midknightltd.signedfirst.data.NoteRecord
import com.midknightltd.signedfirst.data.OrderRecord
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.logic.LeftOut
import com.midknightltd.signedfirst.logic.Line
import com.midknightltd.signedfirst.logic.NOT_READY_SENTENCE
import com.midknightltd.signedfirst.logic.Rates
import com.midknightltd.signedfirst.logic.TestShared
import com.midknightltd.signedfirst.logic.Totals
import com.midknightltd.signedfirst.logic.isSuppliesStatement
import com.midknightltd.signedfirst.logic.isTimeOnly
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class LeftOutChipsTest {
    @get:Rule val rule = createComposeRule()

    @Before fun setUp() {
        TestShared.install()
    }

    private fun world() = DebugWorld(CoroutineScope(SupervisorJob() + Dispatchers.Main)).also {
        Seed.ready(it.core)
        kotlinx.coroutines.runBlocking { it.core.start() }
    }

    @Test
    fun testWordRules() {
        // Time only
        assertTrue(isTimeOnly("add one day"))
        assertTrue(isTimeOnly("adds one day"))
        assertTrue(isTimeOnly("1 extra day"))
        assertTrue(isTimeOnly("two more hours"))
        assertTrue(isTimeOnly("half a day"))
        assertTrue(isTimeOnly("add a week to the schedule"))

        assertFalse(isTimeOnly("add one day of drywall patching"))
        assertFalse(isTimeOnly("2 hours of labour"))
        assertFalse(isTimeOnly("install pot lights"))
        assertFalse(isTimeOnly("day rate electrician"))
        assertFalse(isTimeOnly("add pot lights"))

        // Supplies statement
        assertTrue(isSuppliesStatement("client supplies fixtures"))
        assertTrue(isSuppliesStatement("homeowner provided the tile"))
        assertTrue(isSuppliesStatement("the customer will bring the vanity"))

        assertFalse(isSuppliesStatement("move the outlet by the door"))
        assertFalse(isSuppliesStatement("supply and install a new sink"))
        assertFalse(isSuppliesStatement("add two pot lights in the hall"))
        // A source that also names other work is not only a supplies statement (shared fixture G18c).
        assertFalse(isSuppliesStatement("add two pot lights in the hall, client supplies fixtures, adds one day"))
        assertTrue(isSuppliesStatement("client supplies fixtures; owner provided the tile"))
    }

    @Test
    fun testLeftOutChipsAndNotReadyPriceOnPriceCard() {
        val w = world()
        val job = Seed.job(w.core)
        val left = listOf(
            LeftOut("add one day", "time"),
            LeftOut("client supplies fixtures", "supplies"),
            LeftOut("patch drywall", "repeat", line = 1),
        )
        val order = OrderRecord(
            id = "o_test",
            jobId = job.id,
            orderKey = "k_test",
            number = 1,
            displayLabel = "Change order 1",
            status = "draft",
            lines = listOf(
                Line(id = "l1", work = "drywall patching", source = "drywall patching", trade = "carpentry", qtyMilli = 1000L, unit = "each", needs = listOf("price")),
            ),
            rates = Rates("CAD", "Tax", 1500L, 0L, mapOf("carpentry" to 9000L)),
            totals = Totals(totalCents = 10000L, complete = false),
            leftOut = left,
            note = NoteRecord(intro = "The work below is the agreed change.", introSource = "APP", text = "The work below is the agreed change. $NOT_READY_SENTENCE Days added: none."),
            createdAt = w.core.now(),
            updatedAt = w.core.now(),
        )
        w.core.save({ it.copy(orders = it.orders + (order.id to order)) })

        rule.setContent { SignedApp(w.core, ScreenDest.PriceCard(order.id)) }

        // Totals not ready
        rule.onNodeWithText(S("card.totalNotReady")).performScrollTo().assertIsDisplayed()

        // Left out chips
        val timeChip = S("card.droppedTime", "n" to 1)
        val suppliesChip = S("card.droppedSupplies", "n" to 1)
        val repeatChip = S("card.droppedRepeat", "line" to 1)

        rule.onNodeWithText(timeChip).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(suppliesChip).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(repeatChip).performScrollTo().assertIsDisplayed()

        // Tap time chip opens dialog showing the work
        rule.onNodeWithText(timeChip).performScrollTo().performClick()
        rule.onNodeWithText("\"add one day\"").assertIsDisplayed()
        rule.onNodeWithText(S("common.ok")).performClick()
    }
}
