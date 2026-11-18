package com.midknightltd.signedfirst.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.midknightltd.signedfirst.data.JobRecord
import com.midknightltd.signedfirst.data.JobSummaryRecord
import com.midknightltd.signedfirst.data.OrderRecord
import com.midknightltd.signedfirst.data.PdfItem
import com.midknightltd.signedfirst.data.SignatureRecord
import com.midknightltd.signedfirst.data.countPdfPages
import com.midknightltd.signedfirst.data.ledgerCsvOf
import com.midknightltd.signedfirst.data.ledgerPdfModel
import com.midknightltd.signedfirst.data.pdfRenderer
import com.midknightltd.signedfirst.data.pdfTexts
import com.midknightltd.signedfirst.data.pdfUri
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.logic.Line
import com.midknightltd.signedfirst.logic.Rates
import com.midknightltd.signedfirst.logic.TestShared
import com.midknightltd.signedfirst.logic.Totals
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Export on the job page (spec 3.6 and 6.9, web JobView exportSheet): "Ledger as PDF" and "Ledger as CSV" make the
 * files web makes (shared/fixtures/ledger.cases.json holds web's own output), named ledger-{jobKey}.pdf and .csv, and
 * open the share sheet. export_start and export_done (format, outcome) are logged.
 */
@RunWith(RobolectricTestRunner::class)
class ExportTest {
    @get:Rule val rule = createComposeRule()

    private val realRenderer = pdfRenderer
    private val realUri = pdfUri
    private var rendered: List<PdfItem>? = null

    @Before fun setUp() {
        TestShared.install()
        RuntimeEnvironment.setQualifiers("w360dp-h640dp-xxhdpi")
        // As PdfShareTest: Robolectric has no PDF writer and FileProvider wants "/" paths, so both are stand ins here.
        pdfUri = { c, f -> Uri.parse("content://${c.packageName}.files/orders/${f.name}") }
        pdfRenderer = { ctx, items, footer, cur ->
            rendered = items
            "%PDF-1.4 pages=${countPdfPages(ctx, items, footer, cur)} ".toByteArray() + ByteArray(2000)
        }
    }

    @After fun tearDown() {
        pdfRenderer = realRenderer
        pdfUri = realUri
    }

    // ---- the shared cases: the same bytes and text as web ----

    private fun s(o: JsonObject, k: String) = o[k]?.jsonPrimitive?.content

    private fun order(o: JsonObject): OrderRecord {
        val t = o["totals"]!!.jsonObject
        fun c(k: String) = t[k]!!.jsonPrimitive.long
        val sig = o["signature"]?.jsonObject
        return OrderRecord(
            orderKey = s(o, "orderKey")!!,
            number = o["number"]!!.jsonPrimitive.long,
            displayLabel = s(o, "displayLabel")!!,
            status = s(o, "status")!!,
            askedOn = s(o, "askedOn")!!,
            rates = Rates(currency = s(o["rates"]!!.jsonObject, "currency")!!),
            lines = o["lines"]!!.jsonArray.map { Line(work = s(it.jsonObject, "work")!!) },
            totals = Totals(
                complete = s(t, "complete") == "true",
                labourCents = c("labourCents"), materialsCents = c("materialsCents"), markupCents = c("markupCents"),
                subtotalCents = c("subtotalCents"), taxCents = c("taxCents"), totalCents = c("totalCents"),
            ),
            daysAdded = o["daysAdded"]!!.jsonPrimitive.long,
            signature = sig?.let {
                SignatureRecord(
                    signerName = "", strokes = emptyList(), signedAtDevice = s(it, "signedAtDevice")!!,
                    signedZoneOffsetMinutes = 0, signal = "online", strokesDigest = "", recordHash = s(it, "recordHash")!!,
                )
            },
            createdAt = "",
            updatedAt = "",
        )
    }

    @Test fun theLedgerCsvAndPdfTextMatchWebForEveryCase() {
        val cases = Json.parseToJsonElement(File(TestShared.dir, "fixtures/ledger.cases.json").readText()).jsonObject["cases"]!!.jsonArray
        assertTrue(cases.size >= 2)
        for (el in cases) {
            val c = el.jsonObject
            val j = c["job"]!!.jsonObject
            val job = JobRecord(
                jobKey = "j",
                currency = s(j, "currency")!!,
                name = s(j, "name")!!,
                clientName = s(j, "clientName"),
                contractCents = j["contractCents"]?.jsonPrimitive?.long,
                summary = j["summary"]?.jsonObject?.let { JobSummaryRecord(text = s(it, "text")!!, source = "APP", at = "") },
            )
            val orders = c["orders"]!!.jsonArray.map { order(it.jsonObject) }
            assertEquals(s(c, "expectedCsv"), ledgerCsvOf(orders), s(c, "name"))
            val expectedText = c["expectedPdfText"]!!.jsonArray.map { it.jsonPrimitive.content }
            assertEquals(expectedText, pdfTexts(ledgerPdfModel(s(c, "businessName")!!, job, orders)), s(c, "name"))
        }
    }

    // ---- the button, the sheet, the files, the share sheet and the events ----

    private fun world() = DebugWorld(CoroutineScope(SupervisorJob() + Dispatchers.Main)).also {
        Seed.ready(it.core)
        Seed.signed(it.core)
        runBlocking { it.core.start() }
    }

    private fun press(w: DebugWorld, choice: String): Intent {
        val job = w.core.workspace.value.jobs.values.first()
        rule.setContent { SignedApp(w.core, ScreenDest.JobLedger(job.id)) }
        rule.waitForIdle()
        rule.onNodeWithTag("btn:job-export").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("btn:export-$choice").performClick()
        rule.waitForIdle()
        val chooser = shadowOf(ApplicationProvider.getApplicationContext<android.app.Application>()).nextStartedActivity
        assertNotNull(chooser, "a share sheet opened")
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        @Suppress("DEPRECATION")
        return chooser.getParcelableExtra(Intent.EXTRA_INTENT)!!
    }

    private fun sentFile(send: Intent): File {
        @Suppress("DEPRECATION")
        val uri = send.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)!!
        assertEquals("com.midknightltd.signedfirst.files", uri.authority)
        assertTrue(send.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        return File(ApplicationProvider.getApplicationContext<android.content.Context>().cacheDir, "orders/${uri.lastPathSegment}")
    }

    private fun exportEvents(w: DebugWorld) = w.core.telemetry.events.value.filter { it.name.startsWith("export") }

    @Test fun ledgerAsCsvSharesWebsBytesNamedByTheJobKey() {
        val w = world()
        val job = w.core.workspace.value.jobs.values.first()
        val send = press(w, "csv")
        assertEquals("text/csv", send.type)
        val file = sentFile(send)
        assertEquals("ledger-${job.jobKey}.csv", file.name)
        assertEquals(ledgerCsvOf(w.core.workspace.value.ordersOf(job.id)), file.readText())
        assertTrue(file.readText().contains("\r\n,Signed total,"), file.readText())
        assertEquals(listOf("export_start", "export_done"), exportEvents(w).map { it.name })
        assertEquals(mapOf<String, Any>("format" to "csv", "outcome" to "success"), exportEvents(w).last().params)
    }

    @Test fun ledgerAsPdfSharesAPdfOfTheLedgerLayout() {
        val w = world()
        val job = w.core.workspace.value.jobs.values.first()
        val send = press(w, "pdf")
        assertEquals("application/pdf", send.type)
        val file = sentFile(send)
        assertEquals("ledger-${job.jobKey}.pdf", file.name)
        assertEquals("%PDF", String(file.readBytes().copyOfRange(0, 4)))
        val business = w.core.workspace.value.business!!.businessName
        assertEquals(pdfTexts(ledgerPdfModel(business, job, w.core.workspace.value.ordersOf(job.id))), pdfTexts(rendered!!))
        assertEquals(listOf("export_start", "export_done"), exportEvents(w).map { it.name })
        assertEquals(mapOf<String, Any>("format" to "pdf", "outcome" to "success"), exportEvents(w).last().params)
    }
}
