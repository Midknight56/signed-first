package com.midknightltd.signedfirst.logic

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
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

            val expectedLeftOut = c["leftOut"]?.jsonArray?.map { o ->
                val obj = o.jsonObject
                LeftOut(
                    work = obj.getValue("work").jsonPrimitive.content,
                    why = obj.getValue("why").jsonPrimitive.content,
                    line = obj["line"]?.jsonPrimitive?.intOrNull,
                )
            }
            if (expectedLeftOut != null) {
                assertEquals(expectedLeftOut, out.leftOut, "guard $id leftOut")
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
            val out = checkClauseCards(raw(replyPath), c1Text)
            if (c["failed"]?.jsonPrimitive?.booleanOrNull == true) {
                assertTrue(out.failed && out.cards.isEmpty(), "clause $id should be refused whole")
                continue
            }
            val expectedKept = c.getValue("kept").jsonPrimitive.long.toInt()
            val expectedDropped = c.getValue("dropped").jsonPrimitive.long.toInt()
            assertEquals(listOf(expectedKept, expectedDropped), listOf(out.cards.size, out.dropped), "clause $id")
        }
    }

    @Test
    fun noticePeriodKeepsUnicodeSpacesAndWordEdges() {
        val quote = "Notify Zoë within\u00A05\u2009calendar\u00A0days."
        assertEquals(listOf(ClauseCardOut("notice_within_days", quote, 5L)), noticeCard(quote).cards)

        for (embedded in listOf("Notify Zoë éwithin\u00A05 days.", "Notify Zoë within 5\u2009daysé.")) {
            assertEquals(1, noticeCard(embedded).dropped, embedded)
        }
    }

    @Test
    fun clauseSplitUsesUnicodeSpacesAndWordEdges() {
        for (space in listOf("\u00A0", "\u2009")) {
            val split = "Give notice at the café and${space}start within 5 days."
            assertEquals(1, noticeCard(split).dropped, split)

            for (joined in listOf("éand${space}start", "and${space}starté")) {
                val clause = "Give notice at the café $joined within 5 days."
                assertEquals(listOf(ClauseCardOut("notice_within_days", clause, 5L)), noticeCard(clause).cards)
            }
        }
    }

    @Test
    fun clauseSplitKeepsDecimalWithUnicodeDigit() {
        val quote = "Give notice at the café at 1.\u0662 within 5 days."
        assertEquals(listOf(ClauseCardOut("notice_within_days", quote, 5L)), noticeCard(quote).cards)
    }

    @Test
    fun clauseQuoteKeepsSourceSpacingAndAccentedWordEdges() {
        val quote = "Notify\u00A0Zoë within 5\u2009days"
        val source = "Notify Zoë\u2009within\u00A05 days"
        val clause = "é$source. ${source}é. $source."
        assertEquals(listOf(ClauseCardOut("notice_within_days", source, 5L)), noticeCard(quote, clause).cards)

        assertEquals(1, noticeCard(quote, "é$source. ${source}é.").dropped)
    }

    private fun noticeCard(quote: String, clause: String = quote): ClauseCardsResult =
        checkClauseCards("""{"cards":[{"kind":"notice_within_days","quote":"$quote"}]}""", clause)

    @Test
    fun keepsFullExceptionAndLeavesOptionalItemOut() {
        val quote = "Sign the change before work unless it is emergency shoring."
        val clause = "$quote The date may be left blank."
        val raw = """{"cards":[{"kind":"signed_before_work","quote":"Sign the change before work"},
            {"kind":"other","quote":"The date"},{"kind":"signed_before_work","quote":"$quote"}]}"""
        assertEquals(listOf(ClauseCardOut("signed_before_work", quote)), checkClauseCards(raw, clause).cards)
        assertEquals(2, checkClauseCards(raw, clause).dropped)
    }

    @Test
    fun leavesOutDeniedNumberAndKeepsOtherContact() {
        val raw = """{"name":"","siteAddress":"","phone":"555-0105","email":"mail@sample.invalid"}"""
        val notes = listOf("Don't call 555-0105", "Do not call 555-0105", "No: 555-0105", "No llame al 555-0105",
            "555-0105 (do not call), use 555-0106")
        for (line in notes) {
            val checked = checkClientFields(raw, "$line; use mail@sample.invalid")
            assertEquals(ClientFields(email = "mail@sample.invalid"), checked.fields, line)
            assertEquals(listOf("phone"), checked.leftOut, line)
        }
    }

    @Test
    fun namesDeniedEmailAndMixedAddress() {
        val checked = checkClientFields(
            """{"name":"occupant:unknown","siteAddress":"BILL 18 Acornreach JOB 80 Siltbank Mews",
                "phone":"555-0106","email":"old@sample.invalid"}""",
            "occupant:unknown; BILL 18 Acornreach JOB 80 Siltbank Mews; don't use old@sample.invalid; 555-0105? no, 555-0106",
        )
        assertEquals(ClientFields(phone = "555-0106"), checked.fields)
        assertEquals(listOf("name", "siteAddress", "email"), checked.leftOut)
    }

    @Test
    fun rejectsPlaceholderAsWork() {
        assertFalse(checkIntro("We will pending only.", listOf("pending only")).ok)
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

    // The first case is a real answer of Chrome's model, 26 Nov 2026 (1 of 10 reads).
    @Test
    fun theAddressHoldsNoPhoneOrEmail() {
        listOf(
            Triple("Dana Reyes, 14 Elm Street, Dartmouth, 902 555 0142, dana@example.com", "14 Elm Street, Dartmouth, 902 555 0142", "14 Elm Street, Dartmouth"),
            Triple("Dana Reyes, 14 Elm Street, Dartmouth, dana@example.com", "14 Elm Street, Dartmouth, dana@example.com", "14 Elm Street, Dartmouth"),
            Triple("Dana, 14 Elm Street, phone 902-555-0142", "14 Elm Street, phone 902-555-0142", "14 Elm Street"),
            Triple("Dana, 14 Elm Street, (902) 555 0142, Dartmouth", "14 Elm Street, (902) 555 0142, Dartmouth", "14 Elm Street, Dartmouth"),
            Triple("Dana, 14 Elm Street, 555-0142", "14 Elm Street, 555-0142", "14 Elm Street"),
            Triple("Dana, +1 902 555 0142", "+1 902 555 0142", ""),
            Triple("Dana, 1200 Highway 102, Unit 4, Boston MA 02134-1234", "1200 Highway 102, Unit 4, Boston MA 02134-1234", "1200 Highway 102, Unit 4, Boston MA 02134-1234"),
            Triple("Dana, 12 4th Avenue, Halifax B3K 2S7", "12 4th Avenue, Halifax B3K 2S7", "12 4th Avenue, Halifax B3K 2S7"),
        ).forEach { (line, address, kept) ->
            val reply = """{"name":"Dana","siteAddress":"$address","phone":"","email":""}"""
            assertEquals(kept, checkClientFields(reply, line).fields.siteAddress, line)
        }
    }

    @Test
    fun keepsOnlyAValidAddressStatedInTheLine() {
        listOf(
            Triple("drop at 17 Yarrow Ln (rear door); for Oona Fen", "17 Yarrow Ln (rear door)", "17 Yarrow Ln"),
            Triple("17 Yarrow Ln [use the bell], Dartmouth", "17 Yarrow Ln [use the bell], Dartmouth", "17 Yarrow Ln, Dartmouth"),
            Triple("17 Yarrow Ln, Dartmouth, use the side entrance", "17 Yarrow Ln, Dartmouth, use the side entrance", "17 Yarrow Ln, Dartmouth"),
            Triple("17 Yarrow Ln; just knock", "17 Yarrow Ln; just knock", "17 Yarrow Ln"),
            Triple("17 Yarrow Ln", "17 Yarrow Ln (rear door)", "17 Yarrow Ln"),
            Triple("18 Yarrow Ln (rear door)", "17 Yarrow Ln (rear door)", ""),
            Triple("rear door 2", "rear door 2", ""),
            Triple("Yarrow Ln, rear door 2", "Yarrow Ln, rear door 2", ""),
        ).forEach { (line, address, kept) ->
            val reply = """{"name":"","siteAddress":"$address","phone":"","email":""}"""
            val out = checkClientFields(reply, line)
            assertEquals(kept, out.fields.siteAddress, line)
            assertEquals(if (kept.isEmpty()) listOf("siteAddress") else emptyList(), out.leftOut, line)
        }
    }

    @Test
    fun testIntroAndSummaryIntro() {
        val notesCases = TestShared.cases(fixtureGuard, "notes")
        for (c in notesCases) {
            val id = c.getValue("id").jsonPrimitive.content
            val replyPath = c.getValue("reply").jsonPrimitive.content
            val expectedOk = c.getValue("ok").jsonPrimitive.boolean
            assertEquals(expectedOk, checkIntro(raw(replyPath), listOf("Install pot lights in the hall")).ok, "note $id")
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
    fun dropsUnsupportedSummaryRequestAttribution() {
        val first = "The scope changed."
        val last = "The hall gets new trim."
        for (sentence in listOf(
            "The trim was requested by the client.",
            "The trim was asked for at the request of the homeowner.",
            "The trim was asked by the contractor.",
            "Client requested trim.",
            "Owner asked for trim.",
            "Trim was added per the customer.",
            "Trim was added at the owner\u2019s request.",
        )) {
            assertEquals(IntroCheckResult(true, "$first $last"), checkSummaryIntro("$first \"$sentence\" $last"))
            assertEquals(IntroCheckResult(false, ""), checkSummaryIntro(sentence))
        }
    }

    @Test
    fun keepsSummaryRequestAttributionSupportedByTheSameRole() {
        val text = "The trim was added at the request of the owner."
        assertEquals(IntroCheckResult(true, text), checkSummaryIntro(text, true, listOf("OWNER asked for hall trim")))
        val otherWork = listOf("Client asked for hall trim", "Trim was not requested by the owner")
        assertEquals(IntroCheckResult(false, ""), checkSummaryIntro(text, true, otherWork))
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

    // A schema break refuses the whole answer before any content check drops a row (the same cases as web A1, A3, A4).
    private val orderAsk = "add two pot lights in the hall"
    private val goodRow = """{"work":"Install pot lights","source":"add two pot lights in the hall","trade":"electrical","qty":2,"unit":"each","credit":false,"materials":[]}"""
    private val notInWordsRow = """{"work":"Add a ceiling fan","source":"add a ceiling fan","trade":"electrical","qty":2,"unit":"each","credit":false,"materials":[]}"""
    private val badRow = goodRow.replace("\"qty\":2", "\"qty\":-1")

    @Test fun a1OneBadRowRefusesTheWholeDraft() {
        val out = checkScopeDraft("""{"lines":[$goodRow,$notInWordsRow,$badRow]}""", ctx(orderAsk))
        assertEquals(listOf<Any>(true, 0, 0, emptyList<String>()), listOf(out.failed, out.lines.size, out.dropped, out.droppedLines))
    }

    @Test fun a1WithTheShapeRightARowNotInTheWordsIsDroppedAndShown() {
        val out = checkScopeDraft("""{"lines":[$goodRow,$notInWordsRow]}""", ctx(orderAsk))
        assertEquals(listOf<Any>(false, 1, 1, listOf("Add a ceiling fan")), listOf(out.failed, out.lines.size, out.dropped, out.droppedLines))
    }

    private fun reader(missed: String) = checkSecondReader("""{"missed":$missed}""", ReaderContext(orderAsk, emptyList(), book, "CAD"))

    @Test fun a3OneBadItemRefusesTheReader() {
        assertTrue(reader("""[{"item":"Fan","quote":"add a ceiling fan"},{"item":"Lights"}]""").failed)
    }

    @Test fun a3WithTheShapeRightAQuoteNotInTheWordsIsDroppedAndNeverAgrees() {
        val out = reader("""[{"item":"Fan","quote":"add a ceiling fan"}]""")
        assertEquals(listOf<Any>(false, "missed", 0, 1), listOf(out.failed, out.status, out.missed.size, out.dropped))
    }

    @Test fun a4OneBadCardRefusesTheCards() {
        val clause = TestShared.fixture("clause.c1.json").getValue("text").jsonPrimitive.content
        val out = checkClauseCards("""{"cards":[{"kind":"other","quote":"not in this clause at all"},{"kind":"made_up","quote":"x"}]}""", clause)
        assertEquals(listOf<Any>(true, 0, 0), listOf(out.failed, out.cards.size, out.dropped))
    }

    @Test fun a4WithTheShapeRightAQuoteNotInTheClauseIsDropped() {
        val clause = TestShared.fixture("clause.c1.json").getValue("text").jsonPrimitive.content
        val out = checkClauseCards("""{"cards":[{"kind":"other","quote":"not in this clause at all"}]}""", clause)
        assertEquals(listOf<Any>(false, 0, 1), listOf(out.failed, out.cards.size, out.dropped))
    }
}
