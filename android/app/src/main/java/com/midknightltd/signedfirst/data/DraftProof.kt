package com.midknightltd.signedfirst.data

import com.midknightltd.hybridkit.ai.KitPrompt
import com.midknightltd.hybridkit.ai.RunResult
import com.midknightltd.hybridkit.core.Side
import com.midknightltd.signedfirst.logic.PriceItem
import com.midknightltd.signedfirst.logic.PromptFacts
import com.midknightltd.signedfirst.logic.ScopeContext
import com.midknightltd.signedfirst.logic.ScrubContext
import com.midknightltd.signedfirst.logic.buildPrompt
import com.midknightltd.signedfirst.logic.checkScopeDraft
import com.midknightltd.signedfirst.logic.scrub
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/**
 * Spec 9.7 Android step 4: each ask of shared/fixtures/asks.json drafted the way the app drafts it (draftExtra):
 * the app's own scope_draft prompt from buildPrompt, the app's own checkScopeDraft on the answer, and the one retry
 * with the rule it broke when the check fails. One CSV row per run: did the answer pass the check, and the time.
 * Only the batch test calls this; the release build shrinks it away.
 */
object DraftProof {
    const val HEADER = "row_id,requested_mode,actual_source,model_name,ms,ok,check_pass,retried,retry_check_pass," +
        "lines_kept,lines_dropped,lines_expected,items_match,nothing_found_expected,error"

    data class Ask(val id: String, val ask: String, val expectedItems: List<String?>, val nothingFound: Boolean)

    /** One model call's outcome, from the router or from a fake. */
    data class Answer(val ok: Boolean, val side: String, val model: String, val ms: Long, val text: String, val error: String)

    data class Result(
        val id: String, val mode: String, val source: String, val model: String, val ms: Long, val ok: Boolean,
        val checkPass: Boolean, val retried: Boolean, val retryCheckPass: Boolean?, val linesKept: Int, val linesDropped: Int,
        val linesExpected: Int, val itemsMatch: Boolean, val nothingFound: Boolean, val error: String,
    )

    /** What the app knows when it drafts: the trades with a rate, the price book and the currency (W1, the ready workspace). */
    data class Setup(val trades: List<String>, val book: List<PriceItem>, val currency: String)

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Spec 9.1 E3 (SPEC-SIGNED-FIRST.md, the asks table): "fix it up nice", 0 lines kept, nothing to price. asks.json
     * holds only the asks with priced lines, so the batch carries E3 itself and runs all eight (lead ruling, 18 Nov).
     */
    val E3 = Ask(id = "E3", ask = "fix it up nice", expectedItems = emptyList(), nothingFound = true)

    /** The eight asks of spec 9.1: those in asks.json, plus E3 when the file does not hold it, in id order. */
    fun asks(asksJson: String): List<Ask> = fileAsks(asksJson).let { file ->
        (if (file.any { it.id == E3.id }) file else file + E3).sortedBy { it.id }
    }

    private fun fileAsks(asksJson: String): List<Ask> =
        Json.parseToJsonElement(asksJson).jsonObject.getValue("asks").jsonArray.map { it.jsonObject }.map { a ->
            Ask(
                id = a.getValue("id").jsonPrimitive.content,
                ask = a.getValue("ask").jsonPrimitive.content,
                expectedItems = a.getValue("lines").jsonArray.map { (it.jsonObject["taskItemId"] as? JsonPrimitive)?.takeIf { p -> p.isString }?.content },
                nothingFound = a["nothingFound"]?.jsonPrimitive?.booleanOrNull == true,
            )
        }

    fun setup(w1Json: String): Setup {
        val w1 = Json.parseToJsonElement(w1Json).jsonObject
        val business = w1.getValue("business").jsonObject
        val currency = business.getValue("currency").jsonPrimitive.content
        val trades = (business["tradeRates"] as? JsonObject).orEmpty().filter { it.value.jsonPrimitive.long > 0 }.keys.toList()
        val book = w1.getValue("priceBook").jsonArray.map { json.decodeFromJsonElement<PriceItem>(it).copy(currency = currency, confirmed = true) }
        return Setup(trades, book, currency)
    }

    /** Each ask [times] times, ids E1-r1, E1-r2 and so on. */
    fun repeat(asks: List<Ask>, times: Int): List<Ask> = (1..times).flatMap { n -> asks.map { it.copy(id = "${it.id}-r$n") } }.sortedBy { it.id }

    /** The prompt the app sends for this ask (draftExtra: the scrubbed words and the trades with a rate). */
    fun prompt(ask: String, setup: Setup): String =
        buildPrompt("scope_draft", PromptFacts(ask = scrub(ask, ScrubContext()), trades = setup.trades)).text

    suspend fun run(
        asks: List<Ask>,
        setup: Setup,
        mode: String,
        retryLine: String,
        call: suspend (prompt: String, side: String?) -> Answer,
        onRow: (Result) -> Unit = {},
    ): List<Result> = asks.map { a ->
        val words = scrub(a.ask, ScrubContext())
        val text = prompt(a.ask, setup)
        val ctx = ScopeContext(askScrubbed = words, tradesWithRate = setup.trades, book = setup.book, currency = setup.currency)
        val first = call(text, null)
        val r = if (!first.ok) {
            Result(a.id, mode, "NONE", first.model, first.ms, false, false, false, null, 0, 0, a.expectedItems.size, false, a.nothingFound, first.error)
        } else {
            val c1 = checkScopeDraft(first.text, ctx)
            var kept = c1
            var retried = false
            var retryPass: Boolean? = null
            var error = ""
            if (c1.failed) {
                // The app asks once more on the same side with the rule it broke (draftExtra).
                retried = true
                val again = call(retryLine.replace("{rule}", "answer only with the JSON the instructions ask for") + "\n\n" + text, first.side)
                if (again.ok) {
                    kept = checkScopeDraft(again.text, ctx)
                    retryPass = !kept.failed
                } else {
                    retryPass = false
                    error = again.error
                }
            }
            val items = if (kept.failed) emptyList() else kept.lines.map { it.taskItemId }
            Result(a.id, mode, first.side, first.model, first.ms, true, !c1.failed, retried, retryPass,
                if (kept.failed) 0 else kept.lines.size, kept.dropped, a.expectedItems.size,
                !kept.failed && items == a.expectedItems, a.nothingFound, error)
        }
        onRow(r)
        r
    }

    /** A call through the app's router, as draftExtra makes it ([side] pins the retry to the first answer's side). */
    fun routerCall(router: com.midknightltd.hybridkit.ai.HybridRouter, force: Side?): suspend (String, String?) -> Answer = { prompt, side ->
        val pin = side?.let { s -> Side.entries.firstOrNull { it.name == s } } ?: force
        when (val res = router.text(Features.SCOPE_DRAFT, KitPrompt(prompt), force = pin)) {
            is RunResult.Ok -> {
                val reply = res.reply
                Answer(true, reply.side.name, (if (reply.side == Side.DEVICE) reply.deviceModelName else reply.cloudModel).orEmpty(), reply.ms, reply.text, "")
            }
            is RunResult.Failed -> Answer(false, "NONE", res.triedModels.joinToString("|"), 0, "", "${res.failure.kind.name}: ${res.failure.message}")
        }
    }

    fun csv(results: List<Result>): String = buildString {
        append(HEADER).append('\n')
        results.forEach { append(csvLine(it)).append('\n') }
    }

    fun csvLine(r: Result): String = listOf(
        r.id, r.mode, r.source, r.model, r.ms.toString(), r.ok.toString(), r.checkPass.toString(), r.retried.toString(),
        r.retryCheckPass?.toString() ?: "", r.linesKept.toString(), r.linesDropped.toString(), r.linesExpected.toString(),
        r.itemsMatch.toString(), r.nothingFound.toString(), r.error.take(300),
    ).joinToString(",") { cell(it) }

    private fun cell(v: String): String {
        val flat = v.replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ')
        return if (flat.any { it == ',' || it == '"' } || flat != v) "\"" + flat.replace("\"", "\"\"") + "\"" else flat
    }
}
