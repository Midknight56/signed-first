package com.midknightltd.signedfirst.logic

import kotlinx.serialization.Serializable
import java.time.LocalDate

// Contract clause kinds and their checks (spec 6.5). Never shows a pass count.

typealias ClauseKind = String
typealias Met = String

@Serializable
data class ClauseCard(
    val kind: ClauseKind,
    val quote: String = "",
    val days: Long? = null,
)

@Serializable
data class ClauseResult(
    val kind: ClauseKind,
    val quote: String = "",
    val days: Long? = null,
    val met: Met,
    val label: String,
    val shownAs: String,
)

@Serializable
data class ClauseOrderFacts(
    val status: String,
    val askedOn: String,
    val signedOn: String? = null,
)

@Serializable
data class ClauseCheckReport(
    val results: List<ClauseResult>,
    val noticeDaysApart: Long? = null,
)

private val LABELS: Map<ClauseKind, String> = mapOf(
    "written_order" to "In writing",
    "price_stated" to "States the price change",
    "time_stated" to "States the time change",
    "signed_before_work" to "Signed before the work starts",
    "notice_within_days" to "Notice within {days} days",
    "other" to "Check this yourself",
)

private val DATE_WORDS = Regex("""\b(?:date|completion|complete by)\b""", RegexOption.IGNORE_CASE)
private val YMD = Regex("""^(\d{4})-(\d{2})-(\d{2})$""")

private fun dayNumber(ymd: String): Long? {
    if (!YMD.matches(ymd)) return null
    return try {
        LocalDate.parse(ymd).toEpochDay()
    } catch (e: Exception) {
        null
    }
}

/** Whole calendar days from one local date to another; never elapsed hours divided by 24. */
fun daysApart(from: String, to: String): Long {
    val a = dayNumber(from)
    val b = dayNumber(to)
    if (a == null || b == null) throw IllegalArgumentException("not a real date")
    return b - a
}

fun validAskedOn(askedOn: String, today: String): Boolean {
    val a = dayNumber(askedOn)
    val t = dayNumber(today)
    return a != null && t != null && a <= t
}

private data class JudgeResult(val met: Met, val shownAs: String)

private fun judge(card: ClauseCard, o: ClauseOrderFacts): JudgeResult {
    val signed = o.status == "signed"
    return when (card.kind) {
        "written_order" -> JudgeResult("yes", "Written record saved")
        "price_stated" -> if (signed) JudgeResult("yes", "Price change recorded") else JudgeResult("check", "Check the price")
        "time_stated" -> if (signed && !DATE_WORDS.containsMatchIn(card.quote)) {
            JudgeResult("yes", "Days recorded")
        } else {
            JudgeResult("check", "Check the completion date")
        }
        "signed_before_work" -> JudgeResult("check", "Check signatures and work start")
        "notice_within_days" -> JudgeResult("check", "Check notice delivery and the start date")
        else -> JudgeResult("check", "Check this requirement")
    }
}

fun checkClause(
    cards: List<ClauseCard>,
    order: ClauseOrderFacts,
    today: String,
): ClauseCheckReport {
    val results = cards.map { c ->
        val j = judge(c, order)
        val lbl = LABELS[c.kind]?.replace("{days}", c.days?.toString() ?: "") ?: ""
        ClauseResult(
            kind = c.kind,
            quote = c.quote,
            days = c.days,
            met = j.met,
            label = lbl,
            shownAs = j.shownAs,
        )
    }
    val hasNotice = cards.any { it.kind == "notice_within_days" }
    val end = if (order.status == "signed" && !order.signedOn.isNullOrEmpty()) order.signedOn else today
    val noticeDaysApart = if (hasNotice && validAskedOn(order.askedOn, end)) daysApart(order.askedOn, end) else null
    return ClauseCheckReport(results = results, noticeDaysApart = noticeDaysApart)
}
