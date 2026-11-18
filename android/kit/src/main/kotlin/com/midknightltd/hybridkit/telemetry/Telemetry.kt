package com.midknightltd.hybridkit.telemetry

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** One parameter's rule from the app's events table: a whole number, or one of the listed values. */
sealed interface ParamRule {
    data object Count : ParamRule
    data class OneOf(val values: List<String>) : ParamRule
}

/** The app's events table (shared/tables/events.json): event name, then each parameter's rule. */
typealias EventsTable = Map<String, Map<String, ParamRule>>

/** Reads shared/tables/events.json: "int" is a count, an array lists the allowed values. */
fun parseEventsTable(json: String): EventsTable = Json.parseToJsonElement(json).jsonObject.mapValues { (_, spec) ->
    (spec as JsonObject).mapValues { (_, rule) ->
        when (rule) {
            is JsonArray -> ParamRule.OneOf(rule.map { it.jsonPrimitive.content })
            is JsonPrimitive -> if (rule.content == "int") ParamRule.Count else ParamRule.OneOf(listOf(rule.content))
            else -> ParamRule.OneOf(emptyList())
        }
    }
}

/** One logged event: a name and its values, never a time or an id. */
data class LoggedEvent(val name: String, val params: Map<String, Any>)

/** Thrown in debug builds and tests when an event or value is not in the table, or a count is out of range. */
class TelemetryRefused(why: String) : IllegalArgumentException("telemetry: $why")

/** Web msBucket (web/kit/telemetry.ts): a duration as one of five buckets, never the time itself. */
fun msBucket(ms: Long): String = when {
    ms < 1000 -> "lt1s"
    ms < 5000 -> "1to5s"
    ms < 20000 -> "5to20s"
    ms <= 60000 -> "20to60s"
    else -> "gt60s"
}

/** Web capCount: a whole number 0 to 999. */
fun capCount(n: Number): Int = Math.round(n.toDouble()).toInt().coerceIn(0, 999)

/**
 * The app's analytics, as web's createTelemetry plus guardCounts plus eventLog: only events and values listed in the
 * table get through; a count must be a whole number 0 to 999 (refused when strict, capped otherwise); the last [max]
 * events are kept in memory on this device only. Nothing sends or saves them. [clear] empties the list (Delete my
 * data).
 */
class Telemetry(private val table: EventsTable, private val strict: Boolean, private val max: Int = 500) {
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
