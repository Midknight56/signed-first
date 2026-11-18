package com.midknightltd.signedfirst.data

import com.midknightltd.hybridkit.telemetry.Telemetry

// Analytics events (spec 4.9), as web's web/src/app/track.ts: every start has exactly one end, and every end carries
// its outcome. Events stay on this device only.

/** A started event: [end] logs `{name}_done` once with its outcome; later calls do nothing. */
class Span internal constructor(private val t: Telemetry, private val name: String) {
    var open = true
        private set

    fun end(outcome: String, params: Map<String, Any> = emptyMap()) {
        if (!open) return
        open = false
        t.log("${name}_done", params + ("outcome" to outcome))
    }
}

/** Logs `{name}_start` and returns the span that ends it. */
fun Telemetry.begin(name: String, params: Map<String, Any> = emptyMap()): Span {
    log("${name}_start", params)
    return Span(this, name)
}

/** Spec 4.9 time buckets (the events table's ms_bucket values). */
fun msBucket(ms: Long): String = when {
    ms < 2000 -> "lt2s"
    ms < 10000 -> "2to10s"
    ms <= 30000 -> "10to30s"
    else -> "gt30s"
}

/** A whole number for a count parameter, never above 999. */
fun count(n: Int): Int = n.coerceIn(0, 999)
