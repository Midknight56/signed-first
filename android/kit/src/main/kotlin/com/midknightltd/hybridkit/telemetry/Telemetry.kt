package com.midknightltd.hybridkit.telemetry

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** One parameter's rule: a whole number, an app feature, or one of the listed values. */
sealed interface ParamRule {
    data object Count : ParamRule
    data object Feature : ParamRule
    data class OneOf(val values: List<String>) : ParamRule
}

/** The app's events table (shared/tables/events.json): event name, then each parameter's rule. */
typealias EventsTable = Map<String, Map<String, ParamRule>>

/** Reads shared/tables/events.json: "int" is a count, "feature" is an app feature, and an array lists the allowed values. */
fun parseEventsTable(json: String): EventsTable = Json.parseToJsonElement(json).jsonObject.mapValues { (_, spec) ->
    (spec as JsonObject).mapValues { (_, rule) ->
        when (rule) {
            is JsonArray -> ParamRule.OneOf(rule.map { it.jsonPrimitive.content })
            is JsonPrimitive -> when (rule.content) {
                "int" -> ParamRule.Count
                "feature" -> ParamRule.Feature
                else -> ParamRule.OneOf(listOf(rule.content))
            }
            else -> ParamRule.OneOf(emptyList())
        }
    }
}

/** One logged event: a name and its values, never a time or an id. */
data class LoggedEvent(val name: String, val params: Map<String, Any>)

/** Thrown in debug builds and tests when an event or value is not in the table, or a count is out of range. */
class TelemetryRefused(why: String) : IllegalArgumentException("telemetry: $why")

/**
 * A duration as one of the app's own buckets, read from its events table, never the time itself. Each app's table
 * names its buckets ("lt1s", "1to5s", "20to60s", "gt60s"; or "lt2s", "2to10s", "10to30s", "gt30s"), so the
 * edges come from the names: "ltN" is under N seconds, "AtoB" is under B seconds, and "gtN" is more than N seconds,
 * so exactly N seconds goes to the bucket below "gtN".
 */
fun msBucket(ms: Long, buckets: List<String>): String {
    require(buckets.isNotEmpty()) { "no buckets" }
    val top = buckets.last()
    val gtEdge = Regex("""^gt(\d+)s$""").find(top)?.groupValues?.get(1)?.toLong()?.times(1000)
    for ((i, b) in buckets.withIndex()) {
        if (b == top && gtEdge != null) break
        val edge = Regex("""^(?:lt|\d+to)(\d+)s$""").find(b)?.groupValues?.get(1)?.toLong()?.times(1000)
            ?: throw IllegalArgumentException("bucket name not understood: $b")
        val lastBelowTop = gtEdge != null && i == buckets.size - 2 && edge == gtEdge
        if (ms < edge || (lastBelowTop && ms == edge)) return b
    }
    return top
}

/** The buckets the table lists for [event]'s [param] (for example "ms" or "ms_bucket"). */
fun EventsTable.buckets(event: String, param: String): List<String> =
    (this[event]?.get(param) as? ParamRule.OneOf)?.values ?: throw IllegalArgumentException("no buckets for $event.$param")

/** Web capCount: a whole number 0 to 999. */
fun capCount(n: Number): Int = Math.round(n.toDouble()).toInt().coerceIn(0, 999)

/**
 * The app's analytics, as web's createTelemetry plus guardCounts plus eventLog. Feature values must be in the
 * current [featureIds] or be model_test. Counts must be whole numbers 0 to 999 (refused when strict, capped
 * otherwise). The last [max] events are kept in memory on this device. [clear] empties the list (Delete my data).
 */
class Telemetry(
    val table: EventsTable,
    private val strict: Boolean,
    private val max: Int = 500,
    private val featureIds: () -> Collection<String> = { emptyList() },
) {
    private val list = MutableStateFlow<List<LoggedEvent>>(emptyList())
    var refused = 0
        private set

    /** The events kept on this device, oldest first. */
    val events: StateFlow<List<LoggedEvent>> get() = list

    private fun refuse(why: String): Boolean {
        refused++
        if (strict) throw TelemetryRefused(why)
        return false
    }

    /** Logs one event. Values are text or whole numbers. Returns false when the event is refused. */
    fun log(name: String, params: Map<String, Any> = emptyMap()): Boolean {
        val spec = table[name] ?: return refuse("\"$name\" is not in the events table")
        val out = LinkedHashMap<String, Any>()
        for ((k, v) in params) {
            when (val rule = spec[k] ?: return refuse("\"$name\" has no parameter \"$k\"")) {
                ParamRule.Count -> {
                    val whole = (v is Int || v is Long) || (v is Number && v.toDouble() % 1.0 == 0.0)
                    if (v !is Number || !whole) return refuse("\"$name.$k\" must be a whole number")
                    val n = v.toLong()
                    if (n < 0 || n > 999) {
                        if (strict) return refuse("\"$name.$k\" must be a count 0 to 999")
                        out[k] = capCount(n)
                    } else out[k] = n.toInt()
                }
                ParamRule.Feature -> {
                    if (v !is String || (v != "model_test" && v !in featureIds())) {
                        return refuse("\"$name.$k\" must be a registered feature")
                    }
                    out[k] = v
                }
                is ParamRule.OneOf -> {
                    if (v.toString() !in rule.values) return refuse("\"$name.$k\" must be one of ${rule.values.joinToString(", ")}")
                    out[k] = v.toString()
                }
            }
        }
        list.value = (list.value + LoggedEvent(name, out)).takeLast(max)
        return true
    }

    /** Delete my data: the kept events go with everything else. */
    fun clear() { list.value = emptyList() }
}
