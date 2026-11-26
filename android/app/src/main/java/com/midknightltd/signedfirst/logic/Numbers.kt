package com.midknightltd.signedfirst.logic

import kotlin.math.abs

// Whole number arithmetic for money, minutes and thousandths (spec 6.1).

const val MAX_SAFE_INTEGER = 9_007_199_254_740_991L
const val MIN_SAFE_INTEGER = -9_007_199_254_740_991L

private fun assertSafe(n: Long, what: String): Long {
    if (n < MIN_SAFE_INTEGER || n > MAX_SAFE_INTEGER) {
        throw IllegalArgumentException("$what is not a safe whole number: $n")
    }
    return n
}

fun mul(a: Long, b: Long): Long {
    assertSafe(a, "factor")
    assertSafe(b, "factor")
    val product = try {
        Math.multiplyExact(a, b)
    } catch (e: ArithmeticException) {
        throw IllegalArgumentException("product is not a safe whole number: overflow", e)
    }
    return assertSafe(product, "product")
}

fun add(a: Long, b: Long): Long {
    assertSafe(a, "term")
    assertSafe(b, "term")
    val sumVal = try {
        Math.addExact(a, b)
    } catch (e: ArithmeticException) {
        throw IllegalArgumentException("sum is not a safe whole number: overflow", e)
    }
    return assertSafe(sumVal, "sum")
}

fun sum(values: List<Long>): Long {
    return values.fold(0L) { s, v -> add(s, v) }
}

/** n / d rounded to the nearest whole number, halves away from zero. */
fun roundHalfAway(n: Long, d: Long): Long {
    assertSafe(n, "numerator")
    assertSafe(d, "divisor")
    if (d <= 0L) throw IllegalArgumentException("divisor must be above 0")
    val absN = abs(n)
    val out = add(mul(2L, absN), d) / mul(2L, d)
    return if (n < 0L && out != 0L) -out else out
}

private val QTY_REGEX = Regex("""^(\d{1,7})(?:\.(\d{1,3}))?$""")

private fun numberToPlain(n: Double): String? {
    if (!n.isFinite() || n <= 0.0) return null
    val s = n.toString()
    return if (s.contains('e', ignoreCase = true)) null else s
}

fun parseQtyMilli(v: String): Long? {
    val s = v.trim()
    val m = QTY_REGEX.matchEntire(s) ?: return null
    val whole = m.groupValues[1].toLongOrNull() ?: return null
    val fracPart = m.groups[2]?.value ?: ""
    val frac = (fracPart + "000").take(3).toLongOrNull() ?: return null
    val out = whole * 1000L + frac
    return if (out > 0L && out <= MAX_SAFE_INTEGER) out else null
}

fun parseMaterialQtyMilli(v: String, clientSupplies: Boolean): Long? =
    if (clientSupplies && v.isBlank()) 0L else parseQtyMilli(v)

fun parseQtyMilli(v: Double): Long? {
    val s = numberToPlain(v) ?: return null
    return parseQtyMilli(s)
}

fun parseQtyMilli(v: Any?): Long? {
    return when (v) {
        is String -> parseQtyMilli(v)
        is Double -> parseQtyMilli(v)
        is Float -> parseQtyMilli(v.toDouble())
        is Number -> {
            val d = v.toDouble()
            if (d == v.toLong().toDouble()) {
                parseQtyMilli(v.toLong().toString())
            } else {
                parseQtyMilli(d)
            }
        }
        else -> null
    }
}
