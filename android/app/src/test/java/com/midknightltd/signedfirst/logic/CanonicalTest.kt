package com.midknightltd.signedfirst.logic

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.BeforeClass
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class CanonicalTest {
    companion object {
        @BeforeClass
        @JvmStatic
        fun setUp() {
            TestShared.install()
        }
    }

    private val fixture = TestShared.fixture("hash.cases.json")

    @Test
    fun testVectors() {
        val vectors = fixture.getValue("vectors").jsonArray.map { it.jsonObject }
        for (c in vectors) {
            val name = c.getValue("name").jsonPrimitive.content
            val value = c.getValue("value")
            val expectedCanonical = c.getValue("canonical").jsonPrimitive.content
            val expectedSha256 = c.getValue("sha256").jsonPrimitive.content

            assertEquals(expectedCanonical, canonicalJson(value), "canonical for $name")
            assertEquals(expectedSha256, sha256Hex(expectedCanonical), "sha256 for $name")
        }
    }

    @Test
    fun testRefused() {
        val refused = fixture.getValue("refused").jsonArray.map { it.jsonObject }
        for (c in refused) {
            val name = c.getValue("name").jsonPrimitive.content
            val jsonStr = c.getValue("json").jsonPrimitive.content
            val element = Json.parseToJsonElement(jsonStr)
            assertFailsWith<Exception>("refuses $name") {
                canonicalJson(element)
            }
        }
    }

    @Test
    fun testE1SignedCore() {
        val e1 = fixture.getValue("e1").jsonObject
        val strokes = e1.getValue("strokes")
        val strokesDigest = e1.getValue("strokesDigest").jsonPrimitive.content
        val core = e1.getValue("core")
        val canonical = e1.getValue("canonical").jsonPrimitive.content
        val recordHash = e1.getValue("recordHash").jsonPrimitive.content

        assertTrue(canonicalJson(strokes).isNotEmpty())
        assertEquals(strokesDigest, sha256Hex(canonicalJson(strokes)))
        assertEquals(canonical, canonicalJson(core))
        assertEquals(recordHash, sha256Hex(canonical))
    }

    @Test
    fun testParseCanonical() {
        val parsed = parseCanonical("{\"a\":\"x\",\"b\":1}")
        assertEquals("{\"a\":\"x\",\"b\":1}", canonicalJson(parsed))
        assertFailsWith<Exception> { parseCanonical("{\"b\":1,\"a\":\"x\"}") }
        assertFailsWith<Exception> { parseCanonical("{\"a\": \"x\"}") }
    }
}
