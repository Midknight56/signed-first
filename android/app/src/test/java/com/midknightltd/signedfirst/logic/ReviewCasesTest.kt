package com.midknightltd.signedfirst.logic

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.junit.BeforeClass
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Spec 9.8 review cases that only web ran before the acceptance audit (18 Nov), the same inputs as web/tests/unit/review.test.ts. */
class ReviewCasesTest {
    companion object {
        @BeforeClass
        @JvmStatic
        fun setUp() {
            TestShared.install()
        }
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val book: List<PriceItem> = TestShared.fixture("workspace.w1.json").getValue("priceBook").jsonArray.map {
        json.decodeFromJsonElement<PriceItem>(it).copy(currency = "CAD", confirmed = true)
    }

    private fun raw(path: String): String = TestShared.fixture(path).getValue("raw").jsonPrimitive.content

    @Test fun v06ElectricalWorkNeverMatchesAPlumbingItemByItsAlias() {
        val items = listOf(
            PriceItem(id = "p1", kind = "task", name = "Move a drain", aliases = listOf("move the outlet"), trade = "plumbing",
                unit = "each", unitPriceCents = 9000L, currency = "CAD", confirmed = true, minutesPerUnit = 60L),
        )
        assertNull(matchItem("move the outlet", items, MatchQuery(kind = "task", trade = "electrical", unit = "each", currency = "CAD")).item)
    }

    @Test fun v15ALineWhoseSourceSpansTheWholeAskStillLetsTheMissedOutletShow() {
        val ask = "add two pot lights in the hall, client supplies fixtures. also move the outlet by the door"
        val out = checkSecondReader(raw("model/second_reader/g13.json"), ReaderContext(askScrubbed = ask, lines = listOf(ReaderLine(source = ask)), book = book, currency = "CAD"))
        assertEquals(listOf("also move the outlet by the door"), out.missed.map { it.quote })
    }

    @Test fun v33TenThousandPointsPassOneMoreIsRefused() {
        fun strokes(n: Int) = (0 until (n + 999) / 1000).map { s ->
            Stroke((0 until minOf(1000, n - s * 1000)).flatMap { i -> listOf((i % 1000).toLong(), 500L, (s * 1000 + i).toLong()) })
        }
        assertTrue(strokesValid(strokes(9999)))
        assertTrue(strokesValid(strokes(10000)))
        assertFalse(strokesValid(strokes(10001)))
    }

    @Test fun v52ThePromptHoldsTheNewest20WorksAndCodeCountsAll300() {
        val orders = (1..300).map { SummaryWork(number = it.toLong(), status = "signed", works = "Work for order $it") } +
            SummaryWork(number = 301L, status = "void", works = "Voided work")
        val works = jobSummaryWorks(orders)
        assertEquals(20, works.size)
        assertEquals("Work for order 300", works.first())
        assertFalse("Work for order 1" in works)
        assertFalse("Voided work" in works)
        val p = buildPrompt("job_summary", PromptFacts(works = works))
        assertTrue(p.text.codePointCount(0, p.text.length) < 2000)
        val signed = (1..300).map { SummaryOrder(label = "Change order $it", works = "Work for order $it", totalCents = 1000L, days = 0L) }
        val text = buildJobSummary(CODE_SUMMARY_INTRO, signed, "CAD")
        assertTrue(text.contains("300 signed changes add $3,000.00 to the price and 0 days to the job."))
        assertTrue(text.codePointCount(0, text.length) <= 900)
        assertTrue(text.endsWith("See the ledger export for every change."))
    }
}
