package com.midknightltd.signedfirst.logic

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import java.text.Normalizer

// Ties a line's words to the contractor's price book (spec 6.3). No model sees or sets a price.

private val STOP by lazy {
    Json.parseToJsonElement(Shared.text("rules/stopwords.json")).jsonArray.map { it.jsonPrimitive.content }.toSet()
}

private val MARKS = Regex("""\p{M}""")
private val NOT_LETTER_OR_DIGIT = Regex("""[^\p{L}\p{N}]+""")
private val SINGULAR_SUFFIX = Regex("""(ches|shes|xes|sses|zes)$""")

internal fun singular(w: String): String {
    if (SINGULAR_SUFFIX.containsMatchIn(w)) return w.substring(0, w.length - 2)
    if (w.length > 3 && w.endsWith('s') && !w.endsWith("ss")) return w.substring(0, w.length - 1)
    return w
}

fun tokens(text: String): List<String> {
    val normalized = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFKD)
    val withoutMarks = MARKS.replace(normalized, "")
    val words = NOT_LETTER_OR_DIGIT.replace(withoutMarks, " ")
    return words.split(" ")
        .filter { it.isNotEmpty() && it !in STOP }
        .map { singular(it) }
}

data class MatchQuery(
    val kind: String,
    val currency: Currency = "CAD",
    val trade: Trade? = null,
    val unit: Unit? = null,
    /** Only for the second reader's covered test: no trade and unit filter, never a price. */
    val lookup: Boolean = false,
)

data class MatchResult(
    val item: PriceItem? = null,
    val tied: List<PriceItem> = emptyList(),
    /** Text matches in another trade or unit: offered in the picker, never an automatic price. */
    val suggestions: List<PriceItem> = emptyList(),
)

private data class Score(val matched: Int, val length: Int)

private fun scoreItem(item: PriceItem, text: Set<String>): Score? {
    var best: Score? = null
    fun consider(s: Score) {
        if (best == null || s.matched > best!!.matched || (s.matched == best!!.matched && s.length > best!!.length)) {
            best = s
        }
    }
    val name = tokens(item.name)
    if (name.isNotEmpty()) {
        val found = name.count { it in text }
        if (found * 4 >= name.size * 3) {
            consider(Score(matched = found, length = name.size))
        }
    }
    for (alias in item.aliases) {
        val a = tokens(alias)
        if (a.isNotEmpty() && a.all { it in text }) {
            consider(Score(matched = a.size, length = a.size))
        }
    }
    return best
}

private data class RankResult(val winner: PriceItem?, val tied: List<PriceItem>)

private fun rankAll(text: Set<String>, items: List<PriceItem>): RankResult {
    var top: Score? = null
    val leaders = mutableListOf<PriceItem>()
    for (item in items) {
        val s = scoreItem(item, text) ?: continue
        if (top == null || s.matched > top.matched || (s.matched == top.matched && s.length > top.length)) {
            top = s
            leaders.clear()
            leaders.add(item)
        } else if (s.matched == top.matched && s.length == top.length) {
            leaders.add(item)
        }
    }
    return if (leaders.size == 1) RankResult(winner = leaders[0], tied = emptyList())
    else RankResult(winner = null, tied = leaders)
}

fun matchItem(text: String, items: List<PriceItem>, q: MatchQuery): MatchResult {
    val t = tokens(text).toSet()
    val none = MatchResult(item = null, tied = emptyList(), suggestions = emptyList())
    if (t.isEmpty()) return none
    val sameKind = items.filter { it.kind == q.kind && (it.currency ?: q.currency) == q.currency }
    if (q.lookup) {
        val r = rankAll(t, sameKind)
        return MatchResult(item = r.winner, tied = r.tied, suggestions = emptyList())
    }
    fun fits(i: PriceItem) = (q.unit == null || i.unit == q.unit) && (q.kind == "material" || q.trade == null || i.trade == q.trade)
    val r = rankAll(t, sameKind.filter { fits(it) })
    val elsewhere = rankAll(t, sameKind.filter { !fits(it) })
    val suggestions = if (r.winner != null) emptyList()
    else if (elsewhere.winner != null) listOf(elsewhere.winner)
    else elsewhere.tied
    return MatchResult(item = r.winner, tied = r.tied, suggestions = suggestions)
}
