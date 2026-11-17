package com.midknightltd.signedfirst.logic

import org.junit.Test
import kotlin.test.assertEquals

class TypesTest {
    @Test
    fun testTradesAndCurrencies() {
        assertEquals(
            listOf("carpentry", "electrical", "plumbing", "drywall", "flooring", "demolition", "hvac", "exterior"),
            TRADES
        )
        assertEquals(
            listOf("CAD", "USD", "GBP", "AUD", "NZD", "EUR"),
            CURRENCIES
        )
    }
}
