package com.midknightltd.signedfirst.logic

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import org.junit.BeforeClass
import org.junit.Test
import kotlin.test.assertEquals

/**
 * A device model may answer a bare list in a ```json fence, with words around it, where the check wants an object with
 * one list (kit row 21, AnswerJson). Each check reads that shape the same as the plain object.
 */
class AnswerShapesTest {
    companion object {
        @BeforeClass
        @JvmStatic
        fun setUp() {
            TestShared.install()
        }
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val ask = "add a ceiling fan"
    private val book: List<PriceItem> = TestShared.fixture("workspace.w1.json").getValue("priceBook").jsonArray.map {
        json.decodeFromJsonElement<PriceItem>(it).copy(currency = "CAD", confirmed = true)
    }

    private fun fenced(list: String) = "Here is the list:\n```json\n$list\n```\nThat is all."

    @Test
    fun a1ScopeDraftReadsAFencedBareList() {
        val lines = """[{"work":"add a ceiling fan","source":"add a ceiling fan","trade":"electrical","qty":1,"unit":"each","credit":false,"materials":[]}]"""
        val ctx = ScopeContext(askScrubbed = ask, tradesWithRate = listOf("electrical", "carpentry"), book = book, currency = "CAD")
        val plain = checkScopeDraft("""{"lines":$lines}""", ctx)
        assertEquals(listOf<Any>(false, 1), listOf(plain.failed, plain.lines.size))
        val out = checkScopeDraft(fenced(lines), ctx)
        assertEquals(listOf<Any>(false, plain.lines.map { it.work }), listOf(out.failed, out.lines.map { it.work }))
    }

    @Test
    fun a3SecondReaderReadsAFencedBareList() {
        val missed = """[{"item":"Fan","quote":"add a ceiling fan"}]"""
        val ctx = ReaderContext(ask, emptyList(), book, "CAD")
        val plain = checkSecondReader("""{"missed":$missed}""", ctx)
        assertEquals(false, plain.failed)
        assertEquals(plain, checkSecondReader(fenced(missed), ctx))
    }

    @Test
    fun a4ClauseCardsReadAFencedBareList() {
        val clause = "Changes must be signed before the work starts."
        val cards = """[{"kind":"other","quote":"not in this clause at all"}]"""
        val plain = checkClauseCards("""{"cards":$cards}""", clause)
        assertEquals(listOf<Any>(false, 1), listOf(plain.failed, plain.dropped))
        assertEquals(plain, checkClauseCards(fenced(cards), clause))
    }
}
