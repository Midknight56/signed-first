package com.midknightltd.signedfirst.logic

import kotlinx.serialization.Serializable

// The can sign gate, the stroke test, titles, the note and ledger cells (spec 6.7, 6.6, 5.3, 6.9).

@Serializable
data class Stroke(
    val p: List<Long>,
)

val STROKE_CAPS = mapOf(
    "strokes" to 100,
    "pointsPerStroke" to 1000,
    "pointsTotal" to 10000,
    "maxT" to 600000L,
)

fun strokesValid(strokes: List<Stroke>): Boolean {
    if (strokes.isEmpty() || strokes.size > 100) return false
    var lastT = -1L
    var total = 0
    for (s in strokes) {
        val p = s.p
        if (p.size < 3 || p.size % 3 != 0) return false
        val points = p.size / 3
        if (points > 1000) return false
        total += points
        for (i in p.indices step 3) {
            val x = p[i]
            val y = p[i + 1]
            val t = p[i + 2]
            if (x < 0L || x > 1000L || y < 0L || y > 1000L || t < 0L || t > 600000L || t < lastT) return false
            lastT = t
        }
    }
    return total <= 10000
}

fun strokesPass(strokes: List<Stroke>): Boolean {
    if (strokes.isEmpty()) return false
    var n = 0
    var minX = Long.MAX_VALUE
    var maxX = Long.MIN_VALUE
    for (s in strokes) {
        var i = 0
        while (i + 2 < s.p.size) {
            n++
            val x = s.p[i]
            minX = kotlin.math.min(minX, x)
            maxX = kotlin.math.max(maxX, x)
            i += 3
        }
    }
    return n >= 8 && (maxX - minX) >= 100L
}

fun signOn(name: String, declared: Boolean, strokesOk: Boolean): Boolean {
    return name.trim().isNotEmpty() && declared && strokesOk
}

@Serializable
data class TitleFacts(
    val number: Long,
    val orderKey: String,
    val status: String? = null,
    val displayLabel: String? = null,
)

fun draftLabel(number: Long, orderKey: String, clash: Boolean): String {
    return if (clash) "Change order $number (${orderKey.takeLast(6).uppercase()})" else "Change order $number"
}

fun orderTitle(o: TitleFacts, others: List<TitleFacts>): String {
    if (!o.status.isNullOrEmpty() && o.status != "draft" && !o.displayLabel.isNullOrEmpty()) {
        return o.displayLabel
    }
    val clash = others.any { it.number == o.number && it.orderKey != o.orderKey }
    return draftLabel(o.number, o.orderKey, clash)
}

const val CODE_INTRO = "The work below is the agreed change."

const val NOT_READY_SENTENCE = "The price is not ready yet."

fun moneySentence(totalCents: Long, currency: Currency, complete: Boolean = true): String {
    if (!complete) return NOT_READY_SENTENCE
    if (totalCents > 0L) return "This change adds ${fmtMoney(totalCents, currency)} to the price."
    if (totalCents < 0L) return "This change reduces the price by ${fmtMoney(-totalCents, currency)}."
    return "This change does not change the price."
}

private fun supplyText(lines: List<Line>, currency: Currency, showPrices: Boolean): String {
    data class Entry(val name: String, val cents: Long?)
    val labels = listOf("You supply", "We supply", "You no longer supply", "We no longer supply")
    val groups = labels.map { linkedMapOf<String, Entry>() }
    fun include(group: Int, name: String, cents: Long?) {
        val items = groups[group]
        val key = name.lowercase()
        val previous = items[key]
        val total = if (cents == null || (previous != null && previous.cents == null)) null
            else add(previous?.cents ?: 0L, cents)
        items[key] = Entry(previous?.name ?: name, total)
    }
    for (line in lines) {
        val group = if (line.credit) 2 else 0
        for (material in line.materials) {
            val name = material.name.trim().replace(Regex("""[\t-\r\uFEFF\p{Z}]+"""), " ")
            include(group + (if (material.clientSupplies) 0 else 1),
                if (material.clientSupplies) materialName(material.copy(name = name)) else name, materialCents(material))
        }
        if (line.bundledUnitCents > 0L) include(group + 1, "other materials", bundledCents(line))
    }
    return groups.mapIndexedNotNull { i, items ->
        if (items.isEmpty()) return@mapIndexedNotNull null
        val entries = items.values.joinToString("; ") { (name, cents) ->
            if (i % 2 == 0 || !showPrices) name else "$name, ${cents?.let { fmtMoney(it, currency) } ?: "price pending"}"
        }
        "${labels[i]}: $entries."
    }.joinToString(" ")
}

fun buildNote(
    intro: String,
    totalCents: Long,
    days: Long,
    currency: Currency,
    complete: Boolean = true,
    lines: List<Line> = emptyList(),
): String {
    val work = intro.ifBlank { CODE_INTRO }
    val blankQuantity = lines.hasBlankQuantity()
    val price = moneySentence(totalCents, currency, complete && !blankQuantity)
    val timing = "Days added: ${daysPhrase(days)}."
    val supplies = supplyText(lines, currency, !blankQuantity)
    val full = listOf(work, supplies, price, timing).filter { it.isNotEmpty() }.joinToString(" ")
    // The signed work lines still list every item when the note has no room for the list.
    return if (supplies.isNotEmpty() && full.codePointCount(0, full.length) > 400) {
        "$work See the work lines for who supplies each item. $price $timing"
    } else full
}

private val INTRO_BAD = Regex("""[0-9$£€<>*#_`\r\n]|\[phone\]|\[email\]|\[address\]|\p{Cc}""")

fun introOk(text: String): Boolean {
    val t = text.trim()
    val n = t.codePointCount(0, t.length)
    return n in 1..240 && !INTRO_BAD.containsMatchIn(t)
}

private val CSV_SPECIAL = Regex("""[",\r\n]""")

/** RFC 4180 quoting with a guard against formula cells (V56). */
fun csvCell(value: String): String {
    var v = value
    val trimmed = v.trimStart()
    val first = trimmed.firstOrNull()
    if (first == '=' || first == '+' || first == '-' || first == '@') {
        v = "'$v"
    }
    return if (CSV_SPECIAL.containsMatchIn(v)) "\"${v.replace("\"", "\"\"")}\"" else v
}

/** What the "Get it signed" gate reads from an order (spec 6.7; web domain/signing.ts GateFacts). */
data class GateLine(val needs: List<String>, val minutes: Long?)

data class GateFacts(
    val status: String,
    val complete: Boolean,
    val recalcEqual: Boolean,
    val draftRevision: Long,
    val detailsApprovedRevision: Long,
    val hasNote: Boolean,
    val lines: List<GateLine>,
)

/** The first failure: a block.* string key and the line it names (1 based; 0 when it names none). */
data class SignBlock(val key: String, val line: Int = 0)

/**
 * Spec 6.7: "Get it signed" messages, first failure wins, in the spec's order across all lines (hours on any line
 * comes before a trade on an earlier one), the same as web signBlocker. Null when the order may be signed.
 */
fun signBlockFor(o: GateFacts): SignBlock? {
    if (o.lines.isEmpty()) return SignBlock("block.addLine")
    fun find(test: (GateLine) -> Boolean) = o.lines.indexOfFirst(test) + 1
    val quantity = find { "qty" in it.needs }
    if (quantity > 0) return SignBlock("block.qty", quantity)
    val hours = find { "hours" in it.needs && !((it.minutes ?: 0L) > MAX_LINE_MINUTES) }
    if (hours > 0) return SignBlock("block.hours", hours)
    if (find { "hours" in it.needs } > 0) return SignBlock("block.hoursMax")
    val steps: List<Pair<(String) -> Boolean, String>> = listOf(
        { n: String -> n == "trade" } to "block.trade",
        { n: String -> n == "credit" } to "block.credit",
        { n: String -> n.startsWith("price:") } to "block.price",
        { n: String -> n == "confirm" } to "block.confirm",
    )
    for ((test, key) in steps) {
        val i = find { l -> l.needs.any(test) }
        if (i > 0) return SignBlock(key, i)
    }
    if (o.status != "draft" || !o.complete || !o.recalcEqual || o.detailsApprovedRevision != o.draftRevision) return SignBlock("block.details")
    if (!o.hasNote) return SignBlock("block.note")
    return null
}

