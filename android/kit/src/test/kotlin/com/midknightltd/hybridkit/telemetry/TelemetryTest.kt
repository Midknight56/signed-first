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
    private val featureTable = parseEventsTable("""{"wait_cloud_shown":{"feature":"feature"}}""")

    @Test fun theFeatureRuleAcceptsTheBuiltInModelCheck() {
        val telemetry = Telemetry(featureTable, strict = true)
        val params = mapOf("feature" to "model_test")
        assertTrue(telemetry.log("wait_cloud_shown", params))
        assertEquals(LoggedEvent("wait_cloud_shown", params), telemetry.events.value.single())
    }

    @Test fun theFeatureRuleAcceptsARegisteredFeature() {
        val telemetry = Telemetry(featureTable, strict = true, featureIds = { listOf("f7_cuts") })
        val params = mapOf("feature" to "f7_cuts")
        assertTrue(telemetry.log("wait_cloud_shown", params))
        assertEquals(LoggedEvent("wait_cloud_shown", params), telemetry.events.value.single())
    }

    @Test fun theFeatureRuleRefusesUnknownFeaturesInStrictAndReleaseBuilds() {
        val ids = { listOf("f7_cuts") }
        val params = mapOf("feature" to "f9_none")
        val strict = Telemetry(featureTable, strict = true, featureIds = ids)
        assertFailsWith<TelemetryRefused> { strict.log("wait_cloud_shown", params) }
        val release = Telemetry(featureTable, strict = false, featureIds = ids)
        assertFalse(release.log("wait_cloud_shown", params))
        assertEquals(1, release.refused)
        assertTrue(release.events.value.isEmpty())
    }

    @Test fun theFeatureRuleAcceptsAFeatureRegisteredAfterTelemetryWasCreated() {
        val ids = mutableListOf("f7_cuts")
        val telemetry = Telemetry(featureTable, strict = true, featureIds = { ids })
        val params = mapOf("feature" to "late_feature")
        assertFailsWith<TelemetryRefused> { telemetry.log("wait_cloud_shown", params) }
        ids.add("late_feature")
        assertTrue(telemetry.log("wait_cloud_shown", params))
    }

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
        val five = listOf("lt1s", "1to5s", "5to20s", "20to60s", "gt60s")
        assertEquals(listOf("lt1s", "1to5s", "1to5s", "5to20s", "20to60s", "20to60s", "gt60s"),
            listOf(999L, 1000L, 4999L, 5000L, 20000L, 60000L, 60001L).map { msBucket(it, five) })
        val four = listOf("lt2s", "2to10s", "10to30s", "gt30s")
        assertEquals(listOf("lt2s", "2to10s", "10to30s", "10to30s", "gt30s"),
            listOf(1999L, 2000L, 10000L, 30000L, 30001L).map { msBucket(it, four) })
        assertEquals(listOf(0, 3, 999), listOf(-4, 2.6, 1500).map(::capCount))
    }

    @Test fun bucketsComeFromTheTable() {
        val table = parseEventsTable("""{"a_end": {"ms": ["lt2s", "2to10s", "10to30s", "gt30s"]}, "b_end": {"ms_bucket": ["lt1s", "gt1s"]}}""")
        assertEquals(listOf("lt2s", "2to10s", "10to30s", "gt30s"), table.buckets("a_end", "ms"))
        assertEquals("gt1s", msBucket(1500, table.buckets("b_end", "ms_bucket")))
        assertEquals("lt1s", msBucket(999, table.buckets("b_end", "ms_bucket")))
        kotlin.test.assertFailsWith<IllegalArgumentException> { msBucket(5, listOf("fast", "slow")) }
    }
}
