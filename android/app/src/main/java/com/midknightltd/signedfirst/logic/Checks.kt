package com.midknightltd.signedfirst.logic

import com.midknightltd.hybridkit.text.plainAnswer
import com.midknightltd.hybridkit.guard.AnswerJson
import com.midknightltd.hybridkit.guard.SchemaGuard
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

// Plain code checks on every model answer (spec 5.1 to 5.6). The model never sets a price.

const val MAX_LINES_KEPT = 6
const val MAX_DAYS = 60L
const val CODE_SUMMARY_INTRO = "These are the signed changes on this job."
const val SUMMARY_MAX = 900
private const val SUMMARY_TAIL = "See the ledger export for every change."

private val guard get() = schemaGuard()

private val hoursWordsJson by lazy { Shared.json("rules/hours-words.json") }
private val readRepairs by lazy { Shared.json("rules/read-repairs.json") }
private fun readRepair(name: String) = Regex(readRepairs.getValue(name).jsonPrimitive.content, RegexOption.IGNORE_CASE)
private fun repairWords(name: String) = readRepairs.getValue(name).jsonArray.map { it.jsonPrimitive.content }
private val negation by lazy { readRepair("negation") }
private fun negations(text: String) = negation.findAll(text).map {
    when (val word = it.value.lowercase()) {
        "no", "except" -> word
        else -> "not"
    }
}

private fun dropsNegation(text: String, source: String): Boolean {
    val kept = negations(text).toMutableList()
    return negations(source).any { !kept.remove(it) }
}
private val numberWordsMap by lazy {
    hoursWordsJson.getValue("numberWords").jsonObject.mapValues { it.value.jsonPrimitive.longOrNull ?: 0L }
}
private val DAY_STATEMENT by lazy {
    val nwKeys = numberWordsMap.keys.sortedByDescending { it.length }.joinToString("|")
    Regex(
        """(?<![\p{L}\p{N}])(?:(\d{1,2})|($nwKeys|a|an))\s+(?:more\s+|extra\s+)?days?(?![\p{L}\p{N}])""",
        RegexOption.IGNORE_CASE
    )
}

private val BARE_PUNCT = charArrayOf('.', ',', ';', ':', '!', '?', '\'', '"', ' ')
private val PHONE_PATTERN = Regex("""^[0-9+() .-]{7,20}$""")
private val EMAIL_PATTERN = Regex("""^[^@\s]+@[^@\s]+\.[^@\s]{2,}$""")
private val EMAIL_INSIDE = Regex("""[^@\s,;<>()]+@[^@\s,;<>()]+\.[^@\s,;<>()]{2,}""")
// A phone number: ten digits or more in the usual groups, or three digits and four. A ZIP with its four extra digits
// has nine, and a street, unit or road number is shorter.
private val PHONE_INSIDE = Regex("""(?<![\p{L}\p{N}])(?:(?:\+?\d{1,3}[ .-]?)?(?:\(\d{3}\)|\d{3})[ .-]?\d{3}[ .-]?\d{4}|\+\d[\d .-]{7,}\d|\d{3}[ .-]\d{4})(?![\p{L}\p{N}])""")
private val CONTACT_LABEL = Regex("""(?<![\p{L}])(?:phone|tel|telephone|cell|mobile|email|e-mail)\s*[:.]?\s*(?=[,;|/]|$)""", RegexOption.IGNORE_CASE)
private val ACCESS_NOTE = Regex("""\b(?:(?:back|front|rear|side)\s+(?:door|entrance)|(?:ring|use)\s+the\s+(?:bell|door)|just\s+knock)\b""", RegexOption.IGNORE_CASE)
private val BRACKETED_ADDRESS_PART = Regex("""(?:[,;]\s*|\s*)(?:\([^()]*\)|\[[^\[\]]*\])""")
private val DELIMITED_ADDRESS_PART = Regex("""[,;][^,;]*""")
private val placeholder by lazy { readRepair("placeholder") }
private val contactBreak = Regex("""[;|!?\r\n]|\s+/\s+""")
private val contactDenial by lazy { readRepairs.getValue("contactDenial").jsonPrimitive.content }
private val deniedBefore by lazy {
    Regex(
        """\b(?:$contactDenial\b(?:\s+(?:to|at|a|al|el|la|this|the|old|number|phone|e-?mail|address|inbox|tel|contact|n\u00famero|correo))*|no)\s*[:=(]?\s*$""",
        RegexOption.IGNORE_CASE,
    )
}
private val deniedAfter by lazy {
    Regex(
        """^[\s,:(-]*(?:$contactDenial|invalid)\b(?:\s+(?:this|the|number|phone|e-?mail|address|inbox))*[\s).]*(?=,|$)""",
        RegexOption.IGNORE_CASE,
    )
}
private val addressBreak = Regex("""[;|!\r\n]|\s+/\s+|,(?=\s*(?:bill(?:ing)?|invoice|job|work site|site address)\b)""",
    RegexOption.IGNORE_CASE)
private val billingAddressLabel by lazy { readRepair("billingAddressLabel") }
private val jobSiteLabel by lazy { readRepair("jobSiteLabel") }
private val CLIENT_LETTER = Regex("""\p{L}""")
private val ADDRESS_NUMBER = Regex("""\p{N}""")

private fun withoutAccessNote(address: String): String {
    val unbracketed = BRACKETED_ADDRESS_PART.replace(address) {
        if (ACCESS_NOTE.containsMatchIn(it.value)) "" else it.value
    }
    val note = DELIMITED_ADDRESS_PART.findAll(unbracketed).firstOrNull { ACCESS_NOTE.containsMatchIn(it.value) }
    return unbracketed.substring(0, note?.range?.first ?: unbracketed.length).trim()
}

/** An address with every phone number and email taken out, and the marks and labels they leave behind. */
private fun addressOnly(address: String): String {
    val cut = address.replace(EMAIL_INSIDE, "").replace(PHONE_INSIDE, "")
    if (cut == address) return address
    return cut.replace(CONTACT_LABEL, "").split(',', ';', '|')
        .map { it.trim().trim('-', '/', ':').trim() }.filter { it.isNotEmpty() }.joinToString(", ")
}

private fun checkedSite(address: String, line: String): String {
    if (!billingAddressLabel.containsMatchIn(line)) return addressOnly(address)
    val site = line.split(addressBreak).map { it.trim() }
        .filter { jobSiteLabel.containsMatchIn(it) && !billingAddressLabel.containsMatchIn(it) }
        .singleOrNull()?.replace(jobSiteLabel, "") ?: return ""
    val statedSite = withoutAccessNote(site)
    val proposed = address.split(addressBreak).any {
        normQuote(it.trim().replace(jobSiteLabel, "")) == normQuote(statedSite)
    }
    return if (proposed) addressOnly(statedSite) else ""
}

private fun deniedContact(line: String, contact: String): Boolean {
    val value = normQuote(contact)
    return line.split(contactBreak).any { part ->
        normQuote(part).split(value).zipWithNext().any { (before, after) ->
            deniedBefore.containsMatchIn(before) || deniedAfter.containsMatchIn(after)
        }
    }
}
private val SUMMARY_BAD = Regex("""[0-9$£€<>*#_`\r\n]|\[(phone|email|address)\]""")

data class ScopeContext(
    val askScrubbed: String,
    val tradesWithRate: List<Trade>,
    val book: List<PriceItem>,
    val currency: Currency = "CAD",
)

@Serializable
data class LeftOut(
    val work: String,
    val why: String, // "time", "repeat", "supplies"
    val line: Int? = null,
)

data class ScopeResult(
    val failed: Boolean,
    val lines: List<Line>,
    val dropped: Int,
    val droppedLines: List<String>,
    val leftOut: List<LeftOut> = emptyList(),
    val daysAdded: Long,
)

data class ReaderLine(
    val source: String,
    val taskItemId: String? = null,
)

data class ReaderContext(
    val askScrubbed: String,
    val lines: List<ReaderLine>,
    val book: List<PriceItem>,
    val currency: Currency = "CAD",
)

@Serializable
data class MissedItem(
    val item: String,
    val quote: String,
)

data class ReaderResult(
    val failed: Boolean,
    val status: String,
    val missed: List<MissedItem>,
    val dropped: Int,
)

@Serializable
data class ClauseCardOut(
    val kind: String,
    val quote: String,
    val days: Long? = null,
)

data class ClauseCardsResult(
    val failed: Boolean,
    val cards: List<ClauseCardOut>,
    val dropped: Int,
)

@Serializable
data class ClientFields(
    val name: String = "",
    val siteAddress: String = "",
    val phone: String = "",
    val email: String = "",
)

data class ClientFieldsResult(
    val fields: ClientFields,
    val leftOut: List<String>,
    val nothingFilled: Boolean,
) {
    val dropped: Int get() = leftOut.size
}

data class IntroCheckResult(
    val ok: Boolean,
    val text: String,
)

data class SummaryOrder(
    val label: String,
    val works: String,
    val totalCents: Long,
    val days: Long,
)

/** The answer as JSON (kit AnswerJson): a fence anywhere is read, and a bare list goes into [list]. */
private fun parseJson(raw: String, list: String? = null): JsonElement? = AnswerJson.parse(raw, list)

private fun quoteOk(hay: String, q: String): Boolean =
    normQuote(q).length >= 3 && quotePasses(hay, q)

private fun bare(s: String): String = normQuote(s).trimStart(*BARE_PUNCT).trimEnd(*BARE_PUNCT)

fun daysInAsk(ask: String): Long {
    val seen = mutableSetOf<Int>()
    var total = 0L
    for (m in DAY_STATEMENT.findAll(ask)) {
        if (!seen.add(m.range.first)) continue
        val g1 = m.groups[1]?.value
        val g2 = m.groups[2]?.value
        val n = if (g1 != null) {
            g1.toLong()
        } else {
            val key = g2?.lowercase() ?: ""
            numberWordsMap[key] ?: 1L
        }
        total += n
    }
    return minOf(MAX_DAYS, total)
}

/** A model's words as plain text (kit plainAnswer), never empty because only marks were left. */
private fun plain(s: String): String = plainAnswer(s).trim().ifEmpty { s }

private fun buildMaterial(m: JsonObject, source: String, workQty: Long?, ctx: ScopeContext): Material? {
    val name = plain(m["name"]?.jsonPrimitive?.content ?: "")
    val qtyStr = m["qty"]?.jsonPrimitive?.content ?: return null
    val qtyMilli = parseQtyMilli(qtyStr) ?: return null
    val unit = m["unit"]?.jsonPrimitive?.content ?: "each"
    val clientSupplies = m["clientSupplies"]?.jsonPrimitive?.booleanOrNull ?: false
    val hit = matchItem(name, ctx.book, MatchQuery(kind = "material", unit = unit, currency = ctx.currency)).item
    var itemId: String? = null
    var unitPriceCents: Long? = null
    var priceFrom = "none"
    if (hit != null) {
        itemId = hit.id
    }
    if (clientSupplies) {
        priceFrom = "client"
    } else if (hit != null) {
        priceFrom = "book"
        unitPriceCents = hit.unitPriceCents
    }
    return Material(
        name = name,
        qtyMilli = if (clientSupplies) materialQuantity(ctx.askScrubbed, source, workQty,
            listOf(name) + hit?.aliases.orEmpty(), qtyMilli) else qtyMilli,
        unit = unit,
        clientSupplies = clientSupplies,
        itemId = itemId,
        unitPriceCents = unitPriceCents,
        priceFrom = priceFrom,
    )
}

private val TIME_WORDS by lazy {
    Shared.json("rules/time-only.json")["timeWords"]?.jsonArray?.map { it.jsonPrimitive.content }?.toSet() ?: emptySet()
}
private val TIME_FILLER by lazy {
    val filler = Shared.json("rules/time-only.json")["fillerWords"]?.jsonArray?.map { it.jsonPrimitive.content } ?: emptyList()
    val numbers = Shared.json("rules/hours-words.json")["numberWords"]?.jsonObject?.keys ?: emptySet()
    val stop = kotlinx.serialization.json.Json.parseToJsonElement(Shared.text("rules/stopwords.json")).jsonArray.map { it.jsonPrimitive.content }
    (filler + numbers + stop).toSet()
}

fun isTimeOnly(work: String): Boolean {
    val toks = work.lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
    if (!toks.any { it in TIME_WORDS }) return false
    return toks.all { it in TIME_WORDS || it in TIME_FILLER || it.all { c -> c.isDigit() } }
}

private val labourTotal = Regex("""\s+(?:labou?r\s+total|total\s+labou?r)$""", RegexOption.IGNORE_CASE)

private fun timeOnlyWork(row: JsonElement): String? {
    val value = (row as? JsonObject)?.get("work") as? JsonPrimitive ?: return null
    if (!value.isString) return null
    return plain(value.content).takeIf { isTimeOnly(it.replace(labourTotal, "")) }
}

private val CLIENT_WORDS by lazy {
    Shared.json("rules/supplies-only.json")["clientWords"]?.jsonArray?.map { it.jsonPrimitive.content }?.toSet() ?: emptySet()
}
private val SUPPLY_WORDS by lazy {
    Shared.json("rules/supplies-only.json")["supplyWords"]?.jsonArray?.map { it.jsonPrimitive.content }?.toSet() ?: emptySet()
}
private fun splitTokens(s: String): List<String> = s.lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
private fun stem(t: String): String = if (t.length > 3 && t.endsWith("s") && !t.endsWith("ss")) t.dropLast(1) else t

private val materialNumbers by lazy {
    numberWordsMap + mapOf(
        "thirteen" to 13L, "fourteen" to 14L, "fifteen" to 15L, "sixteen" to 16L, "seventeen" to 17L,
        "eighteen" to 18L, "nineteen" to 19L, "twenty" to 20L, "thirty" to 30L, "forty" to 40L, "fifty" to 50L,
        "sixty" to 60L, "seventy" to 70L, "eighty" to 80L, "ninety" to 90L,
    )
}
private val supplyVerbs by lazy { SUPPLY_WORDS + setOf("have", "has", "own", "owns", "got") }
private val quantityToken = Regex("""\r?\n|\d+(?:\.\d+)?|[\p{L}\p{M}\p{N}]+|[^\s]""")
private val quantityPart = Regex("""[,;!?\r\n]|(?<!\d)\.|\.(?!\d)""")
private fun quantityTokens(s: String) = quantityToken.findAll(s.lowercase()).map { it.value }.toList()

private fun smallNumberAt(words: List<String>, at: Int): Pair<Long, Int> {
    val n = materialNumbers[words.getOrNull(at)] ?: return 0L to at
    val next = if (words.getOrNull(at + 1) == "-") at + 2 else at + 1
    val ones = materialNumbers[words.getOrNull(next)] ?: 0L
    return if (n >= 20L && ones in 1L..9L) n + ones to next + 1 else n to at + 1
}

private fun countAt(words: List<String>, at: Int): Pair<Long?, Int> {
    val first = smallNumberAt(words, at)
    var (value, end) = first
    if (value == 0L) return parseQtyMilli(words.getOrNull(at).orEmpty()) to at + 1
    var total = 0L
    for ((unit, scale) in listOf("thousand" to 1000L, "hundred" to 100L)) {
        if (value !in 1L..9L || words.getOrNull(end) != unit) continue
        total += value * scale
        end++
        val (next, nextEnd) = smallNumberAt(words, end + if (words.getOrNull(end) == "and") 1 else 0)
        if (next == 0L) return total * 1000L to end
        value = next
        end = nextEnd
    }
    return (total + value) * 1000L to end
}

private fun namesAt(words: List<String>, at: Int, name: List<String>) =
    name.indices.all { i -> words.getOrNull(at + i)?.let(::singular) == name[i] }

private val materialActions = setOf("seal", "sellar", "paint", "fix", "install", "fit", "replace", "remove", "reparar", "pintar", "instalar")
private val nounFollowers = setOf("and", "or", "for", "is", "are", "was", "were", "will", "has", "have", "with", "y", "o", "para")
private val materialClauses = Regex("""[,;/!?\r\n]|(?<!\d)\.|\.(?!\d)""")

private fun materialIsAction(name: String, ask: String): Boolean {
    val word = name.trim().lowercase()
    if (word !in materialActions) return false
    val mentions = ask.split(materialClauses).map(::quantityTokens).filter { word in it }
    // Keep an ambiguous word when the note also uses it as a thing, as in "Paint the wall with paint".
    return mentions.isNotEmpty() && mentions.all {
        it[0] == word && it.size > 1 && it[1] !in nounFollowers && word !in it.drop(1)
    }
}

private val unknownCount = Regex(
    """^[ \t]*(?:[:=][ \t]*)?[\[(]?[ \t]*(?:(?:count|qty|quantity)\b[ \t]*[:=]?[ \t]*)?(?:(?:is|are)[ \t]+)?(?:tbc\b|tbd\b|to[ \t]+be[ \t]+confirmed\b|unknown\b|\?)(?=[ \t]*(?:$|[\r\n\]),.;!?/]|(?:and|or)\b))""",
    RegexOption.IGNORE_CASE,
)
private val unknownCountBefore = Regex(
    """\b(?:count|qty|quantity)[ \t]*(?:(?:is[ \t]+)|[:=][ \t]*)?(?:tbc\b|tbd\b|to[ \t]+be[ \t]+confirmed\b|unknown\b|\?)[ \t]+(?:(?:for|of)[ \t]+)?$""",
    RegexOption.IGNORE_CASE,
)

private fun materialCountUnknown(name: String, ask: String): Boolean {
    val nameWords = quantityTokens(name).map(::singular)
    if (nameWords.isEmpty()) return false
    val matches = quantityToken.findAll(ask).toList()
    val words = matches.map { it.value.lowercase() }
    return matches.indices.any { at ->
        if (!namesAt(words, at, nameWords)) return@any false
        val tail = ask.substring(matches[at + nameWords.size - 1].range.last + 1)
        // An attached question mark can just end a question about the material.
        (!tail.startsWith('?') && unknownCount.containsMatchIn(tail)) ||
            unknownCountBefore.containsMatchIn(ask.substring(0, matches[at].range.first))
    }
}

private val workCountStops by lazy { repairWords("scopeCountStops").toSet() }
private val workCountNonItems by lazy { (repairWords("scopeCountNonItems") + TIME_WORDS).map(::singular).toSet() }
private val workCountDateWords by lazy { repairWords("scopeCountDateWords").toSet() }
private val workCountPart = Regex("""[,;!?+\r\n]|(?<!\d)\.|\.(?!\d)""")
private val workCountWord = Regex("""[\p{L}\p{M}]+""")

private fun scopeQuantity(work: String, source: String, qty: Long): Long {
    val names = quantityTokens(work).map(::singular).toSet()
    for (part in source.split(workCountPart)) {
        val terms = quantityTokens(part)
        var separate = false
        var i = 0
        while (i < terms.size) {
            val term = terms[i]
            if (term in listOf("and", "or", "plus", "then")) separate = false
            else if (term == "with" || term == "using" || term in supplyVerbs) separate = true
            if (separate || term !in materialNumbers) {
                i++
                continue
            }
            val (count, end) = countAt(terms, i)
            val before = terms.getOrNull(i - 1)
            val prefix = terms.take(i).filterNot { it == "-" }
            val followsDimension = prefix.lastOrNull() in listOf("by", "x", "×") && countAt(prefix, prefix.size - 2).first != null
            i = end
            if (count == qty || followsDimension || before in workCountDateWords || before in listOf("$", "£", "€")) continue
            val item = terms.drop(end).takeWhile { it !in workCountStops && workCountWord.matches(it) }.map(::singular)
            if (item.none { it in workCountNonItems } && item.any { it in names }) return 0L
        }
    }
    return qty
}

private fun materialQuantity(ask: String, source: String, workQty: Long?, names: List<String>, modelQty: Long): Long {
    val candidates = names.map { quantityTokens(it).map(::singular) }.filter { it.isNotEmpty() }
    val sourceWords = quantityTokens(source)
    val stated = mutableSetOf<Long>()
    val supplied = mutableSetOf<Long>()
    val adjacent = mutableSetOf<Long>()
    for (part in ask.split(quantityPart)) {
        val words = quantityTokens(part)
        var at = 0
        while (at < words.size) {
            val (qty, end) = countAt(words, at)
            if (qty != null && qty <= 9_999_000L) {
                for (name in candidates) {
                    val beforeName = namesAt(words, end, name)
                    // A trailing number can confirm the answer. Keep it with the next item if one follows.
                    val afterName = qty == modelQty && (end == words.size || words.getOrNull(end) in listOf("and", "or", "for", "from")) &&
                        namesAt(words, at - name.size, name)
                    if (!beforeName && !afterName) continue
                    val prefix = words.take(if (beforeName) at else at - name.size)
                    val before = prefix.drop(prefix.indexOfLast { it == "and" || it == "then" } + 1)
                    val supply = before.any { it in supplyVerbs }
                    val workCount = !supply && qty == workQty &&
                        before.none { it == "with" || it == "using" } &&
                        sourceWords.indices.any {
                            val (sourceQty, sourceEnd) = countAt(sourceWords, it)
                            sourceQty == qty && namesAt(sourceWords, if (beforeName) sourceEnd else it - name.size, name)
                        }
                    if (!workCount) {
                        val counts = if (supply) supplied else if (beforeName) stated else adjacent
                        counts.add(qty)
                    }
                }
            }
            at = end
        }
    }
    return (supplied.ifEmpty { stated }.ifEmpty { adjacent }).singleOrNull() ?: 0L
}

private fun thingWords(source: String): Set<String> {
    return splitTokens(source)
        .filter { it !in TIME_FILLER && !it.all { c -> c.isDigit() } && it !in CLIENT_WORDS && it !in SUPPLY_WORDS }
        .map { stem(it) }
        .toSet()
}

fun isSuppliesStatement(source: String): Boolean {
    // Every part of the source (split at , ; .) must be one: a source that also names other work stays (G18c).
    val parts = source.split(Regex("[,;.]")).map { splitTokens(it) }.filter { it.isNotEmpty() }
    return parts.isNotEmpty() && parts.all { t -> t.any { it in CLIENT_WORDS } && t.any { it in SUPPLY_WORDS } }
}

private val explicitCredit by lazy { readRepair("explicitCredit") }
private val negatedCredit by lazy { readRepair("negatedCredit") }
private val creditWord = Regex("""\bcredit\b""", RegexOption.IGNORE_CASE)
private val creditClauseBreak by lazy { readRepair("creditClauseBreak") }
private val labourFollowUp = Regex(
    """^[0-9]{1,4}\s*min(?:ute)?s?\s+(?:of\s+)?labou?r\s+for\s+(?:that|this|it)$""",
    RegexOption.IGNORE_CASE,
)
private val creditLabel by lazy { readRepair("creditLabel") }
private val creditCancellation by lazy { readRepair("creditCancellation") }
private val creditMoney by lazy { readRepair("creditMoney") }
private val creditUnits by lazy {
    readRepairs.getValue("creditUnits").jsonObject.mapValues { (_, value) -> value.jsonPrimitive.content }
}
private val creditTradeWords by lazy {
    readRepairs.getValue("creditTradeWords").jsonObject.mapValues { (_, value) ->
        Regex(value.jsonPrimitive.content, RegexOption.IGNORE_CASE)
    }
}
private val scopeClauses = Regex(""";|[.!?](?!\d)|[\r\n]+""")
private val scopeExclusion by lazy { readRepair("scopeExclusion") }

private fun dropsScopeNegation(work: String, source: String, creditedWork: String?): Boolean {
    val names = thingWords(work)
    val parts = source.split(if (creditedWork != null) creditClauseBreak else scopeClauses)
    val matches = parts.filter { thingWords(it).containsAll(names) }
    // A broad quote can contain other work or a separate note about price.
    val relevant = if (matches.isEmpty()) parts else parts.filter { it in matches || scopeExclusion.containsMatchIn(it) }
    return dropsNegation(work, relevant.filterNot { creditedWork != null && normQuote(it) == normQuote(creditedWork) }.joinToString("\n"))
}

private data class CreditPart(val work: String, val wording: String)

private fun scopeCredits(parts: List<String>): Map<Int, CreditPart> = buildMap {
    for ((index, part) in parts.withIndex()) {
        val match = explicitCredit.find(part) ?: continue
        if (negatedCredit.containsMatchIn(part)) continue
        val tail = part.substring(match.range.last + 1).trim()
        val ref = quantityTokens(tail.lowercase().replace(Regex("""^for\s+"""), "").removeSuffix(" of them"))
        val (qty, end) = countAt(ref, 0)
        // A count or pronoun on its own refers to the work just before it.
        val pronoun = ref.singleOrNull() in listOf("it", "that", "them")
        val refersBack = match.range.first == 0 && (pronoun || end == ref.size && qty != null)
        val at = if (refersBack && index > 0) index - 1 else index
        put(at, CreditPart(parts[at], part))
    }
}

private data class CreditMatch(val credit: CreditPart? = null, val unclear: Boolean = false)

private fun matchingCredit(work: String, source: String, parts: List<String>, credits: Map<Int, CreditPart>): CreditMatch {
    val names = thingWords(work.replace(creditWord, ""))
    val matches = parts.map { part -> thingWords(part).count { it in names } }
    val best = matches.max()
    val plausible = best > 0 && credits.keys.any { matches[it] == best }
    val quoted = parts.indices.singleOrNull { matches[it] == best && quotePasses(source, parts[it]) }
    if (quoted != null && quoted !in credits) return CreditMatch()
    val credit = if (quoted != null && best == names.size) credits[quoted] else null
    return CreditMatch(credit, unclear = plausible && credit == null)
}

private val zeroCredit = Regex("""(?:zero|0(?:\.0+)?)""")

private fun creditAmounts(text: String): Set<Pair<Long, Unit>> {
    val terms = quantityTokens(text)
    val amounts = mutableSetOf<Pair<Long, Unit>>()
    var at = 0
    while (at < terms.size) {
        val (count, end) = countAt(terms, at)
        val amount = count ?: 0L.takeIf { zeroCredit.matches(terms[at]) }
        at = end
        if (amount == null) continue
        val next = terms.getOrNull(end)
        val squareMetres = next == "square" && creditUnits[terms.getOrNull(end + 1)] == "m"
        val statedUnit = if (squareMetres) "m2" else creditUnits[next] ?: "each"
        amounts.add(amount to statedUnit)
    }
    return amounts
}

private fun creditAmountMatches(credit: CreditPart, qty: Long, unit: Unit): Boolean {
    if (creditMoney.containsMatchIn(credit.wording) || creditMoney.containsMatchIn(credit.work)) return false
    val stated = creditAmounts(credit.wording)
    val amounts = if (stated.isNotEmpty() || credit.work == credit.wording) stated else creditAmounts(credit.work)
    return amounts.isEmpty() || amounts.singleOrNull() == (qty to unit)
}

private fun creditTradeMatches(credit: CreditPart, trade: Trade, ctx: ScopeContext): Boolean {
    val names = splitTokens(credit.work)
    val named = TRADES.filter { it in names }
    if (named.isNotEmpty()) return named.singleOrNull() == trade
    val booked = matchItem(credit.work, ctx.book, MatchQuery(kind = "task", currency = ctx.currency, lookup = true)).item?.trade
    if (booked != null) return booked == trade
    val hints = creditTradeWords.filterValues { it.containsMatchIn(credit.work) }.keys
    return hints.isEmpty() || hints.singleOrNull() == trade
}

fun checkScopeDraft(raw: String, ctx: ScopeContext): ScopeResult {
    val fail = ScopeResult(failed = true, lines = emptyList(), dropped = 0, droppedLines = emptyList(), leftOut = emptyList(), daysAdded = 0L)
    val parsed = parseJson(raw, "lines") as? JsonObject ?: return fail
    val rawLines = parsed["lines"] as? JsonArray ?: return fail

    val cleanedLines = JsonArray(rawLines.map { l ->
        if (l is JsonObject) {
            JsonObject(l.filterKeys { it != "hours" && it != "days" })
        } else {
            l
        }
    })
    // Check all work rows. Keep the original cap and report time only rows below.
    val workRows = if (cleanedLines.size <= MAX_LINES_KEPT) {
        JsonArray(cleanedLines.filter { timeOnlyWork(it) == null })
    } else cleanedLines
    val cleaned = JsonObject(parsed + ("lines" to workRows))
    if (!guard.check("scope-draft.schema.json", cleaned).ok) return fail

    var dropped = 0
    val droppedLines = mutableListOf<String>()
    data class LeftItem(val work: String, val why: String, val line: Int? = null, val at: Int)
    val left = mutableListOf<LeftItem>()
    val atIndices = mutableListOf<Int>()
    val seen = mutableSetOf<String>()
    val lines = mutableListOf<Line>()
    val parts = ctx.askScrubbed.split(creditClauseBreak).map { it.trim() }.filter { it.isNotEmpty() }
    val credits = scopeCredits(parts)
    val namedCredits = mutableSetOf<CreditPart>()
    val usedCredits = mutableSetOf<CreditPart>()

    for ((index, itemElem) in cleanedLines.withIndex()) {
        val item = itemElem as? JsonObject ?: continue
        val timeWork = timeOnlyWork(item)
        if (timeWork != null) {
            val source = (item["source"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            dropped++
            if (source == null || !quoteOk(ctx.askScrubbed, source)) droppedLines.add(timeWork)
            else if (left.none { it.work == timeWork }) left.add(LeftItem(timeWork, "time", null, index))
            continue
        }
        // The model's own words come in as plain text (a phone model writes markdown); the client's quoted words stay.
        val work = plain(item["work"]?.jsonPrimitive?.content ?: "")
        val source = item["source"]?.jsonPrimitive?.content ?: ""
        val trade = item["trade"]?.jsonPrimitive?.content ?: ""
        val unit = item["unit"]?.jsonPrimitive?.content ?: "each"
        val credit = item["credit"]?.jsonPrimitive?.booleanOrNull ?: false
        val qtyStr = item["qty"]?.jsonPrimitive?.content

        val (creditPart, unclear) = if (credits.isEmpty()) CreditMatch() else matchingCredit(work, source, parts, credits)
        if (creditPart != null) namedCredits.add(creditPart)
        val creditedWork = creditPart?.work?.takeIf { credit && creditLabel.containsMatchIn(work) && creditCancellation.containsMatchIn(it) }
        if (!quoteOk(ctx.askScrubbed, source) || dropsScopeNegation(work, source, creditedWork)) {
            dropped++
            droppedLines.add(work)
            continue
        }
        val key = "${normQuote(source)}|${normQuote(work)}"
        if (!seen.add(key)) continue
        if (lines.size >= MAX_LINES_KEPT) {
            dropped++
            continue
        }
        val proposedQty = if (qtyStr != null) parseQtyMilli(qtyStr) else null
        val matArray = item["materials"] as? JsonArray ?: JsonArray(emptyList())
        val materials = matArray.map { buildMaterial(it as JsonObject, source, proposedQty, ctx) }
        val wrongCredit = if (creditPart == null) credits.isNotEmpty() && credit else {
            !credit || creditPart in usedCredits || proposedQty == null ||
                !creditAmountMatches(creditPart, proposedQty, unit) || !creditTradeMatches(creditPart, trade, ctx)
        }
        if (proposedQty == null || materials.any { it == null } || unclear || wrongCredit) {
            dropped++
            droppedLines.add(work)
            continue
        }
        var qtyMilli = if (creditPart == null) scopeQuantity(work, source, proposedQty) else proposedQty
        var labourSource = source
        var stated = statedMinutes(labourSource, qtyMilli)
        if (unit == "hour" && stated.kind == "none") {
            val quoteIndex = parts.indices.singleOrNull { quotePasses(parts[it], source) }
            if (quoteIndex != null) {
                labourSource = parts[quoteIndex]
                stated = statedMinutes(labourSource, qtyMilli)
                val next = parts.getOrNull(quoteIndex + 1)
                if (stated.kind == "none" && next != null && quotePasses(source, labourSource) && labourFollowUp.matches(next)) {
                    labourSource = next
                    stated = statedMinutes(labourSource, qtyMilli)
                }
            }
        }
        if (unit == "hour" && stated.kind == "stated" && roundHalfAway(mul(qtyMilli, 60L), 1000L) != stated.minutes) {
            qtyMilli = 0L
            stated = statedMinutes(labourSource, qtyMilli)
        }

        val lineCredit = creditPart != null ||
            (credit && !negatedCredit.containsMatchIn(source) && hasCreditPhrase(source))
        val lineNeeds = mutableListOf<String>()
        if (qtyMilli == 0L) lineNeeds.add("qty")
        if (credit && !lineCredit) lineNeeds.add("credit")

        var taskItemId: String? = null
        var bundledUnitCents = 0L
        val task = matchItem(work, ctx.book, MatchQuery(kind = "task", trade = trade, unit = unit, currency = ctx.currency)).item
        if (task != null) {
            taskItemId = task.id
            bundledUnitCents = task.unitPriceCents
        }

        var minutes: Long? = null
        var minutesFrom: String? = null
        if (stated.kind == "stated") {
            minutes = stated.minutes
            minutesFrom = "stated"
        } else if (qtyMilli > 0L && stated.kind == "none" && task?.minutesPerUnit != null) {
            minutes = roundHalfAway(mul(task.minutesPerUnit, qtyMilli), 1000L)
            minutesFrom = "book"
        }
        if (creditPart != null) usedCredits.add(creditPart)

        lines.add(
            Line(
                id = "l${lines.size + 1}",
                work = work,
                source = source,
                trade = trade,
                qtyMilli = qtyMilli,
                unit = unit,
                credit = lineCredit,
                taskItemId = taskItemId,
                minutes = minutes,
                minutesFrom = minutesFrom,
                bundledUnitCents = bundledUnitCents,
                materials = materials.filterNotNull(),
                needs = lineNeeds,
            )
        )
        atIndices.add(index)
    }

    val gone = mutableSetOf<Int>()
    val repeatOf = mutableMapOf<Int, Int>()
    lines.forEachIndexed { i, l ->
        val words = thingWords(l.source)
        val holder = if (words.isEmpty()) -1 else lines.indexOfFirst { o ->
            val j = lines.indexOf(o)
            j != i && j !in gone && o.materials.isNotEmpty() &&
                words.all { w -> o.materials.any { m -> thingWords(m.name).contains(w) } }
        }
        if (holder >= 0) {
            gone.add(i)
            repeatOf[i] = holder
        } else if (isSuppliesStatement(l.source)) {
            gone.add(i)
        }
    }
    val kept = lines.filterIndexed { i, _ -> i !in gone }
    for (i in gone) {
        dropped++
        val holder = repeatOf[i]
        val leftItem = if (holder == null) {
            LeftItem(lines[i].work, "supplies", null, atIndices[i])
        } else {
            LeftItem(lines[i].work, "repeat", kept.indexOf(lines[holder]) + 1, atIndices[i])
        }
        left.add(leftItem)
    }
    val leftOut = left.sortedBy { it.at }.map { LeftOut(it.work, it.why, it.line) }
    for (credit in credits.values) {
        if (credit in namedCredits || credit.work in droppedLines) continue
        droppedLines.add(credit.work)
        dropped++
    }
    val finalLines = kept.mapIndexed { i, line ->
        val materials = line.materials.filter { (name) ->
            if (materialIsAction(name, ctx.askScrubbed)) return@filter false
            if (!materialCountUnknown(name, ctx.askScrubbed)) return@filter true
            if (name !in droppedLines) droppedLines.add(name)
            false
        }
        line.copy(id = "l${i + 1}", materials = materials)
    }

    return ScopeResult(
        failed = false,
        lines = finalLines,
        dropped = dropped,
        droppedLines = droppedLines,
        leftOut = leftOut,
        daysAdded = daysInAsk(ctx.askScrubbed),
    )
}

fun checkSecondReader(raw: String, ctx: ReaderContext): ReaderResult {
    val fail = ReaderResult(failed = true, status = "missed", missed = emptyList(), dropped = 0)
    val parsed = parseJson(raw, "missed") as? JsonObject ?: return fail
    if (parsed["missed"] !is JsonArray) return fail

    if (!guard.check("second-reader.schema.json", parsed).ok) return fail
    var dropped = 0

    val sources = ctx.lines.map { bare(it.source) }.toSet()
    val used = ctx.lines.mapNotNull { it.taskItemId }.toSet()
    val missed = mutableListOf<MissedItem>()

    for (itemElem in (parsed["missed"] as JsonArray)) {
        val itemObj = itemElem as? JsonObject ?: continue
        val itemStr = plain(itemObj["item"]?.jsonPrimitive?.content ?: "")
        val quoteStr = itemObj["quote"]?.jsonPrimitive?.content ?: ""

        if (!quoteOk(ctx.askScrubbed, quoteStr)) {
            dropped++
            continue
        }
        if (sources.contains(bare(quoteStr))) continue

        val named = matchItem(itemStr, ctx.book, MatchQuery(kind = "task", currency = ctx.currency, lookup = true)).item
        if (named != null && used.contains(named.id)) continue

        if (missed.size < 5) {
            missed.add(MissedItem(item = itemStr, quote = quoteStr))
        }
    }

    val status = if (missed.isNotEmpty() || dropped > 0) "missed" else "agrees"
    return ReaderResult(failed = false, status = status, missed = missed, dropped = dropped)
}

private val noticeRule by lazy { readRepair("notice") }
private val writtenOrderRule by lazy { readRepair("writtenOrder") }
private val requiredClauseRule by lazy { readRepair("required") }
private val clausePriceRule by lazy { readRepair("price") }
private val clauseTimeRule by lazy { readRepair("time") }
private val filingRule by lazy { readRepair("filing") }
private val bareAmountRule by lazy { readRepair("bareAmount") }
private val signatureRule by lazy { readRepair("signature") }
private val beforeWorkRule by lazy { readRepair("beforeWork") }
private val signatureExemption by lazy { readRepair("signatureExemption") }
private val missingClause by lazy { readRepair("missingClause") }
private val obligationRule by lazy { readRepair("obligation") }
private val clauseException by lazy { readRepair("clauseException") }
private val clauseOptional by lazy { readRepair("clauseOptional") }
private val clauseDiscussion by lazy { readRepair("clauseDiscussion") }
private val clauseWords = Regex("""[\p{L}\p{M}\p{N}]+(?:['\u2019-][\p{L}\p{M}\p{N}]+)*""")
private val bareClauseStatus = Regex(
    """^(?:(?:status|approval)\s*:\s*|(?:the )?(?:change(?: order)?|variation|request|order|work) (?:(?:is|was|has been) )?)?""" +
        """(?:not |already |now |still )?(?:approved|accepted|rejected|declined|pending|signed|unsigned|cancelled|canceled|completed|done|in progress|on hold|awaiting approval|no decision)$""",
    RegexOption.IGNORE_CASE,
)
private val clauseUnitBreak = Regex("""[;!?]|\.(?!\p{Nd})|\b(?:but|whereas)\b""", RegexOption.IGNORE_CASE)
private val clauseEndMarks = charArrayOf(';', '.', '!', '?')
private val clauseContent = Regex("""[\p{L}\p{N}]""")
private const val clauseWhitespace = """[\u0009-\u000D\u0085\p{Z}]+"""
private const val clauseWord = """[\p{L}\p{M}\p{Nl}\p{Nd}\p{Pc}\u200C\u200D]"""
private val noticePeriod = Regex(
    """(?<!$clauseWord)(?:within|no later than|not later than|at most|no more than)$clauseWhitespace""" +
        """(\p{Nd}{1,3}|[a-z]+(?:[ -][a-z]+){0,3}?)$clauseWhitespace(?:calendar$clauseWhitespace)?days?(?!$clauseWord)""",
    RegexOption.IGNORE_CASE,
)
private val clauseSpace = Regex(clauseWhitespace)
private val clauseBreak = Regex(
    """[!?,;]|\.(?!\p{Nd})|(?<!$clauseWord)(?:and|then)$clauseWhitespace""" +
        """(?=(?:start|begin|finish|complete|perform|proceed|carry out)(?!$clauseWord))""",
    RegexOption.IGNORE_CASE,
)
private val noticeNotRequired = Regex("""\b(?:no notice|need not|not required to|must not)\b""", RegexOption.IGNORE_CASE)

/** Keep the source's actual spacing and take the first copy if it occurs more than once. */
private fun clauseQuote(clause: String, quote: String): kotlin.text.MatchResult? {
    if (!quoteOk(clause, quote)) return null
    for (text in listOf(quote.trim(), quote.trim().trim(*BARE_PUNCT))) {
        if (text.length < 3) continue
        val literal = text.split(clauseSpace).joinToString(clauseWhitespace) { Regex.escape(it) }
        val found = Regex("""(?<![\p{L}\p{M}\p{N}])$literal(?![\p{L}\p{M}\p{N}])""", RegexOption.IGNORE_CASE).find(clause)
        if (found != null && quoteOk(clause, found.value)) return found
    }
    return null
}

private fun noticeDays(quote: String, before: String): Long? {
    // The count comes from the quote itself, and must use the same unit as the card.
    val period = noticePeriod.findAll(quote).singleOrNull() ?: return null
    val context = (before + quote.substring(0, period.range.first)).split(clauseBreak).last()
    if (!noticeRule.containsMatchIn(context) || noticeNotRequired.containsMatchIn(context)) return null
    val words = quantityTokens(period.groupValues[1])
    val (qty, end) = countAt(words, 0)
    if (qty == null || end != words.size || qty % 1000 != 0L) return null
    return (qty / 1000).takeIf { it in 1..120 }
}

fun checkClauseCards(raw: String, clause: String): ClauseCardsResult {
    val fail = ClauseCardsResult(failed = true, cards = emptyList(), dropped = 0)
    val parsed = parseJson(raw, "cards") as? JsonObject ?: return fail
    if (parsed["cards"] !is JsonArray) return fail

    if (!guard.check("clause-cards.schema.json", parsed).ok) return fail
    var dropped = 0

    val kinds = mutableSetOf<String>()
    val cards = mutableListOf<ClauseCardOut>()

    for (itemElem in (parsed["cards"] as JsonArray)) {
        val itemObj = itemElem as? JsonObject ?: continue
        val kind = itemObj["kind"]?.jsonPrimitive?.content ?: ""
        val found = clauseQuote(clause, itemObj["quote"]?.jsonPrimitive?.content.orEmpty())
        val days = itemObj["days"]?.jsonPrimitive?.longOrNull
        if (found == null || (kind != "notice_within_days" && days != null)) {
            dropped++
            continue
        }
        val quote = found.value
        val beforeQuote = clause.substring(0, found.range.first)
        val prefix = beforeQuote.split(clauseUnitBreak).last()
        val suffix = if (quote.last() in clauseEndMarks) "" else clause.substring(found.range.last + 1).split(clauseUnitBreak).first()
        val unit = prefix + quote + suffix
        if (clauseException.containsMatchIn(unit) && clauseContent.containsMatchIn(prefix + suffix) ||
            clauseOptional.containsMatchIn(unit) ||
            clauseDiscussion.containsMatchIn(unit) && !obligationRule.containsMatchIn(unit)
        ) {
            dropped++
            continue
        }
        val key = normQuote(quote).trimEnd('.', ',', ';', ':', '!', '?')
        if (clauseWords.findAll(key).take(2).count() < 2 || bareClauseStatus.matches(key)) {
            dropped++
            continue
        }
        val statedDays = noticeDays(quote, beforeQuote)
        val proposed = mutableListOf<ClauseCardOut>()
        if (kind == "notice_within_days") {
            if (statedDays != null && (days == null || days == statedDays)) proposed.add(ClauseCardOut(kind, quote, statedDays))
        } else if (statedDays != null && kind == "written_order" && !writtenOrderRule.containsMatchIn(quote)) {
            proposed.add(ClauseCardOut("notice_within_days", quote, statedDays))
        } else if (!bareAmountRule.matches(key) && (!missingClause.matches(key) || obligationRule.containsMatchIn(key))) {
            if (requiredClauseRule.containsMatchIn(quote)) {
                if (clausePriceRule.containsMatchIn(quote)) proposed.add(ClauseCardOut("price_stated", quote))
                if (clauseTimeRule.containsMatchIn(quote)) proposed.add(ClauseCardOut("time_stated", quote))
            }
            if (filingRule.containsMatchIn(quote)) proposed.add(ClauseCardOut("other", quote))
            val wrongWriting = kind == "written_order" && !writtenOrderRule.containsMatchIn(quote) &&
                (noticeRule.containsMatchIn(quote) || proposed.isNotEmpty())
            val wrongImpact = kind == "price_stated" && proposed.any { it.kind == "time_stated" } && !clausePriceRule.containsMatchIn(quote) ||
                kind == "time_stated" && proposed.any { it.kind == "price_stated" } && !clauseTimeRule.containsMatchIn(quote)
            val wrongSignature = kind == "signed_before_work" &&
                (!signatureRule.containsMatchIn(quote) || !beforeWorkRule.containsMatchIn(quote) || signatureExemption.containsMatchIn(quote))
            if (!wrongWriting && !wrongImpact && !wrongSignature && !(kind == "other" && proposed.isNotEmpty())) proposed.add(ClauseCardOut(kind, quote))
        }
        val before = cards.size
        for (card in proposed) {
            val unique = if (card.kind == "other") "other:$key" else card.kind
            if (cards.size < 8 && kinds.add(unique)) cards.add(card)
        }
        if (before == cards.size) dropped++
    }

    return ClauseCardsResult(failed = false, cards = cards, dropped = dropped)
}

internal const val CLIENT_FIELDS_SCHEMA = "client-fields.schema.json"
internal val clientFieldKeys = listOf("name", "siteAddress", "phone", "email")

fun checkClientFields(raw: String, line: String): ClientFieldsResult = checkClientFields(parseJson(raw), line)

internal fun checkClientFields(parsed: JsonElement?, line: String): ClientFieldsResult {
    if (parsed !is JsonObject || !guard.check(CLIENT_FIELDS_SCHEMA, parsed).ok) {
        return ClientFieldsResult(fields = ClientFields(), leftOut = emptyList(), nothingFilled = true)
    }
    val hay = normQuote(line)
    val leftOut = mutableListOf<String>()
    fun keep(key: String, valid: (String) -> Boolean): String {
        val value = parsed.getValue(key).jsonPrimitive.content.trim()
        if (value.isEmpty()) return ""
        val stated = if (key == "siteAddress") withoutAccessNote(value) else value
        val found = hay.contains(normQuote(value)) || (stated != value && hay.contains(normQuote(stated)))
        val kept = if (key == "siteAddress") checkedSite(stated, line) else value
        if (found && !placeholder.matches(normQuote(kept)) && valid(kept) &&
            ((key != "phone" && key != "email") || !deniedContact(line, kept))
        ) return kept
        leftOut.add(key)
        return ""
    }
    val fields = ClientFields(
        name = keep("name") { CLIENT_LETTER.containsMatchIn(it) && '@' !in it && !PHONE_INSIDE.containsMatchIn(it) },
        siteAddress = keep("siteAddress") {
            CLIENT_LETTER.containsMatchIn(it) && ADDRESS_NUMBER.containsMatchIn(it) && '@' !in it && !ACCESS_NOTE.containsMatchIn(it)
        },
        phone = keep("phone") { PHONE_PATTERN.matches(it) && it.count { c -> c in '0'..'9' } >= 7 },
        email = keep("email") { EMAIL_PATTERN.matches(it) },
    )
    return ClientFieldsResult(fields = fields, leftOut = leftOut, nothingFilled = fields == ClientFields())
}

private val introWord = Regex("""[\p{L}\p{M}\p{N}]+""")
private val introPunctuation = Regex("[.!?]")
private val introEnd = Regex("[.!?]$")
private val unfinishedIntro = Regex("""(?:,|\b(?:and|or))$""", RegexOption.IGNORE_CASE)
private val introStart = Regex("""^we\s+will\s+""", RegexOption.IGNORE_CASE)
private val introItemBreak = Regex("""[,;]|\b(?:and|or|then)\b""", RegexOption.IGNORE_CASE)
private val introExcluded by lazy { readRepair("introExcluded") }
private val noteWords by lazy {
    Shared.json("rules/client-note-words.json").mapValues { (_, value) ->
        value.jsonArray.map { it.jsonPrimitive.content }.toSet()
    }
}

private fun introWords(text: String) = introWord.findAll(text.lowercase()).map { it.value }.toList()
private val introWorkBreak = Regex("""\s+/\s+|\r?\n""")
private val actionSpelling by lazy {
    readRepairs.getValue("actionSpelling").jsonObject.mapValues { it.value.jsonPrimitive.content }
}
private fun actionPosition(words: List<String>, at: Int) = at == 0 || words[at - 1] in listOf("and", "then")

private fun joinIntroWorks(text: String, work: List<List<String>>): String {
    if (work.size < 2 || work.any { it.isEmpty() }) return text
    val terms = introWord.findAll(text).toList()
    val words = terms.map { it.value.lowercase() }
    if (words.take(2) != listOf("we", "will")) return text
    var at = 2
    val joins = mutableListOf<Int>()
    for ((i, part) in work.withIndex()) {
        if (i > 0) {
            if (words.getOrNull(at) == "and") at++
            else terms.getOrNull(at)?.let { joins.add(it.range.first) }
        }
        if (!part.indices.all { j -> words.getOrNull(at + j) == part[j] }) return text
        at += part.size
    }
    if (at != terms.size) return text
    val joined = StringBuilder(text)
    for (index in joins.asReversed()) joined.insert(index, "and ")
    return joined.toString()
}

private fun repeatsIntroWork(text: String): Boolean {
    val seen = mutableSetOf<String>()
    val install = noteWords.getValue("installationWords")
    for (part in text.replace(introStart, "").split(introItemBreak)) {
        val words = introWords(part).filterNot { it in listOf("a", "an", "the") }
            .map { if (it in install) "install" else stem(it) }
        if (words.isEmpty()) continue
        if (!seen.add(words.joinToString(" "))) return true
        for (size in 2..words.size / 2) {
            for (at in 0..words.size - size * 2) {
                if ((0 until size).all { words[at + it] == words[at + size + it] }) return true
            }
        }
    }
    return false
}

fun checkIntro(raw: String, works: List<String>): IntroCheckResult {
    val workParts = works.flatMap { it.split(introWorkBreak) }.map(::introWords)
    val text = joinIntroWorks(plain(raw.trim()), workParts)
    val sentence = text.replace(introEnd, "").trimEnd()
    val proposedWork = sentence.replace(introStart, "")
    if (!introOk(text) || introPunctuation.containsMatchIn(sentence) || unfinishedIntro.containsMatchIn(sentence) ||
        (introStart.containsMatchIn(sentence) && introExcluded.containsMatchIn(proposedWork)) ||
        proposedWork.split(introItemBreak).any { placeholder.matches(normQuote(it)) } ||
        dropsNegation(text, works.joinToString("\n")) || repeatsIntroWork(sentence)
    ) {
        return IntroCheckResult(false, text)
    }
    val words = introWords(text)
    val work = workParts.flatten().map(::stem).toSet()
    val connecting = noteWords.getValue("connectingWords")
    val supply = noteWords.getValue("supplyWords")
    val install = noteWords.getValue("installationWords")
    val installation = install.any { it in work }
    // Permit known spelling fixes in action positions only, with the same next word.
    val actionFixes = buildSet {
        for (part in workParts) for ((index, word) in part.withIndex()) {
            val correction = actionSpelling[word]
            val next = part.getOrNull(index + 1)
            if (correction != null && next != null && actionPosition(part, index)) add("$correction $next")
        }
    }
    // Content words must come from work labels. A fixture named as the work object can stay.
    val ok = words.any { it !in connecting } && words.withIndex().all { (i, word) ->
        word !in supply && (word in connecting || stem(word) in work || installation && word in install ||
            (i == 2 && words.take(2) == listOf("we", "will") || actionPosition(words, i)) &&
                "$word ${words.getOrNull(i + 1)}" in actionFixes)
    }
    return IntroCheckResult(ok, text)
}

private val summaryStatus by lazy { readRepair("summaryStatus") }
private val summaryFinal by lazy { readRepair("summaryFinal") }
private val summaryAgreement by lazy { readRepair("summaryAgreement") }
private const val requesterRole = """(homeowner|contractor|customer|client|owner)s?\b"""
private val summaryRequester = Regex(
    """\b(?:requested\s+by|asked\s+by|at\s+(?:the\s+)?request\s+of|per)\s+(?:(?:the|a|an|our|their|this)\s+)?""" + requesterRole +
        """|\b""" + requesterRole + """(?:\s+(?:(?:has|had)\s+)?(?:request(?:ed|s)?|ask(?:ed|s))\b|['\u2019]s\s+request\b)""",
    RegexOption.IGNORE_CASE,
)
private val summarySentence = Regex("""[\s\S]+?(?:[.!?]+["'\u2019\u201D)\]]*(?=\s|$)|$)""")
private val uncertainRequest = Regex("""\b(?:no|not|never|if|whether)\s+(?:(?:the|a|an|our|their|this)\s+)?$""", RegexOption.IGNORE_CASE)

fun summaryClaimsAllowed(text: String, allSigned: Boolean): Boolean =
    !summaryFinal.containsMatchIn(text) && (allSigned || !summaryAgreement.containsMatchIn(text))

fun checkSummaryIntro(raw: String, allSigned: Boolean = false, signedWorks: List<String> = emptyList()): IntroCheckResult {
    val text = raw.trim()
    val n = text.codePointCount(0, text.length)
    val ok = n in 1..400 && introOk(text.take(240)) && !SUMMARY_BAD.containsMatchIn(text)
    if (!ok || summaryStatus.containsMatchIn(text) || !summaryClaimsAllowed(text, allSigned)) return IntroCheckResult(false, text)
    val supportedRoles = signedWorks.flatMap { work ->
        summaryRequester.findAll(work)
            .filterNot { uncertainRequest.containsMatchIn(work.substring(0, it.range.first)) }
            .map { (it.groups[1] ?: it.groups[2]!!).value.lowercase() }
            .toList()
    }.toSet()
    val kept = summarySentence.findAll(text).map { it.value }.filter { sentence ->
        summaryRequester.findAll(sentence).all { (it.groups[1] ?: it.groups[2]!!).value.lowercase() in supportedRoles }
    }.joinToString("").trim()
    return IntroCheckResult(ok = kept.isNotEmpty(), text = kept)
}

fun buildJobSummary(intro: String, orders: List<SummaryOrder>, currency: Currency): String {
    val total = sum(orders.map { it.totalCents })
    val days = sum(orders.map { it.days })
    val n = orders.size
    val verb = if (n == 1) "signed change" else "signed changes"
    val money = if (total < 0L) {
        "${if (n == 1) "reduces" else "reduce"} the price by ${fmtMoney(-total, currency)}"
    } else {
        "${if (n == 1) "adds" else "add"} ${fmtMoney(total, currency)} to the price"
    }
    var out = "${intro.trim()} $n $verb $money and ${daysPhrase(days)} to the job."

    fun len(s: String) = s.codePointCount(0, s.length)

    for (i in orders.indices) {
        val o = orders[i]
        val row = " ${o.label}: ${o.works}, ${fmtDelta(o.totalCents, currency)}."
        val last = i == orders.size - 1
        val room = SUMMARY_MAX - (if (last) 0 else SUMMARY_TAIL.length + 1)
        if (len(out + row) > room) {
            return "$out $SUMMARY_TAIL"
        }
        out += row
    }
    return out
}
