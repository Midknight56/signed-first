package com.midknightltd.signedfirst.ui

import android.graphics.Paint
import android.graphics.Typeface
import androidx.test.core.app.ApplicationProvider
import com.midknightltd.signedfirst.data.PdfFooter
import com.midknightltd.signedfirst.data.PdfItem
import com.midknightltd.signedfirst.data.PdfLayout
import com.midknightltd.signedfirst.logic.Stroke
import com.midknightltd.signedfirst.logic.TestShared
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertTrue

/**
 * V55, "(continued)" (spec Pages, line 2427): no app splits a row taller than a page, because the text limits make one
 * impossible. This proves it: the tallest possible item of each kind, at the schema limits (work 120, material name 80,
 * note 400, signer name 80, business name 80, site address 120; order.schema.json and signed-core.schema.json), written
 * in the widest letter, is shorter than one page body. Measured 18 Nov: the tallest work row is 41.5 of 656 points (Letter); the note 68.75; the signer block 150.25. With the limits raised 20 times (-DpdfLimitScale=20, or the default changed) it fails (the red check).
 */
@RunWith(RobolectricTestRunner::class)
class PdfRowLimitTest {
    @Before fun setUp() = TestShared.install()

    private val scale = (System.getProperty("pdfLimitScale") ?: "1").toInt()

    /** n characters of the widest letter with a space after each, so wrapping makes the most lines. */
    private fun widest(n: Int) = "W ".repeat(n * scale).take(n * scale)

    @Test fun v55TheTallestPossibleRowNoteAndSignerBlockEachFitOnOnePage() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val regular = Typeface.createFromAsset(ctx.assets, "fonts/Barlow-Regular.ttf")
        val bold = Typeface.createFromAsset(ctx.assets, "fonts/Barlow-SemiBold.ttf")
        // Real font metrics, not a stand in that counts characters.
        val w10 = Paint().apply { typeface = regular; textSize = 10f }.measureText("WWWWWWWWWW")
        assertTrue(w10 > 60f, "Barlow W at 10 points measures ${w10 / 10} each")

        val strokes = listOf(Stroke(listOf(0L, 0L, 0L, 1000L, 1000L, 10L)))
        val cases: Map<String, List<PdfItem>> = mapOf(
            "work row" to listOf(PdfItem.Row(listOf(widest(120), "1,000.000 each", "999.75 h", "-$999,999.99"))),
            "material row" to listOf(PdfItem.Row(listOf("${widest(80)} x 1,000.000 each, client supplies", "", "", "$999,999.99"), indent = true)),
            "note" to listOf(PdfItem.Text(widest(400), 11)),
            "business name" to listOf(PdfItem.Text(widest(80), 18, bold = true)),
            "site address" to listOf(PdfItem.Text(widest(120), 10)),
            "signer block" to listOf(
                PdfItem.Text("I approve the work, supplies, price change and days shown here.", 11, keep = "sign"),
                PdfItem.Text("Declared: the work has not started.", 10, keep = "sign"),
                PdfItem.Signature(strokes, keep = "sign"),
                PdfItem.Text("Signed by ${widest(80)}", 11, keep = "sign"),
                PdfItem.Text("Signed 12:59 PM, 30 Sep 2026 (UTC -12:00)", 10, keep = "sign"),
            ),
        )
        for (currency in listOf("CAD", "GBP")) {
            for ((name, items) in cases) {
                val layout = PdfLayout(items, PdfFooter("Extra 1", "k", "a".repeat(64)), currency, regular, bold, doc = null, total = 0)
                layout.run()
                val body = layout.bottom - 48f
                val height = layout.placed.sumOf { (it.bottom - it.top).toDouble() }.toFloat()
                assertTrue(height < body, "$currency $name: $height points, one page body is $body")
            }
        }
    }
}
