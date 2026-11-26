package com.midknightltd.signedfirst.logic

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

// Change order pricing and line calculation (spec 6.2).

const val MAX_LINE_MINUTES = 6000L

/** Needs flags set outside pricing; pricing keeps them as they are. */
private val KEPT_NEEDS = setOf("credit")
private val NEED_ORDER = listOf("qty", "hours", "trade", "credit", "confirm")

fun Line.needsQuantity(): Boolean = "qty" in needs

fun List<Line>.hasBlankQuantity(): Boolean = any { it.needsQuantity() }

@Serializable
data class PricedLine(
    val calc: LineCalc,
    val needs: List<String>,
)

@Serializable
data class PricedOrder(
    val lines: List<Line>,
    val totals: Totals,
)

fun ratesFromBusiness(b: JsonObject): Rates {
    val currency = b["currency"]?.jsonPrimitive?.content ?: "CAD"
    val taxLabel = b["taxLabel"]?.jsonPrimitive?.content ?: "Tax"
    val taxBp = b["taxBp"]?.jsonPrimitive?.long ?: 0L
    val markupBp = b["markupBp"]?.jsonPrimitive?.long ?: 0L
    val tradeRates = b["tradeRates"]?.jsonObject?.mapValues { it.value.jsonPrimitive.long } ?: emptyMap()
    return Rates(currency, taxLabel, taxBp, markupBp, tradeRates)
}

fun ratesFromBusiness(
    currency: Currency,
    taxLabel: String,
    taxBp: Long,
    markupBp: Long,
    tradeRates: Map<String, Long>,
): Rates = Rates(currency, taxLabel, taxBp, markupBp, tradeRates)

private fun rank(n: String): Int {
    val i = NEED_ORDER.indexOf(n)
    return if (i == -1) NEED_ORDER.size else i
}

private fun orderNeeds(needs: List<String>): List<String> {
    return needs.distinct().sortedWith { a, b ->
        val diff = rank(a).compareTo(rank(b))
        if (diff != 0) diff else a.compareTo(b)
    }
}

private fun signed(sign: Long, v: Long): Long = if (v == 0L) 0L else sign * v

/**
 * Spec 6.2 step 3: the usual job's own bundled materials for the line, shown as "Other materials supplied by
 * contractor", apart from the named materials (never the line's whole materialsCents, which counts those too).
 */
fun bundledCents(line: Line): Long = roundHalfAway(mul(line.bundledUnitCents, line.qtyMilli), 1000L)

fun materialCents(material: Material): Long? {
    if (material.clientSupplies) return 0L
    val cents = material.unitPriceCents ?: return null
    if (material.priceFrom != "book" && material.priceFrom != "typed") return null
    return roundHalfAway(mul(cents, material.qtyMilli), 1000L)
}

fun priceLine(line: Line, rates: Rates, unconfirmed: Set<String> = emptySet()): PricedLine {
    val needs = line.needs.filter { it in KEPT_NEEDS }.toMutableList()
    if (line.qtyMilli == 0L) needs.add("qty")
    val sign = if (line.credit) -1L else 1L
    val rate = rates.tradeRates[line.trade] ?: 0L

    var labour = 0L
    val minutes = line.minutes
    if (minutes == null || minutes < 0L || minutes > MAX_LINE_MINUTES) {
        needs.add("hours")
        if (rate <= 0L) needs.add("trade")
    } else if (minutes > 0L) {
        if (rate <= 0L) {
            needs.add("trade")
        } else {
            labour = roundHalfAway(mul(minutes, rate), 60L)
        }
    }

    var materials = bundledCents(line)
    line.materials.forEachIndexed { i, m ->
        val cents = materialCents(m)
        if (cents == null) needs.add("price:$i")
        else materials = add(materials, cents)
    }

    val markup = roundHalfAway(mul(materials, rates.markupBp), 10000L)
    val usesUnconfirmed = (line.taskItemId != null && line.taskItemId in unconfirmed) ||
            line.materials.any { !it.clientSupplies && it.itemId != null && it.itemId in unconfirmed }
    if (usesUnconfirmed) needs.add("confirm")

    val lineCentsVal = add(add(labour, materials), markup)
    return PricedLine(
        calc = LineCalc(
            labourCents = signed(sign, labour),
            materialsCents = signed(sign, materials),
            markupCents = signed(sign, markup),
            lineCents = signed(sign, lineCentsVal),
        ),
        needs = orderNeeds(needs),
    )
}

fun priceOrder(
    lines: List<Line>,
    rates: Rates,
    unconfirmed: Set<String> = emptySet(),
    reprice: Boolean = true,
): PricedOrder {
    val out = lines.map { l ->
        if (!reprice && l.calc != null && l.qtyMilli != 0L && !l.needsQuantity()) {
            l.copy(needs = l.needs)
        } else {
            val p = priceLine(l, rates, unconfirmed)
            l.copy(calc = p.calc, needs = p.needs)
        }
    }
    fun pick(k: (LineCalc) -> Long) = sum(out.map { k(it.calc ?: LineCalc()) })
    val subtotalCents = pick { it.lineCents }
    val taxCents = roundHalfAway(mul(subtotalCents, rates.taxBp), 10000L)
    return PricedOrder(
        lines = out,
        totals = Totals(
            complete = out.isNotEmpty() && out.all { it.needs.isEmpty() },
            labourCents = pick { it.labourCents },
            materialsCents = pick { it.materialsCents },
            markupCents = pick { it.markupCents },
            subtotalCents = subtotalCents,
            taxCents = taxCents,
            totalCents = add(subtotalCents, taxCents),
        ),
    )
}
