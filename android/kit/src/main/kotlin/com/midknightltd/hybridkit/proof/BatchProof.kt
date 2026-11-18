package com.midknightltd.hybridkit.proof

import com.midknightltd.hybridkit.ai.HybridRouter
import com.midknightltd.hybridkit.ai.KitPrompt
import com.midknightltd.hybridkit.ai.RunResult
import com.midknightltd.hybridkit.core.Clock
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** One call of a batch proof: [id] names the CSV row, [feature] the router feature id, [input] the words sent. */
data class ProofRow(val id: String, val feature: String, val input: String)

/** One CSV row. [source] is DEVICE, CLOUD or NONE (the call failed); [model] the device or cloud model name. */
data class ProofResult(
    val id: String,
    val requestedMode: String,
    val source: String,
    val model: String,
    val ms: Long,
    val ok: Boolean,
    val error: String,
)

/**
 * Runs a list of rows through the app's real router, one at a time, and writes one CSV row per call. Used by each
 * app's on phone batch test (the spec rows that need many device calls: Chalk's golden notes, Signed First's asks,
 * Highwater's 20 calls). By default every call is pinned to the device ([Side.DEVICE]), so a batch never spends the
 * cloud and a phone with no model gives failed rows that say why. [Side.ANY] lets each feature's own mode choose.
 */
object BatchProof {
    const val HEADER = "row_id,requested_mode,actual_source,model_name,ms,ok,error"

    enum class Side { DEVICE, ANY }

    suspend fun run(
        router: HybridRouter,
        rows: List<ProofRow>,
        side: Side = Side.DEVICE,
        clock: Clock = Clock.SYSTEM,
        onRow: (ProofResult) -> Unit = {},
    ): List<ProofResult> = rows.map { row ->
        val force = if (side == Side.DEVICE) com.midknightltd.hybridkit.core.Side.DEVICE else null
        val started = clock.nowMs()
        val result = try {
            val mode = force?.name ?: router.feature(row.feature).mode.name
            when (val r = router.text(row.feature, KitPrompt(row.input), force)) {
                is RunResult.Ok -> {
                    val reply = r.reply
                    val model = if (reply.side == com.midknightltd.hybridkit.core.Side.DEVICE) reply.deviceModelName else reply.cloudModel
                    ProofResult(row.id, mode, reply.side.name, model.orEmpty(), clock.nowMs() - started, true, "")
                }
                is RunResult.Failed -> ProofResult(row.id, mode, "NONE", r.triedModels.joinToString("|"),
                    clock.nowMs() - started, false, "${r.failure.kind.name}: ${r.failure.message}")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            ProofResult(row.id, force?.name ?: "", "NONE", "", clock.nowMs() - started, false,
                "${e::class.simpleName}: ${e.message}")
        }
        onRow(result)
        result
    }

    fun csv(results: List<ProofResult>): String = buildString {
        append(HEADER).append('\n')
        results.forEach { append(csvLine(it)).append('\n') }
    }

    fun csvLine(r: ProofResult): String =
        listOf(r.id, r.requestedMode, r.source, r.model, r.ms.toString(), r.ok.toString(), r.error.take(300))
            .joinToString(",") { cell(it) }

    private fun cell(v: String): String {
        val flat = v.replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ')
        return if (flat.any { it == ',' || it == '"' } || flat != v) "\"" + flat.replace("\"", "\"\"") + "\"" else flat
    }

    /**
     * Rows from a fixture file: a JSON array of objects, or one object. [textPath] is a dotted path to the words, with
     * numbers for list places ("ask", "fittings.0.note"). Objects with no words at that path are skipped.
     */
    fun rowsFromJson(json: String, feature: String, textPath: String, idKey: String = "id"): List<ProofRow> {
        val root = Json.parseToJsonElement(json)
        val items = if (root is JsonArray) root.toList() else listOf(root)
        return items.mapIndexedNotNull { i, item ->
            val obj = item as? JsonObject ?: return@mapIndexedNotNull null
            val text = at(obj, textPath) ?: return@mapIndexedNotNull null
            val id = (obj[idKey] as? JsonPrimitive)?.content ?: "row${i + 1}"
            ProofRow(id, feature, text)
        }
    }

    /** Each row [times] times, named id-r1, id-r2 and so on. */
    fun repeat(rows: List<ProofRow>, times: Int): List<ProofRow> =
        (1..times).flatMap { n -> rows.map { it.copy(id = "${it.id}-r$n") } }.sortedBy { it.id }

    private fun at(root: JsonElement, path: String): String? {
        var cur: JsonElement? = root
        for (part in path.split('.')) {
            cur = when (val c = cur) {
                is JsonObject -> c[part]
                is JsonArray -> part.toIntOrNull()?.let { c.getOrNull(it) }
                else -> null
            }
        }
        return (cur as? JsonPrimitive)?.takeIf { it.isString }?.content
    }
}
