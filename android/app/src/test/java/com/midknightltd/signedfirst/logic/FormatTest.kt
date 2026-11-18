package com.midknightltd.signedfirst.logic

import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.BeforeClass
import org.junit.Test
import kotlin.test.assertEquals

class FormatTest {
    companion object {
        @BeforeClass
        @JvmStatic
        fun setUp() {
            TestShared.install()
        }
    }

    private val fixture = TestShared.fixture("format.cases.json")

    @Test
    fun testFmtMoney() {
        for (c in TestShared.cases(fixture, "fmtMoney")) {
            val cents = c.getValue("cents").jsonPrimitive.long
            val currency = c.getValue("currency").jsonPrimitive.content
            val expected = c.getValue("out").jsonPrimitive.content
            assertEquals(expected, fmtMoney(cents, currency), "fmtMoney $cents $currency")
        }
    }

    @Test
    fun testFmtDelta() {
        for (c in TestShared.cases(fixture, "fmtDelta")) {
            val cents = c.getValue("cents").jsonPrimitive.long
            val currency = c.getValue("currency").jsonPrimitive.content
            val expected = c.getValue("out").jsonPrimitive.content
            assertEquals(expected, fmtDelta(cents, currency), "fmtDelta $cents $currency")
        }
    }

    @Test
    fun testDaysPhrase() {
        for (c in TestShared.cases(fixture, "daysPhrase")) {
            val n = c.getValue("n").jsonPrimitive.long
            val expected = c.getValue("out").jsonPrimitive.content
            assertEquals(expected, daysPhrase(n), "daysPhrase $n")
        }
    }

    @Test
    fun testFmtDaysDelta() {
        for (c in TestShared.cases(fixture, "fmtDaysDelta")) {
            val n = c.getValue("n").jsonPrimitive.long
            val expected = c.getValue("out").jsonPrimitive.content
            assertEquals(expected, fmtDaysDelta(n), "fmtDaysDelta $n")
        }
    }

    @Test
    fun testFmtHours() {
        for (c in TestShared.cases(fixture, "fmtHours")) {
            val minutes = c.getValue("minutes").jsonPrimitive.long
            val expected = c.getValue("out").jsonPrimitive.content
            assertEquals(expected, fmtHours(minutes), "fmtHours $minutes")
        }
    }

    @Test
    fun testFmtQty() {
        for (c in TestShared.cases(fixture, "fmtQty")) {
            val qtyMilli = c.getValue("qtyMilli").jsonPrimitive.long
            val unit = c.getValue("unit").jsonPrimitive.content
            val expected = c.getValue("out").jsonPrimitive.content
            assertEquals(expected, fmtQty(qtyMilli, unit), "fmtQty $qtyMilli $unit")
        }
    }

    @Test
    fun testFmtPercent() {
        for (c in TestShared.cases(fixture, "fmtPercent")) {
            val bp = c.getValue("bp").jsonPrimitive.long
            val expected = c.getValue("out").jsonPrimitive.content
            assertEquals(expected, fmtPercent(bp), "fmtPercent $bp")
        }
    }

    @Test
    fun testRecordCode() {
        for (c in TestShared.cases(fixture, "recordCode")) {
            val hash = c.getValue("hash").jsonPrimitive.content
            val expected = c.getValue("out").jsonPrimitive.content
            assertEquals(expected, recordCode(hash), "recordCode $hash")
        }
    }

    @Test
    fun testFmtTime() {
        for (c in TestShared.cases(fixture, "fmtTime")) {
            val iso = c.getValue("iso").jsonPrimitive.content
            val offsetMinutes = c.getValue("offsetMinutes").jsonPrimitive.long
            val expected = c.getValue("out").jsonPrimitive.content
            assertEquals(expected, fmtTime(iso, offsetMinutes), "fmtTime $iso $offsetMinutes")
        }
    }

    @Test
    fun testFmtDate() {
        for (c in TestShared.cases(fixture, "fmtDate")) {
            val date = c.getValue("date").jsonPrimitive.content
            val expected = c.getValue("out").jsonPrimitive.content
            assertEquals(expected, fmtDate(date), "fmtDate $date")
        }
    }
}
