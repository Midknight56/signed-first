package com.midknightltd.hybridkit.telemetry

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TelemetryTest {
    private val table = parseEventsTable(
        """{"tour_end":{"skipped":["0","1"]},"export_end":{"format":["pdf","csv","letter"],"rows":"int","ok":["0","1"]}}""",
    )

    @Test fun aListedEventWithListedValuesIsKept() {
        val t = Telemetry(table, strict = true)
        assertTrue(t.log("export_end", mapOf("format" to "pdf", "rows" to 12, "ok" to "1")))
        assertEquals(listOf(LoggedEvent("export_end", mapOf("format" to "pdf", "rows" to 12, "ok" to "1"))), t.events.value)
    }

    @Test fun strictRefusesAnUnlistedEventAParameterOrAValue() {
        val t = Telemetry(table, strict = true)
        assertFailsWith<TelemetryRefused> { t.log("not_listed") }
        assertFailsWith<TelemetryRefused> { t.log("tour_end", mapOf("when" to "1")) }
        assertFailsWith<TelemetryRefused> { t.log("tour_end", mapOf("skipped" to "2")) }
        assertFailsWith<TelemetryRefused> { t.log("export_end", mapOf("rows" to 1.5)) }
        assertFailsWith<TelemetryRefused> { t.log("export_end", mapOf("rows" to 1000)) }
        assertTrue(t.events.value.isEmpty())
    }

    @Test fun aReleaseBuildDropsRefusedEventsAndCapsCounts() {
        val t = Telemetry(table, strict = false)
        assertFalse(t.log("not_listed"))
        assertTrue(t.log("export_end", mapOf("rows" to 5000)))
        assertEquals(999, t.events.value.single().params["rows"])
        assertEquals(1, t.refused)
    }

    @Test fun onlyTheLast500AreKeptAndClearEmptiesThem() {
        val t = Telemetry(table, strict = true)
        repeat(600) { t.log("tour_end", mapOf("skipped" to "0")) }
        assertEquals(500, t.events.value.size)
        t.clear()
        assertTrue(t.events.value.isEmpty())
    }

    @Test fun bucketsAndCountsMatchWeb() {
        assertEquals(listOf("lt1s", "1to5s", "5to20s", "20to60s", "20to60s", "gt60s"), listOf(999L, 1000L, 5000L, 20000L, 60000L, 60001L).map(::msBucket))
        assertEquals(listOf(0, 3, 999), listOf(-4, 2.6, 1500).map(::capCount))
    }
}
