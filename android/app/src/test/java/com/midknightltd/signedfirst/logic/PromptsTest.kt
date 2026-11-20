package com.midknightltd.signedfirst.logic

import com.midknightltd.hybridkit.guard.SchemaGuard
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.BeforeClass
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PromptsTest {
    companion object {
        @BeforeClass
        @JvmStatic
        fun setUp() {
            TestShared.install()
        }
    }

    private val guard get() = schemaGuard()

    private val fixtureGuard = TestShared.fixture("guard.cases.json")
    private val fixtureW1 = TestShared.fixture("workspace.w1.json")
    private val trades = fixtureGuard.getValue("trades").jsonArray.map { it.jsonPrimitive.content }

    @Test
    fun testPromptBuildersHoldNoPersonalDetail() {
        val job = fixtureW1.getValue("job").jsonObject
        val business = fixtureW1.getValue("business").jsonObject
        val sctx = ScrubContext(
            clientName = job["clientName"]?.jsonPrimitive?.content,
            siteAddress = job["siteAddress"]?.jsonPrimitive?.content,
            clientContact = job["clientContact"]?.jsonPrimitive?.content,
            businessName = business["businessName"]?.jsonPrimitive?.content,
        )
        val personalAsk = "Dana Whitfield at 14 Birch Lane, call 902 555 0143 or dana@example.com: Tall Thistle will add two pot lights"
        val facts = PromptFacts(
            ask = scrub(personalAsk, sctx),
            trades = trades,
            works = listOf(scrub("Install pot lights for Dana", sctx)),
            lineRows = listOf(PromptLineRow(work = "Install pot lights", source = "add two pot lights")),
            clause = scrub("The Owner Dana Whitfield must sign. " + "x".repeat(10), sctx),
            line = "ignored",
        )
        val features = listOf("scope_draft", "client_summary", "second_reader", "clause_cards", "job_summary")
        val badWords = listOf("Dana", "Whitfield", "902 555 0143", "example.com", "Birch", "strokes", "Tall Thistle")
        val placeholderRegex = Regex("""\{\{[A-Z_]+\}\}""")

        for (f in features) {
            val p = buildPrompt(f, facts)
            for (bad in badWords) {
                assertFalse(p.text.contains(bad), "$f should not contain $bad")
            }
            assertFalse(placeholderRegex.containsMatchIn(p.text), "$f should not contain placeholders")
            assertEquals(p.instructions + p.input, p.text, "$f text should be instructions + input")
        }
    }

    @Test
    fun testPromptBuildersStayUnder3000EstimatedTokens() {
        val big = PromptFacts(
            ask = "a".repeat(600),
            trades = trades,
            works = (1..20).map { "w".repeat(120) },
            lineRows = (1..12).map { PromptLineRow(work = "w".repeat(120), source = "s".repeat(200)) },
            clause = "c".repeat(6000),
            line = "l".repeat(200),
        )
        val features = listOf("scope_draft", "client_summary", "second_reader", "clause_cards", "job_summary")
        for (f in features) {
            val p = buildPrompt(f, big)
            val tokens = estimateTokens(p.text)
            assertTrue(tokens < 3000L, "$f tokens ($tokens) should be < 3000")
        }
    }

    @Test
    fun testClientLineTakesRawLine() {
        val facts = PromptFacts(line = "ignored")
        val p = buildPrompt("client_line", facts)
        assertTrue(p.text.contains("\"\"\"ignored\"\"\""))
    }

    @Test
    fun testRequestEnvelope() {
        val p = buildPrompt("scope_draft", PromptFacts(ask = "add two pot lights in the hall", trades = listOf("electrical")))
        val e = buildEnvelope(p, listOf("gemini-3.5-flash-lite", "gemini-4-hydrogen"), 3L)

        val check = guard.checkObject("request-envelope.schema.json", RequestEnvelope.serializer(), e)
        assertTrue(check.ok, "request envelope schema check failed: ${check.errors}")

        val expectedBytes = (p.text).toByteArray(Charsets.UTF_8).size.toLong()
        assertEquals(expectedBytes, envelopeBytes(e))

        val clientPrompt = buildPrompt("client_line", PromptFacts(line = "x"))
        assertFailsWith<IllegalArgumentException> {
            buildEnvelope(clientPrompt, listOf("gemini-4-hydrogen"), 0L)
        }
    }

    /** The tool prompt asks for price_line calls, and function calling does not run in the mode the scope draft uses. */
    @Test
    fun testNoPromptAsksForAToolCall() {
        val facts = PromptFacts(ask = "add two pot lights", trades = trades)
        assertFailsWith<IllegalArgumentException> { buildPrompt("scope_draft_tools", facts) }
        for (f in listOf("scope_draft", "client_summary", "second_reader", "clause_cards", "job_summary")) {
            assertFalse(buildPrompt(f, facts).text.contains("price_line"), "$f must not ask for a tool call")
        }
    }

    /**
     * Every prompt whose answer is JSON shows that JSON's shape, keys exactly as its schema has them. Without it the
     * cloud model made up its own keys on Android and iPhone (no schema goes with the call there): the captured
     * answer in fixtures/model/scope_draft/cloud-own-shape.json, refused on both tries on his Pixel 6, 19 Nov.
     */
    @Test
    fun everyJsonPromptShowsItsAnswerShape() {
        val facts = PromptFacts(ask = "add two pot lights in the hall", trades = trades, works = listOf("Install pot lights"),
            lineRows = listOf(PromptLineRow(work = "Install pot lights", source = "add two pot lights")), clause = "Changes must be in writing.")
        for ((feature, schemaFile) in mapOf("scope_draft" to "scope-draft", "second_reader" to "second-reader", "clause_cards" to "clause-cards")) {
            val p = buildPrompt(feature, facts)
            val shapeLine = p.instructions.lines().firstOrNull { it.trimStart().startsWith("{") }
                ?: kotlin.test.fail("$feature: the prompt shows no answer shape")
            val shape = kotlinx.serialization.json.Json.parseToJsonElement(shapeLine.trim())
            val problems = shapeProblems(Shared.json("schemas/$schemaFile.schema.json"), shape, "$feature")
            assertTrue(problems.isEmpty(), problems.joinToString("\n"))
        }
    }

    @Test
    fun theCloudAnswerInItsOwnShapeStaysRefused() {
        val raw = TestShared.fixture("model/scope_draft/cloud-own-shape.json").getValue("raw").jsonPrimitive.content
        val ctx = ScopeContext(askScrubbed = "add two pot lights in the hall, client supplies fixtures, adds one day", tradesWithRate = trades, book = emptyList(), currency = "CAD")
        assertTrue(checkScopeDraft(raw, ctx).failed)
    }

    @Test
    fun theCloudAnswerAfterTheShapeLineMakesADraft() {
        val raw = TestShared.fixture("model/scope_draft/cloud-shaped.json").getValue("raw").jsonPrimitive.content
        val ctx = ScopeContext(askScrubbed = "add two pot lights in the hall, client supplies fixtures, adds one day", tradesWithRate = trades, book = emptyList(), currency = "CAD")
        val r = checkScopeDraft(raw, ctx)
        assertFalse(r.failed)
        assertEquals(1, r.lines.size)
        assertEquals(2000L, r.lines[0].qtyMilli)
        assertTrue(r.lines[0].materials.single().clientSupplies)
        assertEquals(1L, r.daysAdded)
    }

    /** Keys of [shape] against [schema], level by level: every required key there, no key the schema does not have. */
    private fun shapeProblems(schema: kotlinx.serialization.json.JsonObject, shape: kotlinx.serialization.json.JsonElement, at: String): List<String> {
        val out = mutableListOf<String>()
        when (schema["type"]?.jsonPrimitive?.content) {
            "object" -> {
                val obj = shape as? kotlinx.serialization.json.JsonObject ?: return listOf("$at: not an object")
                val props = schema["properties"]?.jsonObject ?: kotlinx.serialization.json.JsonObject(emptyMap())
                val required = schema["required"]?.jsonArray?.map { it.jsonPrimitive.content } ?: emptyList()
                for (k in required) if (k !in obj) out += "$at: missing \"$k\""
                for ((k, v) in obj) {
                    val sub = props[k]?.jsonObject
                    if (sub == null) out += "$at: \"$k\" is not in the schema" else out += shapeProblems(sub, v, "$at.$k")
                }
            }
            "array" -> {
                val arr = shape as? kotlinx.serialization.json.JsonArray ?: return listOf("$at: not a list")
                val items = schema["items"]?.jsonObject ?: return out
                if (arr.isEmpty()) out += "$at: show one item"
                arr.forEach { out += shapeProblems(items, it, "$at[]") }
            }
        }
        return out
    }
}
