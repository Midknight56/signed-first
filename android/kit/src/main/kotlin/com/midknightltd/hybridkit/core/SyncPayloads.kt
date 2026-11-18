package com.midknightltd.hybridkit.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * Sync payloads: what the Android sync writes to Cloud Firestore, saved as JSON in the format of
 * web/kit/syncPayloads.ts (docs/SYNC-PAYLOADS.md in the kit). A PC test replays the file through the Firestore rules
 * emulator with the app's real firestore.rules, so a write the rules refuse fails a test, not a phone.
 *
 * Firestore types are found by class name, so the kit needs no Firestore dependency:
 * a Timestamp or a Date is {"$timestamp": ISO}, FieldValue.serverTimestamp() is {"$serverTimestamp": true},
 * FieldValue.increment(n) is {"$increment": n}. The user id becomes "{uid}". Anything else that is not plain JSON fails.
 * Test only: called from unit tests.
 */
object SyncPayloads {
    const val FORMAT = "hybrid-sync-payloads/1"
    const val UID_TOKEN = "{uid}"

    /** One write the sync makes. `op` is "set", "merge" or "delete"; `data` is the map handed to Firestore. */
    data class Write(val kind: String, val path: String, val op: String, val data: Map<String, Any?>?)

    private val ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC)
    private val pretty = Json { prettyPrint = true; prettyPrintIndent = "  " }

    fun encode(v: Any?, uid: String): JsonElement = when (v) {
        null -> JsonNull
        is String -> JsonPrimitive(if (uid.isEmpty()) v else v.replace(uid, UID_TOKEN))
        is Boolean -> JsonPrimitive(v)
        is Int, is Long, is Short, is Byte -> JsonPrimitive((v as Number).toLong())
        is Float, is Double -> JsonPrimitive((v as Number).toDouble())
        is java.util.Date -> stamp(v.toInstant())
        is Map<*, *> -> JsonObject(v.entries.sortedBy { it.key.toString() }.associate { (k, x) -> k.toString() to encode(x, uid) })
        is List<*> -> JsonArray(v.map { encode(it, uid) })
        else -> special(v)
    }

    private fun stamp(i: Instant) = JsonObject(mapOf("\$timestamp" to JsonPrimitive(ISO.format(i))))

    private fun special(v: Any): JsonElement {
        val name = v.javaClass.name
        return when {
            name == "com.google.firebase.Timestamp" -> {
                val s = v.javaClass.getMethod("getSeconds").invoke(v) as Long
                val n = v.javaClass.getMethod("getNanoseconds").invoke(v) as Int
                stamp(Instant.ofEpochSecond(s, n.toLong()))
            }
            name.endsWith("ServerTimestampFieldValue") -> JsonObject(mapOf("\$serverTimestamp" to JsonPrimitive(true)))
            name.endsWith("NumericIncrementFieldValue") -> {
                // getOperand() is package private in firebase-firestore 27.2.0 (javap), so it is opened here.
                val n = v.javaClass.getDeclaredMethod("getOperand").apply { isAccessible = true }.invoke(v) as Number
                JsonObject(mapOf("\$increment" to if (n is Double || n is Float) JsonPrimitive(n.toDouble()) else JsonPrimitive(n.toLong())))
            }
            else -> throw IllegalArgumentException("a $name value the sync payloads format cannot save")
        }
    }

    /** The whole file as text: stable key order, two space indent, one newline at the end. */
    fun file(app: String, platform: String, writes: List<Write>, uid: String): String {
        val list = writes.map { w ->
            val m = linkedMapOf<String, JsonElement>(
                "kind" to JsonPrimitive(w.kind),
                "path" to JsonPrimitive(w.path.replace(uid, UID_TOKEN)),
                "op" to JsonPrimitive(w.op),
            )
            if (w.op != "delete") m["data"] = encode(w.data ?: emptyMap<String, Any?>(), uid)
            JsonObject(m)
        }
        val root = JsonObject(linkedMapOf(
            "format" to JsonPrimitive(FORMAT), "app" to JsonPrimitive(app),
            "platform" to JsonPrimitive(platform), "writes" to JsonArray(list),
        ))
        return stableIds(pretty.encodeToString(JsonElement.serializer(), root) + "\n")
    }

    private val UUID_RE = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
    private val ULID_RE = Regex("(?<![0-9A-Za-z])[0-9A-HJKMNP-TV-Z]{26}(?![0-9A-Za-z])")

    /**
     * Random ids change on every run, so each one becomes a fixed id of the same shape, numbered in order of first use
     * (00000000-0000-4000-8000-000000000001, ...). The same id stays the same everywhere, so a path and the id in its
     * data still agree. A ULID (26 characters, Crockford base32) becomes 00000000000000000000000001, ... the same way.
     */
    fun stableIds(text: String): String {
        val seen = linkedMapOf<String, String>()
        val uuids = UUID_RE.replace(text) { m ->
            seen.getOrPut(m.value) { "00000000-0000-4000-8000-%012d".format(seen.size + 1) }
        }
        val ulids = linkedMapOf<String, String>()
        return ULID_RE.replace(uuids) { m -> ulids.getOrPut(m.value) { "%026d".format(ulids.size + 1) } }
    }

    /**
     * Compares the saved file with what the sync writes now. With UPDATE_SYNC_PAYLOADS=1 in the environment it writes the
     * file instead. Returns null when they match (or after a write), else a message naming the file and the fix.
     */
    fun checkSaved(saved: File, now: String): String? {
        if (System.getenv("UPDATE_SYNC_PAYLOADS") == "1") {
            saved.parentFile?.mkdirs()
            saved.writeText(now)
            return null
        }
        if (!saved.exists()) return "${saved.path} does not exist. Run this test once with UPDATE_SYNC_PAYLOADS=1, then the rules tests."
        val old = saved.readText().replace("\r\n", "\n")
        return if (old == now) null else
            "${saved.path} is not what the sync writes now. Run this test with UPDATE_SYNC_PAYLOADS=1, then the rules tests, and commit the file."
    }
}
