package com.midknightltd.signedfirst.ui

import android.graphics.Typeface
import androidx.test.core.app.ApplicationProvider
import com.midknightltd.signedfirst.data.PdfFooter
import com.midknightltd.signedfirst.data.PdfItem
import com.midknightltd.signedfirst.data.PdfLayout
import com.midknightltd.signedfirst.data.approveDetails
import com.midknightltd.signedfirst.data.beginSigning
import com.midknightltd.signedfirst.data.buildPdfModel
import com.midknightltd.signedfirst.data.loadReadyWorkspace
import com.midknightltd.signedfirst.data.makeDraft
import com.midknightltd.signedfirst.data.pdfSource
import com.midknightltd.signedfirst.data.saveOrder
import com.midknightltd.signedfirst.data.sign
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.logic.Line
import com.midknightltd.signedfirst.logic.Material
import com.midknightltd.signedfirst.logic.Stroke
import com.midknightltd.signedfirst.logic.TestShared
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** V55 (spec 9.8 line 3313, Pages line 2427): 12 lines, 8 materials each, every text at its longest. */
@RunWith(RobolectricTestRunner::class)
class PdfPagesTest {
    @Before fun setUp() = TestShared.install()

    private fun longest(n: Int, seed: String) = (seed + " ").repeat(n).take(n).trimEnd().padEnd(n, 'x')

    private fun bigOrderItems(): List<PdfItem> {
        val w = DebugWorld(CoroutineScope(SupervisorJob() + Dispatchers.Main))
        val core = w.core
        assertTrue(core.loadReadyWorkspace())
        val draft = core.makeDraft(core.workspace.value.jobs.values.first(), "a long change")!!
        val lines = List(12) { i ->
            Line(
                id = "l-$i", work = longest(120, "Remove and replace the damaged section of wall $i"), source = "", trade = "carpentry",
                qtyMilli = 1000L, unit = "each", taskItemId = "t-shelf", minutes = 40L, minutesFrom = "book", bundledUnitCents = 600L,
                materials = List(8) { j -> Material(name = longest(80, "Moisture resistant drywall sheet $i $j"), qtyMilli = 2000L, unit = "each", clientSupplies = j % 2 == 0, unitPriceCents = if (j % 2 == 0) null else 1500L, priceFrom = if (j % 2 == 0) "client" else "typed") },
            )
        }
        assertTrue(core.saveOrder(draft.copy(lines = lines)))
        core.approveDetails(core.workspace.value.order(draft.id)!!)
        val session = core.beginSigning(core.workspace.value.order(draft.id)!!)!!
        val strokes = listOf(
            Stroke(listOf(100L, 500L, 0L, 150L, 450L, 20L, 200L, 500L, 40L)),
            Stroke(listOf(220L, 500L, 60L, 300L, 450L, 80L, 380L, 500L, 100L)),
            Stroke(listOf(400L, 500L, 120L, 500L, 450L, 140L, 600L, 500L, 160L)),
        )
        val signed = core.sign(session, longest(80, "Dana Whitfield"), strokes)
        return buildPdfModel(core.pdfSource(signed)!!)
    }

    @Test fun v55ALongOrderBreaksOntoPagesWithNoRowRunningPastAPage() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val regular = runCatching { Typeface.createFromAsset(ctx.assets, "fonts/Barlow-Regular.ttf") }.getOrDefault(Typeface.SANS_SERIF)
        val bold = runCatching { Typeface.createFromAsset(ctx.assets, "fonts/Barlow-SemiBold.ttf") }.getOrDefault(Typeface.DEFAULT_BOLD)
        val items = bigOrderItems()
        assertEquals(12 * 10, items.count { it is PdfItem.Row && !it.header }, "12 work rows, 96 material rows, 12 \"Other materials supplied by contractor\" rows")
        val layout = PdfLayout(items, PdfFooter("Extra 1", "k", "a".repeat(64)), "CAD", regular, bold, doc = null, total = 0)
        val pages = layout.run()
        assertTrue(pages >= 2, "a multi page PDF, got $pages")

        // No item runs past the page's foot, on any page.
        val over = layout.placed.filter { it.bottom > layout.bottom + 0.01f }
        assertEquals(emptyList(), over.map { "page ${it.page}: ${it.item::class.simpleName} ends at ${it.bottom}" })
        // Every item is placed once (the repeated table headers aside), in order.
        assertEquals(items.size, layout.placed.count { !it.repeat })
        // Each page after the first that holds table rows starts with the repeated header.
        for (p in 2..pages) {
            val first = layout.placed.firstOrNull { it.page == p } ?: continue
            if (layout.placed.any { it.page == p && it.item is PdfItem.Row && !(it.item as PdfItem.Row).header }) {
                assertTrue(first.repeat && (first.item as PdfItem.Row).header, "page $p starts with the table header")
            }
        }
        // The totals stay together; the approval, declaration and signature stay together.
        val totalsPages = layout.placed.filter { (it.item as? PdfItem.Text)?.keep == "totals" }.map { it.page }.toSet()
        val signPages = layout.placed.filter { (it.item as? PdfItem.Text)?.keep == "sign" || it.item is PdfItem.Signature }.map { it.page }.toSet()
        assertEquals(1, totalsPages.size, "totals on one page")
        assertEquals(1, signPages.size, "signer block on one page")
    }
}
