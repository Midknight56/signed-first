package com.midknightltd.signedfirst.data

import com.midknightltd.hybridkit.ai.KitPrompt
import com.midknightltd.hybridkit.ai.RunResult
import com.midknightltd.hybridkit.core.Side
import com.midknightltd.hybridkit.guard.SalvageResult
import com.midknightltd.signedfirst.logic.GateFacts
import com.midknightltd.signedfirst.logic.GateLine
import com.midknightltd.signedfirst.logic.SignBlock
import com.midknightltd.signedfirst.logic.signBlockFor
import com.midknightltd.signedfirst.logic.CODE_INTRO
import com.midknightltd.signedfirst.logic.ClauseOrderFacts
import com.midknightltd.signedfirst.logic.ClientFields
import com.midknightltd.signedfirst.logic.ClientFieldsResult
import com.midknightltd.signedfirst.logic.CLIENT_FIELDS_SCHEMA
import com.midknightltd.signedfirst.logic.clientFieldKeys
import com.midknightltd.signedfirst.logic.schemaGuard
import com.midknightltd.signedfirst.logic.Currency
import com.midknightltd.signedfirst.logic.Line
import com.midknightltd.signedfirst.logic.MAX_LINE_MINUTES
import com.midknightltd.signedfirst.logic.NOT_READY_SENTENCE
import com.midknightltd.signedfirst.logic.hasBlankQuantity
import com.midknightltd.signedfirst.logic.needsQuantity
import com.midknightltd.signedfirst.logic.PriceItem
import com.midknightltd.signedfirst.logic.PromptFacts
import com.midknightltd.signedfirst.logic.PromptLineRow
import com.midknightltd.signedfirst.logic.Rates
import com.midknightltd.signedfirst.logic.ReaderContext
import com.midknightltd.signedfirst.logic.ReaderLine
import com.midknightltd.signedfirst.logic.ScopeContext
import com.midknightltd.signedfirst.logic.ScrubContext
import com.midknightltd.signedfirst.logic.Shared
import com.midknightltd.signedfirst.logic.Stroke
import com.midknightltd.signedfirst.logic.SummaryOrder
import com.midknightltd.signedfirst.logic.TitleFacts
import com.midknightltd.signedfirst.logic.CODE_SUMMARY_INTRO
import com.midknightltd.signedfirst.logic.Totals
import com.midknightltd.signedfirst.logic.workWithUncountedMaterials
import com.midknightltd.signedfirst.logic.buildJobSummary
import com.midknightltd.signedfirst.logic.buildNote
import com.midknightltd.signedfirst.logic.buildPrompt
import com.midknightltd.signedfirst.logic.jobSummaryWorks
import com.midknightltd.signedfirst.logic.SummaryWork
import com.midknightltd.signedfirst.logic.BuiltPrompt
import com.midknightltd.signedfirst.logic.buildEnvelope
import com.midknightltd.hybridkit.base.CloudState
import com.midknightltd.hybridkit.ai.ModelReply
import com.midknightltd.hybridkit.queue.HandlerResult
import com.midknightltd.hybridkit.queue.JobStatus
import com.midknightltd.signedfirst.logic.checkClause
import com.midknightltd.signedfirst.logic.checkClauseCards
import com.midknightltd.signedfirst.logic.checkClientFields
import com.midknightltd.signedfirst.logic.checkIntro
import com.midknightltd.signedfirst.logic.checkScopeDraft
import com.midknightltd.signedfirst.logic.checkSecondReader
import com.midknightltd.signedfirst.logic.checkSummaryIntro
import com.midknightltd.signedfirst.logic.draftLabel
import com.midknightltd.signedfirst.logic.fmtDate
import com.midknightltd.signedfirst.logic.fmtOffset
import com.midknightltd.signedfirst.logic.fmtTime
import com.midknightltd.signedfirst.logic.orderTitle
import com.midknightltd.signedfirst.logic.priceOrder
import com.midknightltd.signedfirst.logic.recordCode
import com.midknightltd.signedfirst.logic.scrub
import com.midknightltd.signedfirst.logic.signOn
import com.midknightltd.signedfirst.logic.strokesPass
import com.midknightltd.signedfirst.logic.strokesValid
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

data class SigningSession(
    val orderId: String,
    val jobId: String,
    val draftRevision: Int,
    val core: SignedCore,
    val replacesLabel: String? = null,
    val signedOffline: Boolean = false,
    /** V57: characters of the names, works and materials that would not print; Sign stays off while any is listed. */
    val cantPrint: List<String> = emptyList(),
)

data class ExportOrder(
    val number: Long,
    val displayLabel: String,
    val orderKey: String,
    val status: String,
    val currency: Currency,
    val askedOn: String,
    val signedAt: String,
    val work: String,
    val totals: Totals,
    val days: Long,
    val recordCode: String,
    val blankQuantity: Boolean = false,
)

object LedgerCsv {
    val header = listOf(
        "number", "display_label", "order_key", "status", "currency", "asked_on", "signed_at", "work",
        "labour", "materials", "markup", "subtotal", "tax", "total", "days", "record_code",
    )

    fun decimal(cents: Long): String {
        val a = kotlin.math.abs(cents)
        val sign = if (cents < 0) "-" else ""
        val rem = a % 100
        val remStr = if (rem < 10) "0$rem" else "$rem"
        return "$sign${a / 100}.$remStr"
    }

    fun build(orders: List<ExportOrder>): String {
        fun row(cells: List<String>) = cells.joinToString(",") { com.midknightltd.signedfirst.logic.csvCell(it) }
        val out = mutableListOf(row(header))
        var signed = Totals(complete = true)
        var days = 0L
        for (o in orders.sortedBy { it.number }) {
            val t = o.totals
            out.add(
                row(
                    listOf(
                        o.number.toString(), o.displayLabel, o.orderKey, o.status, o.currency, o.askedOn, o.signedAt, o.work,
                    ) + ledgerPriceCells(t, o.blankQuantity) + listOf(o.days.toString(), o.recordCode),
                ),
            )
            if (o.status == "signed") {
                signed = signed.copy(
                    labourCents = signed.labourCents + t.labourCents,
                    materialsCents = signed.materialsCents + t.materialsCents,
                    markupCents = signed.markupCents + t.markupCents,
                    subtotalCents = signed.subtotalCents + t.subtotalCents,
                    taxCents = signed.taxCents + t.taxCents,
                    totalCents = signed.totalCents + t.totalCents,
                )
                days += o.days
            }
        }
        out.add(
            row(
                listOf(
                    "", "Signed total", "", "", orders.firstOrNull()?.currency ?: "", "", "", "",
                    decimal(signed.labourCents), decimal(signed.materialsCents), decimal(signed.markupCents),
                    decimal(signed.subtotalCents), decimal(signed.taxCents), decimal(signed.totalCents),
                    days.toString(), "",
                ),
            ),
        )
        return out.joinToString("\r\n") + "\r\n"
    }
}

sealed interface PdfKind {
    object Signed : PdfKind
    data class Void(val reason: String) : PdfKind
    object Draft : PdfKind
    data class Refused(val at: String) : PdfKind
}

data class SignedCoreLike(
    val displayLabel: String,
    val orderKey: String,
    val businessName: String,
    val jobName: String,
    val clientName: String,
    val siteAddress: String,
    val currency: Currency,
    val askedOn: String,
    val lines: List<Line>,
    val rates: Rates,
    val totals: Totals,
    val daysAdded: Long,
    val noteText: String,
)

data class PdfSource(
    val kind: PdfKind,
    val core: SignedCoreLike,
    val strokes: List<Stroke>,
    val signedAtText: String,
    val recordHash: String,
    val signerName: String = "",
    val approvalText: String = "",
)

data class SetupForm(
    var businessName: String = "",
    var currency: Currency = "CAD",
    var tradeRatesCents: Map<String, Long> = emptyMap(),
    var markupBp: Long = 0L,
    var taxLabel: String = "Tax",
    var taxBp: Long = 0L,
    var starter: Boolean = true,
)

fun Core.setupError(f: SetupForm): String? {
    if (clean(f.businessName).isEmpty()) return "setup.error"
    if (!f.tradeRatesCents.values.any { it > 0 }) return "rates.err"
    return null
}

fun Core.saveSetup(f: SetupForm): Boolean {
    if (setupError(f) != null) return false
    val now = now()
    val rates = f.tradeRatesCents.filter { it.value > 0 }
    val b = BusinessRecord(
        businessName = clean(f.businessName),
        currency = f.currency,
        taxLabel = f.taxLabel,
        taxBp = f.taxBp,
        markupBp = f.markupBp,
        tradeRates = rates,
        usedReadyWorkspace = false,
        createdAt = now,
        updatedAt = now,
    )
    val starterBook = if (f.starter) starterItems(f.currency).associateBy { it.id } else emptyMap()
    val dirty = (listOf("business") + starterBook.keys.map { "price-item/$it" }).toTypedArray()
    return save({ w ->
        w.copy(
            business = b,
            book = w.book + starterBook,
            tourDone = true,
        )
    }, *dirty)
}

fun Core.saveBusiness(b: BusinessRecord): Boolean {
    val next = b.copy(updatedAt = now())
    return save({ it.copy(business = next) }, "business")
}

fun Core.completeTour() {
    save({ it.copy(tourDone = true, preferences = (it.preferences ?: Preferences(deviceId = env.deviceId)).copy(tourDone = true)) })
}

fun Core.savePrefs(p: Preferences): Boolean {
    return save({ it.copy(preferences = p, tourDone = p.tourDone) })
}

fun Core.starterItems(currency: Currency): List<PriceBookRecord> {
    val file = runCatching { Shared.json("fixtures/starter-book.json") }.getOrNull() ?: return emptyList()
    val rows = file["items"]?.jsonArray ?: return emptyList()
    val now = now()
    return rows.mapIndexedNotNull { i, el ->
        val obj = el.jsonObject
        val id = obj["id"]?.jsonPrimitive?.content ?: return@mapIndexedNotNull null
        val kind = obj["kind"]?.jsonPrimitive?.content ?: "task"
        val name = obj["name"]?.jsonPrimitive?.content ?: ""
        val aliases = obj["aliases"]?.jsonArray?.map { it.jsonPrimitive.content } ?: emptyList()
        val trade = obj["trade"]?.jsonPrimitive?.content
        val unit = obj["unit"]?.jsonPrimitive?.content ?: "each"
        val minutesPerUnit = obj["minutesPerUnit"]?.jsonPrimitive?.longOrNull
        val unitPriceCents = obj["unitPriceCents"]?.jsonPrimitive?.longOrNull ?: 0L
        val clientCanSupply = obj["clientCanSupply"]?.jsonPrimitive?.booleanOrNull
        PriceBookRecord(
            id = id,
            kind = kind,
            currency = currency,
            name = name,
            aliases = aliases,
            trade = trade,
            unit = unit,
            minutesPerUnit = minutesPerUnit,
            unitPriceCents = unitPriceCents,
            clientCanSupply = clientCanSupply,
            confirmed = false,
            order = workspace.value.book.size + i,
            createdAt = now,
            updatedAt = now,
        )
    }
}

fun Core.loadStarterBook() {
    val b = business ?: return
    val existing = workspace.value.book.keys
    val items = starterItems(b.currency).filter { it.id !in existing }
    if (items.isEmpty()) return
    val map = items.associateBy { it.id }
    save({ it.copy(book = it.book + map) }, *items.map { "price-item/${it.id}" }.toTypedArray())
}

fun Core.savePriceItem(item: PriceBookRecord): Boolean {
    val now = now()
    val next = if (item.id.isEmpty()) {
        val maxOrder = workspace.value.book.values.maxOfOrNull { it.order } ?: -1
        item.copy(id = Ids.make(), order = maxOrder + 1, createdAt = now, updatedAt = now)
    } else {
        item.copy(updatedAt = now)
    }
    return save({ it.copy(book = it.book + (next.id to next)) }, "price-item/${next.id}")
}

fun Core.deletePriceItem(id: String) {
    save({ it.copy(book = it.book - id) })
}

fun Core.confirmPrice(id: String) {
    val item = workspace.value.book[id] ?: return
    val updated = item.copy(confirmed = true, updatedAt = now())
    save({ it.copy(book = it.book + (id to updated)) }, "price-item/$id")
    for (o in workspace.value.orders.values) {
        if (o.status == "draft" && o.lines.any { l -> l.taskItemId == id || l.materials.any { m -> m.itemId == id } }) {
            saveOrder(o, bumpRevision = false)
        }
    }
}

/** First run only: over a saved business it writes nothing and says false (a second job, 20 Nov; as web db.ts). */
fun Core.loadReadyWorkspace(): Boolean {
    if (business != null) return false
    val w1 = runCatching { Shared.json("fixtures/workspace.w1.json") }.getOrNull() ?: return false
    val bRaw = w1["business"]?.jsonObject ?: return false
    val itemsRaw = w1["priceBook"]?.jsonArray ?: return false
    val jobRaw = w1["job"]?.jsonObject ?: return false
    val ordersRaw = w1["orders"]?.jsonArray ?: return false

    val now = now()
    val currency = bRaw["currency"]?.jsonPrimitive?.content ?: "CAD"
    val b = BusinessRecord(
        businessName = bRaw["businessName"]?.jsonPrimitive?.content ?: "",
        currency = currency,
        taxLabel = bRaw["taxLabel"]?.jsonPrimitive?.content ?: "Tax",
        taxBp = bRaw["taxBp"]?.jsonPrimitive?.longOrNull ?: 0L,
        markupBp = bRaw["markupBp"]?.jsonPrimitive?.longOrNull ?: 0L,
        tradeRates = bRaw["tradeRates"]?.jsonObject?.mapNotNull { (k, v) -> v.jsonPrimitive.longOrNull?.let { k to it } }?.toMap() ?: emptyMap(),
        usedReadyWorkspace = true,
        createdAt = now,
        updatedAt = now,
    )

    val bookMap = itemsRaw.mapIndexedNotNull { i, el ->
        val obj = el.jsonObject
        val id = obj["id"]?.jsonPrimitive?.content ?: return@mapIndexedNotNull null
        id to PriceBookRecord(
            id = id,
            kind = obj["kind"]?.jsonPrimitive?.content ?: "task",
            currency = currency,
            name = obj["name"]?.jsonPrimitive?.content ?: "",
            aliases = obj["aliases"]?.jsonArray?.map { it.jsonPrimitive.content } ?: emptyList(),
            trade = obj["trade"]?.jsonPrimitive?.content,
            unit = obj["unit"]?.jsonPrimitive?.content ?: "each",
            minutesPerUnit = obj["minutesPerUnit"]?.jsonPrimitive?.longOrNull,
            unitPriceCents = obj["unitPriceCents"]?.jsonPrimitive?.longOrNull ?: 0L,
            clientCanSupply = obj["clientCanSupply"]?.jsonPrimitive?.booleanOrNull,
            confirmed = true,
            order = i,
            createdAt = now,
            updatedAt = now,
        )
    }.toMap()

    val jobId = Ids.make()
    val job = JobRecord(
        id = jobId,
        jobKey = jobRaw["jobKey"]?.jsonPrimitive?.content ?: Ids.make(),
        currency = currency,
        name = jobRaw["name"]?.jsonPrimitive?.content ?: "Basement",
        clientName = jobRaw["clientName"]?.jsonPrimitive?.content,
        siteAddress = jobRaw["siteAddress"]?.jsonPrimitive?.content,
        clientContact = jobRaw["clientContact"]?.jsonPrimitive?.content,
        contractCents = jobRaw["contractCents"]?.jsonPrimitive?.longOrNull,
        nextNumber = 3L,
        rollup = Rollup(signedCount = 0, signedTotalCents = 0, signedDays = 0, draftCount = 0),
        createdAt = now,
        updatedAt = now,
    )

    val ordersMap = mutableMapOf<String, OrderRecord>()
    val journalMap = mutableMapOf<String, JournalEntry>()

    for (el in ordersRaw) {
        val oRaw = el.jsonObject
        val orderId = Ids.make()
        val num = oRaw["number"]?.jsonPrimitive?.longOrNull ?: 1L
        val orderKey = oRaw["orderKey"]?.jsonPrimitive?.content ?: Ids.make()
        val status = oRaw["status"]?.jsonPrimitive?.content ?: "draft"
        val ask = oRaw["ask"]?.jsonPrimitive?.content ?: ""
        val notGiven = runCatching { Shared.json("strings/en.json")["date.notGiven"]?.jsonPrimitive?.content }.getOrNull() ?: "Date not given"
        val askedOn = oRaw["askedOn"]?.jsonPrimitive?.content ?: notGiven
        val lines = oRaw["lines"]?.jsonArray?.mapNotNull { lEl ->
            runCatching { StoreJson.decodeFromJsonElement(Line.serializer(), lEl) }.getOrNull()
        } ?: emptyList()
        val totals = oRaw["expectedTotals"]?.let { tEl ->
            runCatching { StoreJson.decodeFromJsonElement(Totals.serializer(), tEl) }.getOrNull()
        } ?: Totals(complete = true)

        var order = OrderRecord(
            id = orderId,
            jobId = jobId,
            orderKey = orderKey,
            number = num,
            displayLabel = draftLabel(num, orderKey, false),
            status = status,
            ask = ask,
            askScrubbed = ask,
            askedOn = askedOn,
            // A signed example needs an approved revision. It has no second reader result.
            draftSource = "ON_DEVICE",
            draftRevision = 1,
            detailsApprovedRevision = 1,
            secondReader = SecondReaderRecord(status = "off", forRevision = 1),
            lines = lines,
            rates = b.rates,
            totals = totals,
            note = NoteRecord(
                intro = oRaw["noteIntro"]?.jsonPrimitive?.content ?: CODE_INTRO,
                introSource = "APP",
                text = buildNote(oRaw["noteIntro"]?.jsonPrimitive?.content ?: CODE_INTRO, totals.totalCents, 0L, currency, complete = totals.complete),
            ),
            createdAt = now,
            updatedAt = now,
        )

        if (status == "signed") {
            val signedAt = oRaw["signedAtDevice"]?.jsonPrimitive?.content ?: now
            val offset = oRaw["signedZoneOffsetMinutes"]?.jsonPrimitive?.intOrNull ?: 0
            val signer = oRaw["signerName"]?.jsonPrimitive?.content ?: ""
            val strokes = oRaw["strokes"]?.jsonArray?.mapNotNull { sEl ->
                runCatching { StoreJson.decodeFromJsonElement(Stroke.serializer(), sEl) }.getOrNull()
            } ?: emptyList()

            val core = SignedCore(
                jobKey = job.jobKey,
                orderKey = orderKey,
                revisionKey = Ids.make(),
                displayLabel = order.displayLabel,
                businessName = b.businessName,
                jobName = job.name,
                clientName = job.clientName ?: "",
                siteAddress = job.siteAddress ?: "",
                currency = currency,
                askedOn = askedOn,
                lines = lines,
                rates = SignedCore.ratesUsed(b.rates, lines),
                totals = totals,
                daysAdded = 0L,
                noteText = order.note?.text ?: "",
                signerName = signer,
                signedAtDevice = signedAt,
                signedZoneOffsetMinutes = offset,
                strokesDigest = SignedCore.strokesDigest(strokes),
            )
            val canon = core.canonical()
            val hash = core.hash()
            val sig = SignatureRecord(
                signerName = signer,
                strokes = strokes,
                signedAtDevice = signedAt,
                signedZoneOffsetMinutes = offset,
                signal = "offline",
                strokesDigest = core.strokesDigest,
                recordHash = hash,
            )
            order = order.copy(
                signature = sig,
                evidenceVersion = 2,
                signedCoreJson = canon,
            )

            val jEntry = JournalEntry(
                id = Ids.make(),
                operationId = Ids.make(),
                kind = "sign",
                target = "users/local/jobs/$jobId/orders/$orderId",
                documentJson = StoreJson.encodeToString(OrderRecord.serializer(), order),
                digest = com.midknightltd.signedfirst.logic.sha256Hex(canon),
                state = "local",
                createdAt = signedAt,
            )
            journalMap[jEntry.id] = jEntry
        } else if (status == "declined") {
            order = order.copy(declinedAtDevice = oRaw["declinedAtDevice"]?.jsonPrimitive?.content ?: now)
        }
        ordersMap[orderId] = order
    }

    val liveSigned = ordersMap.values.filter { it.status == "signed" }
    val finalRollup = Rollup(
        signedCount = liveSigned.size,
        signedTotalCents = liveSigned.sumOf { it.totals.totalCents },
        signedDays = liveSigned.sumOf { it.daysAdded },
        draftCount = ordersMap.values.count { it.status == "draft" },
    )
    val finalJob = job.copy(rollup = finalRollup)

    val dirtyKeys = mutableListOf("business", "job/$jobId")
    bookMap.keys.forEach { dirtyKeys += "price-item/$it" }
    ordersMap.keys.forEach { dirtyKeys += "order/$jobId/$it" }

    return save({ w ->
        w.copy(
            business = b,
            book = w.book + bookMap,
            jobs = w.jobs + (jobId to finalJob),
            orders = w.orders + ordersMap,
            journal = w.journal + journalMap,
            tourDone = true,
            preferences = (w.preferences ?: Preferences(deviceId = env.deviceId)).copy(tourDone = true),
        )
    }, *dirtyKeys.toTypedArray())
}

// ---- Jobs ----

fun Core.makeJob(
    name: String,
    clientName: String = "",
    siteAddress: String = "",
    clientContact: String = "",
    contractCents: Long? = null,
): JobRecord? {
    val b = business ?: return null
    val now = now()
    val id = Ids.make()
    val job = JobRecord(
        id = id,
        jobKey = Ids.make(),
        currency = b.currency,
        name = clean(name).take(60),
        clientName = clean(clientName).takeIf { it.isNotEmpty() },
        siteAddress = clean(siteAddress).takeIf { it.isNotEmpty() },
        clientContact = clean(clientContact).takeIf { it.isNotEmpty() },
        contractCents = contractCents,
        rollup = Rollup(signedCount = 0, signedTotalCents = 0, signedDays = 0, draftCount = 0),
        createdAt = now,
        updatedAt = now,
    )
    return if (save({ it.copy(jobs = it.jobs + (id to job)) }, "job/$id")) job else null
}

fun Core.saveJob(job: JobRecord): Boolean {
    val next = job.copy(updatedAt = now())
    return save({ it.copy(jobs = it.jobs + (next.id to next)) }, "job/${next.id}")
}

fun Core.canDelete(job: JobRecord): Boolean =
    workspace.value.ordersOf(job.id).all { it.status == "draft" }

fun Core.deleteJob(job: JobRecord) {
    if (!canDelete(job)) return
    val drafts = workspace.value.ordersOf(job.id).map { it.id }.toSet()
    val next = job.copy(status = "deleted", updatedAt = now())
    save({ w ->
        w.copy(
            jobs = w.jobs + (next.id to next),
            orders = w.orders.filterKeys { it !in drafts },
        )
    }, "job/${job.id}")
}

fun Core.closeJob(job: JobRecord) {
    saveJob(job.copy(status = "closed"))
}

fun Core.reopenJob(job: JobRecord) {
    saveJob(job.copy(status = "open"))
}

fun Core.rollup(job: JobRecord, replacing: OrderRecord? = null): Rollup {
    val mine = workspace.value.ordersOf(job.id).filter { it.id != replacing?.id } + listOfNotNull(replacing)
    // A signed copy in conflict is kept on the device but never counted (V59).
    val signed = mine.filter { it.status == "signed" && it.rates.currency == job.currency && !workspace.value.inConflict(it.id) }
    return Rollup(
        signedCount = signed.size,
        signedTotalCents = signed.sumOf { it.totals.totalCents },
        signedDays = signed.sumOf { it.daysAdded },
        draftCount = mine.count { it.status == "draft" },
    )
}

fun Core.jobNowCents(job: JobRecord): Long =
    (job.contractCents ?: 0L) + rollup(job).signedTotalCents

// ---- Drafts and Orders ----

fun Core.scrubContext(job: JobRecord): ScrubContext =
    ScrubContext(
        clientName = job.clientName,
        siteAddress = job.siteAddress,
        clientContact = job.clientContact,
        businessName = business?.businessName,
    )

fun Core.scrubbed(text: String, job: JobRecord): String =
    scrub(text, scrubContext(job))

fun Core.makeDraft(
    job: JobRecord,
    ask: String,
    revisionOf: OrderRecord? = null,
    copying: OrderRecord? = null,
): OrderRecord? {
    val b = business ?: return null
    val now = now()
    val id = Ids.make()
    val key = Ids.make()
    val num = job.nextNumber
    var rates = b.rates.copy(currency = job.currency)
    var order = OrderRecord(
        id = id,
        jobId = job.id,
        orderKey = key,
        number = num,
        displayLabel = draftLabel(num, key, false),
        ask = clean(ask).take(600),
        askScrubbed = scrubbed(clean(ask).take(600), job),
        askedOn = env.today(),
        rates = rates,
        totals = Totals(complete = false),
        createdAt = now,
        updatedAt = now,
    )
    if (copying != null) {
        order = order.copy(
            lines = copying.lines,
            daysAdded = copying.daysAdded,
            draftSource = "HAND",
            note = copying.note,
        )
    }
    if (revisionOf != null) {
        order = order.copy(revisionOf = revisionOf.id)
    }
    order = recalc(order)
    val updatedJob = job.copy(nextNumber = num + 1, updatedAt = now)
    val clash = workspace.value.ordersOf(job.id).any { it.number == num }
    if (clash) order = order.copy(displayLabel = draftLabel(num, key, true))

    return if (save({ w ->
        w.copy(
            jobs = w.jobs + (job.id to updatedJob),
            orders = w.orders + (id to order),
        )
    }, "order/${job.id}/$id", "job/${job.id}")) order else null
}

fun OrderRecord.withDraftNote(): OrderRecord {
    if (status != "draft" && (signature != null || !lines.hasBlankQuantity())) return this
    if (lines.isEmpty()) return copy(note = null)
    val fallback = NoteRecord(intro = CODE_INTRO, introSource = "APP", text = "")
    val saved = note ?: fallback
    val current = if (saved.introSource == "ON_DEVICE" && !checkIntro(saved.intro, lines.map { it.work }).ok) fallback else saved
    val text = buildNote(current.intro, totals.totalCents, daysAdded, rates.currency, totals.complete, lines)
    return copy(note = current.copy(text = text))
}

fun Core.recalc(o: OrderRecord): OrderRecord {
    var next = o
    val priced = runCatching {
        priceOrder(o.lines, o.rates, workspace.value.unconfirmedItemIds())
    }.getOrNull()
    if (priced != null) {
        next = next.copy(lines = priced.lines, totals = priced.totals)
    }
    next = next.withDraftNote()
    val c = workspace.value.clause
    if (c != null && c.cards.isNotEmpty()) {
        val facts = ClauseOrderFacts(status = next.status, askedOn = next.askedOn, signedOn = null)
        val report = checkClause(c.cards, facts, env.today())
        next = next.copy(
            clauseCheck = report.results.map {
                ClauseCheckItem(kind = it.kind, quote = it.quote.take(300), days = it.days, met = it.met)
            },
        )
    } else {
        next = next.copy(clauseCheck = null)
    }
    return next
}

fun draftLimits(lines: List<Line>, days: Long): List<String> {
    val out = mutableListOf<String>()
    if (lines.size > 12) out.add("A change can have 12 lines at most.")
    if (days < 0L || days > 60L) out.add("Days must be 60 or less.")
    for ((i, l) in lines.withIndex()) {
        val minimum = if ("qty" in l.needs) 0L else 1L
        if (l.qtyMilli !in minimum..9_999_000L) out.add("How many must be above 0 on line ${i + 1}.")
        val m = l.minutes
        if (m != null && (m < 0L || m > MAX_LINE_MINUTES)) out.add("Hours must be 100 or less.")
        if (l.bundledUnitCents < 0L || l.bundledUnitCents > 9_999_999L) out.add("The price cannot be below 0.")
        for (mat in l.materials) {
            if (mat.qtyMilli !in (if (mat.clientSupplies) 0L else 1L)..9_999_000L) out.add("How many must be above 0 on line ${i + 1}.")
            val p = mat.unitPriceCents
            if (p != null && (p < 0L || p > 9_999_999L)) out.add("The price cannot be below 0.")
        }
    }
    return out
}

fun Core.saveOrder(o: OrderRecord, bumpRevision: Boolean = true): Boolean {
    val job = workspace.value.jobs[o.jobId] ?: return false
    if (o.status != "draft" && o.lines.hasBlankQuantity()) return false
    val limits = draftLimits(o.lines, o.daysAdded)
    if (limits.isNotEmpty()) return false

    var next = recalc(o)
    if (bumpRevision) next = next.copy(draftRevision = next.draftRevision + 1)
    val now = now()
    next = next.copy(updatedAt = now)
    val updatedJob = job.copy(rollup = rollup(job, next), updatedAt = now)

    return save({ w ->
        w.copy(
            jobs = w.jobs + (job.id to updatedJob),
            orders = w.orders + (next.id to next),
        )
    }, "order/${job.id}/${next.id}", "job/${job.id}")
}

fun Core.deleteDraft(o: OrderRecord) {
    if (o.status != "draft") return
    val job = workspace.value.jobs[o.jobId] ?: return
    val remaining = workspace.value.orders.filterKeys { it != o.id }
    val signed = remaining.values.filter { it.jobId == job.id && it.status == "signed" }
    val nextJob = job.copy(
        rollup = Rollup(
            signedCount = signed.size,
            signedTotalCents = signed.sumOf { it.totals.totalCents },
            signedDays = signed.sumOf { it.daysAdded },
            draftCount = remaining.values.count { it.jobId == job.id && it.status == "draft" },
        ),
        updatedAt = now(),
    )
    save({ w ->
        w.copy(
            jobs = w.jobs + (job.id to nextJob),
            orders = remaining,
        )
    }, "job/${job.id}")
}

fun Core.approveDetails(o: OrderRecord) {
    val next = o.copy(detailsApprovedRevision = o.draftRevision)
    saveOrder(next, bumpRevision = false)
}

fun Core.reviewNewRates(o: OrderRecord) {
    val b = business ?: return
    if (o.status != "draft") return
    val next = o.copy(rates = b.rates.copy(currency = o.rates.currency))
    saveOrder(next, bumpRevision = true)
}

fun Core.ratesAreStale(o: OrderRecord): Boolean {
    val b = business ?: return false
    if (o.status != "draft") return false
    val currentRates = b.rates.copy(currency = o.rates.currency)
    return currentRates != o.rates
}

/** Where a tap on the greyed Get it signed takes the person: the place that still needs them. */
sealed interface SignFix {
    data object AddLine : SignFix
    data class OnLine(val id: String, val need: String) : SignFix
    data object Details : SignFix
}

/** The place the first blocker lives, in the same order as [signBlocker]'s words. Null when the wait is the app's. */
fun Core.signFix(o: OrderRecord): SignFix? {
    if (o.status != "draft" || workspace.value.jobs[o.jobId] == null) return null
    if (o.lines.isEmpty()) return SignFix.AddLine
    o.lines.firstOrNull { it.needsQuantity() }?.let { return SignFix.OnLine(it.id, "qty") }
    for (l in o.lines) {
        if ("hours" in l.needs || (l.minutes ?: 0L) > MAX_LINE_MINUTES) return SignFix.OnLine(l.id, "hours")
        for (need in listOf("trade", "credit")) if (need in l.needs) return SignFix.OnLine(l.id, need)
        if (l.needs.any { it.startsWith("price:") }) return SignFix.OnLine(l.id, "price")
        if ("confirm" in l.needs) return SignFix.OnLine(l.id, "confirm")
        val rate = o.rates.tradeRates[l.trade] ?: 0L
        val labour = (l.minutes ?: 0L) >= 1L && rate in 1L..99_999L
        val priced = l.bundledUnitCents > 0L || l.materials.any { !it.clientSupplies && it.unitPriceCents != null }
        if (!labour && !priced) return SignFix.OnLine(l.id, "hours")
    }
    if (o.totals.complete && o.detailsApprovedRevision != o.draftRevision) return SignFix.Details
    return null
}

/** The "Get it signed" key only (block.*), for callers that do not show a line number. */
fun Core.signBlocker(o: OrderRecord): String? = signBlock(o)?.key

/**
 * Spec 6.7 through the shared rule (logic signBlockFor, the same as web): this order's facts, with this app's checks
 * folded in. A line with neither labour nor a price needs hours; a currency that is not the job's, a total over the
 * sign limit of 6.1, or totals that recalculate differently are not complete, so they say "Check the details first."
 */
fun Core.signBlock(o: OrderRecord): SignBlock? {
    val job = workspace.value.jobs[o.jobId]
    val again = runCatching { priceOrder(o.lines, o.rates, workspace.value.unconfirmedItemIds(), reprice = true) }.getOrNull()
    val facts = GateFacts(
        status = o.status,
        complete = o.totals.complete && job != null && o.rates.currency == job.currency && kotlin.math.abs(o.totals.totalCents) <= 99_999_999L,
        recalcEqual = again != null && again.totals == o.totals,
        draftRevision = o.draftRevision.toLong(),
        detailsApprovedRevision = o.detailsApprovedRevision.toLong(),
        hasNote = o.note != null,
        lines = o.lines.map { l ->
            val rate = o.rates.tradeRates[l.trade] ?: 0L
            val labour = (l.minutes ?: 0L) >= 1L && rate in 1L..99_999L
            val priced = l.bundledUnitCents > 0L || l.materials.any { !it.clientSupplies && it.unitPriceCents != null }
            val over = (l.minutes ?: 0L) > MAX_LINE_MINUTES
            GateLine(needs = l.needs + listOfNotNull(
                "qty".takeIf { l.needsQuantity() }, "hours".takeIf { over || (!labour && !priced) },
            ), minutes = l.minutes)
        },
    )
    return signBlockFor(facts)
}

fun Core.beginSigning(o: OrderRecord): SigningSession? {
    if (signBlocker(o) != null) return null
    val job = workspace.value.jobs[o.jobId] ?: return null
    val b = business ?: return null
    val note = o.withDraftNote().note ?: return null
    val core = SignedCore(
        jobKey = job.jobKey,
        orderKey = o.orderKey,
        revisionKey = Ids.make(),
        displayLabel = o.displayLabel,
        businessName = b.businessName,
        jobName = job.name,
        clientName = job.clientName ?: "",
        siteAddress = job.siteAddress ?: "",
        currency = job.currency,
        askedOn = o.askedOn,
        lines = o.lines,
        rates = SignedCore.ratesUsed(o.rates, o.lines),
        totals = o.totals,
        daysAdded = o.daysAdded,
        noteText = note.text,
        signerName = "",
        signedAtDevice = "",
        signedZoneOffsetMinutes = 0,
        strokesDigest = "",
    )
    val replaces = o.revisionOf?.let { workspace.value.orders[it]?.displayLabel }
    return SigningSession(
        orderId = o.id,
        jobId = o.jobId,
        draftRevision = o.draftRevision,
        core = core,
        replacesLabel = replaces,
        signedOffline = !online,
        cantPrint = cantPrint(core.businessName, core.jobName, core.clientName, *o.lines.flatMap { l -> listOf(l.work) + l.materials.map { it.name } }.toTypedArray()),
    )
}

fun Core.sign(
    session: SigningSession,
    name: String,
    strokes: List<Stroke>,
    date: Instant? = null,
    zone: ZoneId = ZoneId.systemDefault(),
): OrderRecord {
    val current = workspace.value.orders[session.orderId] ?: error("order not found")
    check(current.status == "draft") { "not draft" }
    check(current.draftRevision == session.draftRevision) { "draft edited" }
    check(!current.lines.hasBlankQuantity() && !session.core.lines.hasBlankQuantity()) { NOT_READY_SENTENCE }
    check(strokesValid(strokes) && strokesPass(strokes) && signOn(name, declared = true, strokesOk = true)) { "bad strokes" }
    check(session.cantPrint.isEmpty() && cantPrint(name).isEmpty()) { "a character cannot be printed" }

    val stamp = Dates.deviceStamp(date ?: Instant.ofEpochMilli(env.clock.nowMs()), zone)
    val core = session.core.copy(
        signerName = clean(name),
        signedAtDevice = stamp.first,
        signedZoneOffsetMinutes = stamp.second,
        strokesDigest = SignedCore.strokesDigest(strokes),
    )
    val text = core.canonical()
    val hash = core.hash()

    val signed = current.copy(
        status = "signed",
        note = current.withDraftNote().note?.copy(text = core.noteText),
        signature = SignatureRecord(
            signerName = core.signerName,
            strokes = strokes,
            signedAtDevice = stamp.first,
            signedZoneOffsetMinutes = stamp.second,
            signal = if (session.signedOffline) "offline" else "online",
            strokesDigest = core.strokesDigest,
            recordHash = hash,
        ),
        evidenceVersion = 2,
        signedCoreJson = text,
        updatedAt = now(),
    )

    // A second replacement of an order that is already void can never sync: it is kept as a conflict at once,
    // never counted and never sent (spec 6.8 step 9, V59; web db.ts sign).
    val replacedGone = current.revisionOf != null && workspace.value.orders[current.revisionOf]?.status == "void"
    var voided: OrderRecord? = null
    if (current.revisionOf != null) {
        val old = workspace.value.orders[current.revisionOf]
        if (old != null && old.status == "signed") {
            voided = old.copy(
                status = "void",
                voidReason = "Replaced by ${signed.displayLabel}",
                voidedAtDevice = stamp.first,
                replacedBy = signed.displayLabel.take(40),
                updatedAt = signed.updatedAt,
            )
        }
    }

    val job = workspace.value.jobs[session.jobId] ?: error("job not found")
    val all = workspace.value.orders.values.filter { it.id != signed.id && it.id != voided?.id } + listOfNotNull(signed, voided)
    val live = all.filter {
        it.jobId == job.id && it.status == "signed" && it.rates.currency == job.currency &&
            !workspace.value.inConflict(it.id) && !(replacedGone && it.id == signed.id)
    }
    val updatedJob = job.copy(
        rollup = Rollup(
            signedCount = live.size,
            signedTotalCents = live.sumOf { it.totals.totalCents },
            signedDays = live.sumOf { it.daysAdded },
            draftCount = all.count { it.jobId == job.id && it.status == "draft" },
        ),
        draftRevision = job.draftRevision + 1,
        updatedAt = signed.updatedAt,
    )

    val docJson = StoreJson.encodeToString(OrderRecord.serializer(), signed)
    val jEntry = JournalEntry(
        id = Ids.make(),
        operationId = Ids.make(),
        kind = "sign",
        target = "users/local/jobs/${job.id}/orders/${signed.id}",
        documentJson = docJson,
        digest = com.midknightltd.signedfirst.logic.sha256Hex(docJson),
        state = if (replacedGone) "conflict" else "local",
        createdAt = signed.updatedAt,
    )

    val dirty = mutableListOf("order/${job.id}/${signed.id}", "job/${job.id}")
    if (voided != null) dirty += "order/${job.id}/${voided.id}"

    val saved = save({ w ->
        val ords = w.orders + (signed.id to signed) + (voided?.let { mapOf(it.id to it) } ?: emptyMap())
        w.copy(
            jobs = w.jobs + (job.id to updatedJob),
            orders = ords,
            journal = w.journal + (jEntry.id to jEntry),
        )
    }, *dirty.toTypedArray())
    // The local save failed: nothing was signed (the Sign screen says "This could not be saved. Try again.").
    check(saved) { "the signed record could not be saved" }

    return signed
}

fun Core.decline(o: OrderRecord) {
    if (o.status != "draft" || o.lines.hasBlankQuantity()) return
    val now = now()
    val next = o.copy(
        status = "declined",
        declinedAtDevice = Dates.deviceStamp(Instant.ofEpochMilli(env.clock.nowMs())).first,
        updatedAt = now,
    )
    val job = workspace.value.jobs[o.jobId] ?: return
    saveOrder(next, bumpRevision = false)
}

fun Core.voidOrder(o: OrderRecord, reason: String): Boolean {
    val r = clean(reason)
    if (o.status != "signed" || r.isEmpty() || r.length > 120) return false
    val now = now()
    val next = o.copy(
        status = "void",
        voidReason = r,
        voidedAtDevice = Dates.deviceStamp(Instant.ofEpochMilli(env.clock.nowMs())).first,
        updatedAt = now,
    )
    val job = workspace.value.jobs[o.jobId] ?: return false
    val updatedJob = job.copy(rollup = rollup(job, next), draftRevision = job.draftRevision + 1, updatedAt = now)
    return save({ w ->
        w.copy(
            jobs = w.jobs + (job.id to updatedJob),
            orders = w.orders + (next.id to next),
        )
    }, "order/${job.id}/${next.id}", "job/${job.id}")
}

fun Core.replaceDraft(from: OrderRecord): OrderRecord? {
    val job = workspace.value.jobs[from.jobId] ?: return null
    return makeDraft(job, from.ask, revisionOf = if (from.status == "signed" || from.status == "void") from else null, copying = from)
}

fun Core.verify(o: OrderRecord): Boolean {
    val sig = o.signature ?: return false
    val text = o.signedCoreJson ?: return false
    return SignedCore.verify(
        Claim(
            signedCoreJson = text,
            recordHash = sig.recordHash,
            strokes = sig.strokes,
            displayLabel = o.displayLabel,
            signerName = sig.signerName,
            lines = o.lines,
            totals = o.totals,
        ),
    )
}

fun Core.title(o: OrderRecord): String {
    val job = workspace.value.jobs[o.jobId]
    val others = workspace.value.ordersOf(job?.id ?: "").map {
        TitleFacts(number = it.number, orderKey = it.orderKey)
    }
    return orderTitle(
        TitleFacts(number = o.number, orderKey = o.orderKey, status = o.status, displayLabel = o.displayLabel),
        others = others,
    )
}

fun Core.saveClause(c: ClauseRecord) {
    val next = c.copy(updatedAt = now())
    save({ it.copy(clause = next) }, "clause")
    for (o in workspace.value.orders.values) {
        if (o.status == "draft") saveOrder(o, bumpRevision = false)
    }
}

suspend fun Core.eraseLocal() {
    // Nothing the app owns stays on the device (spec 4.8): queued cloud jobs with their words, the ledger, the kit's log
    // of words sent, events, the app folder, then the settings file and exported files. Nothing is written back.
    // The kit's own stores (queued jobs, ledger, key value store with the payload log, Firestore's offline cache) go
    // through deleteDeviceData, which runs every step and then throws the first failure.
    com.midknightltd.hybridkit.core.deleteDeviceData(stores = listOf(env.prefs), ledger = env.ledgerStore, queue = queue, cache = env.localCache)
    telemetry.clear()
    env.store.clear()
    env.wipeDevice()
    forget(Workspace(preferences = Preferences(deviceId = env.deviceId)))
}

/**
 * Delete my data, spec 4.8 steps 1 to 5, the same steps in the same order as web (src/app/sync.ts erase): the marker
 * (once: the rules create it and never change it), every order then its job, the price book, cloud jobs and AI runs,
 * the business and clause, a read that only the marker is left, the sign in, and only then the device copy. False when
 * a step fails: the marker stays, the sign in and the device copy stay, and a retry resumes. With no sign in there is
 * no cloud copy, so only the device copy goes.
 */
suspend fun Core.deleteMyData(): Boolean {
    val acc = env.account
    val uid = (acc.ensure(true) as? com.midknightltd.hybridkit.base.SignInState.SignedIn)?.uid
    if (uid == null) {
        eraseLocal()
        return true
    }
    val base = "users/$uid"
    val config = acc.listIds("$base/config") ?: return false
    if ("erase" !in config && !acc.markErase("$base/config/erase")) return false
    suspend fun deleteAll(collection: String): Boolean {
        for (id in acc.listIds(collection) ?: return false) if (!acc.delete("$collection/$id")) return false
        return true
    }
    for (job in acc.listIds("$base/jobs") ?: return false) {
        if (!deleteAll("$base/jobs/$job/orders") || !acc.delete("$base/jobs/$job")) return false
    }
    for (c in listOf("priceBook", "cloudJobs", "aiRuns")) if (!deleteAll("$base/$c")) return false
    for (d in listOf("business", "clause")) if (!acc.delete("$base/config/$d")) return false
    // Step 4: read again; only the marker may remain.
    for (c in listOf("jobs", "priceBook", "cloudJobs", "aiRuns")) if (acc.listIds("$base/$c")?.isEmpty() != true) return false
    if (acc.listIds("$base/config") != listOf("erase")) return false
    if (!acc.deleteUser()) return false
    // Step 5: only now clear the device copy.
    eraseLocal()
    return true
}

// ---- AI & Router acts ----

suspend fun Core.splitClientLine(line: String): ClientFieldsResult? {
    val span = telemetry.begin("client_line")
    val built = buildPrompt("client_line", PromptFacts(line = line))
    val result = router.text(Features.CLIENT_LINE, KitPrompt(built.text))
    return if (result is RunResult.Ok) {
        val reply = result.reply
        val repaired = if (reply.side == Side.DEVICE) {
            schemaGuard().salvageDeviceText(CLIENT_FIELDS_SCHEMA, reply.text, emptyMap())
        } else null
        val checked = when (repaired) {
            is SalvageResult.Ok -> {
                val fields = checkClientFields(repaired.value, line)
                val leftOut = clientFieldKeys.filter { key ->
                    key in fields.leftOut || repaired.leftOut.any { it.path == "/$key" }
                }
                fields.copy(leftOut = leftOut)
            }
            is SalvageResult.Refused -> ClientFieldsResult(ClientFields(), emptyList(), nothingFilled = true)
            null -> checkClientFields(reply.text, line)
        }
        setChipFacts("client_line", ChipFacts(source = "device", model = result.reply.deviceModelName, ms = result.reply.ms))
        val f = checked.fields
        val kept = listOf(f.name, f.siteAddress, f.phone, f.email).count { it.isNotEmpty() }
        span.end(if (checked.nothingFilled) "failed" else "success", mapOf("kept" to count(kept), "dropped" to count(checked.dropped)))
        checked
    } else {
        span.end("failed", mapOf("kept" to 0, "dropped" to 0))
        null
    }
}

/**
 * The consent step before a cloud call (spec 3.11, web app/ai.ts): with no standing yes for [feature], the preview sheet
 * shows the exact words and nothing is sent until the answer is "send". "Always" gives the standing yes.
 */
internal suspend fun Core.askBeforeCloud(feature: String, built: BuiltPrompt, models: List<String>, revision: Long, words: String, deviceReady: Boolean): PreviewAnswer {
    // The 18 or older question comes first, once; "No" is this device or by hand, never the cloud.
    if (!adult()) return PreviewAnswer(if (deviceReady) "device" else "hand")
    val env = buildEnvelope(built, models, revision)
    val a = preview(PreviewAsk(feature, env.instructions, env.input, env.outputSchemaId, words, deviceReady))
    if (a.decision == "send" && a.always) giveConsent(feature)
    return a
}

/** Writes the words a cloud call sends to the What goes up log (kept on this device). */
internal fun Core.recordCloud(feature: String, text: String) {
    whatGoesUp.log.add(com.midknightltd.hybridkit.preview.LoggedPayload(feature, text, text.toByteArray(Charsets.UTF_8).size, env.clock.nowMs()))
}

/** The call goes to the cloud: forced there, or the router would pick the cloud. */
private fun Core.goesToCloud(feature: String, force: Side?): Boolean =
    force == Side.CLOUD || (force == null && specWillUseCloud(feature))

/**
 * Drafts an extra. With [quote] ("Also asked", "Add it"), the draft runs on the quote alone and its lines are appended
 * to the lines already there; the ask and the days stay as they are (web: runDraft with quote, applyDraft append).
 */
fun Core.draftExtra(orderId: String, forceCloud: Boolean = false, quote: String? = null) {
    env.scope.launch {
        var order = workspace.value.orders[orderId] ?: return@launch
        val job = workspace.value.jobs[order.jobId] ?: return@launch
        val b = business ?: return@launch
        val tradesWithRate = b.rates.tradeRates.filter { it.value > 0 }.keys.toList()
        var words = if (quote != null) scrubbed(quote, job) else order.askScrubbed ?: order.ask
        fun build(w: String) = buildPrompt("scope_draft", PromptFacts(ask = w, trades = tradesWithRate))
        val span = telemetry.begin("draft")
        val f = Features.SCOPE_DRAFT
        var force: Side? = if (forceCloud) Side.CLOUD else null
        var res: RunResult<String>? = null
        var willCloud = goesToCloud(f, force)

        if (willCloud && !consent(f)) {
            // The device first, which needs no yes (web: device && !consent).
            if (gate.isReady && !forceCloud) {
                setDraftRun(orderId, DraftRun(DraftRun.Phase.Running(onDevice = true), order.draftRevision, env.clock.nowMs()))
                val d = router.text(Features.SCOPE_DRAFT, KitPrompt(build(words).text), force = Side.DEVICE)
                if (d is RunResult.Ok) res = d
            }
            if (res == null) {
                setDraftRun(orderId, DraftRun(DraftRun.Phase.NeedsPreview, order.draftRevision))
                val a = askBeforeCloud(f, build(words), cloudModels(), order.draftRevision.toLong(), words, deviceReady = gate.isReady && forceCloud)
                when (a.decision) {
                    "send" -> {
                        if (a.words != null && a.words != words) {
                            words = scrubbed(a.words, job)
                            if (quote == null) saveOrder(order.copy(askScrubbed = words), bumpRevision = false)
                            order = workspace.value.orders[orderId] ?: order
                        }
                        force = Side.CLOUD
                    }
                    "device" -> force = Side.DEVICE
                    else -> {
                        // Cancel or "Do it by hand": nothing is sent; the card shows the empty lines to fill by hand.
                        span.end("cancelled", mapOf("lines" to 0, "dropped" to 0, "tool_calls" to 0, "reason" to "cancelled"))
                        setDraftRun(orderId, null)
                        return@launch
                    }
                }
                willCloud = force == Side.CLOUD
            }
        }

        if (res == null) {
            setDraftRun(orderId, DraftRun(DraftRun.Phase.Running(onDevice = !willCloud), order.draftRevision, env.clock.nowMs()))
            val text = build(words).text
            if (willCloud) recordCloud(f, text)
            res = router.text(Features.SCOPE_DRAFT, KitPrompt(text), force = force)
            // One more try on the same side when the answer fails its check, or a device answer runs past its time
            // (web: ai.ts runOnceMore). The card says "That took a while. Trying once more."
            val ctx = ScopeContext(askScrubbed = words, tradesWithRate = tradesWithRate, book = workspace.value.book.values.map { it.item }, currency = order.rates.currency)
            val r1 = res
            val rule = when {
                r1 is RunResult.Ok && checkScopeDraft(r1.reply.text, ctx).failed -> "answer only with the JSON the instructions ask for"
                r1 is RunResult.Failed && !willCloud && r1.failure.kind == com.midknightltd.hybridkit.core.FailureKind.TIMEOUT -> "keep the answer short, at most 6 lines"
                else -> null
            }
            if (rule != null) {
                val side = if (r1 is RunResult.Ok) r1.reply.side else Side.DEVICE
                setDraftRun(orderId, DraftRun(DraftRun.Phase.Running(onDevice = side == Side.DEVICE, retrying = true), order.draftRevision, env.clock.nowMs()))
                val again = router.retryLine.replace("{rule}", rule) + "\n\n" + text
                if (side == Side.CLOUD) recordCloud(f, again)
                res = router.text(Features.SCOPE_DRAFT, KitPrompt(again), force = side)
            }
        }
        when (res) {
            is RunResult.Ok -> {
                val current = workspace.value.orders[orderId]
                if (current == null || current.draftRevision != order.draftRevision) {
                    // V26: the draft changed while the model ran (a hand edit), so the answer is dropped and the edit stays.
                    span.end("failed", mapOf("lines" to 0, "dropped" to 0, "tool_calls" to 0, "reason" to "stale"))
                    setDraftRun(orderId, null)
                } else {
                    applyDraftAnswer(orderId, current, res.reply, words, tradesWithRate, span, append = quote != null)
                }
            }
            null -> Unit
            is RunResult.Failed -> {
                val quota = res.failure.kind == com.midknightltd.hybridkit.core.FailureKind.RATE_LIMITED
                val timeout = res.failure.kind == com.midknightltd.hybridkit.core.FailureKind.TIMEOUT
                if (res.failure.kind == com.midknightltd.hybridkit.core.FailureKind.APP_CHECK || res.failure.kind == com.midknightltd.hybridkit.core.FailureKind.UNAUTHENTICATED) cloudAccessFailed.value = true
                span.end("failed", mapOf("lines" to 0, "dropped" to 0, "tool_calls" to 0, "reason" to if (quota) "quota" else if (timeout) "timeout" else "error"))
                if (quota) {
                    setQuotaSpent(true)
                    setDraftRun(orderId, DraftRun(DraftRun.Phase.Quota, order.draftRevision))
                } else if (!online && !gate.isReady) {
                    setDraftRun(orderId, DraftRun(DraftRun.Phase.NoSignalNoModel, order.draftRevision))
                } else {
                    setDraftRun(orderId, DraftRun(DraftRun.Phase.Failed, order.draftRevision))
                }
            }
        }
    }
}


/** Checks a draft answer and saves its lines (the live draft and the queued draft share it). */
private fun Core.applyDraftAnswer(orderId: String, order: OrderRecord, reply: ModelReply<String>, words: String, tradesWithRate: List<String>, span: Span, append: Boolean = false) {
        val context = ScopeContext(
            askScrubbed = words,
            tradesWithRate = tradesWithRate,
            book = workspace.value.book.values.map { it.item },
            currency = order.rates.currency,
        )
        val checked = checkScopeDraft(reply.text, context)
        if (reply.side == Side.CLOUD) cloudAccessFailed.value = false
        setRunMeta("draft/$orderId", RunMeta(if (reply.side == Side.DEVICE) reply.deviceModelName else reply.cloudModel, reply.ms, checked.lines.size, checked.dropped))
        val src = if (reply.side == Side.DEVICE) "ON_DEVICE" else "IN_CLOUD"
        val info = mapOf("source" to src, "lines" to count(checked.lines.size), "dropped" to count(checked.dropped), "tool_calls" to 0, "ms_bucket" to msBucket(reply.ms))
        span.end(
            if (!checked.failed && checked.lines.isNotEmpty()) "success" else "failed",
            info + ("reason" to if (checked.failed) "schema" else if (checked.lines.isEmpty()) "empty" else "none"),
        )
        if (checked.failed) {
            // An answer that fails the check is an error, never "nothing found".
            setDraftRun(orderId, DraftRun(DraftRun.Phase.Failed, order.draftRevision))
        } else if (checked.lines.isEmpty()) {
            if (checked.droppedLines.isNotEmpty()) saveOrder(order.copy(droppedLines = checked.droppedLines), bumpRevision = false)
            setDraftRun(orderId, DraftRun(DraftRun.Phase.NothingFound(canAskCloud = reply.side == Side.DEVICE && cloudState() == CloudState.ON && online), order.draftRevision))
        } else {
            val base = if (append) order.lines else emptyList()
            val taken = base.map { it.id }.toMutableSet()
            val fresh = checked.lines.map { l ->
                var n = taken.size + 1
                while ("l$n" in taken) n++
                val id = if (append) "l$n" else l.id
                taken += id
                l.copy(id = id)
            }
            var updated = order.copy(
                lines = (base + fresh).take(12),
                daysAdded = if (append) minOf(60L, order.daysAdded) else checked.daysAdded,
                droppedLines = checked.droppedLines.takeIf { it.isNotEmpty() },
                leftOut = checked.leftOut.take(6).takeIf { it.isNotEmpty() },
                draftSource = if (reply.side == Side.DEVICE) "ON_DEVICE" else "IN_CLOUD",
                draftModel = if (reply.side == Side.DEVICE) reply.deviceModelName else reply.cloudModel,
            )
            saveOrder(updated, bumpRevision = true)
            setDraftRun(orderId, null)
            draftNoteIntro(orderId)
            runSecondReader(orderId)
        }
}

/** A cloud job's payload: the order revision it was asked for and the scrubbed words it sends. */
@kotlinx.serialization.Serializable
data class QueuedAsk(val revision: Int, val words: String)

private fun queued(revision: Int, words: String) = StoreJson.encodeToString(QueuedAsk.serializer(), QueuedAsk(revision, words))
private fun readQueued(payload: String?): QueuedAsk? =
    payload?.let { runCatching { StoreJson.decodeFromString(QueuedAsk.serializer(), it) }.getOrNull() }

/**
 * Remove in What goes up (spec 3.20, 9.5 B12): the job leaves the queue, and a second reader that was waiting on it
 * is off again, so its chip reads "Second reader is off" and a tap can send it once more.
 */
suspend fun Core.removeWaiting(job: com.midknightltd.hybridkit.queue.CloudJob) {
    queue.remove(job.id)
    if (job.kind == Features.SCOPE_DRAFT) job.target?.let { endDraftWait(it) }
    if (job.kind != Features.SECOND_READER) return
    val order = job.target?.let { workspace.value.orders[it] } ?: return
    if (order.secondReader?.status == "waiting") {
        saveOrder(order.copy(secondReader = SecondReaderRecord(status = "off", forRevision = order.draftRevision)), bumpRevision = false)
    }
}

/**
 * A draft whose queued request left the queue with no lines to show (removed, refused, or the order moved on) no longer
 * waits: its chip and the Ledger's Waiting count drop it. Another request still queued for the order keeps it waiting.
 */
private suspend fun Core.endDraftWait(orderId: String) {
    val queuedStill = env.jobStore.all().any {
        it.kind == Features.SCOPE_DRAFT && it.target == orderId &&
            (it.status == com.midknightltd.hybridkit.queue.JobStatus.WAITING || it.status == com.midknightltd.hybridkit.queue.JobStatus.WAITING_QUOTA)
    }
    if (queuedStill) return
    if (draftRuns.value[orderId]?.phase == DraftRun.Phase.Waiting) setDraftRun(orderId, null)
    val o = workspace.value.orders[orderId] ?: return
    if (o.status == "draft" && o.draftSource == "WAITING") saveOrder(o.copy(draftSource = "HAND"), bumpRevision = false)
}

/** A failure the queue tries again later: a spent quota or no signal. */
private fun retryable(f: com.midknightltd.hybridkit.core.KitFailure) =
    f.kind == com.midknightltd.hybridkit.core.FailureKind.RATE_LIMITED || f.kind == com.midknightltd.hybridkit.core.FailureKind.OFFLINE

/**
 * "Draft when signal is back" (spec 3.7, web queueDraft): a cloud draft that waits on this device and runs when signal
 * returns. With no standing yes the preview sheet asks first, while the person is here; nothing is queued without Send.
 */
fun Core.queueDraft(orderId: String) {
    env.scope.launch {
        val order = workspace.value.orders[orderId] ?: return@launch
        val job = workspace.value.jobs[order.jobId] ?: return@launch
        val trades = business?.rates?.tradeRates?.filter { it.value > 0 }?.keys?.toList() ?: return@launch
        var words = order.askScrubbed ?: order.ask
        val approved = !consent(Features.SCOPE_DRAFT)
        if (!consent(Features.SCOPE_DRAFT)) {
            val built = buildPrompt("scope_draft", PromptFacts(ask = words, trades = trades))
            val a = askBeforeCloud(Features.SCOPE_DRAFT, built, cloudModels(), order.draftRevision.toLong(), words, deviceReady = false)
            if (a.decision != "send") return@launch
            if (a.words != null && a.words != words) {
                words = scrubbed(a.words, job)
                saveOrder(order.copy(askScrubbed = words), bumpRevision = false)
            }
        }
        val waiting = workspace.value.orders[orderId] ?: return@launch
        saveOrder(waiting.copy(draftSource = "WAITING"), bumpRevision = false)
        val rev = waiting.draftRevision
        queue.enqueue("scope_draft", payload = queued(rev, words), target = orderId, approved = approved)
        setDraftRun(orderId, DraftRun(DraftRun.Phase.Waiting, rev))
        if (online) queue.runDue(true)
    }
}

/** The queue's scope_draft job: sends the words that were agreed and saves the lines, unless the order moved on. */
internal suspend fun Core.sendQueuedDraft(orderId: String, payload: String?): HandlerResult {
    val p = readQueued(payload) ?: return HandlerResult.Fail("bad payload")
    val order = workspace.value.orders[orderId] ?: return HandlerResult.Done("gone")
    if (order.status != "draft" || order.draftRevision != p.revision) {
        endDraftWait(orderId)
        return HandlerResult.Done("stale")
    }
    val trades = business?.rates?.tradeRates?.filter { it.value > 0 }?.keys?.toList() ?: return HandlerResult.Fail("no business")
    val built = buildPrompt("scope_draft", PromptFacts(ask = p.words, trades = trades))
    val span = telemetry.begin("draft")
    recordCloud(Features.SCOPE_DRAFT, built.text)
    return when (val res = router.text(Features.SCOPE_DRAFT, KitPrompt(built.text), force = Side.CLOUD)) {
        is RunResult.Ok -> {
            applyDraftAnswer(orderId, order, res.reply, p.words, trades, span)
            // An answer with no usable line leaves the order as it was: it still stops waiting.
            endDraftWait(orderId)
            HandlerResult.Done("drafted")
        }
        is RunResult.Failed -> {
            val quota = res.failure.kind == com.midknightltd.hybridkit.core.FailureKind.RATE_LIMITED
            span.end("failed", mapOf("lines" to 0, "dropped" to 0, "tool_calls" to 0, "reason" to if (quota) "quota" else "error"))
            if (quota) setQuotaSpent(true)
            if (retryable(res.failure)) HandlerResult.Retry(res.failure) else {
                endDraftWait(orderId)
                setDraftRun(orderId, DraftRun(DraftRun.Phase.Failed, order.draftRevision))
                HandlerResult.Fail(res.failure.kind.word)
            }
        }
    }
}

/** The queue's second_reader job. */
internal suspend fun Core.sendQueuedReader(orderId: String, payload: String?): HandlerResult {
    val p = readQueued(payload) ?: return HandlerResult.Fail("bad payload")
    return sendReader(orderId, p.words, p.revision)
}

/** The queue's clause_cards job. */
internal suspend fun Core.sendQueuedClause(payload: String?): HandlerResult {
    val p = readQueued(payload) ?: return HandlerResult.Fail("bad payload")
    val clause = workspace.value.clause ?: return HandlerResult.Done("gone")
    val built = buildPrompt("clause_cards", PromptFacts(clause = p.words))
    val span = telemetry.begin("clause")
    recordCloud(Features.CLAUSE_CARDS, built.text)
    return when (val res = router.text(Features.CLAUSE_CARDS, KitPrompt(built.text), force = Side.CLOUD)) {
        is RunResult.Ok -> { applyClauseAnswer(clause.text, res.reply, span); HandlerResult.Done("read") }
        is RunResult.Failed -> {
            span.end("failed")
            if (retryable(res.failure)) HandlerResult.Retry(res.failure) else {
                saveClause(clause.copy(status = "failed", updatedAt = now()))
                HandlerResult.Fail(res.failure.kind.word)
            }
        }
    }
}

fun Core.draftNoteIntro(orderId: String) {
    env.scope.launch {
        val order = workspace.value.orders[orderId] ?: return@launch
        if (order.status != "draft" || order.lines.isEmpty() || order.note?.introSource == "TYPED") return@launch
        setIntroTimeout(orderId, false)
        val noteJob = workspace.value.jobs[order.jobId]
        val works = order.lines.map { if (noteJob != null) scrubbed(it.work, noteJob) else scrub(it.work, ScrubContext()) }
        val built = buildPrompt("client_summary", PromptFacts(ask = order.askScrubbed ?: order.ask, works = works))
        val span = telemetry.begin("note")
        val res = router.text(Features.CLIENT_SUMMARY, KitPrompt(built.text))
        val current = workspace.value.orders[orderId]?.takeIf {
            it.status == "draft" && it.draftRevision == order.draftRevision && it.note == order.note
        }
        val checked = (res as? RunResult.Ok)?.let { checkIntro(it.reply.text, works) }
        if (checked?.ok == true) span.end("success", mapOf("source" to "ON_DEVICE"))
        else span.end("failed")
        if (current == null) return@launch
        if (res is RunResult.Failed && res.failure.kind == com.midknightltd.hybridkit.core.FailureKind.TIMEOUT) {
            setIntroTimeout(orderId, true)
        }
        val updatedNote = if (checked?.ok == true && res is RunResult.Ok) {
            NoteRecord(intro = checked.text, introSource = "ON_DEVICE", model = res.reply.deviceModelName, text = "")
        } else NoteRecord(intro = CODE_INTRO, introSource = "APP", text = "")
        saveOrder(current.copy(note = updatedNote), bumpRevision = false)
    }
}

fun Core.runSecondReader(orderId: String, fromTap: Boolean = false) {
    env.scope.launch {
        val order = workspace.value.orders[orderId] ?: return@launch
        if (order.lines.isEmpty()) return@launch
        // V16: never the model that answered the draft. If that is the reader's only model, the reader is unavailable
        // and is never queued.
        if (readerModels().none { it != order.draftModel }) {
            saveOrder(order.copy(secondReader = SecondReaderRecord(status = "unavailable", forRevision = order.draftRevision)), bumpRevision = false)
            return@launch
        }
        val readerJob = workspace.value.jobs[order.jobId]
        var words = order.askScrubbed ?: order.ask
        val approved = !consent(Features.SECOND_READER)
        if (!consent(Features.SECOND_READER)) {
            // With no standing yes the reader is off; a tap on its chip asks with the preview sheet (web queueReader).
            if (!fromTap) {
                saveOrder(order.copy(secondReader = SecondReaderRecord(status = "off", forRevision = order.draftRevision)), bumpRevision = false)
                return@launch
            }
            val a = askBeforeCloud(Features.SECOND_READER, readerRequest(order, words), readerModels(), order.draftRevision.toLong(), words, deviceReady = false)
            if (a.decision != "send") return@launch
            if (a.words != null) words = readerJob?.let { scrubbed(a.words, it) } ?: scrub(a.words, ScrubContext())
        }
        telemetry.log("second_reader_queued")
        if (!online) {
            saveOrder(order.copy(secondReader = SecondReaderRecord(status = "waiting", forRevision = order.draftRevision)), bumpRevision = false)
            queue.enqueue("second_reader", payload = queued(order.draftRevision, words), target = orderId, approved = approved)
            return@launch
        }
        if (sendReader(orderId, words, order.draftRevision) is HandlerResult.Retry) {
            queue.enqueue("second_reader", payload = queued(order.draftRevision, words), target = orderId, approved = approved)
        }
    }
}

internal fun Core.readerRequest(order: OrderRecord, words: String): BuiltPrompt {
    val job = workspace.value.jobs[order.jobId]
    val rows = order.lines.map { PromptLineRow(work = job?.let { j -> scrubbed(it.work, j) } ?: scrub(it.work, ScrubContext()), source = it.source) }
    val prompt = buildPrompt("second_reader", PromptFacts(ask = words, lineRows = rows))
    if (!order.lines.hasBlankQuantity()) return prompt
    val input = "${prompt.input}$NOT_READY_SENTENCE\n"
    return prompt.copy(input = input, text = prompt.instructions + input)
}

/** Sends the second reader for this revision. A 429 or no signal leaves it waiting for a retry. */
internal suspend fun Core.sendReader(orderId: String, words: String, revision: Int): HandlerResult {
    val order = workspace.value.orders[orderId] ?: return HandlerResult.Done("gone")
    if (order.status != "draft" || order.draftRevision != revision || order.lines.isEmpty()) return HandlerResult.Done("stale")
    // V25: A3 reads the accepted draft. An A1 still queued for these very lines will replace them and start its own
    // reader (applyDraftAnswer), so this one ends with no call; its chip is off, so a failed A1 never leaves it waiting.
    val draftQueued = env.jobStore.all().any {
        it.kind == Features.SCOPE_DRAFT && it.target == orderId && readQueued(it.payload)?.revision == revision &&
            (it.status == JobStatus.WAITING || it.status == JobStatus.RUNNING || it.status == JobStatus.WAITING_QUOTA)
    }
    if (draftQueued) {
        saveOrder(order.copy(secondReader = SecondReaderRecord(status = "off", forRevision = order.draftRevision)), bumpRevision = false)
        return HandlerResult.Done("waits for the accepted draft")
    }
    if (readerModels().none { it != order.draftModel }) {
        saveOrder(order.copy(secondReader = SecondReaderRecord(status = "unavailable", forRevision = order.draftRevision)), bumpRevision = false)
        return HandlerResult.Done("unavailable")
    }
    val built = readerRequest(order, words)
    val span = telemetry.begin("second_reader")
    recordCloud(Features.SECOND_READER, built.text)
    val res = router.text(Features.SECOND_READER, KitPrompt(built.text))
    if (res is RunResult.Failed) {
        // The reader's model has its own free daily limit: a 429 leaves only the reader waiting; drafts go on.
        val quota = res.failure.kind == com.midknightltd.hybridkit.core.FailureKind.RATE_LIMITED
        span.end("failed", mapOf("reason" to if (quota) "quota" else "error"))
        setReaderQuotaSpent(quota)
        val again = retryable(res.failure)
        saveOrder(order.copy(secondReader = SecondReaderRecord(status = if (again) "waiting" else "failed", forRevision = order.draftRevision)), bumpRevision = false)
        return if (again) HandlerResult.Retry(res.failure) else HandlerResult.Done("failed")
    }
    res as RunResult.Ok
    setReaderQuotaSpent(false)
    val context = ReaderContext(
        askScrubbed = order.askScrubbed ?: order.ask,
        lines = order.lines.map { ReaderLine(source = it.source, taskItemId = it.taskItemId) },
        book = workspace.value.book.values.map { it.item },
        currency = order.rates.currency,
    )
    val checked = checkSecondReader(res.reply.text, context)
    span.end(
        if (checked.status == "failed") "failed" else "success",
        mapOf(
            "missed" to count(checked.missed.size), "dropped" to count(checked.dropped),
            "model_index" to count(readerModels().indexOf(res.reply.cloudModel).coerceAtLeast(0)),
            "reason" to if (checked.status == "failed") "schema" else "none",
        ),
    )
    val reader = SecondReaderRecord(
        status = checked.status,
        forRevision = order.draftRevision,
        missed = checked.missed.map { MissedRecord(item = it.item, quote = it.quote) }.takeIf { it.isNotEmpty() },
        dropped = checked.dropped.takeIf { it > 0 },
        model = res.reply.cloudModel,
        at = now(),
    )
    saveOrder(order.copy(secondReader = reader), bumpRevision = false)
    return HandlerResult.Done(checked.status)
}

suspend fun Core.readClause(clauseText: String): Boolean {
    val text = clauseText
    clauseOutcome = "declined"
    var sent = scrub(clauseText, ScrubContext())
    var force: Side? = null
    val f = Features.CLAUSE_CARDS
    if (!online && !gate.isReady) {
        // No signal and no device model: the read waits for signal (web readClause), still behind the consent check.
        val approved = !consent(f)
        if (!consent(f)) {
            val a = askBeforeCloud(f, buildPrompt("clause_cards", PromptFacts(clause = sent)), cloudModels(), 0L, sent, deviceReady = false)
            if (a.decision != "send") return false
            if (a.words != null) sent = scrub(a.words, ScrubContext())
        }
        val prior = workspace.value.clause
        saveClause(prior?.copy(text = text, status = "waiting", updatedAt = now()) ?: ClauseRecord(text = text, cards = emptyList(), status = "waiting", updatedAt = now()))
        queue.enqueue("clause_cards", payload = queued(0, sent), approved = approved)
        clauseOutcome = "queued"
        return true
    }
    if (goesToCloud(f, null) && !consent(f)) {
        val a = askBeforeCloud(f, buildPrompt("clause_cards", PromptFacts(clause = sent)), cloudModels(), 0L, sent, deviceReady = gate.isReady)
        when (a.decision) {
            "send" -> { if (a.words != null) sent = scrub(a.words, ScrubContext()); force = Side.CLOUD }
            "device" -> if (gate.isReady) force = Side.DEVICE else return false
            else -> return false
        }
    }
    val built = buildPrompt("clause_cards", PromptFacts(clause = sent))
    val span = telemetry.begin("clause")
    if (goesToCloud(f, force)) recordCloud(f, built.text)
    val res = router.text(Features.CLAUSE_CARDS, KitPrompt(built.text), force = force)
    if (res !is RunResult.Ok) span.end("failed")
    if (res is RunResult.Failed) {
        val quota = res.failure.kind == com.midknightltd.hybridkit.core.FailureKind.RATE_LIMITED
        if (quota) setQuotaSpent(true)
        clauseOutcome = if (quota) "quota" else "failed"
    }
    return if (res is RunResult.Ok) {
        applyClauseAnswer(text, res.reply, span)
        clauseOutcome = if (workspace.value.clause?.status == "failed") "failed" else "read"
        true
    } else {
        false
    }
}

/** Checks clause cards against the person's own words and saves them (the live read and the queued read). */
private fun Core.applyClauseAnswer(text: String, reply: ModelReply<String>, span: Span) {
    val checked = checkClauseCards(reply.text, text)
    span.end(
        if (checked.failed) "failed" else "success",
        mapOf("source" to if (reply.side == Side.DEVICE) "ON_DEVICE" else "IN_CLOUD", "cards" to count(checked.cards.size), "dropped" to count(checked.dropped)),
    )
    val cards = checked.cards.map {
        com.midknightltd.signedfirst.logic.ClauseCard(kind = it.kind, quote = it.quote, days = it.days)
    }
    val record = ClauseRecord(
        text = text,
        cards = cards,
        dropped = checked.dropped.takeIf { it > 0 },
        status = if (checked.failed) "failed" else "read",
        source = if (reply.side == Side.DEVICE) "ON_DEVICE" else "IN_CLOUD",
        model = if (reply.side == Side.DEVICE) reply.deviceModelName else reply.cloudModel,
        readAt = now(),
        updatedAt = now(),
    )
    saveClause(record)
}

private fun List<OrderRecord>.summaryOrders(): List<SummaryOrder> =
    sortedBy { it.number }.map {
        SummaryOrder(
            label = it.displayLabel,
            works = it.lines.joinToString(", ", transform = ::workWithUncountedMaterials),
            totalCents = it.totals.totalCents,
            days = it.daysAdded,
        )
    }

/** Returns a string key if the write could not finish. */
suspend fun Core.runJobSummary(jobId: String): String? {
    val job = workspace.value.jobs[jobId] ?: return "card.failed"
    val signedOrders = workspace.value.ordersOf(job.id).filter { it.status == "signed" }
    if (signedOrders.isEmpty()) return "card.failed"
    // Only the words sent are scrubbed; the summary kept on the phone keeps the real words.
    // Only the works go up, newest 20 first, with no label or number (spec 5.6 Input, web jobSummaryWorks).
    val built = buildPrompt("job_summary", PromptFacts(works = jobSummaryWorks(signedOrders.map {
        SummaryWork(number = it.number, status = it.status, works = scrubbed(it.lines.joinToString(", ") { l -> l.work }, job))
    })))
    val f = Features.JOB_SUMMARY
    var force: Side? = null
    var byApp = false
    if (goesToCloud(f, null) && !consent(f)) {
        val a = askBeforeCloud(f, built, cloudModels(), 0L, built.input, deviceReady = gate.isReady)
        when (a.decision) {
            "send" -> force = Side.CLOUD
            "device" -> if (gate.isReady) force = Side.DEVICE else byApp = true
            "hand" -> byApp = true
            else -> return "card.failed"
        }
    }
    val span = telemetry.begin("job_summary")
    val cloudStart = goesToCloud(f, force)
    val res: RunResult<String>? = if (byApp) null else {
        if (cloudStart) recordCloud(f, built.text)
        router.text(Features.JOB_SUMMARY, KitPrompt(built.text), force = force)
    }
    var intro = CODE_SUMMARY_INTRO
    var source = "APP"
    var model: String? = null
    if (res is RunResult.Ok) {
        val allSigned = workspace.value.ordersOf(jobId).all { it.status == "signed" }
        val signedWorks = signedOrders.flatMap { order -> order.lines.map { it.work } }
        val checked = checkSummaryIntro(res.reply.text, allSigned, signedWorks)
        if (checked.ok) {
            intro = checked.text
            source = if (res.reply.side == Side.DEVICE) "ON_DEVICE" else "IN_CLOUD"
            model = if (res.reply.side == Side.DEVICE) res.reply.deviceModelName else res.reply.cloudModel
        }
    } else if (res is RunResult.Failed && res.failure.kind == com.midknightltd.hybridkit.core.FailureKind.RATE_LIMITED) {
        setQuotaSpent(true)
    }
    span.end("success", mapOf("source" to source))
    val text = buildJobSummary(intro, signedOrders.summaryOrders(), job.currency)
    val rec = JobSummaryRecord(
        text = text,
        source = source,
        model = model,
        at = now(),
    )
    saveJob(job.copy(summary = rec))
    return when {
        res is RunResult.Ok || byApp -> null
        res is RunResult.Failed && res.failure.kind == com.midknightltd.hybridkit.core.FailureKind.TIMEOUT ->
            // Once cloud models were tried the result cannot tell if the final timeout was on the device.
            if (!cloudStart || res.triedModels.isEmpty()) "err.deviceReadTimeout" else "err.readTimeout"
        else -> "card.failed"
    }
}

fun Core.typeJobSummaryIntro(jobId: String, intro: String): Boolean {
    val job = workspace.value.jobs[jobId] ?: return false
    if (!com.midknightltd.signedfirst.logic.introOk(intro.trim())) return false
    val orders = workspace.value.ordersOf(jobId)
    if (!com.midknightltd.signedfirst.logic.summaryClaimsAllowed(intro, orders.all { it.status == "signed" })) return false
    val signedOrders = orders.filter { it.status == "signed" }
    if (signedOrders.isEmpty()) return false
    val text = buildJobSummary(intro, signedOrders.summaryOrders(), job.currency)
    return saveJob(job.copy(summary = JobSummaryRecord(text = text, source = "APP", at = now())))
}

// ---- Exports ----

fun Core.exportOrders(job: JobRecord): List<ExportOrder> =
    workspace.value.ordersOf(job.id).map { o ->
        val whenDate = if (o.status == "signed") o.signature?.signedAtDevice?.take(10) ?: "" else ""
        ExportOrder(
            number = o.number,
            displayLabel = o.displayLabel,
            orderKey = o.orderKey,
            status = o.status,
            currency = o.rates.currency,
            askedOn = o.askedOn,
            signedAt = whenDate,
            work = o.lines.joinToString("; ", transform = ::workWithUncountedMaterials),
            totals = o.totals,
            days = o.daysAdded,
            recordCode = o.signature?.let { recordCode(it.recordHash) } ?: "",
            blankQuantity = o.lines.hasBlankQuantity(),
        )
    }

fun Core.ledgerCsv(job: JobRecord): String =
    LedgerCsv.build(exportOrders(job))

/** A signed or void order's PDF source, read only from its signed core (spec 6.9, V31; X1 runs it on hash.cases e1). */
fun signedPdfSource(core: SignedCore, strokes: List<Stroke>, recordHash: String, signedAtDevice: String, offsetMinutes: Long, kind: PdfKind): PdfSource {
    val at = "Signed ${fmtTime(signedAtDevice, offsetMinutes)}, ${fmtDate(signedAtDevice)} (${fmtOffset(offsetMinutes)})"
    val like = SignedCoreLike(
        displayLabel = core.displayLabel,
        orderKey = core.orderKey,
        businessName = core.businessName,
        jobName = core.jobName,
        clientName = core.clientName,
        siteAddress = core.siteAddress,
        currency = core.currency,
        askedOn = core.askedOn,
        lines = core.lines,
        rates = core.rates,
        totals = core.totals,
        daysAdded = core.daysAdded,
        noteText = core.noteText,
    )
    return PdfSource(kind = kind, core = like, strokes = strokes, signedAtText = at, recordHash = recordHash, signerName = core.signerName, approvalText = core.approvalText)
}

fun Core.pdfSource(o: OrderRecord): PdfSource? {
    val job = workspace.value.jobs[o.jobId] ?: return null
    if ((o.status == "signed" || o.status == "void") && o.signedCoreJson != null && o.signature != null) {
        val core = runCatching { StoreJson.decodeFromString(SignedCore.serializer(), o.signedCoreJson) }.getOrNull()
        if (core != null) {
            val kind = if (o.status == "void") PdfKind.Void(o.voidReason ?: "") else PdfKind.Signed
            return signedPdfSource(core, o.signature.strokes, o.signature.recordHash, o.signature.signedAtDevice, o.signature.signedZoneOffsetMinutes.toLong(), kind)
        }
    }

    val like = SignedCoreLike(
        displayLabel = o.displayLabel,
        orderKey = o.orderKey,
        businessName = business?.businessName ?: "",
        jobName = job.name,
        clientName = job.clientName ?: "",
        siteAddress = job.siteAddress ?: "",
        currency = job.currency,
        askedOn = o.askedOn,
        lines = o.lines,
        rates = o.rates,
        totals = o.totals,
        daysAdded = o.daysAdded,
        noteText = if (o.lines.hasBlankQuantity()) o.withDraftNote().note?.text.orEmpty() else o.note?.text.orEmpty(),
    )

    return when (o.status) {
        "declined" -> {
            val at = o.declinedAtDevice?.let { "${fmtTime(it, isoOffsetMinutes(it))}, ${fmtDate(it)}" } ?: ""
            PdfSource(kind = PdfKind.Refused(at), core = like, strokes = emptyList(), signedAtText = "", recordHash = "")
        }
        else -> PdfSource(kind = PdfKind.Draft, core = like, strokes = emptyList(), signedAtText = "", recordHash = "")
    }
}

/** The zone offset written at the end of a device time ("+05:30", "-04:00"), in minutes (web offsetOf). */
internal fun isoOffsetMinutes(iso: String): Long {
    val m = Regex("""([+-])(\d{2}):(\d{2})$""").find(iso) ?: return 0L
    val v = m.groupValues[2].toLong() * 60 + m.groupValues[3].toLong()
    return if (m.groupValues[1] == "-") -v else v
}

val Core.waitingCount: Int get() = queue.counts.value.pending + workspace.value.unsynced.size

fun Core.openJobs(): List<JobRecord> = workspace.value.openJobs()

fun Core.exportLedgerCsv(): String {
    val allOrders = workspace.value.jobs.values.flatMap { exportOrders(it) }
    return LedgerCsv.build(allOrders)
}

/** Spec 3.8 contract sheet "Change": sets the day the client asked (no future dates) and checks the clause again. */
fun Core.setAskedOn(orderId: String, date: String) {
    val o = workspace.value.orders[orderId] ?: return
    if (o.status != "draft" || date > env.today() || date == o.askedOn) return
    saveOrder(o.copy(askedOn = date), bumpRevision = false)
}

/** Spec 3.8 pencil: the introduction the person typed, marked "Typed by you"; the note's fixed sentences follow it. */
fun Core.setIntro(orderId: String, text: String) {
    val o = workspace.value.orders[orderId] ?: return
    val note = o.note ?: NoteRecord(intro = text, introSource = "TYPED", text = "")
    if (saveOrder(o.copy(note = note.copy(intro = text, introSource = "TYPED", model = null)), bumpRevision = false)) {
        setIntroTimeout(orderId, false)
    }
}

/** Signed records in the local journal that have not reached the account (spec 3.19, R G07). */
val Core.unsyncedSigned: Int
    get() = workspace.value.let { w ->
        w.unsynced.count { k ->
            val p = k.split('/')
            p[0] == "order" && w.orders[if (p.size >= 3) p[2] else p.getOrElse(1) { "" }]?.status == "signed"
        }
    }

/** Spec 3.19 "Sign out" ([removeLocal]: "Remove local copy and sign out", the device copy goes first). */
suspend fun Core.signOut(removeLocal: Boolean) {
    if (removeLocal) eraseLocal()
    env.account.signOut()
}

/** What goes up "Edit words" on a queued draft: the new words wait in the same job. */
suspend fun Core.editQueuedWords(jobId: String, words: String): Boolean {
    val job = env.jobStore.all().firstOrNull { it.id == jobId } ?: return false
    if (job.kind != Features.SCOPE_DRAFT || (job.status != JobStatus.WAITING && job.status != JobStatus.WAITING_QUOTA)) return false
    val q = readQueued(job.payload) ?: return false
    val ws = workspace.value
    val order = ws.orders[job.target] ?: return false
    if (order.status != "draft" || order.draftRevision != q.revision) return false
    val clientJob = ws.jobs[order.jobId] ?: return false
    val edited = scrubbed(words.trim().take(600), clientJob)
    if (edited.isBlank()) return false
    env.jobStore.put(job.copy(payload = queued(q.revision, edited)))
    return true
}

/** The words a queued job will send ("" when it holds none). */
fun queuedWords(payload: String?): String = readQueued(payload)?.words ?: ""

/** V57: the characters of these texts that would not print (control characters, and what Barlow cannot draw). */
fun Core.cantPrint(vararg texts: String): List<String> =
    com.midknightltd.signedfirst.logic.missingGlyphs(fontMap, texts.toList())
