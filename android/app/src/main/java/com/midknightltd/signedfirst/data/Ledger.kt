package com.midknightltd.signedfirst.data

import android.app.Activity
import android.content.Context
import android.content.Intent
import com.midknightltd.signedfirst.logic.csvCell
import com.midknightltd.signedfirst.logic.daysPhrase
import com.midknightltd.signedfirst.logic.fmtDelta
import com.midknightltd.signedfirst.logic.fmtMoney
import com.midknightltd.signedfirst.logic.recordCode
import com.midknightltd.signedfirst.logic.workWithUncountedMaterials
import com.midknightltd.signedfirst.logic.NOT_READY_SENTENCE
import com.midknightltd.signedfirst.logic.Totals
import com.midknightltd.signedfirst.logic.hasBlankQuantity
import java.io.File
import kotlin.math.abs

// The ledger export (spec 6.9), as web app/ledger.ts makes it. shared/fixtures/ledger.cases.json holds web's output.

private fun dec(c: Long): String = (if (c < 0) "-" else "") + "${abs(c) / 100}." + (abs(c) % 100).toString().padStart(2, '0')

internal fun ledgerPriceCells(t: Totals, blankQuantity: Boolean): List<String> =
    if (blankQuantity) listOf("", "", "", "", "", NOT_READY_SENTENCE)
    else listOf(t.labourCents, t.materialsCents, t.markupCents, t.subtotalCents, t.taxCents, t.totalCents).map(::dec)

/** The ledger CSV from a job's orders, oldest first, with a signed total row; CRLF line ends (web ledgerCsvOf). */
fun ledgerCsvOf(all: List<OrderRecord>): String {
    val orders = all.sortedBy { it.number }
    val head = listOf(
        "number", "display_label", "order_key", "status", "currency", "asked_on", "signed_at", "work",
        "labour", "materials", "markup", "subtotal", "tax", "total", "days", "record_code",
    )
    val rows = orders.map { o ->
        val t = o.totals
        listOf(
            o.number.toString(), o.displayLabel, o.orderKey, o.status, o.rates.currency, o.askedOn, o.signature?.signedAtDevice ?: "",
            o.lines.joinToString("; ", transform = ::workWithUncountedMaterials),
        ) + ledgerPriceCells(t, o.lines.hasBlankQuantity()) + listOf(
            o.daysAdded.toString(), o.signature?.let { recordCode(it.recordHash) } ?: "",
        )
    }
    val signed = orders.filter { it.status == "signed" }
    val total = listOf(
        "", "Signed total", "", "signed", orders.firstOrNull()?.rates?.currency ?: "", "", "", "", "", "", "", "", "",
        dec(signed.sumOf { it.totals.totalCents }), signed.sumOf { it.daysAdded }.toString(), "",
    )
    return (listOf(head) + rows + listOf(total)).joinToString("\r\n") { r -> r.joinToString(",") { csvCell(it) } } + "\r\n"
}

/** The ledger PDF layout: business, job, one row per order, the signed extras, the job now, the summary (web ledgerPdfModel). */
fun ledgerPdfModel(businessName: String, job: JobRecord, all: List<OrderRecord>): List<PdfItem> {
    val cur = job.currency
    val orders = all.sortedBy { it.number }
    val signed = orders.filter { it.status == "signed" }
    val cents = signed.sumOf { it.totals.totalCents }
    val days = signed.sumOf { it.daysAdded }
    val out = mutableListOf<PdfItem>(PdfItem.Text(businessName, 18, bold = true), PdfItem.Text(job.name, 14, bold = true))
    if (!job.clientName.isNullOrEmpty()) out += PdfItem.Text(job.clientName, 10)
    out += PdfItem.Rule
    out += PdfItem.Row(listOf("Change order", "Status", "Days", "Total"), header = true)
    for (o in orders) {
        val status = if (o.status == "declined") "Client said no" else o.status.replaceFirstChar { it.uppercase() }
        val total = when {
            o.lines.hasBlankQuantity() -> NOT_READY_SENTENCE
            o.totals.complete -> fmtDelta(o.totals.totalCents, cur)
            else -> ""
        }
        out += PdfItem.Row(listOf(o.displayLabel, status, o.daysAdded.toString(), total))
        for (line in o.lines) {
            val text = workWithUncountedMaterials(line)
            if (text != line.work) out += PdfItem.Text(text, 10)
        }
    }
    out += PdfItem.Gap(8)
    out += PdfItem.Text("Signed extras ${fmtDelta(cents, cur)}, +${daysPhrase(days)}", 12, bold = true, right = true)
    job.contractCents?.let { out += PdfItem.Text("Now ${fmtMoney(it + cents, cur)}", 12, bold = true, right = true) }
    job.summary?.let {
        out += PdfItem.Gap(8)
        out += PdfItem.Text(it.text, 11)
    }
    return out
}

/**
 * "Ledger as PDF" or "Ledger as CSV" (format "pdf" or "csv"): writes ledger-{jobKey}.pdf or .csv to the shared cache
 * folder and opens the share sheet. Logs export_start and export_done with the format and the outcome.
 */
fun Core.exportLedger(context: Context, jobId: String, format: String): Boolean {
    val w = workspace.value
    val job = w.jobs[jobId] ?: return false
    val orders = w.ordersOf(jobId)
    val span = telemetry.begin("export")
    val file = try {
        val dir = File(context.cacheDir, "orders").apply { mkdirs() }
        if (format == "csv") {
            File(dir, "ledger-${job.jobKey}.csv").apply { writeText(ledgerCsvOf(orders), Charsets.UTF_8) }
        } else {
            val bytes = pdfRenderer(context, ledgerPdfModel(w.business?.businessName ?: "", job, orders), null, job.currency)
            File(dir, "ledger-${job.jobKey}.pdf").apply { writeBytes(bytes) }
        }
    } catch (e: Exception) {
        span.end("failed", mapOf("format" to format))
        return false
    }
    val intent = shareFileIntent(context, file, if (format == "csv") "text/csv" else "application/pdf", job.name)
    if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    context.startActivity(intent)
    span.end("success", mapOf("format" to format))
    return true
}

/** Spec 3.19 "Export saved records": every order of the open jobs as one CSV, through the share sheet. */
fun Core.exportSaved(context: Context): Boolean {
    val w = workspace.value
    val orders = w.openJobs().flatMap { w.ordersOf(it.id) }
    val span = telemetry.begin("export")
    val file = try {
        val dir = File(context.cacheDir, "orders").apply { mkdirs() }
        File(dir, "records.csv").apply { writeText(ledgerCsvOf(orders), Charsets.UTF_8) }
    } catch (e: Exception) {
        span.end("failed", mapOf("format" to "csv"))
        return false
    }
    val intent = shareFileIntent(context, file, "text/csv", "records")
    if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
    span.end("success", mapOf("format" to "csv"))
    return true
}
