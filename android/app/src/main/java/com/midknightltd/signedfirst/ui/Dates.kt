package com.midknightltd.signedfirst.ui

import com.midknightltd.signedfirst.logic.Currency
import com.midknightltd.signedfirst.logic.fmtDate
import com.midknightltd.signedfirst.logic.fmtDelta
import com.midknightltd.signedfirst.logic.fmtMoney
import com.midknightltd.signedfirst.logic.fmtTime
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val dayFmt = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
private val fullDayFmt = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

object Fmt {
    /** Formats a date string as "Tue 17 Nov". Accepts "2026-11-17" or ISO instant. */
    fun dayText(iso: String, zone: ZoneId = ZoneId.systemDefault()): String =
        runCatching { LocalDate.parse(iso.take(10)).format(dayFmt) }
            .recoverCatching { Instant.parse(iso).atZone(zone).format(dayFmt) }
            .getOrElse { iso }

    /** Formats a date string as "17 Nov 2026". */
    fun dateText(iso: String): String =
        runCatching {
            val d = iso.take(10)
            fmtDate(d)
        }.getOrElse { iso }

    /** Formats an ISO instant with offset into time like "2:20 PM". */
    fun timeText(iso: String, offsetMinutes: Int = 0): String =
        runCatching { fmtTime(iso, offsetMinutes.toLong()) }.getOrElse { iso }

    /** "+1 day", "+3 days", as web's fmtDaysDelta. */
    fun daysDelta(n: Int): String = "+$n ${if (n == 1) "day" else "days"}"

    fun money(cents: Long, currency: Currency): String = fmtMoney(cents, currency)

    fun delta(cents: Long, currency: Currency): String = fmtDelta(cents, currency)

    fun symbol(currency: Currency): String = when (currency) {
        "GBP" -> "£"
        "EUR" -> "€"
        else -> "$"
    }

    /** Parses a decimal money string ("12.50" or "12") to cents (1250L). */
    fun parseCents(s: String): Long? {
        val t = s.trim().replace(',', '.')
        if (!Regex("""^([0-9]{1,8})(?:\.([0-9]{0,2}))?$""").matches(t)) return null
        val parts = t.split('.')
        val whole = parts[0].toLongOrNull() ?: return null
        val frac = if (parts.size > 1) (parts[1] + "00").take(2).toLong() else 0L
        return whole * 100L + frac
    }

    fun centsText(cents: Long): String {
        val whole = cents / 100L
        val frac = "%02d".format(kotlin.math.abs(cents % 100L))
        return "$whole.$frac"
    }

    fun spokenMoney(cents: Long, currency: Currency): String {
        val unit = when (currency) {
            "GBP" -> "pounds"
            "EUR" -> "euros"
            else -> "dollars"
        }
        val a = kotlin.math.abs(cents)
        val verb = when {
            cents > 0L -> "adds"
            cents < 0L -> "reduces"
            else -> "no change,"
        }
        return if (cents == 0L) "no change to the price" else "$verb ${a / 100L} $unit ${a % 100L}"
    }
}
