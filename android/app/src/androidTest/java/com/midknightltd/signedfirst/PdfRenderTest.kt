package com.midknightltd.signedfirst

import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.midknightltd.signedfirst.data.PdfFooter
import com.midknightltd.signedfirst.data.PdfItem
import com.midknightltd.signedfirst.data.countPdfPages
import com.midknightltd.signedfirst.data.pdfShareIntent
import com.midknightltd.signedfirst.data.renderPdf
import com.midknightltd.signedfirst.data.shareFileIntent
import android.content.Intent
import android.net.Uri
import com.midknightltd.signedfirst.logic.Stroke
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** The real renderer on a real Android: a valid PDF that Android's own reader opens, with the counted pages. */
@RunWith(AndroidJUnit4::class)
class PdfRenderTest {
    @Test fun theRendererWritesAPdfThatAndroidOpensWithEveryPage() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val items = listOf<PdfItem>(
            PdfItem.Text("Whitfield Renovations", 18, bold = true),
            PdfItem.Text("Extra 1", 18, bold = true, right = true),
            PdfItem.Rule,
            PdfItem.Row(listOf("Work", "How many", "Hours", "Amount"), header = true),
        ) + List(90) { PdfItem.Row(listOf("Move the outlet by the door, line $it", "1 each", "0.5 h", "$40.00")) } + listOf(
            PdfItem.Text("Total   $3,600.00", 14, bold = true, right = true, keep = "totals"),
            PdfItem.Signature(listOf(Stroke(listOf(0, 0, 0, 500, 500, 10, 1000, 0, 20))), keep = "sign"),
            PdfItem.Text("Signed by Dana Whitfield", 11, keep = "sign"),
        )
        val footer = PdfFooter("Extra 1", "order-key", "3fa9c21b".repeat(8))
        val bytes = renderPdf(ctx, items, footer, "CAD")
        assertEquals("%PDF", String(bytes.copyOfRange(0, 4)))
        val f = File(ctx.cacheDir, "render-test.pdf").apply { writeBytes(bytes) }
        val pages = PdfRenderer(ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)).use { r ->
            assertEquals(612, r.openPage(0).use { it.width })
            r.pageCount
        }
        assertTrue("the long order breaks onto more pages: $pages", pages >= 2)
        assertEquals(countPdfPages(ctx, items, footer, "CAD"), pages)
        f.delete()
    }

    @Test fun aLedgerPdfWithNoFooterOpensAndTheCsvLinkReadsBack() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(ctx.cacheDir, "orders").apply { mkdirs() }
        val items = listOf<PdfItem>(
            PdfItem.Text("Tall Thistle Renovations", 18, bold = true),
            PdfItem.Text("Whitfield basement", 14, bold = true),
            PdfItem.Rule,
            PdfItem.Row(listOf("Change order", "Status", "Days", "Total"), header = true),
            PdfItem.Row(listOf("Change order 1", "Signed", "1", "+$306.13")),
        )
        val pdf = File(dir, "ledger-k1.pdf").apply { writeBytes(renderPdf(ctx, items, null, "CAD")) }
        PdfRenderer(ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY)).use { assertEquals(1, it.pageCount) }
        val csv = File(dir, "ledger-k1.csv").apply { writeText("number,display_label\r\n1,Change order 1\r\n") }
        @Suppress("DEPRECATION")
        val send = shareFileIntent(ctx, csv, "text/csv", "Whitfield basement").getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals("text/csv", send.type)
        @Suppress("DEPRECATION")
        val uri = send.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)!!
        assertEquals("number,display_label\r\n1,Change order 1\r\n", ctx.contentResolver.openInputStream(uri)!!.use { String(it.readBytes()) })
        pdf.delete()
        csv.delete()
    }

    @Test fun theShareSheetCarriesAFileProviderLinkThatOpensThePdf() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(ctx.cacheDir, "orders").apply { mkdirs() }
        val f = File(dir, "change-order-1-abc.pdf").apply { writeBytes(renderPdf(ctx, listOf(PdfItem.Text("Hello", 10)), PdfFooter("Extra 1", "abc", null), "GBP")) }
        val chooser = pdfShareIntent(ctx, f, "Extra 1")
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        @Suppress("DEPRECATION")
        val send = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        @Suppress("DEPRECATION")
        val uri = send.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)!!
        assertEquals("content", uri.scheme)
        assertEquals("${ctx.packageName}.files", uri.authority)
        assertTrue(uri.toString(), uri.path!!.endsWith("/change-order-1-abc.pdf"))
        assertTrue(send.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        val head = ctx.contentResolver.openInputStream(uri)!!.use { it.readNBytes(4) }
        assertEquals("%PDF", String(head))
        f.delete()
    }
}
