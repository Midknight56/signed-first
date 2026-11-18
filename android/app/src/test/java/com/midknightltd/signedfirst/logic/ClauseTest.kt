package com.midknightltd.signedfirst.logic

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.BeforeClass
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ClauseTest {
    companion object {
        @BeforeClass
        @JvmStatic
        fun setUp() {
            TestShared.install()
        }
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val fixtureCases = TestShared.fixture("clause.cases.json")
    private val fixtureC1 = TestShared.fixture("clause.c1.json")

    @Test
    fun testClauseCases() {
        val c1Cards = fixtureC1.getValue("cards").jsonArray.map { json.decodeFromJsonElement<ClauseCard>(it) }
        val cases = fixtureCases.getValue("cases").jsonArray.map { it.jsonObject }
        for (c in cases) {
            val id = c.getValue("id").jsonPrimitive.content
            val status = c.getValue("status").jsonPrimitive.content
            val askedOn = c.getValue("askedOn").jsonPrimitive.content
            val signedOn = c["signedOn"]?.jsonPrimitive?.content
            val today = c.getValue("today").jsonPrimitive.content
            val expectedMet = c.getValue("met").jsonArray.map { it.jsonPrimitive.content }
            val expectedShownAs = c["shownAs"]?.jsonArray?.map { it.jsonPrimitive.content }
            val expectedDaysApart = c["daysApart"]?.jsonPrimitive?.long

            val order = ClauseOrderFacts(status = status, askedOn = askedOn, signedOn = signedOn)
            val out = checkClause(c1Cards, order, today)

            assertEquals(expectedMet, out.results.map { it.met }, "$id met")
            if (expectedShownAs != null) {
                assertEquals(expectedShownAs, out.results.map { it.shownAs }, "$id shownAs")
            }
            assertEquals(expectedDaysApart, out.noticeDaysApart, "$id daysApart")

            val jsonStr = json.encodeToString(out)
            assertFalse(Regex("""\d+ of \d+""").containsMatchIn(jsonStr), "$id no pass count in report")
        }
    }

    @Test
    fun testTimeDateWords() {
        val cases = fixtureCases.getValue("timeDateWords").jsonArray.map { it.jsonObject }
        for (c in cases) {
            val kind = c.getValue("kind").jsonPrimitive.content
            val quote = c.getValue("quote").jsonPrimitive.content
            val status = c.getValue("status").jsonPrimitive.content
            val expectedMet = c.getValue("met").jsonPrimitive.content
            val expectedShownAs = c.getValue("shownAs").jsonPrimitive.content

            val card = ClauseCard(kind = kind, quote = quote)
            val order = ClauseOrderFacts(status = status, askedOn = "2026-11-17", signedOn = "2026-11-17")
            val r = checkClause(listOf(card), order, "2026-11-17").results[0]
            assertEquals(expectedMet, r.met)
            assertEquals(expectedShownAs, r.shownAs)
        }
    }

    @Test
    fun testLabelsNoticeCardWithDays() {
        val c1Cards = fixtureC1.getValue("cards").jsonArray.map { json.decodeFromJsonElement<ClauseCard>(it) }
        val order = ClauseOrderFacts(status = "draft", askedOn = "2026-11-17")
        val out = checkClause(c1Cards, order, "2026-11-17")
        assertEquals("Notice within 5 days", out.results[4].label)
    }

    @Test
    fun testDaysApart() {
        val cases = fixtureCases.getValue("daysApart").jsonArray.map { it.jsonObject }
        for (c in cases) {
            val from = c.getValue("from").jsonPrimitive.content
            val to = c.getValue("to").jsonPrimitive.content
            val expected = c.getValue("n").jsonPrimitive.long
            assertEquals(expected, daysApart(from, to), "$from to $to")
        }
    }

    @Test
    fun testAskedOnRefused() {
        val cases = fixtureCases.getValue("askedOnRefused").jsonArray.map { it.jsonObject }
        for (c in cases) {
            val askedOn = c.getValue("askedOn").jsonPrimitive.content
            val today = c.getValue("today").jsonPrimitive.content
            val why = c.getValue("why").jsonPrimitive.content
            assertFalse(validAskedOn(askedOn, today), "refuses askedOn $askedOn ($why)")
        }
    }

    @Test
    fun testAcceptsToday() {
        assertTrue(validAskedOn("2026-11-17", "2026-11-17"))
    }
}
