package com.midknightltd.signedfirst.data

import com.midknightltd.signedfirst.logic.TestShared
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Analytics privacy (spec 4.9, PRIVACY.md): every event the app logs is named in the privacy text, and no event has a
 * value that can hold free text, an id, a name or a time. The event table is shared with the web and iPhone apps.
 */
class PrivacyTest {
    private val root: File = TestShared.dir.absoluteFile.parentFile!!.canonicalFile
    private val table: Map<String, JsonObject> =
        Json.parseToJsonElement(File(TestShared.dir, "tables/events.json").readText(Charsets.UTF_8)).jsonObject
            .mapValues { it.value.jsonObject }
    private val privacy: String by lazy { File(root, "PRIVACY.md").readText(Charsets.UTF_8) }

    private val bannedKey = Regex("(^|_)(id|ids|uid|name|text|words|ask|email|phone|address|time|date|at|ts|token|key|url|note|quote|amount|cents|price)$")

    /** Event names written in the app code: logEvent("x") and the span helpers begin/within("x") ("x_start", "x_done"). */
    private fun namesInCode(): Pair<Set<String>, Int> {
        val names = sortedSetOf<String>()
        var calls = 0
        val dirs = listOf(File(root, "android/app/src/main"), File(root, "android/kit/src/main"))
        for (dir in dirs) dir.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { f ->
            val s = f.readText(Charsets.UTF_8)
            calls += Regex("""\blogEvent\(""").findAll(s).count()
            Regex("""\blogEvent\(\s*"([a-z_]+)"""").findAll(s).forEach { names += it.groupValues[1] }
        }
        return names to calls
    }

    @Test fun everyEventInTheTableIsListedInPrivacyText() {
        assertTrue(table.size > 40, "the shared event table has ${table.size} events")
        val missing = table.keys.filter { !privacy.contains("| `$it` |") }
        assertEquals(emptyList(), missing, "events missing from PRIVACY.md")
    }

    @Test fun everyEventTheAppLogsIsInTheTableSoItIsInPrivacyText() {
        val (names, calls) = namesInCode()
        assertEquals(names.size, calls, "every logEvent call names its event with a plain word, never a built up string")
        assertEquals(emptyList(), names.filter { it !in table }, "events logged but not in the table")
        assertEquals(emptyList(), names.filter { !privacy.contains("| `$it` |") }, "events logged but not in PRIVACY.md")
    }

    @Test fun noValueCanHoldFreeTextAnIdOrATime() {
        val bad = mutableListOf<String>()
        for ((name, spec) in table) for ((k, rule) in spec) {
            if (bannedKey.containsMatchIn(k)) bad += "$name.$k: the name says it may hold personal data or an id"
            if (rule is JsonPrimitive && rule.content == "int") continue
            if (rule !is JsonArray) { bad += "$name.$k: $rule is not a fixed list"; continue }
            if (rule.size == 0 || rule.size > 12) bad += "$name.$k: ${rule.size} words; a fixed list has 1 to 12"
            for (w in rule) {
                val word = (w as? JsonPrimitive)?.content.orEmpty()
                if (!Regex("^[A-Za-z0-9_]{1,24}$").matches(word)) bad += "$name.$k: \"$word\" is not a short fixed word"
            }
        }
        assertEquals(emptyList(), bad)
    }

    @Test fun theEventTableIsNotTrimmedToHideAnEvent() {
        // The privacy text lists exactly the table: no event is named there that the table does not hold.
        val listed = Regex("^\\| `([a-z_]+)` \\|", RegexOption.MULTILINE).findAll(privacy).map { it.groupValues[1] }.toSet()
        assertEquals(emptyList(), (listed - table.keys).toList(), "PRIVACY.md names events the table does not have")
    }
}
