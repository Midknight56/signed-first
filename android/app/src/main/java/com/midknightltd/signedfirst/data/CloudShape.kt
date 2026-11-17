package com.midknightltd.signedfirst.data

import com.midknightltd.signedfirst.logic.Shared
import com.midknightltd.signedfirst.logic.schemaGuard
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** The account form of each record: only the keys its schema names, checked by SchemaGuard before write. */
object CloudShape {
    /** Top level keys that become Firestore Timestamps in the cloud. */
    val TIME_KEYS = setOf(
        "createdAt", "updatedAt", "signedAtServer", "readAt", "at",
        "nextTryAt", "claimUntil", "doneAt", "startedAt",
    )

    fun schemaFor(kind: String): String = when (kind) {
        "business" -> "business.schema.json"
        "price-item" -> "price-item.schema.json"
        "job" -> "job.schema.json"
        "order" -> "order.schema.json"
        "clause" -> "clause.schema.json"
        "erase" -> "erase.schema.json"
        else -> error("no schema for $kind")
    }

    sealed interface Result {
        data class Ok(val data: JsonObject) : Result
        data class Bad(val problems: List<String>) : Result
    }

    fun shape(kind: String, raw: JsonObject): Result {
        val file = schemaFor(kind)
        val guard = schemaGuard()
        val schemaJson = Shared.json("schemas/$file")
        val allowedKeys = schemaJson["properties"]?.jsonObject?.keys ?: raw.keys
        val filtered = JsonObject(raw.filterKeys { it in allowedKeys })
        val check = guard.check(file, filtered)
        return if (check.ok) Result.Ok(filtered) else Result.Bad(check.errors.map { "${it.path}: ${it.word} ${it.message}".trim() })
    }
}
