package com.midknightltd.signedfirst.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.midknightltd.hybridkit.gate.DeviceStatus
import com.midknightltd.signedfirst.data.PdfFooter
import com.midknightltd.signedfirst.data.PdfItem
import com.midknightltd.signedfirst.data.buildPdfModel
import com.midknightltd.signedfirst.data.countPdfPages
import com.midknightltd.signedfirst.data.pdfRenderer
import com.midknightltd.signedfirst.logic.recordCode
import com.midknightltd.signedfirst.data.pdfUri
import com.midknightltd.signedfirst.data.pdfSource
import com.midknightltd.signedfirst.data.pdfTexts
import com.midknightltd.signedfirst.data.writeOrderPdf
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.debug.FakeDeviceControl
import com.midknightltd.signedfirst.logic.TestShared
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The PDF of an order and its share sheet (spec 6.9, web app/files.ts): the layout text as web writes it, a real PDF
 * file name uses the order number and record code, and the share sheet through FileProvider grants read access. The
 * events pdf (start and done) and pdf_share ("share opened") are logged.
 */
@RunWith(RobolectricTestRunner::class)
class PdfShareTest {
    @get:Rule val rule = createComposeRule()

    private val realRenderer = pdfRenderer

    @Before fun setUp() {
        TestShared.install()
        RuntimeEnvironment.setQualifiers("w360dp-h640dp-xxhdpi")
        // Robolectric's PdfDocument says "document is closed!" on its first page; the real renderer is proved on the
        // emulator (androidTest PdfRenderTest). Here a stand in writes a small PDF header and the measured page count.
        pdfUri = { c, f -> Uri.parse("content://${c.packageName}.files/orders/${f.name}") }
        pdfRenderer = { ctx, items, footer, cur -> "%PDF-1.4 pages=${countPdfPages(ctx, items, footer, cur)} ".toByteArray() + ByteArray(2000) }
    }

    private val realUri = pdfUri

    @After fun tearDown() { pdfRenderer = realRenderer; pdfUri = realUri }

    private fun world() = DebugWorld(
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main),
        device = FakeDeviceControl(status = DeviceStatus.UNAVAILABLE),
    ).also {
        Seed.ready(it.core)
        runBlocking { it.core.start() }
    }

    private fun names(w: DebugWorld) = w.core.telemetry.events.value.map { it.name }

    @Test fun aSignedOrdersLayoutHasTheWebItemsInOrder() {
        val w = world()
        val s = Seed.signed(w.core)
        val src = w.core.pdfSource(s)!!
        val texts = pdfTexts(buildPdfModel(src))
        assertEquals(listOf(src.core.businessName, src.core.displayLabel), texts.take(2))
        val i = texts.indexOf("Work")
        assertEquals(listOf("Work", "How many", "Hours", "Amount"), texts.subList(i, i + 4))
        assertTrue(texts.any { it.startsWith("Asked ") })
        assertTrue(texts.any { it.startsWith("Total   ") })
        assertTrue("Days added: ${src.core.daysAdded}" in texts)
        // The signature box has no text, so the signer block is the last four texts.
        val tail = texts.takeLast(4)
        assertEquals("I approve the work, supplies, price change and days shown here.", tail[0])
        assertEquals("Declared: the work has not started.", tail[1])
        assertEquals("Signed by Dana Whitfield", tail[2])
        assertTrue(tail[3].startsWith("Signed "), tail[3])
    }

    @Test fun voidDraftAndRefusedPdfsStartAndEndAsWebDoes() {
        val w = world()
        val void = pdfTexts(buildPdfModel(w.core.pdfSource(Seed.voided(w.core))!!))
        assertEquals("VOID: Owner changed their mind", void.first())
        val draft = pdfTexts(buildPdfModel(w.core.pdfSource(Seed.draft(w.core))!!))
        assertEquals("DRAFT, not signed", draft.first())
        val refused = pdfTexts(buildPdfModel(w.core.pdfSource(Seed.refused(w.core))!!))
        assertTrue(refused.last().startsWith("Refused by the client, "), refused.last())
    }

    @Test fun thePdfIsARealFileWithAPlainName() {
        val w = world()
        val s = Seed.signed(w.core)
        val file = w.core.writeOrderPdf(ApplicationProvider.getApplicationContext(), s)
        assertNotNull(file)
        assertEquals("Change order ${s.number} ${recordCode(s.signature!!.recordHash)}.pdf", file.name)
        val bytes = file.readBytes()
        assertTrue(bytes.size > 1000, "${bytes.size} bytes")
        assertEquals("%PDF", String(bytes.copyOfRange(0, 4)))
        assertEquals(listOf("pdf_start", "pdf_done"), names(w).filter { it.startsWith("pdf") })
        assertEquals(mapOf("outcome" to "success"), w.core.telemetry.events.value.single { it.name == "pdf_done" }.params)
    }

    @Test fun shareOnTheSignedScreenOpensTheShareSheetWithTheFile() {
        val w = world()
        val s = Seed.signed(w.core)
        rule.setContent { SignedApp(w.core, ScreenDest.Signed(s.id)) }
        rule.waitForIdle()
        rule.onNodeWithTag("btn:signed-sharePdf").performScrollTo().performClick()
        rule.waitForIdle()
        val chooser = shadowOf(ApplicationProvider.getApplicationContext<android.app.Application>()).nextStartedActivity
        assertNotNull(chooser, "a share sheet opened")
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        @Suppress("DEPRECATION")
        val send = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals(Intent.ACTION_SEND, send.action)
        assertEquals("application/pdf", send.type)
        @Suppress("DEPRECATION")
        val uri = send.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)!!
        assertEquals("content", uri.scheme)
        assertEquals("com.midknightltd.signedfirst.files", uri.authority)
        assertTrue(uri.path!!.endsWith("/Change order ${s.number} ${recordCode(s.signature!!.recordHash)}.pdf"), uri.toString())
        assertTrue(send.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertTrue("pdf_share" in names(w))
        assertTrue("pdf_done" in names(w))
    }

    @Test fun shareOnTheSignedExtraScreenOpensTheShareSheet() {
        val w = world()
        val s = Seed.signed(w.core)
        rule.setContent { SignedApp(w.core, ScreenDest.SignedExtra(s.id)) }
        rule.waitForIdle()
        rule.onNodeWithTag("btn:extra-sharePdf").performScrollTo().performClick()
        rule.waitForIdle()
        val chooser = shadowOf(ApplicationProvider.getApplicationContext<android.app.Application>()).nextStartedActivity
        assertEquals(Intent.ACTION_CHOOSER, chooser?.action)
        assertTrue("pdf_share" in names(w))
    }

    @Test fun aLongOrderBreaksOntoMorePagesAndAShortOneFitsOnOne() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val footer = PdfFooter("Extra 1", "k", null)
        val short = listOf(PdfItem.Text("Hello", 10))
        assertEquals(1, countPdfPages(ctx, short, footer, "CAD"))
        val long = listOf(PdfItem.Row(listOf("Work", "How many", "Hours", "Amount"), header = true)) +
            List(120) { PdfItem.Row(listOf("Move the outlet by the door number $it", "1 each", "0.5 h", "$40.00")) }
        assertTrue(countPdfPages(ctx, long, footer, "CAD") >= 3)
        // A4 is taller than Letter, so the same order never needs more pages on A4.
        assertTrue(countPdfPages(ctx, long, footer, "GBP") <= countPdfPages(ctx, long, footer, "CAD"))
    }
}
