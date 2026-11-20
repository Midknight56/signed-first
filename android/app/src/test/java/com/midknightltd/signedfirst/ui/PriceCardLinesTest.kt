package com.midknightltd.signedfirst.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import com.midknightltd.signedfirst.data.NoteRecord
import com.midknightltd.signedfirst.data.OrderRecord
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.logic.Line
import com.midknightltd.signedfirst.logic.LineCalc
import com.midknightltd.signedfirst.logic.Material
import com.midknightltd.signedfirst.logic.Rates
import com.midknightltd.signedfirst.logic.TestShared
import com.midknightltd.signedfirst.logic.Totals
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
 * Spec 3.8 item 2, as web draws it (web/src/ui/screens/draft.tsx:345): each line shows its work, "2 x 1 h 30 min,
 * Electrical", one sub row per material ("Pot light fixture x 2, client supplies"; "Wire x 3 m, $4.00"), "Other materials supplied by
 * this work $30.00" when the usual job bundles materials, and at the right the line total ("$324.00", or "-$55.20" for
 * a take off) or one needs chip in words ("Add hours"), never the raw code.
 */
@RunWith(RobolectricTestRunner::class)
class PriceCardLinesTest {
    @get:Rule val rule = createComposeRule()

    @Before fun setUp() = TestShared.install()

    @Test fun linesShowTheirSubRowsMaterialsTotalsAndNeedsInWords() {
        val w = DebugWorld(CoroutineScope(SupervisorJob() + Dispatchers.Main)).also { Seed.ready(it.core); kotlinx.coroutines.runBlocking { it.core.start() } }
        val job = Seed.job(w.core)
        val order = OrderRecord(
            id = "o_lines", jobId = job.id, orderKey = "k_lines", number = 3, displayLabel = "Change order 3", status = "draft",
            lines = listOf(
                Line(
                    id = "l1", work = "Add two pot lights", source = "add two pot lights", trade = "electrical", qtyMilli = 2000L, unit = "each",
                    minutes = 90L, bundledUnitCents = 1500L,
                    materials = listOf(
                        Material(name = "Pot light fixture", qtyMilli = 2000L, unit = "each", clientSupplies = true),
                        Material(name = "Wire", qtyMilli = 3000L, unit = "m", unitPriceCents = 400L),
                    ),
                    calc = LineCalc(labourCents = 28800L, materialsCents = 3000L, lineCents = 32400L),
                ),
                Line(id = "l2", work = "Leave out the vanity", source = "", trade = "carpentry", qtyMilli = 1000L, unit = "each", credit = true, minutes = 30L, calc = LineCalc(lineCents = -5520L)),
                Line(id = "l3", work = "Patch the drywall", source = "", trade = "carpentry", qtyMilli = 1000L, unit = "each", needs = listOf("hours"), calc = LineCalc(lineCents = 0L)),
            ),
            rates = Rates("CAD", "Tax", 1500L, 0L, mapOf("electrical" to 9600L, "carpentry" to 9000L)),
            totals = Totals(complete = false),
            note = NoteRecord(intro = "The work below is the agreed change.", introSource = "APP", text = "The work below is the agreed change."),
            createdAt = w.core.now(), updatedAt = w.core.now(),
        )
        w.core.save({ it.copy(orders = it.orders + (order.id to order)) })
        rule.setContent { SignedApp(w.core, ScreenDest.PriceCard(order.id)) }

        for (text in listOf(
            "2 x 1 h 30 min, Electrical",
            "Pot light fixture x 2, client supplies",
            "Wire x 3 m, $4.00",
            "Other materials supplied by contractor $30.00",
            "$324.00",
            "-$55.20",
            "Add hours",
        )) rule.onNodeWithText(text).performScrollTo().assertIsDisplayed()
        assertEquals(0, rule.onAllNodes(hasText("hours", substring = false)).fetchSemanticsNodes().size, "the raw needs code is never shown")
        assertEquals(0, rule.onAllNodes(hasText("+$324.00")).fetchSemanticsNodes().size, "a line total is money, not a delta")
    }
}
