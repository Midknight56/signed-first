package com.midknightltd.hybridkit.fake

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/**
 * Reads an app's `shared/fixtures` folder. The same files feed the web, Android and iPhone tests.
 *
 * Fake model answers: every `*.json` file under a folder (default `model`), each holding one answer object or an
 * array of them, in the [FakeAnswer] shape. A file in `<folder>/<feature>/` with no "feature" field takes the
 * folder name; with no "case" it takes the file name.
 */
class Fixtures(val root: File) {
    fun file(relative: String): File = File(root, relative)
    fun text(relative: String): String = file(relative).readText(Charsets.UTF_8)
    fun json(relative: String): JsonElement = Json.parseToJsonElement(text(relative))

    /** Golden logic cases: a file holding an array, or an object with a "cases" array. */
    fun cases(relative: String): List<JsonElement> = when (val e = json(relative)) {
        is JsonArray -> e.toList()
        is JsonObject -> (e["cases"] as? JsonArray)?.toList() ?: error("$relative has no cases array")
        else -> error("$relative is not a case file")
    }

    fun answers(folder: String = "model"): List<FakeAnswer> {
        val base = file(folder)
        if (!base.isDirectory) return emptyList()
        return base.walkTopDown().filter { it.isFile && it.extension == "json" }.sortedBy { it.path }.flatMap { f ->
            val feature = f.parentFile.takeIf { it.canonicalPath != base.canonicalPath }?.name
            parseAnswers(f.readText(Charsets.UTF_8), feature, f.nameWithoutExtension)
        }.toList()
    }

    companion object {
        /** The folder named by the `kit.fixtures` system property (set by the app's Gradle test task). */
        fun fromSystemProperty(): Fixtures? =
            System.getProperty("kit.fixtures")?.takeIf { it.isNotBlank() }?.let { Fixtures(File(it)) }

        fun parseAnswers(json: String, defaultFeature: String? = null, defaultCase: String? = null): List<FakeAnswer> {
            val root = Json.parseToJsonElement(json)
            // The web kit's shape: { "answers": [ steps ] }, steps used once each, in order.
            if (root is JsonObject && root["answers"] is JsonArray) {
                fun s(k: String) = (root[k] as? JsonPrimitive)?.contentOrNull
                val feature = s("feature") ?: defaultFeature ?: error("fake answer with no feature")
                return (root["answers"] as JsonArray).map { step(it as JsonObject, feature, s("case") ?: defaultCase, s("match")) }
            }
            val items = when (root) {
                is JsonArray -> root.map { it as JsonObject }
                is JsonObject -> listOf(root)
                else -> error("a fake answer file holds an object or an array")
            }
            return items.map { o ->
                fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
                FakeAnswer(
                    feature = s("feature") ?: defaultFeature ?: error("fake answer with no feature"),
                    case = s("case") ?: defaultCase,
                    match = s("match"),
                    side = s("side") ?: s("source"),
                    text = s("text"),
                    obj = o["obj"] ?: o["object"],
                    error = s("error"),
                    http = (o["http"] as? JsonPrimitive)?.intOrNull,
                    delayMs = (o["delayMs"] as? JsonPrimitive)?.longOrNull ?: 0,
                    times = (o["times"] as? JsonPrimitive)?.intOrNull ?: 0,
                    model = s("model"),
                    onSide = s("onSide"),
                )
            }
        }

        /** One web kit step: { text, source } or { error: { status } } or { deviceError } or { hang: true }. */
        private fun step(o: JsonObject, feature: String, case: String?, match: String?): FakeAnswer {
            fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
            val err = o["error"] as? JsonObject
            val status = (err?.get("status") as? JsonPrimitive)?.intOrNull
            val errorWord = when {
                err != null -> when (status) {
                    429 -> "rate_limited"
                    500, 503 -> "server_busy"
                    401 -> "unauthenticated"
                    403 -> "forbidden"
                    413 -> "too_big"
                    null -> "offline"
                    else -> "other"
                }
                s("deviceError") != null -> when (s("deviceError")) {
                    "busy" -> "device_busy"
                    "quota" -> "device_quota"
                    "missing" -> "device_missing"
                    "background" -> "background"
                    else -> "other"
                }
                else -> null
            }
            val hang = (o["hang"] as? JsonPrimitive)?.contentOrNull == "true"
            return FakeAnswer(
                feature = feature,
                case = case,
                match = s("match") ?: match,
                side = s("source"),
                text = s("text"),
                obj = o["obj"] ?: o["object"],
                error = errorWord,
                http = status,
                delayMs = if (hang) HANG_MS else 0,
                times = 1,
            )
        }

        /** A "hang" step waits longer than any feature's time limit. */
        const val HANG_MS = 24 * 3_600_000L
    }
}
