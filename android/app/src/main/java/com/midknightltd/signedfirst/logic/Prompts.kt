package com.midknightltd.signedfirst.logic

import kotlinx.serialization.Serializable

// Prompt builders (spec 6.4): the only code that makes text for a model. Their facts have no field for a client,
// a job, a signature or a price book.

typealias PromptFeature = String

data class PromptLineRow(
    val work: String,
    val source: String,
)

data class PromptFacts(
    val ask: String? = null,
    val trades: List<Trade>? = null,
    val works: List<String>? = null,
    val lineRows: List<PromptLineRow>? = null,
    val clause: String? = null,
    val line: String? = null,
)

data class BuiltPrompt(
    val feature: PromptFeature,
    val instructions: String,
    val input: String,
    val text: String,
)

const val JOB_SUMMARY_MAX_ORDERS = 20
const val JOB_SUMMARY_WORKS_CHARS = 120

/** One order for the job summary prompt: only its works go up, never its label or number (spec 5.6 Input). */
data class SummaryWork(val number: Long, val status: String, val works: String)

/** The works of the newest 20 signed orders, newest first (web jobSummaryWorks, domain/prompts.ts). */
fun jobSummaryWorks(orders: List<SummaryWork>): List<String> =
    orders.filter { it.status == "signed" }.sortedByDescending { it.number }.take(JOB_SUMMARY_MAX_ORDERS).map { it.works }

// The scope draft is read as text and checked by code. A tool call (price_line) does not run in the mode it uses:
// the on device model has no function calling and the SDK does not fall back to the cloud.
private val PROMPT_FEATURES = setOf("scope_draft", "client_line", "client_summary", "second_reader", "clause_cards", "job_summary")

private val USER_FIELDS = Regex("""\{\{(ASK|WORKS|CLAUSE|LINE)\}\}""")
private val PLACEHOLDER = Regex("""\{\{([A-Z_]+)\}\}""")

val OUTPUT_SCHEMA: Map<String, String> = mapOf(
    "scope_draft" to "scope-draft.schema.json",
    "second_reader" to "second-reader.schema.json",
    "clause_cards" to "clause-cards.schema.json",
    "job_summary" to "plain-text",
)

@Serializable
data class RequestEnvelope(
    val version: Long = 1L,
    val feature: String,
    val instructions: String,
    val input: String,
    val outputSchemaId: String,
    val models: List<String>,
    val targetRevision: Long,
    val consentVersion: Long = 1L,
)

private fun loadTemplate(name: String): String =
    Shared.text("prompts/$name.txt").replace("\r\n", "\n")

private fun split(template: String): Pair<String, String> {
    val lines = template.split('\n')
    var at = lines.indexOfFirst { USER_FIELDS.containsMatchIn(it) }
    if (at > 0 && lines[at - 1].trim().endsWith(':')) {
        at -= 1
    }
    val instructions = lines.subList(0, at).joinToString("\n") + "\n"
    val input = lines.subList(at, lines.size).joinToString("\n")
    return Pair(instructions, input)
}

private fun fill(s: String, values: Map<String, String>): String {
    return PLACEHOLDER.replace(s) { m ->
        val k = m.groupValues[1]
        values[k] ?: throw IllegalArgumentException("no value for $k")
    }
}

private fun takeCodePoints(s: String, n: Int): String {
    var count = 0
    var offset = 0
    while (offset < s.length && count < n) {
        offset = s.offsetByCodePoints(offset, 1)
        count++
    }
    return s.substring(0, offset)
}

fun buildPrompt(feature: PromptFeature, f: PromptFacts): BuiltPrompt {
    val trades = (f.trades ?: emptyList()).joinToString(", ")
    require(feature in PROMPT_FEATURES) { "$feature has no prompt on Android" }

    val works = when (feature) {
        "job_summary" -> (f.works ?: emptyList()).take(JOB_SUMMARY_MAX_ORDERS).map { "- ${takeCodePoints(it, JOB_SUMMARY_WORKS_CHARS)}" }
        "second_reader" -> (f.lineRows ?: emptyList()).map { "- ${it.work} (from: \"${it.source}\")" }
        else -> (f.works ?: emptyList()).map { "- $it" }
    }

    val values = mapOf(
        "TRADE_IDS" to trades,
        "ASK" to (f.ask ?: ""),
        "WORKS" to works.joinToString("\n"),
        "CLAUSE" to (f.clause ?: ""),
        "LINE" to (f.line ?: ""),
    )

    val parts = split(loadTemplate(feature))
    val instructions = fill(parts.first, values)
    val input = fill(parts.second, values)
    return BuiltPrompt(feature, instructions, input, instructions + input)
}

fun estimateTokens(text: String): Long {
    return (text.length + 2) / 3L
}

fun buildEnvelope(p: BuiltPrompt, models: List<String>, targetRevision: Long): RequestEnvelope {
    val schemaId = OUTPUT_SCHEMA[p.feature] ?: throw IllegalArgumentException("${p.feature} never goes to the cloud")
    return RequestEnvelope(
        version = 1L,
        feature = p.feature,
        instructions = p.instructions,
        input = p.input,
        outputSchemaId = schemaId,
        models = models.toList(),
        targetRevision = targetRevision,
        consentVersion = 1L,
    )
}

fun envelopeBytes(e: RequestEnvelope): Long {
    return (e.instructions + e.input).toByteArray(Charsets.UTF_8).size.toLong()
}
