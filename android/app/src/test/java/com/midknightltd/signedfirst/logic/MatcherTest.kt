package com.midknightltd.signedfirst.logic

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.BeforeClass
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MatcherTest {
    companion object {
        @BeforeClass
        @JvmStatic
        fun setUp() {
            TestShared.install()
        }
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val fixtureMatcher = TestShared.fixture("matcher.cases.json")
    private val fixtureW1 = TestShared.fixture("workspace.w1.json")
    private val book: List<PriceItem> by lazy {
        fixtureW1.getValue("priceBook").jsonArray.map {
            json.decodeFromJsonElement<PriceItem>(it).copy(currency = "CAD", confirmed = true)
        }
    }

    @Test
    fun testTokens() {
        val tokensCases = fixtureMatcher.getValue("tokens").jsonArray.map { it.jsonObject }
        for (c in tokensCases) {
            val text = c.getValue("text").jsonPrimitive.content
            val expected = c.getValue("out").jsonArray.map { it.jsonPrimitive.content }
            assertEquals(expected, tokens(text), "tokens \"$text\"")
        }
    }

    @Test
    fun testMatchCases() {
        val cases = fixtureMatcher.getValue("cases").jsonArray.map { it.jsonObject }
        for (c in cases) {
            val id = c.getValue("id").jsonPrimitive.content
            val text = c.getValue("text").jsonPrimitive.content
            val kind = c.getValue("kind").jsonPrimitive.content
            val trade = c["trade"]?.jsonPrimitive?.content
            val unit = c["unit"]?.jsonPrimitive?.content
            val expectId = if (c.getValue("expect").toString() == "null") null else c["expect"]?.jsonPrimitive?.content

            val extraItems = c["extraItems"]?.jsonArray?.map {
                json.decodeFromJsonElement<PriceItem>(it).copy(currency = "CAD")
            } ?: emptyList()
            val items = book + extraItems

            val r = matchItem(text, items, MatchQuery(kind = kind, trade = trade, unit = unit, currency = "CAD"))
            assertEquals(expectId, r.item?.id, "$id \"$text\" winner")

            val tied = c["tied"]?.jsonArray?.map { it.jsonPrimitive.content }
            if (tied != null) {
                assertEquals(tied, r.tied.map { it.id }.sorted(), "$id \"$text\" tied")
            }

            val suggestions = c["suggestions"]?.jsonArray?.map { it.jsonPrimitive.content }
            if (suggestions != null) {
                assertEquals(suggestions, r.suggestions.map { it.id }, "$id \"$text\" suggestions")
            }
        }
    }

    @Test
    fun testLookupModeIgnoresTradeAndUnit() {
        val r = matchItem("move the outlet by the door", book, MatchQuery(kind = "task", currency = "CAD", lookup = true))
        assertEquals("t-outlet-move", r.item?.id)
    }

    @Test
    fun testNeverMatchesItemInAnotherCurrency() {
        val usd = book.map { it.copy(currency = "USD") }
        val r = matchItem("pot lights", usd, MatchQuery(kind = "task", trade = "electrical", unit = "each", currency = "CAD"))
        assertNull(r.item)
    }
}
