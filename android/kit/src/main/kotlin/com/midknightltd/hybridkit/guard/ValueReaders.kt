package com.midknightltd.hybridkit.guard

import java.time.DateTimeException
import java.time.LocalDate
import java.util.Locale

object ValueReaders {
    private val whitespace = Regex("[\\t\\n\\u000B\\f\\r \\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF]+")
    private val decimal = Regex("""([+-]?)(\${'$'}?)([+-]?)((?:[0-9]{1,3}(?:,[0-9]{3})+|[0-9]+)(?:\.[0-9]+)?)(?![0-9.,])(.*)""")
    private val signStarts = "+-−–—"

    /** Read a decimal with optional thousands separators and one allowed unit. */
    fun number(text: String, allowedUnits: List<String>): Double? {
        val match = decimal.matchEntire(spaces(text)) ?: return null
        val (firstSign, currency, secondSign, digits, suffix) = match.destructured
        val unit = suffix.trim(' ')
        if ((secondSign.isNotEmpty() && (currency.isEmpty() || firstSign.isNotEmpty())) ||
            (currency.isNotEmpty() && unit.isNotEmpty())) return null
        if (unit.firstOrNull()?.let { it in signStarts } == true) return null
        val writtenUnit = currency.ifEmpty { unit }
        if (writtenUnit.isNotEmpty() && allowedUnits.none { it.lowercase(Locale.ROOT) == writtenUnit.lowercase(Locale.ROOT) }) return null
        val value = firstSign.ifEmpty { secondSign } + digits.replace(",", "")
        return value.toDoubleOrNull()?.takeIf { it.isFinite() }
    }

    private val monthWords = listOf(
        "jan(?:uary)?", "feb(?:ruary)?", "mar(?:ch)?", "apr(?:il)?", "may", "jun(?:e)?",
        "jul(?:y)?", "aug(?:ust)?", "sep(?:t(?:ember)?)?", "oct(?:ober)?", "nov(?:ember)?", "dec(?:ember)?",
    )
    private val monthWord = monthWords.joinToString("|", "(?:", ")")
    private val iso = "[0-9]{4}-[0-9]{2}-[0-9]{2}"
    private val monthFirst = """($monthWord)\.? ([0-9]{1,2}),? ([0-9]{4})"""
    private val dayFirst = """([0-9]{1,2}) ($monthWord)\.?,? ([0-9]{4})"""
    private val yearLast = """([0-9]{1,2})([/.-])([0-9]{1,2})\2([0-9]{4})"""
    private val yearFirst = """([0-9]{4})([/.-])([0-9]{1,2})\2([0-9]{1,2})"""
    private val dateSource = listOf(iso, monthFirst, dayFirst, yearLast, yearFirst).map { pattern ->
        Regex("(?<![A-Za-z0-9])(?:$pattern)(?![A-Za-z0-9])")
    }
    private val isoDate = Regex(iso)
    private val monthFirstDate = Regex(monthFirst)
    private val dayFirstDate = Regex(dayFirst)
    private val yearLastDate = Regex(yearLast)
    private val yearFirstDate = Regex(yearFirst)
    private val monthNames = monthWords.map { Regex(it) }

    private fun spaces(text: String): String = text.replace(whitespace, " ").trim(' ')

    private fun ymd(year: String, month: Int, day: String): String? {
        val y = year.toInt()
        if (y == 0) return null
        return try {
            LocalDate.of(y, month, day.toInt()).toString()
        } catch (_: DateTimeException) {
            null
        }
    }

    private data class DateChoices(val dates: List<String>, val needsSource: Boolean = false)

    private fun dateChoices(text: String): DateChoices {
        fun single(day: String?) = DateChoices(listOfNotNull(day))
        if (isoDate.matches(text)) return single(ymd(text.substring(0, 4), text.substring(5, 7).toInt(), text.substring(8)))
        monthFirstDate.matchEntire(text)?.destructured?.let { (name, day, year) ->
            return single(ymd(year, monthNames.indexOfFirst { it.matches(name) } + 1, day))
        }
        dayFirstDate.matchEntire(text)?.destructured?.let { (day, name, year) ->
            return single(ymd(year, monthNames.indexOfFirst { it.matches(name) } + 1, day))
        }
        yearLastDate.matchEntire(text)?.destructured?.let { (a, _, b, year) -> return numericDates(year, a, b) }
        yearFirstDate.matchEntire(text)?.destructured?.let { (year, _, a, b) -> return numericDates(year, a, b) }
        return single(null)
    }

    private fun numericDates(year: String, a: String, b: String): DateChoices {
        val dates = listOfNotNull(ymd(year, a.toInt(), b), ymd(year, b.toInt(), a)).distinct()
        return DateChoices(dates, a.toInt() <= 12 && b.toInt() <= 12)
    }

    /** Read a calendar date with a year. A numeric date with two possible orders needs source evidence. */
    fun date(text: String, sourceText: String): String? {
        val (dates, needsSource) = dateChoices(spaces(text).lowercase(Locale.ROOT))
        if (!needsSource || dates.isEmpty()) return dates.firstOrNull()
        val source = spaces(sourceText).lowercase(Locale.ROOT)
        val matches = dateSource.asSequence().flatMap { it.findAll(source) }
            .map { dateChoices(it.value) }.filter { !it.needsSource }
            .mapNotNull { it.dates.firstOrNull() }.filter { it in dates }.toSet()
        return matches.singleOrNull()
    }

    private val amPm = Regex("""([0-9]{1,2})(?::([0-9]{2}))? ?(am|pm)""")
    private val withColon = Regex("""([0-9]{1,2}):([0-9]{2})""")
    private val compact = Regex("""([0-9]{2})([0-9]{2})""")

    /** Read a clock time without guessing what a bare hour means. */
    fun time(text: String): String? {
        val value = spaces(text).lowercase(Locale.ROOT)
        if (value == "midnight") return "00:00"
        if (value == "12 noon" || value == "noon") return "12:00"
        val meridiem = amPm.matchEntire(value)
        val clock = meridiem ?: withColon.matchEntire(value) ?: compact.matchEntire(value) ?: return null
        val (hours, minuteText) = clock.destructured
        val minutes = minuteText.ifEmpty { "00" }
        var hour = hours.toInt()
        if (minutes.toInt() > 59) return null
        if (meridiem != null) {
            if (hour !in 1..12) return null
            hour = hour % 12 + if (meridiem.groupValues[3] == "pm") 12 else 0
        } else {
            if (hour > 24 || (hour == 24 && minutes != "00")) return null
            hour %= 24
        }
        return "${hour.toString().padStart(2, '0')}:$minutes"
    }
}
