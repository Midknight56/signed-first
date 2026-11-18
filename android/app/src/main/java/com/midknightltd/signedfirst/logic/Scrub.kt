package com.midknightltd.signedfirst.logic

import kotlinx.serialization.Serializable
import java.text.Normalizer

// The scrub and the quote test (spec 6.4). The context never reaches the model interface.

@Serializable
data class ScrubContext(
    val clientName: String? = null,
    val siteAddress: String? = null,
    val clientContact: String? = null,
    val businessName: String? = null,
)

private val EMAIL = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")
private val PHONE_A = Regex("""(?<![\d.])(?:\+?\d{1,3}[\s.-]?)?(?:\(\d{3}\)|\d{3})[\s.-]?\d{3}[\s.-]?\d{4}(?!\d)""")
private val PHONE_B = Regex("""\+\d{8,15}""")
private val ADDRESS = Regex(
    """\b\d{1,5}\s+[A-Za-z][A-Za-z']*(?:\s+[A-Za-z][A-Za-z']*){0,2}\s+(?:street|st|avenue|ave|road|rd|drive|lane|ln|crescent|cres|boulevard|blvd)\b\.?""",
    RegexOption.IGNORE_CASE
)
private const val TITLE = """(?:(?:Mr|Mrs|Ms|Miss|Dr)\.?\s+)?"""
private const val EDGE_BEFORE = """(?<![\p{L}\p{N}])"""
private const val EDGE_AFTER = """(?![\p{L}\p{N}])"""

fun escapeRegExp(s: String): String {
    val charsToEscape = setOf('.', '*', '+', '?', '^', '$', '{', '}', '(', ')', '|', '[', ']', '\\', '/', '-')
    val sb = StringBuilder()
    for (c in s) {
        if (c in charsToEscape) sb.append('\\')
        sb.append(c)
    }
    return sb.toString()
}

private fun replacePhrase(
    text: String,
    phrase: String?,
    to: String,
    optsTitle: Boolean = false,
    optsWhole: Boolean = false,
): String {
    val p = (phrase ?: "").trim()
    if (p.isEmpty()) return text
    val core = p.split(Regex("""\s+""")).joinToString("""\s+""") { escapeRegExp(it) }
    val body = if (optsWhole) "$EDGE_BEFORE$core$EDGE_AFTER" else core
    val titlePrefix = if (optsTitle) "$EDGE_BEFORE$TITLE" else ""
    val re = Regex("$titlePrefix$body", RegexOption.IGNORE_CASE)
    return re.replace(text, to)
}

fun scrub(text: String, ctx: ScrubContext): String {
    var out = EMAIL.replace(text, "[email]")
    out = PHONE_A.replace(out, "[phone]")
    out = PHONE_B.replace(out, "[phone]")
    out = ADDRESS.replace(out, "[address]")
    val site = (ctx.siteAddress ?: "").trim()
    if (site.length >= 6) out = replacePhrase(out, site, "[address]")
    val contact = (ctx.clientContact ?: "").trim()
    if (contact.length >= 6) out = replacePhrase(out, contact, if (contact.contains('@')) "[email]" else "[phone]")
    val name = (ctx.clientName ?: "").trim()
    if (name.isNotEmpty()) {
        out = replacePhrase(out, name, "the client", optsTitle = true, optsWhole = true)
        for (word in name.split(Regex("""\s+"""))) {
            if (word.codePointCount(0, word.length) >= 3) {
                out = replacePhrase(out, word, "the client", optsTitle = true, optsWhole = true)
            }
        }
        out = Regex("""the client(?:\s+the client)+""", RegexOption.IGNORE_CASE).replace(out, "the client")
    }
    val business = (ctx.businessName ?: "").trim()
    if (business.isNotEmpty()) {
        out = replacePhrase(out, business, "the contractor")
        // Decision 17 Nov: the first two or more words of the business name count too ("Tall Thistle").
        val bw = business.split(Regex("""\s+"""))
        for (k in bw.size - 1 downTo 2) {
            out = replacePhrase(out, bw.take(k).joinToString(" "), "the contractor", optsWhole = true)
        }
    }
    return out
}

fun normQuote(text: String): String {
    val nfkc = Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase()
    return nfkc
        .replace(Regex("""[‘’‚‛]"""), "'")
        .replace(Regex("""[“”„‟]"""), "\"")
        .replace(Regex("""\s+"""), " ")
        .trim()
}

private val EDGE_PUNCT_CHARS = charArrayOf('.', ',', ';', ':', '!', '?', '\'', '"', ' ')

fun quotePasses(haystack: String, quote: String): Boolean {
    val nq = normQuote(quote)
    val trimmed = nq.trimStart(*EDGE_PUNCT_CHARS).trimEnd(*EDGE_PUNCT_CHARS)
    val q = normQuote(trimmed)
    if (q.isEmpty()) return false
    return normQuote(haystack).contains(q)
}
