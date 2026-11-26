package com.midknightltd.hybridkit.guard

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

internal fun salvageFixture(path: String): String = checkNotNull(
    DeviceSalvageGuardTest::class.java.getResourceAsStream("/device-salvage/$path")
) { "Missing fixture $path" }.bufferedReader(Charsets.UTF_8).use { it.readText() }

class DeviceSalvageGuardTest {
    private val guard = SchemaGuard(::salvageFixture)

    @Test fun readsAFlatFieldInAConditionalAndChecksTheChosenBranch() {
        val conditional = SchemaGuard { """
            {"type":"object","properties":{"kind":{"type":"string"}},
             "if":{"properties":{"kind":{"const":"detail"}},"required":["kind"]},
             "then":{"properties":{"note":{"type":"string","minLength":1}},"required":["note"]},
             "else":{"properties":{"note":false}}}
        """.trimIndent() }
        val result = conditional.salvageDeviceText("test", "kind: detail\nnote: beside the loom", emptyMap())
        val value = Json.parseToJsonElement("""{"kind":"detail","note":"beside the loom"}""")
        assertEquals(SalvageResult.Ok(value, emptyList()), result)
        assertIs<SalvageResult.Refused>(conditional.salvageDeviceText("test", "kind: detail\nnote:", emptyMap()))
    }

    @Test fun recordedAnswersKeepTheValidValuesAndNameTheOmissions() {
        val rows = Json.parseToJsonElement(salvageFixture("phone-answers.json")).jsonArray
        assertEquals(8, rows.size)
        for (entry in rows) {
            val row = entry.jsonObject
            val name = row.getValue("name").jsonPrimitive.content
            val schema = row.getValue("schema").jsonPrimitive.content
            val raw = row.getValue("raw")
            assertFalse(guard.check(schema, raw).ok, name)
            val result = assertIs<SalvageResult.Ok>(guard.salvageDeviceAnswer(schema, raw, ::retype), name)
            assertEquals(normalNumbers(row.getValue("value")), normalNumbers(result.value), name)
            val omitted = row.getValue("leftOut").jsonArray.map {
                LeftOut(it.jsonObject.getValue("path").jsonPrimitive.content, it.jsonObject.getValue("raw"))
            }
            assertEquals(omitted, result.leftOut, name)
            assertTrue(guard.check(schema, result.value).ok, name)
        }
    }

    @Test fun reportsRawValuesAndDoesNotRetypeQuotes() {
        val raw = Json.parseToJsonElement("""{"fact":{"value":"30","quote":"30"},"rows":["20","2"],"a/b~c":true}""").jsonObject
        val result = assertIs<SalvageResult.Ok>(bounded.salvageDeviceAnswer("test.json", raw) { path, text ->
            assertFalse(path.endsWith("/quote"))
            ValueReaders.number(text, emptyList())?.let(::JsonPrimitive)
        })
        assertEquals(Json.parseToJsonElement("""{"fact":null,"rows":[2]}"""), normalNumbers(result.value))
        assertEquals(listOf(LeftOut("/fact", raw.getValue("fact")), LeftOut("/rows/0", JsonPrimitive("20")),
            LeftOut("/a~1b~0c", JsonPrimitive(true))), result.leftOut)
    }

    @Test fun dropsOnlyTheForbiddenKeyIfTheFactStillPasses() {
        val raw = Json.parseToJsonElement("""{"rows":[1],"fact":{"value":1,"quote":"1","extra":true}}""")
        val result = assertIs<SalvageResult.Ok>(bounded.salvageDeviceAnswer("test.json", raw))
        assertEquals(Json.parseToJsonElement("""{"rows":[1],"fact":{"value":1,"quote":"1"}}"""), result.value)
        assertEquals(listOf(LeftOut("/fact/extra", JsonPrimitive(true))), result.leftOut)
    }

    @Test fun refusesAnInvalidRootOrAnArrayThatStillBreaksItsBounds() {
        for (text in listOf("null", "{}", """{"rows":"two"}""", """{"rows":[20]}""", """{"rows":[1,2,3]}""")) {
            assertIs<SalvageResult.Refused>(bounded.salvageDeviceAnswer("test.json", Json.parseToJsonElement(text)), text)
        }
    }

    @Test fun enforcesConditionsAndUnionsAfterRepair() {
        val conditional = SchemaGuard {
            """{"type":"object","required":["name"],"additionalProperties":false,"properties":{
                 "name":{"type":"string"},"qty":{"anyOf":[{"type":"number","maximum":3},{"type":"null"}]}},
                 "if":{"properties":{"name":{"const":"required"}}},
                 "then":{"required":["qty"],"properties":{"qty":{"type":"number"}}}}"""
        }
        val read: DeviceValueReader = { _, text -> ValueReaders.number(text, emptyList())?.let(::JsonPrimitive) }
        val result = conditional.salvageDeviceAnswer("test.json", Json.parseToJsonElement("""{"name":"optional","qty":"10"}"""), read)
        assertEquals(Json.parseToJsonElement("""{"name":"optional","qty":null}"""), assertIs<SalvageResult.Ok>(result).value)
        assertIs<SalvageResult.Refused>(conditional.salvageDeviceAnswer("test.json",
            Json.parseToJsonElement("""{"name":"required","qty":"10"}"""), read))
    }

    private fun retype(path: String, text: String): JsonPrimitive? = when {
        path == "/watts/value" -> ValueReaders.number(text, listOf("W"))?.let(::JsonPrimitive)
        path == "/volts/value" -> ValueReaders.number(text, listOf("V"))?.let(::JsonPrimitive)
        path == "/amps/value" -> ValueReaders.number(text, listOf("A"))?.let(::JsonPrimitive)
        path == "/period_end/value" -> ValueReaders.date(text, "read")?.let(::JsonPrimitive)
        Regex("/items/[0-9]+/hours_per_day").matches(path) ->
            ValueReaders.number(text, listOf("hour", "hours", "hr", "hrs"))?.let(::JsonPrimitive)
        Regex("/days/[0-9]+/(start|end)").matches(path) -> ValueReaders.time(text)?.let(::JsonPrimitive)
        else -> null
    }

    private fun normalNumbers(value: JsonElement): JsonElement = when (value) {
        is JsonObject -> JsonObject(value.mapValues { (_, item) -> normalNumbers(item) })
        is JsonArray -> JsonArray(value.map(::normalNumbers))
        is JsonPrimitive -> if (value.isString) value else value.content.toBigDecimalOrNull()?.let {
            JsonPrimitive(it.stripTrailingZeros().toPlainString().toBigDecimal())
        } ?: value
    }

    private val bounded = SchemaGuard {
        """{"type":"object","required":["rows"],"additionalProperties":false,"properties":{
             "fact":{"type":["object","null"],"additionalProperties":false,"required":["value","quote"],
               "properties":{"value":{"type":["number","null"],"minimum":0,"maximum":10},"quote":{"type":"string","minLength":1}}},
             "rows":{"type":"array","minItems":1,"maxItems":2,"items":{"${'$'}ref":"#/${'$'}defs/row"}}},
             "${'$'}defs":{"row":{"type":"number","maximum":10}}}"""
    }
}
