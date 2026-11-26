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
import com.midknightltd.signedfirst.logic.Material
import com.midknightltd.signedfirst.logic.Rates
import com.midknightltd.signedfirst.logic.TestShared
import com.midknightltd.signedfirst.logic.priceOrder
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
 * His Pixel 6, 19 Nov 2026 (hybrid-kit docs/proofs/pixel6-2026-11-19/sf-09-draft-fixed.png): the cloud draft of
 * "add two pot lights in the hall, client supplies fixtures, adds one day" showed "fixtures x 2, client supplies" and,
 * right under it, "Materials for this work $30.00". The $30 is not the fixtures: it is the usual job's own bundled
 * materials (price book t-potlight, 1500 cents a unit, x 2), and the spec's E1 total is $372.60. Spec 6.2 step 3 labels
 * that amount "Other materials supplied by contractor" on screen and in the PDF, apart from the named materials, so
 * nothing is charged twice unseen. The row shows the bundled amount only, never the line's whole materials.
 */
@RunWith(RobolectricTestRunner::class)
class ClientSuppliesRowTest {
    @get:Rule val rule = createComposeRule()

    @Before fun setUp() = TestShared.install()

    private val rates = Rates("CAD", "Tax", 1500L, 2000L, mapOf("electrical" to 9600L))

    /** The line of the Pixel 6 draft, as checkScopeDraft built it from the price book. */
    private fun pixelLine(clientSupplies: Boolean) = Line(
        id = "l1", work = "add two pot lights in the hall", source = "add two pot lights in the hall, client supplies fixtures, adds one day",
        trade = "electrical", qtyMilli = 2000L, unit = "each", taskItemId = "t-potlight", minutes = 180L, minutesFrom = "book",
        bundledUnitCents = 1500L,
        materials = listOf(
            if (clientSupplies) Material(name = "fixtures", qtyMilli = 0L, unit = "each", clientSupplies = true, itemId = "m-potlight-fixture", priceFrom = "client")
            else Material(name = "fixtures", qtyMilli = 2000L, unit = "each", clientSupplies = false, itemId = "m-potlight-fixture", unitPriceCents = 3400L, priceFrom = "book"),
        ),
    )

    private fun show(line: Line) {
        val w = DebugWorld(CoroutineScope(SupervisorJob() + Dispatchers.Main)).also { Seed.ready(it.core); kotlinx.coroutines.runBlocking { it.core.start() } }
        val job = Seed.job(w.core)
        val priced = priceOrder(listOf(line), rates)
        val order = OrderRecord(
            id = "o_supplies", jobId = job.id, orderKey = "k_supplies", number = 3, displayLabel = "Change order 3", status = "draft",
            lines = priced.lines, rates = rates, totals = priced.totals, daysAdded = 1L,
            note = NoteRecord(intro = "The work below is the agreed change.", introSource = "APP", text = "The work below is the agreed change."),
            createdAt = w.core.now(), updatedAt = w.core.now(),
        )
        w.core.save({ it.copy(orders = it.orders + (order.id to order)) })
        rule.setContent { SignedApp(w.core, ScreenDest.PriceCard(order.id)) }
    }

    /** The line total, which the Subtotal row also shows when the order has one line. */
    private fun seen(money: String) =
        kotlin.test.assertTrue(rule.onAllNodes(hasText(money, substring = true)).fetchSemanticsNodes().isNotEmpty(), "$money on screen")

    @Test fun theClientSuppliedFixturesCostNothingAndTheBundledAmountSaysTheContractorSuppliesIt() {
        val priced = priceOrder(listOf(pixelLine(clientSupplies = true)), rates)
        assertEquals(listOf(28800L, 3000L, 600L, 32400L, 4860L, 37260L), priced.totals.let {
            listOf(it.labourCents, it.materialsCents, it.markupCents, it.subtotalCents, it.taxCents, it.totalCents)
        }, "spec E1: labour 288.00, bundled materials 30.00, fixtures 0, markup 6.00, total 372.60")
        show(pixelLine(clientSupplies = true))
        seen("$324.00")
        for (text in listOf("fixtures, client supplies", "Other materials supplied by contractor $30.00")) {
            rule.onNodeWithText(text).performScrollTo().assertIsDisplayed()
        }
        assertEquals(0, rule.onAllNodes(hasText("fixtures x ", substring = true)).fetchSemanticsNodes().size)
        assertEquals(0, rule.onAllNodes(hasText("Materials for this work", substring = true)).fetchSemanticsNodes().size,
            "the bundled amount never reads as the materials the client supplies")
    }

    @Test fun theBundledRowShowsOnlyTheBundledAmountWhenTheContractorPricesTheFixtures() {
        val priced = priceOrder(listOf(pixelLine(clientSupplies = false)), rates)
        assertEquals(9800L, priced.lines.single().calc!!.materialsCents, "30.00 bundled + 2 x 34.00 fixtures")
        show(pixelLine(clientSupplies = false))
        seen("$405.60")
        for (text in listOf("fixtures x 2, $34.00", "Other materials supplied by contractor $30.00")) {
            rule.onNodeWithText(text).performScrollTo().assertIsDisplayed()
        }
        assertEquals(0, rule.onAllNodes(hasText("Other materials supplied by contractor $98.00", substring = true)).fetchSemanticsNodes().size,
            "the fixtures are on their own row; the bundled row must not count them again")
    }
}
