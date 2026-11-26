package com.midknightltd.signedfirst.logic

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

// Stated hours in a line's source, and credit words (spec 6.2 rule 1). Code reads these words; no model does.

@Serializable
data class Stated(
    val kind: String,
    val minutes: Long? = null,
)

private val wordsJson by lazy { Shared.json("rules/hours-words.json") }

private fun alt(list: List<String>): String =
    list.map { escapeRegExp(it) }.sortedByDescending { it.length }.joinToString("|")

private val hourWords by lazy { wordsJson.getValue("hourWords").jsonArray.map { it.jsonPrimitive.content } }
private val minuteWords by lazy { wordsJson.getValue("minuteWords").jsonArray.map { it.jsonPrimitive.content } }
private val perUnit by lazy { wordsJson.getValue("perUnit").jsonArray.map { it.jsonPrimitive.content } }
private val halfWords by lazy { wordsJson.getValue("half").jsonArray.map { it.jsonPrimitive.content } }
private val creditPhrases by lazy { wordsJson.getValue("creditPhrases").jsonArray.map { it.jsonPrimitive.content } }
private val numberWords by lazy {
    wordsJson.getValue("numberWords").jsonObject.mapValues { it.value.jsonPrimitive.long }
}

private val HOUR by lazy { "(?:${alt(hourWords)})" }
private val MIN by lazy { "(?:${alt(minuteWords)})" }
private val PER by lazy { "(?:${alt(perUnit)})" }
private val HOUR_AMOUNT by lazy {
    """(?:(?<whole>\d{1,3})\s+)?(?<top>\d{1,3})/(?<bottom>\d{1,3})|(?<hd>\d{1,4}(?:\.\d{1,3})?)|(?<hw>${alt(numberWords.keys.toList())})|(?<half>${alt(halfWords)})"""
}
private val EXPR by lazy {
    Regex(
        """(?<![\p{L}\p{N}./])(?:(?:$HOUR_AMOUNT)\s*$HOUR(?:\s+(?<hm>\d{1,4})\s*$MIN)?|(?<md>\d{1,4})\s*$MIN)(?![\p{L}\p{N}])(?<per>\s+$PER(?![\p{L}\p{N}]))?""",
        RegexOption.IGNORE_CASE
    )
}
private val BARE = Regex("""(?<![\p{L}\p{N}.])\d+(?:\.\d+)?\s*(?:$|[,.;])""")
private val SPOKEN_POINT by lazy {
    Regex("""(?<![\p{L}\p{N}])(?:\d+|${alt(numberWords.keys.toList())})\s+point\s""", RegexOption.IGNORE_CASE)
}
private val CREDIT by lazy {
    Regex("""(?<![\p{L}\p{N}])(?:${alt(creditPhrases)})(?![\p{L}\p{N}])""", RegexOption.IGNORE_CASE)
}

private fun hoursMilli(match: kotlin.text.MatchResult): Long {
    val half = match.groups["half"]?.value
    if (half != null) return 500L
    val hw = match.groups["hw"]?.value
    if (hw != null) return (numberWords[hw.lowercase()] ?: 0L) * 1000L
    val hd = match.groups["hd"]?.value ?: "0"
    val parts = hd.split(".")
    val whole = parts[0].toLongOrNull() ?: 0L
    val fracStr = if (parts.size > 1) parts[1] else ""
    val frac = (fracStr + "000").take(3).toLongOrNull() ?: 0L
    return whole * 1000L + frac
}

fun statedMinutes(source: String, qtyMilli: Long): Stated {
    val matches = EXPR.findAll(source).toList()
    val rest = EXPR.replace(source, " ")
    if (matches.size > 1 || BARE.containsMatchIn(rest) || SPOKEN_POINT.containsMatchIn(source)) {
        return Stated(kind = "ambiguous")
    }
    if (matches.isEmpty()) return Stated(kind = "none")
    val m = matches[0]
    val md = m.groups["md"]?.value
    val hm = m.groups["hm"]?.value
    val per = m.groups["per"]?.value
    var minutes: Long = if (md != null) {
        md.toLong()
    } else {
        val top = m.groups["top"]?.value?.toLong()
        val fromHours = if (top != null) {
            val bottom = m.groups["bottom"]!!.value.toLong()
            if (bottom == 0L || top >= bottom) return Stated(kind = "ambiguous")
            val whole = m.groups["whole"]?.value?.toLong() ?: 0L
            whole * 60 + roundHalfAway(top * 60, bottom)
        } else roundHalfAway(mul(hoursMilli(m), 60L), 1000L)
        fromHours + (hm?.toLong() ?: 0L)
    }
    if (per != null) {
        minutes = roundHalfAway(mul(minutes, qtyMilli), 1000L)
    }
    if (minutes <= 0L) return Stated(kind = "ambiguous")
    return Stated(kind = "stated", minutes = minutes)
}

fun hasCreditPhrase(source: String): Boolean {
    return CREDIT.containsMatchIn(source.replace('’', '\''))
}
