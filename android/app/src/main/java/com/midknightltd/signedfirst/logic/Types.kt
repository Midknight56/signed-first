package com.midknightltd.signedfirst.logic

import kotlinx.serialization.Serializable

// Domain types and constants (spec 6).

typealias Currency = String
typealias Unit = String
typealias Trade = String

val TRADES: List<Trade> = listOf("carpentry", "electrical", "plumbing", "drywall", "flooring", "demolition", "hvac", "exterior")
val CURRENCIES: List<Currency> = listOf("CAD", "USD", "GBP", "AUD", "NZD", "EUR")

@Serializable
data class Rates(
    val currency: Currency = "CAD",
    val taxLabel: String = "Tax",
    val taxBp: Long = 0L,
    val markupBp: Long = 0L,
    val tradeRates: Map<String, Long> = emptyMap(),
)

@Serializable
data class Material(
    val name: String = "",
    // Zero means the count is unknown and is only valid for client supplies.
    val qtyMilli: Long = 0L,
    val unit: Unit = "each",
    val clientSupplies: Boolean = false,
    val itemId: String? = null,
    val unitPriceCents: Long? = null,
    val priceFrom: String = "none",
)

@Serializable
data class LineCalc(
    val labourCents: Long = 0L,
    val materialsCents: Long = 0L,
    val markupCents: Long = 0L,
    val lineCents: Long = 0L,
)

@Serializable
data class Line(
    val id: String = "",
    val work: String = "",
    val source: String = "",
    val trade: Trade = "",
    val qtyMilli: Long = 0L,
    val unit: Unit = "each",
    val credit: Boolean = false,
    val taskItemId: String? = null,
    val minutes: Long? = null,
    val minutesFrom: String? = null,
    val bundledUnitCents: Long = 0L,
    val materials: List<Material> = emptyList(),
    val calc: LineCalc? = null,
    val needs: List<String> = emptyList(),
)

@Serializable
data class Totals(
    val complete: Boolean = false,
    val labourCents: Long = 0L,
    val materialsCents: Long = 0L,
    val markupCents: Long = 0L,
    val subtotalCents: Long = 0L,
    val taxCents: Long = 0L,
    val totalCents: Long = 0L,
)

@Serializable
data class PriceItem(
    val id: String = "",
    val kind: String = "",
    val name: String = "",
    val aliases: List<String> = emptyList(),
    val trade: Trade? = null,
    val unit: Unit = "each",
    val minutesPerUnit: Long? = null,
    val unitPriceCents: Long = 0L,
    val currency: Currency? = null,
    val clientCanSupply: Boolean? = null,
    val confirmed: Boolean? = null,
)
