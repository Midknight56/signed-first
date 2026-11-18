package com.midknightltd.signedfirst.logic

import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.BeforeClass
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class NumbersTest {
    companion object {
        @BeforeClass
        @JvmStatic
        fun setUp() {
            TestShared.install()
        }
    }

    @Test
    fun testRoundingCases() {
        val fixture = TestShared.fixture("pricing.cases.json")
        val cases = TestShared.cases(fixture, "rounding")
        for (c in cases) {
            val n = c.getValue("n").jsonPrimitive.long
            val d = c.getValue("d").jsonPrimitive.long
            val expected = c.getValue("out").jsonPrimitive.long
            assertEquals(expected, roundHalfAway(n, d), "roundHalfAway($n, $d)")
        }
    }

    @Test
    fun testRefusesDivisorZeroOrBelow() {
        assertFailsWith<IllegalArgumentException> { roundHalfAway(1, 0) }
        assertFailsWith<IllegalArgumentException> { roundHalfAway(1, -5) }
    }

    @Test
    fun testRefusesUnsafeProductOrSum() {
        assertEquals(99989990001000L, mul(9999999L, 9999000L))
        assertFailsWith<IllegalArgumentException> { mul(1L shl 40, 1L shl 20) }
        assertFailsWith<IllegalArgumentException> { add(MAX_SAFE_INTEGER, 1L) }
    }

    @Test
    fun testParseQtyMilli() {
        assertEquals(2000L, parseQtyMilli("2"))
        assertEquals(1500L, parseQtyMilli("1.5"))
        assertEquals(1L, parseQtyMilli("0.001"))
        assertEquals(2500L, parseQtyMilli(2.5))
        assertNull(parseQtyMilli("1.2345"))
        assertNull(parseQtyMilli(0.0004))
        assertNull(parseQtyMilli("0"))
        assertNull(parseQtyMilli("-1"))
        assertNull(parseQtyMilli("abc"))
    }
}
