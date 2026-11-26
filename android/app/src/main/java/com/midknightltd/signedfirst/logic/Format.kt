package com.midknightltd.signedfirst.logic

import java.time.Instant
import java.time.ZoneOffset
import kotlin.math.abs

// Text formatting for money, deltas, quantities, dates and times (spec 6.6).

val SYMBOL: Map<String, String> = mapOf(
    "CAD" to "$",
    "USD" to "$",
    "AUD" to "$",
    "NZD" to "$",
    "GBP" to "£",
    "EUR" to "€",
)

val UNIT_LABEL: Map<String, String> = mapOf(
    "each" to "",
    "m" to "m",
    "m2" to "m²",
    "hour" to "hour",
    "lot" to "lot",
)

private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

private fun groupThousands(digits: String): String {
    val sb = StringBuilder()
    for (i in digits.indices) {
        if (i > 0 && (digits.length - i) % 3 == 0) sb.append(',')
        sb.append(digits[i])
    }
    return sb.toString()
}

fun fmtMoney(cents: Long, currency: String): String {
    val absCents = abs(cents)
    val whole = absCents / 100L
    val frac = "%02d".format(absCents % 100L)
    val sym = SYMBOL[currency] ?: "$"
    val sign = if (cents < 0L) "-" else ""
    return "$sign$sym${groupThousands(whole.toString())}.$frac"
}

fun fmtDelta(cents: Long, currency: String): String {
    return (if (cents > 0L) "+" else "") + fmtMoney(cents, currency)
}

fun daysPhrase(n: Long): String {
    return "$n ${if (n == 1L) "day" else "days"}"
}

fun fmtDaysDelta(n: Long): String {
    return "+${daysPhrase(n)}"
}

fun fmtHours(minutes: Long): String {
    if (minutes == 0L) return "No labour"
    val h = minutes / 60L
    val m = minutes % 60L
    if (h == 0L) return "$m min"
    return if (m == 0L) "$h h" else "$h h $m min"
}

private fun trimZeros(s: String): String {
    var end = s.length
    while (end > 0 && s[end - 1] == '0') end--
    return s.substring(0, end)
}

fun milliText(qtyMilli: Long): String {
    val whole = qtyMilli / 1000L
    val frac = trimZeros("%03d".format(qtyMilli % 1000L))
    return if (frac.isNotEmpty()) "$whole.$frac" else whole.toString()
}

fun fmtQty(qtyMilli: Long, unit: String): String {
    if (qtyMilli == 0L) return ""
    val n = milliText(qtyMilli)
    val label = UNIT_LABEL[unit] ?: unit
    return if (label.isNotEmpty()) "$n $label" else n
}

fun materialName(m: Material): String =
    if (m.clientSupplies && m.qtyMilli == 0L) m.name else "${m.name} x ${fmtQty(m.qtyMilli, m.unit)}"

/** Add client materials whose counts are unstated to a work list. */
fun workWithUncountedMaterials(line: Line): String =
    (listOf(line.work) + line.materials.filter { it.clientSupplies && it.qtyMilli == 0L }.map { it.name }).joinToString(", ")

fun fmtPercent(bp: Long): String {
    val whole = bp / 100L
    val frac = trimZeros("%02d".format(bp % 100L))
    return "${if (frac.isNotEmpty()) "$whole.$frac" else "$whole"}%"
}

fun recordCode(hash: String): String {
    val h = hash.take(8).uppercase()
    return "${h.take(4)} ${h.substring(4, 8)}"
}

/** 12 hour time with AM and PM, read from an ISO time at the given offset. */
fun fmtTime(iso: String, offsetMinutes: Long): String {
    val instant = Instant.parse(iso)
    val localInstant = Instant.ofEpochMilli(instant.toEpochMilli() + offsetMinutes * 60_000L)
    val zdt = localInstant.atZone(ZoneOffset.UTC)
    val h24 = zdt.hour
    val m = "%02d".format(zdt.minute)
    val h12 = if (h24 % 12 == 0) 12 else h24 % 12
    val amPm = if (h24 < 12) "AM" else "PM"
    return "$h12:$m $amPm"
}

fun fmtDate(date: String): String {
    val parts = date.take(10).split("-")
    val y = parts[0].toInt()
    val mo = parts.getOrNull(1)?.toIntOrNull() ?: 1
    val d = parts.getOrNull(2)?.toIntOrNull() ?: 1
    return "$d ${MONTHS[mo - 1]} $y"
}

fun fmtOffset(offsetMinutes: Long): String {
    val sign = if (offsetMinutes < 0) "-" else "+"
    val a = abs(offsetMinutes)
    val h = "%02d".format(a / 60)
    val m = "%02d".format(a % 60)
    return "UTC $sign$h:$m"
}
