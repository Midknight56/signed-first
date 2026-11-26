package com.midknightltd.signedfirst.logic

import kotlinx.serialization.json.*
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(Parameterized::class)
class MessyReadsTest(@Suppress("UNUSED_PARAMETER") id: String, private val group: String, private val row: JsonObject) {
    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun rows(): List<Array<Any>> {
            TestShared.install()
            val files = listOf("client-scope-phone-replies.json", "scope-clause-intro-phone-sweep.json")
            return files.flatMapIndexed { index, file ->
                val fixture = TestShared.fixture(file)
                fixture.keys.flatMap { group ->
                    TestShared.cases(fixture, group).map { row ->
                        val id = row.getValue("id").jsonPrimitive.content
                        arrayOf<Any>(if (index == 0) id else "earlier $id", group, row)
                    }
                }
            }
        }
    }

    @Test
    fun replay() {
        val input = row.getValue("input").jsonPrimitive.content
        val raw = row.getValue("raw").jsonPrimitive.content
        val check = row.getValue("check")
        when (group) {
            "scope" -> scope(input, raw, check.jsonObject)
            "clause" -> clause(input, raw, check.jsonObject)
            "note" -> note(raw, check.jsonPrimitive.contentOrNull)
            "summary" -> assertEquals(check.jsonPrimitive.boolean, checkSummaryIntro(raw).ok)
            else -> error("Unknown read: $group")
        }
    }

    private fun scope(input: String, raw: String, check: JsonObject) {
        val result = checkScopeDraft(raw, ScopeContext(input, emptyList(), emptyList(), "CAD"))
        assertEquals(check["failed"]?.jsonPrimitive?.boolean ?: false, result.failed)
        check["credit"]?.jsonArray?.let { assertEquals(it.map { entry -> entry.jsonPrimitive.boolean }, result.lines.map { line -> line.credit }) }
        check["work"]?.jsonArray?.let { assertEquals(it.map { entry -> entry.jsonPrimitive.content }, result.lines.map { line -> line.work }) }
        check["qty"]?.jsonArray?.let { assertEquals(it.map { entry -> entry.jsonPrimitive.long }, result.lines.map { line -> line.qtyMilli }) }
        if (result.lines.isNotEmpty()) check["days"]?.jsonPrimitive?.long?.let { assertEquals(it, result.daysAdded) }
        check["minutes"]?.jsonPrimitive?.long?.let { assertEquals(it, result.lines.firstOrNull()?.minutes) }
        check["left"]?.jsonArray?.let { assertEquals(it.map { entry -> entry.jsonPrimitive.content }, result.leftOut.map { row -> row.work }) }
        check["dropped"]?.jsonArray?.let { assertEquals(it.map { entry -> entry.jsonPrimitive.content }, result.droppedLines) }
    }

    private fun clause(input: String, raw: String, check: JsonObject) {
        val cards = checkClauseCards(raw, input).cards
        assertEquals(check.getValue("kinds").jsonArray.map { it.jsonPrimitive.content }.sorted(), cards.map { it.kind }.sorted())
        assertEquals(check["days"]?.jsonPrimitive?.long, cards.firstOrNull { it.days != null }?.days)
        check["quote"]?.jsonPrimitive?.content?.let { assertEquals(it, cards.firstOrNull()?.quote) }
        assertTrue(cards.all { it.quote in input })
    }

    private fun note(raw: String, expected: String?) {
        val works = row.getValue("works").jsonArray.map { it.jsonPrimitive.content }
        val result = checkIntro(raw, works)
        assertEquals(expected, result.text.takeIf { result.ok })
    }
}
