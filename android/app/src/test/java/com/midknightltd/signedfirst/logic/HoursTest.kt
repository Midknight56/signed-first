package com.midknightltd.signedfirst.logic

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.BeforeClass
import org.junit.Test
import kotlin.test.assertEquals

class HoursTest {
    companion object {
        @BeforeClass
        @JvmStatic
        fun setUp() {
            TestShared.install()
        }
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val fixture = TestShared.fixture("hours.cases.json")

    @Test
    fun testStatedMinutesCases() {
        val cases = fixture.getValue("cases").jsonArray.map { it.jsonObject }
        for (c in cases) {
            val source = c.getValue("source").jsonPrimitive.content
            val qtyMilli = c.getValue("qtyMilli").jsonPrimitive.long
            val expected = json.decodeFromJsonElement<Stated>(c.getValue("out"))

            val actual = statedMinutes(source, qtyMilli)
            assertEquals(expected, actual, "\"$source\"")
        }
    }

    @Test
    fun testCreditPhrases() {
        val cases = fixture.getValue("credit").jsonArray.map { it.jsonObject }
        for (c in cases) {
            val source = c.getValue("source").jsonPrimitive.content
            val expected = c.getValue("credit").jsonPrimitive.boolean

            val actual = hasCreditPhrase(source)
            assertEquals(expected, actual, "credit \"$source\"")
        }
    }
}
