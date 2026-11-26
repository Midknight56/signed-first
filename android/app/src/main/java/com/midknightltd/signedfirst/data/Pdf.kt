package com.midknightltd.signedfirst.data

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import androidx.core.content.FileProvider
import com.midknightltd.signedfirst.logic.Stroke
import com.midknightltd.signedfirst.logic.fmtDate
import com.midknightltd.signedfirst.logic.fmtDelta
import com.midknightltd.signedfirst.logic.fmtHours
import com.midknightltd.signedfirst.logic.fmtMoney
import com.midknightltd.signedfirst.logic.fmtPercent
import com.midknightltd.signedfirst.logic.fmtQty
import com.midknightltd.signedfirst.logic.recordCode
import com.midknightltd.signedfirst.logic.materialName
import com.midknightltd.signedfirst.logic.NOT_READY_SENTENCE
import com.midknightltd.signedfirst.logic.hasBlankQuantity
import com.midknightltd.signedfirst.logic.needsQuantity
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToLong

/** One item of the shared PDF layout (spec 6.9; web app/files.ts PdfItem). The parity test compares the text. */
sealed interface PdfItem {
    data class Text(val text: String, val size: Int, val bold: Boolean = false, val right: Boolean = false, val keep: String? = null) : PdfItem
    data class Row(val cells: List<String>, val header: Boolean = false, val indent: Boolean = false) : PdfItem
    object Rule : PdfItem
    data class Gap(val h: Int) : PdfItem
    data class Signature(val strokes: List<Stroke>, val keep: String) : PdfItem
    data class Banner(val text: String) : PdfItem
}

private val PdfItem.keep: String? get() = when (this) { is PdfItem.Text -> keep; is PdfItem.Signature -> keep; else -> null }

/** The shared layout, top to bottom (web buildPdfModel). */
fun buildPdfModel(s: PdfSource): List<PdfItem> {
    val c = s.core
    val cur = c.currency
    val out = mutableListOf<PdfItem>()
    when (val k = s.kind) {
        is PdfKind.Void -> out += PdfItem.Banner("VOID: ${k.reason}")
        PdfKind.Draft -> out += PdfItem.Banner("DRAFT, not signed")
        else -> Unit
    }
    out += PdfItem.Text(c.businessName, 18, bold = true)
    out += PdfItem.Text(c.displayLabel, 18, bold = true, right = true)
    for (x in listOf(c.jobName, c.clientName, c.siteAddress)) if (x.isNotEmpty()) out += PdfItem.Text(x, 10)
    out += PdfItem.Text("Asked ${fmtDate(c.askedOn)}", 10)
    out += PdfItem.Rule
    out += PdfItem.Row(listOf("Work", "How many", "Hours", "Amount"), header = true)
    for (l in c.lines) {
        val blank = l.needsQuantity()
        val amt = l.calc?.takeUnless { blank }?.let { if (l.credit) fmtDelta(-abs(it.lineCents), cur) else fmtMoney(it.lineCents, cur) } ?: ""
        out += PdfItem.Row(listOf(l.work, if (blank) "" else fmtQty(l.qtyMilli, l.unit), l.minutes?.let { fmtHours(it) } ?: "", amt))
        for (m in l.materials) {
            val name = materialName(m) + if (m.clientSupplies) ", client supplies" else ""
            val price = if (blank || m.clientSupplies || m.unitPriceCents == null) "" else fmtMoney((m.unitPriceCents * (m.qtyMilli / 1000.0)).roundToLong(), cur)
            out += PdfItem.Row(listOf(name, "", "", price), indent = true)
        }
        if (l.bundledUnitCents > 0) out += PdfItem.Row(listOf("Other materials supplied by contractor", "", "", ""), indent = true)
    }
    out += PdfItem.Gap(8)
    val t = c.totals
    val tot = listOf(
        Triple("Labour", t.labourCents, false), Triple("Materials", t.materialsCents, false),
        Triple("Markup ${fmtPercent(c.rates.markupBp)}", t.markupCents, false), Triple("Subtotal", t.subtotalCents, false),
        Triple("${c.rates.taxLabel} ${fmtPercent(c.rates.taxBp)}", t.taxCents, false), Triple("Total", t.totalCents, true),
    )
    if (c.lines.hasBlankQuantity()) {
        out += PdfItem.Text(NOT_READY_SENTENCE, 14, bold = true, right = true, keep = "totals")
    } else for ((label, cents, big) in tot) {
        out += PdfItem.Text("$label   ${if (big) fmtDelta(cents, cur) else fmtMoney(cents, cur)}", if (big) 14 else 10, bold = big, right = true, keep = "totals")
    }
    out += PdfItem.Text("Days added: ${c.daysAdded}", 10)
    out += PdfItem.Gap(8)
    out += PdfItem.Text("For the client", 11, bold = true)
    out += PdfItem.Text(c.noteText, 11)
    out += PdfItem.Gap(8)
    val k = s.kind
    if (k is PdfKind.Refused) {
        if (k.at.isNotEmpty()) out += PdfItem.Text("Refused by the client, ${k.at}", 11, bold = true)
    } else if (s.signerName.isNotEmpty()) {
        out += PdfItem.Text(s.approvalText, 11, keep = "sign")
        out += PdfItem.Text("Declared: the work has not started.", 10, keep = "sign")
        out += PdfItem.Signature(s.strokes, keep = "sign")
        out += PdfItem.Text("Signed by ${s.signerName}", 11, keep = "sign")
        out += PdfItem.Text(s.signedAtText, 10, keep = "sign")
    }
    return out
}

/** The text of every item, in order: what the parity test compares. */
fun pdfTexts(items: List<PdfItem>): List<String> = items.flatMap {
    when (it) {
        is PdfItem.Text -> listOf(it.text)
        is PdfItem.Row -> it.cells
        is PdfItem.Banner -> listOf(it.text)
        else -> emptyList()
    }
}

/** The page footer: the label, the order key, the record code and the full hash (a signed order), and "Page n of N". */
data class PdfFooter(val label: String, val orderKey: String, val hash: String?)

/**
 * The thin renderer (web renderPdf): Letter for CAD and USD, A4 otherwise; margins 48; Barlow embedded. It lays the
 * pages out twice: the first pass only counts them, so the second can write "Page n of N" on each page (V55).
 */
fun renderPdf(context: Context, items: List<PdfItem>, footer: PdfFooter?, currency: String): ByteArray {
    val regular = runCatching { Typeface.createFromAsset(context.assets, "fonts/Barlow-Regular.ttf") }.getOrDefault(Typeface.SANS_SERIF)
    val bold = runCatching { Typeface.createFromAsset(context.assets, "fonts/Barlow-SemiBold.ttf") }.getOrDefault(Typeface.DEFAULT_BOLD)
    val count = PdfLayout(items, footer, currency, regular, bold, doc = null, total = 0).run()
    val doc = PdfDocument()
    PdfLayout(items, footer, currency, regular, bold, doc = doc, total = count).run()
    val out = ByteArrayOutputStream()
    doc.writeTo(out)
    doc.close()
    return out.toByteArray()
}

/** How many pages [renderPdf] makes for these items (the first pass alone). */
fun countPdfPages(context: Context, items: List<PdfItem>, footer: PdfFooter?, currency: String): Int {
    val regular = runCatching { Typeface.createFromAsset(context.assets, "fonts/Barlow-Regular.ttf") }.getOrDefault(Typeface.SANS_SERIF)
    val bold = runCatching { Typeface.createFromAsset(context.assets, "fonts/Barlow-SemiBold.ttf") }.getOrDefault(Typeface.DEFAULT_BOLD)
    return PdfLayout(items, footer, currency, regular, bold, doc = null, total = 0).run()
}

/** The renderer the app uses. The PC test phone has no PDF writer, so its tests swap in a stand in here. */
internal var pdfRenderer: (Context, List<PdfItem>, PdfFooter?, String) -> ByteArray = ::renderPdf

/** Lays the pages out; with no document it only counts them. */
internal class PdfLayout(
    private val items: List<PdfItem>,
    private val footer: PdfFooter?,
    currency: String,
    private val regular: Typeface,
    private val bold: Typeface,
    private val doc: PdfDocument?,
    private val total: Int,
) {
    private val w = if (currency == "CAD" || currency == "USD") 612 else 595
    private val h = if (currency == "CAD" || currency == "USD") 792 else 842
    private val m = 48f
    private val tw = w - 2 * m
    private val colW = listOf(0.52f, 0.14f, 0.14f, 0.2f).map { it * tw }
    private val ink = 0xFF16324F.toInt()
    private val ruleColor = 0xFF9EB8D6.toInt()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    internal val bottom = h - m - 40
    /** Where each item landed (page, top, bottom), so tests can see that no row runs past the page (V55). */
    internal data class Placed(val page: Int, val top: Float, val bottom: Float, val item: PdfItem, val repeat: Boolean)
    internal val placed = mutableListOf<Placed>()
    private var pageNo = 0
    private var page: PdfDocument.Page? = null
    private var canvas: Canvas? = null
    private var y = m
    private var header: PdfItem.Row? = null
    private val space = Regex("""\s+""")

    private fun font(b: Boolean, size: Int): Paint =
        paint.apply { typeface = if (b) bold else regular; textSize = size.toFloat(); style = Paint.Style.FILL; color = ink }

    private fun wrap(text: String, b: Boolean, size: Int, width: Float): List<String> {
        val p = font(b, size)
        val out = mutableListOf<String>()
        for (para in text.split('\n')) {
            var cur = ""
            for (word in para.split(space)) {
                val next = if (cur.isEmpty()) word else "$cur $word"
                if (p.measureText(next) <= width || cur.isEmpty()) cur = next else { out += cur; cur = word }
            }
            out += cur
        }
        return out
    }

    private fun heightOf(it: PdfItem): Float = when (it) {
        is PdfItem.Text -> wrap(it.text, it.bold, it.size, tw).size * it.size * 1.25f
        is PdfItem.Row -> it.cells.mapIndexed { i, c -> wrap(c, it.header, 10, colW[i] - 6 - if (i == 0 && it.indent) 12 else 0).size }.max() * 12.5f + 4
        is PdfItem.Signature -> 84f
        is PdfItem.Banner -> 24f
        is PdfItem.Gap -> it.h.toFloat()
        PdfItem.Rule -> 8f
    }

    private fun startPage() {
        pageNo++
        y = m
        if (doc != null) {
            val p = doc.startPage(PdfDocument.PageInfo.Builder(w, h, pageNo).create())
            page = p
            canvas = p.canvas
        }
    }

    private fun finishPage() {
        val c = canvas ?: return
        // A ledger has no footer: only "Page n of N" (web renderPdf with footer null).
        val parts = listOfNotNull(footer?.label, footer?.orderKey, footer?.hash?.let { "Record code ${recordCode(it)}" }, "Page $pageNo of $total")
        c.drawText(parts.joinToString("   "), m, h - m + 6, font(false, 10))
        footer?.hash?.let { c.drawText(it, m, h - m + 18, font(false, 7)) }
        doc?.finishPage(page)
        canvas = null
    }

    private fun newPage() {
        finishPage()
        startPage()
        header?.let { draw(it, repeat = true) }
    }

    private fun draw(it: PdfItem, repeat: Boolean = false) {
        if (it is PdfItem.Row && it.header && !repeat) header = it
        if (y + heightOf(it) > bottom && !repeat) newPage()
        val top = y
        drawAt(it)
        placed += Placed(pageNo, top, y, it, repeat)
    }

    private fun drawAt(it: PdfItem) {
        val c = canvas
        when (it) {
            is PdfItem.Text -> for (ln in wrap(it.text, it.bold, it.size, tw)) {
                val p = font(it.bold, it.size)
                c?.drawText(ln, if (it.right) w - m - p.measureText(ln) else m, y + it.size, p)
                y += it.size * 1.25f
            }
            is PdfItem.Row -> {
                var x = m
                var maxLines = 1
                it.cells.forEachIndexed { i, cell ->
                    val ind = if (i == 0 && it.indent) 12f else 0f
                    val lines = wrap(cell, it.header, 10, colW[i] - 6 - ind)
                    maxLines = maxOf(maxLines, lines.size)
                    lines.forEachIndexed { j, ln ->
                        val p = font(it.header, 10)
                        c?.drawText(ln, if (i == 3) x + colW[i] - p.measureText(ln) else x + ind, y + 10 + j * 12.5f, p)
                    }
                    x += colW[i]
                }
                y += maxLines * 12.5f + 4
            }
            PdfItem.Rule -> {
                c?.drawLine(m, y + 4, w - m, y + 4, Paint().apply { color = ruleColor; strokeWidth = 1f })
                y += 8
            }
            is PdfItem.Gap -> y += it.h
            is PdfItem.Banner -> {
                c?.drawText(it.text, m, y + 16, font(true, 16).apply { color = 0xFFC73830.toInt() })
                y += 24
            }
            is PdfItem.Signature -> {
                val bw = 240f
                val bh = 80f
                c?.drawRect(m, y, m + bw, y + bh, Paint().apply { style = Paint.Style.STROKE; color = ruleColor; strokeWidth = 1f })
                val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ink; strokeWidth = 1.5f; style = Paint.Style.STROKE }
                for (s in it.strokes) {
                    var i = 3
                    while (i + 1 < s.p.size) {
                        c?.drawLine(m + s.p[i - 3] / 1000f * bw, y + s.p[i - 2] / 1000f * bh, m + s.p[i] / 1000f * bw, y + s.p[i + 1] / 1000f * bh, pen)
                        i += 3
                    }
                }
                y += 84
            }
        }
    }

    /** Lays every item out; returns the page count. */
    fun run(): Int {
        startPage()
        for ((i, it) in items.withIndex()) {
            val keep = it.keep
            // Keep groups together: measure a group before its first item (the totals; the approval and signer block).
            if (keep != null && (i == 0 || items[i - 1].keep != keep)) {
                val hh = items.drop(i).takeWhile { x -> x.keep == keep }.sumOf { x -> heightOf(x).toDouble() }.toFloat()
                if (y + hh > bottom) newPage()
            }
            // The business name at the left and the label at the right share one line.
            if (it is PdfItem.Text && it.right && it.size == 18) {
                val yy = y
                y -= 18 * 1.25f
                draw(it)
                y = maxOf(y, yy)
                continue
            }
            draw(it)
        }
        finishPage()
        return pageNo
    }
}

/** The file name (spec 6.9): change-order-{number}-{orderKey}.pdf; the job name is not in the path. */
fun pdfFileName(o: OrderRecord): String = "change-order-${o.number}-${o.orderKey}.pdf"

/** Builds the order's PDF and writes it to the shared cache folder (the one FileProvider serves). */
fun Core.writeOrderPdf(context: Context, o: OrderRecord): File? {
    val src = pdfSource(o) ?: return null
    val span = telemetry.begin("pdf")
    val bytes = try {
        pdfRenderer(context, buildPdfModel(src), PdfFooter(src.core.displayLabel, src.core.orderKey, src.recordHash.ifEmpty { null }), src.core.currency)
    } catch (e: Exception) {
        span.end("failed")
        return null
    }
    span.end("success")
    val dir = File(context.cacheDir, "orders").apply { mkdirs() }
    return File(dir, pdfFileName(o)).apply { writeBytes(bytes) }
}

/**
 * The content link for a PDF in the cache (FileProvider, authority {package}.files). FileProvider matches paths with
 * "/", so on the PC test phone (Windows paths) its tests swap in a stand in; the emulator test reads the real link.
 */
internal var pdfUri: (Context, File) -> android.net.Uri = { c, f -> FileProvider.getUriForFile(c, "${c.packageName}.files", f) }

/** The share sheet for a written PDF: FileProvider with a read grant. */
fun pdfShareIntent(context: Context, file: File, title: String): Intent = shareFileIntent(context, file, "application/pdf", title)

/** The share sheet for a file in the shared cache folder (a PDF or a ledger CSV): FileProvider with a read grant. */
fun shareFileIntent(context: Context, file: File, mime: String, title: String): Intent {
    val uri = pdfUri(context, file)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = mime
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_TITLE, file.name)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    return Intent.createChooser(send, title).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
}

/** Opens the share sheet with the order's PDF. Logs "share opened" (pdf_share), never "sent". */
fun Core.shareOrderPdf(context: Context, o: OrderRecord): Boolean {
    val file = writeOrderPdf(context, o) ?: return false
    val intent = pdfShareIntent(context, file, pdfSource(o)?.core?.displayLabel ?: file.name)
    telemetry.log("pdf_share")
    if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    context.startActivity(intent)
    return true
}
