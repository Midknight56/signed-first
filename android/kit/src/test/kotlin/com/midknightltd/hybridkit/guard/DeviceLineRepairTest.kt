package com.midknightltd.hybridkit.guard

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

@RunWith(Parameterized::class)
class DeviceLineRepairTest(private val id: String, private val row: JsonObject) {
    private val guard = SchemaGuard { salvageFixture("line-reads/$it") }

    @Test fun repairsBeforeTheAppChecks() {
        val file = row.getValue("schema").jsonPrimitive.content
        val raw = row.getValue("raw").jsonPrimitive.content
        val labels = row["labels"]?.jsonObject.orEmpty().mapValues { (_, list) ->
            list.jsonArray.map { it.jsonPrimitive.content }
        }
        val result = guard.salvageDeviceText(file, raw, labels)
        val repaired = assertIs<SalvageResult.Ok>(result, id)
        assertEquals(row.getValue("value"), repaired.value, id)
        val leftOut = row.getValue("leftOut").jsonArray.map {
            val entry = it.jsonObject
            LeftOut(entry.getValue("path").jsonPrimitive.content, entry.getValue("raw"))
        }
        assertEquals(leftOut, repaired.leftOut, id)
    }

    @Test fun keepsTheExistingJsonRoute() {
        val file = row.getValue("schema").jsonPrimitive.content
        val raw = row.getValue("raw").jsonPrimitive.content
        val existing = guard.shape(file, raw)?.let { guard.salvageDeviceAnswer(file, it) }
        assertEquals(existing, guard.salvageDeviceText(file, raw), id)
        if (id == "fields-03") {
            val lines = Json.parseToJsonElement(raw).jsonObject.entries.joinToString("\n") { (key, value) ->
                "$key: ${value.jsonPrimitive.content}"
            }
            assertNull(guard.salvageDeviceText(file, lines, mapOf("object_name" to listOf("object_name"))))
        }
    }

    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun replies(): List<Array<Any>> = Json.parseToJsonElement(salvageFixture("line-reads/replies.json"))
            .jsonArray.map { entry ->
                val row = entry.jsonObject
                arrayOf(row.getValue("id").jsonPrimitive.content, row)
            }
    }
}
