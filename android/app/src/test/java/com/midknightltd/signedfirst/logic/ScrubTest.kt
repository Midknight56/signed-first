package com.midknightltd.signedfirst.logic

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.BeforeClass
import org.junit.Test
import kotlin.test.assertEquals

class ScrubTest {
    companion object {
        @BeforeClass
        @JvmStatic
        fun setUp() {
            TestShared.install()
        }
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val fixture = TestShared.fixture("scrub.cases.json")

    @Test
    fun testScrubCases() {
        val cases = fixture.getValue("cases").jsonArray.map { it.jsonObject }
        for (c in cases) {
            val id = c.getValue("id").jsonPrimitive.content
            val text = c.getValue("text").jsonPrimitive.content
            val ctx = json.decodeFromJsonElement<ScrubContext>(c.getValue("ctx"))
            val expected = c.getValue("out").jsonPrimitive.content

            val result = scrub(text, ctx)
            assertEquals(expected, result, "Scrub case $id")

            // S13 twice equals once
            val resultTwice = scrub(result, ctx)
            assertEquals(result, resultTwice, "S13 twice equals once: $id")
        }
    }

    @Test
    fun testNormQuoteCases() {
        val cases = fixture.getValue("normQuote").jsonArray.map { it.jsonObject }
        for (c in cases) {
            val haystack = c.getValue("haystack").jsonPrimitive.content
            val quote = c.getValue("quote").jsonPrimitive.content
            val expectedPass = c.getValue("pass").jsonPrimitive.boolean

            assertEquals(expectedPass, quotePasses(haystack, quote), "quote \"$quote\"")
        }
    }

    @Test
    fun testNormQuoteFoldsCaseQuotesSpaces() {
        assertEquals("the's a", normQuote("  The’s \n A  "))
    }
}
