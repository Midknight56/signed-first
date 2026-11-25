package com.midknightltd.signedfirst.logic

import com.midknightltd.hybridkit.text.plainAnswer
import com.midknightltd.hybridkit.guard.SchemaGuard
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

// Plain code checks on every model answer (spec 5.1 to 5.6). The model never sets a price.

const val MAX_LINES_KEPT = 6
const val MAX_DAYS = 60L
const val CODE_SUMMARY_INTRO = "These are the signed changes on this job."
const val SUMMARY_MAX = 900
private const val SUMMARY_TAIL = "See the ledger export for every change."

private val guard get() = schemaGuard()

private val hoursWordsJson by lazy { Shared.json("rules/hours-words.json") }
private val numberWordsMap by lazy {
    hoursWordsJson.getValue("numberWords").jsonObject.mapValues { it.value.jsonPrimitive.longOrNull ?: 0L }
}
private val DAY_STATEMENT by lazy {
    val nwKeys = numberWordsMap.keys.sortedByDescending { it.length }.joinToString("|")
    Regex(
        """(?<![\p{L}\p{N}])(?:(\d{1,2})|($nwKeys|a|an))\s+(?:more\s+|extra\s+)?days?(?![\p{L}\p{N}])""",
        RegexOption.IGNORE_CASE
    )
}

private val BARE_PUNCT = charArrayOf('.', ',', ';', ':', '!', '?', '\'', '"', ' ')
private val PHONE_PATTERN = Regex("""^[0-9+() .-]{7,20}$""")
private val EMAIL_PATTERN = Regex("""^[^@\s]+@[^@\s]+\.[^@\s]{2,}$""")
private val SUMMARY_BAD = Regex("""[0-9$£€<>*#_`\r\n]|\[(phone|email|address)\]""")

data class ScopeContext(
    val askScrubbed: String,
    val tradesWithRate: List<Trade>,
    val book: List<PriceItem>,
    val currency: Currency = "CAD",
)

@Serializable
data class LeftOut(
    val work: String,
    val why: String, // "time", "repeat", "supplies"
    val line: Int? = null,
)

data class ScopeResult(
    val failed: Boolean,
    val lines: List<Line>,
    val dropped: Int,
    val droppedLines: List<String>,
    val leftOut: List<LeftOut> = emptyList(),
    val daysAdded: Long,
)

data class ReaderLine(
    val source: String,
    val taskItemId: String? = null,
)

data class ReaderContext(
    val askScrubbed: String,
    val lines: List<ReaderLine>,
    val book: List<PriceItem>,
    val currency: Currency = "CAD",
)

@Serializable
data class MissedItem(
    val item: String,
    val quote: String,
)

data class ReaderResult(
    val failed: Boolean,
    val status: String,
    val missed: List<MissedItem>,
    val dropped: Int,
)

@Serializable
data class ClauseCardOut(
    val kind: String,
    val quote: String,
    val days: Long? = null,
)

data class ClauseCardsResult(
    val failed: Boolean,
    val cards: List<ClauseCardOut>,
    val dropped: Int,
)

@Serializable
data class ClientFields(
    val name: String = "",
    val siteAddress: String = "",
    val phone: String = "",
    val email: String = "",
)

data class ClientFieldsResult(
    val fields: ClientFields,
    val dropped: Int,
    val nothingFilled: Boolean,
)

data class IntroCheckResult(
    val ok: Boolean,
    val text: String,
)

data class SummaryOrder(
    val label: String,
    val works: String,
    val totalCents: Long,
    val days: Long,
)

private fun stripFences(s: String): String =
    s.trim()
        .replace(Regex("""^```(?:json)?\s*""", RegexOption.IGNORE_CASE), "")
        .replace(Regex("""\s*```$"""), "")

private fun parseJson(raw: String): JsonElement? = runCatching {
    Json.parseToJsonElement(stripFences(raw))
}.getOrNull()

private fun quoteOk(hay: String, q: String): Boolean =
    normQuote(q).length >= 3 && quotePasses(hay, q)

private fun bare(s: String): String = normQuote(s).trimStart(*BARE_PUNCT).trimEnd(*BARE_PUNCT)

fun daysInAsk(ask: String): Long {
    val seen = mutableSetOf<Int>()
    var total = 0L
    for (m in DAY_STATEMENT.findAll(ask)) {
        if (!seen.add(m.range.first)) continue
        val g1 = m.groups[1]?.value
        val g2 = m.groups[2]?.value
        val n = if (g1 != null) {
            g1.toLong()
        } else {
            val key = g2?.lowercase() ?: ""
            numberWordsMap[key] ?: 1L
        }
        total += n
    }
    return minOf(MAX_DAYS, total)
}

/** A model's words as plain text (kit plainAnswer), never empty because only marks were left. */
private fun plain(s: String): String = plainAnswer(s).trim().ifEmpty { s }

private fun buildMaterial(m: JsonObject, book: List<PriceItem>, currency: Currency): Material? {
    val name = plain(m["name"]?.jsonPrimitive?.content ?: "")
    val qtyStr = m["qty"]?.jsonPrimitive?.content ?: return null
    val qtyMilli = parseQtyMilli(qtyStr) ?: return null
    val unit = m["unit"]?.jsonPrimitive?.content ?: "each"
    val clientSupplies = m["clientSupplies"]?.jsonPrimitive?.booleanOrNull ?: false
    val hit = matchItem(name, book, MatchQuery(kind = "material", unit = unit, currency = currency)).item
    var itemId: String? = null
    var unitPriceCents: Long? = null
    var priceFrom = "none"
    if (hit != null) {
        itemId = hit.id
    }
    if (clientSupplies) {
        priceFrom = "client"
    } else if (hit != null) {
        priceFrom = "book"
        unitPriceCents = hit.unitPriceCents
    }
    return Material(
        name = name,
        qtyMilli = qtyMilli,
        unit = unit,
        clientSupplies = clientSupplies,
        itemId = itemId,
        unitPriceCents = unitPriceCents,
        priceFrom = priceFrom,
    )
}

private val TIME_WORDS by lazy {
    Shared.json("rules/time-only.json")["timeWords"]?.jsonArray?.map { it.jsonPrimitive.content }?.toSet() ?: emptySet()
}
private val TIME_FILLER by lazy {
    val filler = Shared.json("rules/time-only.json")["fillerWords"]?.jsonArray?.map { it.jsonPrimitive.content } ?: emptyList()
    val numbers = Shared.json("rules/hours-words.json")["numberWords"]?.jsonObject?.keys ?: emptySet()
    val stop = kotlinx.serialization.json.Json.parseToJsonElement(Shared.text("rules/stopwords.json")).jsonArray.map { it.jsonPrimitive.content }
    (filler + numbers + stop).toSet()
}

fun isTimeOnly(work: String): Boolean {
    val toks = work.lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
    if (!toks.any { it in TIME_WORDS }) return false
    return toks.all { it in TIME_WORDS || it in TIME_FILLER || it.all { c -> c.isDigit() } }
}

private val CLIENT_WORDS by lazy {
    Shared.json("rules/supplies-only.json")["clientWords"]?.jsonArray?.map { it.jsonPrimitive.content }?.toSet() ?: emptySet()
}
private val SUPPLY_WORDS by lazy {
    Shared.json("rules/supplies-only.json")["supplyWords"]?.jsonArray?.map { it.jsonPrimitive.content }?.toSet() ?: emptySet()
}
private fun splitTokens(s: String): List<String> = s.lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
private fun stem(t: String): String = if (t.length > 3 && t.endsWith("s") && !t.endsWith("ss")) t.dropLast(1) else t

private fun thingWords(source: String): Set<String> {
    return splitTokens(source)
        .filter { it !in TIME_FILLER && !it.all { c -> c.isDigit() } && it !in CLIENT_WORDS && it !in SUPPLY_WORDS }
        .map { stem(it) }
        .toSet()
}

fun isSuppliesStatement(source: String): Boolean {
    // Every part of the source (split at , ; .) must be one: a source that also names other work stays (G18c).
    val parts = source.split(Regex("[,;.]")).map { splitTokens(it) }.filter { it.isNotEmpty() }
    return parts.isNotEmpty() && parts.all { t -> t.any { it in CLIENT_WORDS } && t.any { it in SUPPLY_WORDS } }
}

fun checkScopeDraft(raw: String, ctx: ScopeContext): ScopeResult {
    val fail = ScopeResult(failed = true, lines = emptyList(), dropped = 0, droppedLines = emptyList(), leftOut = emptyList(), daysAdded = 0L)
    val parsed = parseJson(raw) as? JsonObject ?: return fail
    val rawLines = parsed["lines"] as? JsonArray ?: return fail

    val cleanedLines = JsonArray(rawLines.map { l ->
        if (l is JsonObject) {
            JsonObject(l.filterKeys { it != "hours" && it != "days" })
        } else {
            l
        }
    })
    val cleaned = JsonObject(mapOf("lines" to cleanedLines))
    // An answer that breaks the full schema is refused as a whole; no rows are kept from it.
    // Only then do the content checks drop rows, and each drop is shown.
    if (!guard.check("scope-draft.schema.json", cleaned).ok) return fail

    var dropped = 0
    val droppedLines = mutableListOf<String>()
    data class LeftItem(val work: String, val why: String, val line: Int? = null, val at: Int)
    val left = mutableListOf<LeftItem>()
    val atIndices = mutableListOf<Int>()
    val seen = mutableSetOf<String>()
    val lines = mutableListOf<Line>()

    for ((index, itemElem) in cleanedLines.withIndex()) {
        val item = itemElem as? JsonObject ?: continue
        // The model's own words come in as plain text (a phone model writes markdown); the client's quoted words stay.
        val work = plain(item["work"]?.jsonPrimitive?.content ?: "")
        val source = item["source"]?.jsonPrimitive?.content ?: ""
        val trade = item["trade"]?.jsonPrimitive?.content ?: ""
        val unit = item["unit"]?.jsonPrimitive?.content ?: "each"
        val credit = item["credit"]?.jsonPrimitive?.booleanOrNull ?: false
        val qtyStr = item["qty"]?.jsonPrimitive?.content

        if (!quoteOk(ctx.askScrubbed, source)) {
            dropped++
            droppedLines.add(work)
            continue
        }
        if (isTimeOnly(work)) {
            dropped++
            if (left.none { it.work == work }) left.add(LeftItem(work, "time", null, index))
            continue
        }
        val key = "${normQuote(source)}|${normQuote(work)}"
        if (!seen.add(key)) continue
        if (lines.size >= MAX_LINES_KEPT) {
            dropped++
            continue
        }
        val qtyMilli = if (qtyStr != null) parseQtyMilli(qtyStr) else null
        val matArray = item["materials"] as? JsonArray ?: JsonArray(emptyList())
        val materials = matArray.map { buildMaterial(it as JsonObject, ctx.book, ctx.currency) }
        if (qtyMilli == null || materials.any { it == null }) {
            dropped++
            droppedLines.add(work)
            continue
        }

        var lineCredit = credit
        val lineNeeds = mutableListOf<String>()
        if (credit && !hasCreditPhrase(source)) {
            lineCredit = false
            lineNeeds.add("credit")
        }

        var taskItemId: String? = null
        var bundledUnitCents = 0L
        val task = matchItem(work, ctx.book, MatchQuery(kind = "task", trade = trade, unit = unit, currency = ctx.currency)).item
        if (task != null) {
            taskItemId = task.id
            bundledUnitCents = task.unitPriceCents
        }

        var minutes: Long? = null
        var minutesFrom: String? = null
        val stated = statedMinutes(source, qtyMilli)
        if (stated.kind == "stated") {
            minutes = stated.minutes
            minutesFrom = "stated"
        } else if (stated.kind == "none" && task?.minutesPerUnit != null) {
            minutes = roundHalfAway(mul(task.minutesPerUnit, qtyMilli), 1000L)
            minutesFrom = "book"
        }

        lines.add(
            Line(
                id = "l${lines.size + 1}",
                work = work,
                source = source,
                trade = trade,
                qtyMilli = qtyMilli,
                unit = unit,
                credit = lineCredit,
                taskItemId = taskItemId,
                minutes = minutes,
                minutesFrom = minutesFrom,
                bundledUnitCents = bundledUnitCents,
                materials = materials.filterNotNull(),
                needs = lineNeeds,
            )
        )
        atIndices.add(index)
    }

    val gone = mutableSetOf<Int>()
    val repeatOf = mutableMapOf<Int, Int>()
    lines.forEachIndexed { i, l ->
        val words = thingWords(l.source)
        val holder = if (words.isEmpty()) -1 else lines.indexOfFirst { o ->
            val j = lines.indexOf(o)
            j != i && j !in gone && o.materials.isNotEmpty() &&
                words.all { w -> o.materials.any { m -> thingWords(m.name).contains(w) } }
        }
        if (holder >= 0) {
            gone.add(i)
            repeatOf[i] = holder
        } else if (isSuppliesStatement(l.source)) {
            gone.add(i)
        }
    }
    val kept = lines.filterIndexed { i, _ -> i !in gone }
    for (i in gone) {
        dropped++
        val holder = repeatOf[i]
        val leftItem = if (holder == null) {
            LeftItem(lines[i].work, "supplies", null, atIndices[i])
        } else {
            LeftItem(lines[i].work, "repeat", kept.indexOf(lines[holder]) + 1, atIndices[i])
        }
        left.add(leftItem)
    }
    val leftOut = left.sortedBy { it.at }.map { LeftOut(it.work, it.why, it.line) }
    val finalLines = kept.mapIndexed { i, l -> l.copy(id = "l${i + 1}") }

    return ScopeResult(
        failed = false,
        lines = finalLines,
        dropped = dropped,
        droppedLines = droppedLines,
        leftOut = leftOut,
        daysAdded = daysInAsk(ctx.askScrubbed),
    )
}

fun checkSecondReader(raw: String, ctx: ReaderContext): ReaderResult {
    val fail = ReaderResult(failed = true, status = "missed", missed = emptyList(), dropped = 0)
    val parsed = parseJson(raw) as? JsonObject ?: return fail
    if (parsed["missed"] !is JsonArray) return fail

    if (!guard.check("second-reader.schema.json", parsed).ok) return fail
    var dropped = 0

    val sources = ctx.lines.map { bare(it.source) }.toSet()
    val used = ctx.lines.mapNotNull { it.taskItemId }.toSet()
    val missed = mutableListOf<MissedItem>()

    for (itemElem in (parsed["missed"] as JsonArray)) {
        val itemObj = itemElem as? JsonObject ?: continue
        val itemStr = plain(itemObj["item"]?.jsonPrimitive?.content ?: "")
        val quoteStr = itemObj["quote"]?.jsonPrimitive?.content ?: ""

        if (!quoteOk(ctx.askScrubbed, quoteStr)) {
            dropped++
            continue
        }
        if (sources.contains(bare(quoteStr))) continue

        val named = matchItem(itemStr, ctx.book, MatchQuery(kind = "task", currency = ctx.currency, lookup = true)).item
        if (named != null && used.contains(named.id)) continue

        if (missed.size < 5) {
            missed.add(MissedItem(item = itemStr, quote = quoteStr))
        }
    }

    val status = if (missed.isNotEmpty() || dropped > 0) "missed" else "agrees"
    return ReaderResult(failed = false, status = status, missed = missed, dropped = dropped)
}

private fun numberInQuote(quote: String, n: Long): Boolean {
    val digitRegex = Regex("""(?<![\p{N}])$n(?![\p{N}])""")
    if (digitRegex.containsMatchIn(quote)) return true
    val word = numberWordsMap.entries.find { it.value == n }?.key
    return if (word != null) {
        val wordRegex = Regex("""(?<![\p{L}])$word(?![\p{L}])""", RegexOption.IGNORE_CASE)
        wordRegex.containsMatchIn(quote)
    } else {
        false
    }
}

fun checkClauseCards(raw: String, clause: String): ClauseCardsResult {
    val fail = ClauseCardsResult(failed = true, cards = emptyList(), dropped = 0)
    val parsed = parseJson(raw) as? JsonObject ?: return fail
    if (parsed["cards"] !is JsonArray) return fail

    if (!guard.check("clause-cards.schema.json", parsed).ok) return fail
    var dropped = 0

    val kinds = mutableSetOf<String>()
    val cards = mutableListOf<ClauseCardOut>()

    for (itemElem in (parsed["cards"] as JsonArray)) {
        val itemObj = itemElem as? JsonObject ?: continue
        val kind = itemObj["kind"]?.jsonPrimitive?.content ?: ""
        val quote = itemObj["quote"]?.jsonPrimitive?.content ?: ""
        val days = itemObj["days"]?.jsonPrimitive?.longOrNull

        val daysOk = if (kind == "notice_within_days") {
            days != null && numberInQuote(quote, days)
        } else {
            days == null
        }
        val dup = kind != "other" && kinds.contains(kind)

        if (!quoteOk(clause, quote) || !daysOk || dup || cards.size >= 8) {
            dropped++
            continue
        }

        kinds.add(kind)
        cards.add(ClauseCardOut(kind = kind, quote = quote, days = days))
    }

    return ClauseCardsResult(failed = false, cards = cards, dropped = dropped)
}

fun checkClientFields(raw: String, line: String): ClientFieldsResult {
    val empty = ClientFields()
    val parsed = parseJson(raw) as? JsonObject ?: return ClientFieldsResult(fields = empty, dropped = 0, nothingFilled = true)
    if (!guard.check("client-fields.schema.json", parsed).ok) {
        return ClientFieldsResult(fields = empty, dropped = 0, nothingFilled = true)
    }

    var name = parsed["name"]?.jsonPrimitive?.content?.trim() ?: ""
    var siteAddress = parsed["siteAddress"]?.jsonPrimitive?.content?.trim() ?: ""
    var phone = parsed["phone"]?.jsonPrimitive?.content?.trim() ?: ""
    var email = parsed["email"]?.jsonPrimitive?.content?.trim() ?: ""

    val hay = normQuote(line)
    var dropped = 0

    if (name.isNotEmpty()) {
        if (!hay.contains(normQuote(name))) {
            name = ""
            dropped++
        }
    }

    if (siteAddress.isNotEmpty()) {
        if (!hay.contains(normQuote(siteAddress))) {
            siteAddress = ""
            dropped++
        }
    }

    if (phone.isNotEmpty()) {
        val found = hay.contains(normQuote(phone))
        val shape = PHONE_PATTERN.matches(phone)
        if (!found || !shape) {
            phone = ""
            dropped++
        }
    }

    if (email.isNotEmpty()) {
        val found = hay.contains(normQuote(email))
        val shape = EMAIL_PATTERN.matches(email)
        if (!found || !shape) {
            email = ""
            dropped++
        }
    }

    val nothingFilled = name.isEmpty() && siteAddress.isEmpty() && phone.isEmpty() && email.isEmpty()
    val fields = ClientFields(name = name, siteAddress = siteAddress, phone = phone, email = email)
    return ClientFieldsResult(fields = fields, dropped = dropped, nothingFilled = nothingFilled)
}

fun checkIntro(raw: String): IntroCheckResult {
    val text = plain(raw.trim())
    return IntroCheckResult(ok = introOk(text), text = text)
}

fun checkSummaryIntro(raw: String): IntroCheckResult {
    val text = raw.trim()
    val n = text.codePointCount(0, text.length)
    val ok = n in 1..400 && introOk(text.take(240)) && !SUMMARY_BAD.containsMatchIn(text)
    return IntroCheckResult(ok = ok, text = text)
}

fun buildJobSummary(intro: String, orders: List<SummaryOrder>, currency: Currency): String {
    val total = sum(orders.map { it.totalCents })
    val days = sum(orders.map { it.days })
    val n = orders.size
    val verb = if (n == 1) "signed change" else "signed changes"
    val money = if (total < 0L) {
        "${if (n == 1) "reduces" else "reduce"} the price by ${fmtMoney(-total, currency)}"
    } else {
        "${if (n == 1) "adds" else "add"} ${fmtMoney(total, currency)} to the price"
    }
    var out = "${intro.trim()} $n $verb $money and ${daysPhrase(days)} to the job."

    fun len(s: String) = s.codePointCount(0, s.length)

    for (i in orders.indices) {
        val o = orders[i]
        val row = " ${o.label}: ${o.works}, ${fmtDelta(o.totalCents, currency)}."
        val last = i == orders.size - 1
        val room = SUMMARY_MAX - (if (last) 0 else SUMMARY_TAIL.length + 1)
        if (len(out + row) > room) {
            return "$out $SUMMARY_TAIL"
        }
        out += row
    }
    return out
}
