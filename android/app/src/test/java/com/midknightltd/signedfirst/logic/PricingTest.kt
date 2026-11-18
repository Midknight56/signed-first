package com.midknightltd.signedfirst.logic

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.BeforeClass
import org.junit.Test
import kotlin.test.assertEquals

class PricingTest {
    companion object {
        @BeforeClass
        @JvmStatic
        fun setUp() {
            TestShared.install()
        }
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val fixturePricing = TestShared.fixture("pricing.cases.json")
    private val fixtureW1 = TestShared.fixture("workspace.w1.json")
    private val fixtureAsks = TestShared.fixture("asks.json")

    private fun baseRates(r: kotlinx.serialization.json.JsonObject): Rates {
        val taxBp = r["taxBp"]?.jsonPrimitive?.long ?: 0L
        val markupBp = r["markupBp"]?.jsonPrimitive?.long ?: 0L
        val tradeRates = r["tradeRates"]?.jsonObject?.mapValues { it.value.jsonPrimitive.long } ?: emptyMap()
        return Rates("CAD", "Tax", taxBp, markupBp, tradeRates)
    }

    private fun fullLine(l: kotlinx.serialization.json.JsonObject): Line {
        val base = json.decodeFromJsonElement<Line>(l)
        return base.copy(
            id = if (base.id.isEmpty()) "l1" else base.id,
            work = if (base.work.isEmpty()) "w" else base.work,
            unit = if (base.unit.isEmpty()) "each" else base.unit,
        )
    }

    @Test
    fun testLinePricingCases() {
        val lines = TestShared.cases(fixturePricing, "lines")
        for (c in lines) {
            val name = c.getValue("name").jsonPrimitive.content
            val lineJson = c.getValue("line").jsonObject
            val ratesJson = c.getValue("rates").jsonObject
            val expectedCalc = json.decodeFromJsonElement<LineCalc>(c.getValue("calc"))
            val expectedNeeds = c.getValue("needs").jsonArray.map { it.jsonPrimitive.content }

            val out = priceLine(fullLine(lineJson), baseRates(ratesJson), emptySet())
            assertEquals(expectedCalc, out.calc, "calc for $name")
            assertEquals(expectedNeeds, out.needs, "needs for $name")
        }
    }

    @Test
    fun testFlagsUnconfirmedPriceBookItem() {
        val line = Line(
            id = "l1",
            work = "w",
            trade = "carpentry",
            qtyMilli = 1000L,
            minutes = 40L,
            credit = false,
            bundledUnitCents = 600L,
            materials = emptyList(),
            taskItemId = "t-shelf",
        )
        val rates = Rates(currency = "CAD", taxLabel = "Tax", taxBp = 0L, markupBp = 0L, tradeRates = mapOf("carpentry" to 7200L))
        val out = priceLine(line, rates, setOf("t-shelf"))
        assertEquals(listOf("confirm"), out.needs)
    }

    @Test
    fun testOrderTotals() {
        val orders = TestShared.cases(fixturePricing, "orders")
        for (c in orders) {
            val name = c.getValue("name").jsonPrimitive.content
            val taxBp = c.getValue("taxBp").jsonPrimitive.long
            val lineCentsList = c.getValue("lineCents").jsonArray.map { it.jsonPrimitive.long }
            val expectedSubtotal = c.getValue("subtotal").jsonPrimitive.long
            val expectedTax = c.getValue("tax").jsonPrimitive.long
            val expectedTotal = c.getValue("total").jsonPrimitive.long

            val lines = lineCentsList.mapIndexed { i, cents ->
                Line(
                    id = "l$i",
                    work = "w",
                    trade = "carpentry",
                    qtyMilli = 1000L,
                    credit = false,
                    bundledUnitCents = 0L,
                    materials = emptyList(),
                    calc = LineCalc(labourCents = cents, materialsCents = 0L, markupCents = 0L, lineCents = cents),
                )
            }
            val rates = Rates(currency = "CAD", taxLabel = "Tax", taxBp = taxBp, markupBp = 0L, tradeRates = mapOf("carpentry" to 7200L))
            val t = priceOrder(lines, rates, emptySet(), reprice = false)
            assertEquals(listOf(expectedSubtotal, expectedTax, expectedTotal), listOf(t.totals.subtotalCents, t.totals.taxCents, t.totals.totalCents), "order $name")
        }
    }

    @Test
    fun testW1ChangeOrders() {
        val rates = ratesFromBusiness(fixtureW1.getValue("business").jsonObject)
        val orders = fixtureW1.getValue("orders").jsonArray.map { it.jsonObject }
        for (o in orders) {
            val num = o.getValue("number").jsonPrimitive.long
            val lines = o.getValue("lines").jsonArray.map { json.decodeFromJsonElement<Line>(it) }
            val expectedTotals = json.decodeFromJsonElement<Totals>(o.getValue("expectedTotals"))
            val out = priceOrder(lines, rates, emptySet())
            assertEquals(expectedTotals, out.totals, "W1 change order $num")
        }
    }

    @Test
    fun testAsks() {
        val rates = ratesFromBusiness(fixtureW1.getValue("business").jsonObject)
        val asks = fixtureAsks.getValue("asks").jsonArray.map { it.jsonObject }
        for (a in asks) {
            val id = a.getValue("id").jsonPrimitive.content
            val lines = a.getValue("lines").jsonArray.map { json.decodeFromJsonElement<Line>(it) }
            val expectedTotals = json.decodeFromJsonElement<Totals>(a.getValue("totals"))
            val out = priceOrder(lines, rates, emptySet())
            assertEquals(expectedTotals, out.totals, "ask $id totals")

            val lineNeeds = a["lineNeeds"]?.jsonArray?.map { it.jsonArray.map { n -> n.jsonPrimitive.content } }
            if (lineNeeds != null) {
                assertEquals(lineNeeds, out.lines.map { it.needs }, "ask $id lineNeeds")
            }
        }
    }

    @Test
    fun testJobTotalAfterW1() {
        val rates = ratesFromBusiness(fixtureW1.getValue("business").jsonObject)
        val orders = fixtureW1.getValue("orders").jsonArray.map { it.jsonObject }
        val signed = orders.filter { it.getValue("status").jsonPrimitive.content == "signed" }
        val sum = signed.sumOf { o ->
            val lines = o.getValue("lines").jsonArray.map { json.decodeFromJsonElement<Line>(it) }
            priceOrder(lines, rates, emptySet()).totals.totalCents
        }
        val contractCents = fixtureW1.getValue("job").jsonObject.getValue("contractCents").jsonPrimitive.long
        val expectedJobNowCents = fixtureW1.getValue("expectedJobNowCents").jsonPrimitive.long
        assertEquals(expectedJobNowCents, contractCents + sum)
    }
}
