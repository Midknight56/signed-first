package com.midknightltd.signedfirst.data

import com.midknightltd.signedfirst.logic.Shared
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive

/** Remote Config defaults for the real start: shared/rules/model-defaults.json (a list becomes a comma list). */
fun remoteDefaults(): Map<String, String> = buildMap {
    Shared.json("rules/model-defaults.json").forEach { (k, v) ->
        when (v) {
            is JsonArray -> put(k, v.joinToString(",") { it.jsonPrimitive.content })
            is JsonPrimitive -> put(k, v.content)
            else -> {}
        }
    }
    put("cloud_enabled", "false")
}
