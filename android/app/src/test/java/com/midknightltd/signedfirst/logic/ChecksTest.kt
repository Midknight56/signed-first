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
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ChecksTest {
    companion object {
        @BeforeClass
        @JvmStatic
        fun setUp() {
            TestShared.install()
        }
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val fixtureGuard = TestShared.fixture("guard.cases.json")
    private val fixtureW1 = TestShared.fixture("workspace.w1.json")
    private val allTrades = fixtureGuard.getValue("trades").jsonArray.map { it.jsonPrimitive.content }
    private val book: List<PriceItem> = fixtureW1.getValue("priceBook").jsonArray.map {
        json.decodeFromJsonElement<PriceItem>(it).copy(currency = "CAD", confirmed = true)
    }

    private fun raw(path: String): String =
        TestShared.fixture(path).getValue("raw").jsonPrimitive.content

    private fun ctx(ask: String, trades: List<Trade>? = null) = ScopeContext(
        askScrubbed = ask,
        tradesWithRate = trades ?: allTrades,
        book = book,
        currency = "CAD",
    )

    @Test
    fun testScopeDraftAsks() {
        val drafts = TestShared.cases(fixtureGuard, "drafts")
        for (c in drafts) {
            val id = c.getValue("id").jsonPrimitive.content
            val ask = c.getValue("ask").jsonPrimitive.content
            val replyPath = c.getValue("reply").jsonPrimitive.content
            val expectedLines = c.getValue("lines").jsonArray.map { json.decodeFromJsonElement<Line>(it) }
            val expectedDaysAdded = c.getValue("daysAdded").jsonPrimitive.long
            val expectedDropped = c.getValue("dropped").jsonPrimitive.long.toInt()
            val expectedDroppedLines = c.getValue("droppedLines").jsonArray.map { it.jsonPrimitive.content }

            val out = checkScopeDraft(raw(replyPath), ctx(ask))
            assertFalse(out.failed, "draft $id should not fail")
            assertEquals(expectedLines, out.lines, "draft $id lines")
            assertEquals(expectedDaysAdded, out.daysAdded, "draft $id daysAdded")
            assertEquals(expectedDropped, out.dropped, "draft $id dropped")
            assertEquals(expectedDroppedLines, out.droppedLines, "draft $id droppedLines")
        }
    }

    @Test
    fun testScopeDraftGuardCases() {
        val guardCases = TestShared.cases(fixtureGuard, "guard")
        for (c in guardCases) {
            val id = c.getValue("id").jsonPrimitive.content
            val ask = c.getValue("ask").jsonPrimitive.content
            val replyPath = c.getValue("reply").jsonPrimitive.content
            val trades = c["trades"]?.jsonArray?.map { it.jsonPrimitive.content }
            val failed = c["failed"]?.jsonPrimitive?.boolean ?: false

            val out = checkScopeDraft(raw(replyPath), ctx(ask, trades))
            if (failed) {
                assertTrue(out.failed, "guard $id should fail")
                assertEquals(emptyList(), out.lines, "guard $id lines empty on fail")
                continue
            }
            assertFalse(out.failed, "guard $id should not fail")

            val expectedKeptWorks = c.getValue("keptWorks").jsonArray.map { it.jsonPrimitive.content }
            assertEquals(expectedKeptWorks, out.lines.map { it.work }, "guard $id keptWorks")

            val expectedDropped = c.getValue("dropped").jsonPrimitive.long.toInt()
            assertEquals(expectedDropped, out.dropped, "guard $id dropped")

            val expectedDroppedLines = c["droppedLines"]?.jsonArray?.map { it.jsonPrimitive.content }
            if (expectedDroppedLines != null) {
                assertEquals(expectedDroppedLines, out.droppedLines, "guard $id droppedLines")
            }

            val expectedMinutes = c["minutes"]?.jsonArray?.map { it.jsonPrimitive.long }
            if (expectedMinutes != null) {
                assertEquals(expectedMinutes, out.lines.map { it.minutes }, "guard $id minutes")
            }

            val expectedMinutesFrom = c["minutesFrom"]?.jsonArray?.map { it.jsonPrimitive.content }
            if (expectedMinutesFrom != null) {
                assertEquals(expectedMinutesFrom, out.lines.map { it.minutesFrom }, "guard $id minutesFrom")
            }

            val expectedCredit = c["credit"]?.jsonArray?.map { it.jsonPrimitive.boolean }
            if (expectedCredit != null) {
                assertEquals(expectedCredit, out.lines.map { it.credit }, "guard $id credit")
            }

            val expectedNeeds = c["needs"]?.jsonArray?.map { it.jsonArray.map { n -> n.jsonPrimitive.content } }
            if (expectedNeeds != null) {
                assertEquals(expectedNeeds, out.lines.map { it.needs }, "guard $id needs")
            }

            val expectedPricedNeeds = c["pricedNeeds"]?.jsonArray?.map { it.jsonArray.map { n -> n.jsonPrimitive.content } }
            if (expectedPricedNeeds != null) {
                val rates = ratesFromBusiness(fixtureW1.getValue("business").jsonObject)
                val priced = priceOrder(out.lines, rates, emptySet())
                assertEquals(expectedPricedNeeds, priced.lines.map { it.needs }, "guard $id pricedNeeds")
            }

            val expectedDaysAdded = c["daysAdded"]?.jsonPrimitive?.long
            if (expectedDaysAdded != null) {
                assertEquals(expectedDaysAdded, out.daysAdded, "guard $id daysAdded")
            }
        }
    }

    @Test
    fun testSecondReaderCases() {
        val readerCases = TestShared.cases(fixtureGuard, "reader")
        for (c in readerCases) {
            val id = c.getValue("id").jsonPrimitive.content
            val ask = c.getValue("ask").jsonPrimitive.content
            val replyPath = c.getValue("reply").jsonPrimitive.content
            val lineSources = c.getValue("lineSources").jsonArray.map { it.jsonPrimitive.content }
            val lineItems = c.getValue("lineItems").jsonArray.map { it.jsonPrimitive.content }
            val failed = c["failed"]?.jsonPrimitive?.boolean ?: false

            val lines = lineSources.mapIndexed { i, s ->
                ReaderLine(source = s, taskItemId = lineItems.getOrNull(i))
            }
            val readerCtx = ReaderContext(askScrubbed = ask, lines = lines, book = book, currency = "CAD")
            val out = checkSecondReader(raw(replyPath), readerCtx)

            if (failed) {
                assertTrue(out.failed, "reader $id should fail")
                continue
            }
            assertFalse(out.failed, "reader $id should not fail")

            val expectedStatus = c.getValue("status").jsonPrimitive.content
            val expectedMissed = c.getValue("missed").jsonArray.map {
                val obj = it.jsonObject
                MissedItem(
                    item = obj.getValue("item").jsonPrimitive.content,
                    quote = obj.getValue("quote").jsonPrimitive.content,
                )
            }
            val expectedDropped = c.getValue("dropped").jsonPrimitive.long.toInt()

            assertEquals(expectedStatus, out.status, "reader $id status")
            assertEquals(expectedMissed, out.missed, "reader $id missed")
            assertEquals(expectedDropped, out.dropped, "reader $id dropped")
        }
    }

    @Test
    fun testClauseCardsCases() {
        val c1Text = TestShared.fixture("clause.c1.json").getValue("text").jsonPrimitive.content
        val clauseCases = TestShared.cases(fixtureGuard, "clause")
        for (c in clauseCases) {
            val id = c.getValue("id").jsonPrimitive.content
            val replyPath = c.getValue("reply").jsonPrimitive.content
            val expectedKept = c.getValue("kept").jsonPrimitive.long.toInt()
            val expectedDropped = c.getValue("dropped").jsonPrimitive.long.toInt()

            val out = checkClauseCards(raw(replyPath), c1Text)
            assertEquals(listOf(expectedKept, expectedDropped), listOf(out.cards.size, out.dropped), "clause $id")
        }
    }

    @Test
    fun testClientFieldsCases() {
        val clientCases = TestShared.cases(fixtureGuard, "client")
        for (c in clientCases) {
            val id = c.getValue("id").jsonPrimitive.content
            val line = c.getValue("line").jsonPrimitive.content
            val replyPath = c.getValue("reply").jsonPrimitive.content
            val expectedFields = json.decodeFromJsonElement<ClientFields>(c.getValue("out"))
            val expectedDropped = c.getValue("dropped").jsonPrimitive.long.toInt()
            val expectedNothingFilled = c["nothingFilled"]?.jsonPrimitive?.boolean ?: false

            val out = checkClientFields(raw(replyPath), line)
            assertEquals(expectedFields, out.fields, "client $id fields")
            assertEquals(expectedDropped, out.dropped, "client $id dropped")
            assertEquals(expectedNothingFilled, out.nothingFilled, "client $id nothingFilled")
        }

        val nonJson = checkClientFields("no", "Dana, 902 555 0143")
        assertTrue(nonJson.nothingFilled, "non-JSON should fill nothing")
    }

    @Test
    fun testIntroAndSummaryIntro() {
        val notesCases = TestShared.cases(fixtureGuard, "notes")
        for (c in notesCases) {
            val id = c.getValue("id").jsonPrimitive.content
            val replyPath = c.getValue("reply").jsonPrimitive.content
            val expectedOk = c.getValue("ok").jsonPrimitive.boolean
            assertEquals(expectedOk, checkIntro(raw(replyPath)).ok, "note $id")
        }

        val summaryCases = TestShared.cases(fixtureGuard, "summaries")
        for (c in summaryCases) {
            val id = c.getValue("id").jsonPrimitive.content
            val replyPath = c.getValue("reply").jsonPrimitive.content
            val expectedOk = c.getValue("ok").jsonPrimitive.boolean
            assertEquals(expectedOk, checkSummaryIntro(raw(replyPath)).ok, "summary $id")
        }
    }

    @Test
    fun testFullJobSummary() {
        val s = buildJobSummary(
            CODE_SUMMARY_INTRO,
            listOf(
                SummaryOrder(label = "Change order 1", works = "Move the outlet behind the tv wall", totalCents = 12696L, days = 0L),
                SummaryOrder(label = "Change order 3", works = "Install pot lights in the hall", totalCents = 37260L, days = 1L),
            ),
            "CAD"
        )
        assertEquals(
            "These are the signed changes on this job. 2 signed changes add $499.56 to the price and 1 day to the job. " +
                    "Change order 1: Move the outlet behind the tv wall, +$126.96. Change order 3: Install pot lights in the hall, +$372.60.",
            s
        )

        val many = (1..40).map { i ->
            SummaryOrder(label = "Change order $i", works = "Paint the long hall wall and trim", totalCents = -1000L, days = 0L)
        }
        val t = buildJobSummary(CODE_SUMMARY_INTRO, many, "CAD")
        assertTrue(t.codePointCount(0, t.length) <= 900)
        assertTrue(t.contains("reduce the price by $400.00"))
        assertTrue(t.endsWith("See the ledger export for every change."))
    }
}
