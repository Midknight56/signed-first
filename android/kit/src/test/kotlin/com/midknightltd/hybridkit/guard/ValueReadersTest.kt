package com.midknightltd.hybridkit.guard

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class ValueReadersTest {
    private val table = Json.parseToJsonElement(salvageFixture("value-readers.json")).jsonObject

    @Test fun numbers() {
        for (row in table.getValue("number").jsonArray) {
            val (input, units, expected) = row.jsonArray
            val text = input.jsonPrimitive.content
            assertEquals(expected.jsonPrimitive.doubleOrNull, ValueReaders.number(text, units.jsonArray.map { it.jsonPrimitive.content }), text)
        }
    }

    @Test fun dates() {
        for (row in table.getValue("date").jsonArray) {
            val (input, context, expected) = row.jsonArray
            val text = input.jsonPrimitive.content
            assertEquals(expected.jsonPrimitive.contentOrNull, ValueReaders.date(text, context.jsonPrimitive.content), text)
        }
    }

    @Test fun times() {
        for (row in table.getValue("time").jsonArray) {
            val (input, expected) = row.jsonArray
            val text = input.jsonPrimitive.content
            assertEquals(expected.jsonPrimitive.contentOrNull, ValueReaders.time(text), text)
        }
    }
}
