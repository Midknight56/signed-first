package com.midknightltd.hybridkit.proof

import com.midknightltd.hybridkit.ai.CloudSwitch
import com.midknightltd.hybridkit.ai.Feature
import com.midknightltd.hybridkit.ai.HybridRouter
import com.midknightltd.hybridkit.ai.TestGate
import com.midknightltd.hybridkit.core.FixedSignal
import com.midknightltd.hybridkit.core.Mode
import com.midknightltd.hybridkit.core.TestClock
import com.midknightltd.hybridkit.fake.FakeAnswer
import com.midknightltd.hybridkit.fake.FakeEngine
import com.midknightltd.hybridkit.fake.FakeWorld
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/** The batch proof: one CSV row per call through the app's real router, so a phone run can be read back as a file. */
class BatchProofTest {
    private val world = FakeWorld(deviceAvailable = true)
    private val gate = TestGate(ready = true)
    private var cloudOn = true

    private fun router() = HybridRouter(
        engine = FakeEngine(world).also { it.script(FakeAnswer("F2_line", text = "rows")) },
        gate = gate,
        signal = FixedSignal(true),
        cloud = CloudSwitch { cloudOn },
        clock = TestClock(),
        sleeper = {},
    ).also { it.register(Feature("F2_line", Mode.PREFER_ON_DEVICE, { listOf("gemini-a") })) }

    @Test fun eachRowIsOneCsvLineWithTheSideTheRouterReports() = runTest {
        val rows = listOf(ProofRow("pa7-01", "F2_line", "55 inch tv"), ProofRow("pa7-02", "F2_line", "sofa"))
        val out = BatchProof.run(router(), rows)
        assertEquals(2, out.size)
        assertEquals(listOf("DEVICE", "DEVICE"), out.map { it.source })
        assertEquals(listOf("DEVICE", "DEVICE"), out.map { it.requestedMode })
        assertTrue(out.all { it.ok && it.error.isEmpty() })
        val csv = BatchProof.csv(out).trimEnd().lines()
        assertEquals(BatchProof.HEADER, csv[0])
        assertEquals(3, csv.size)
        assertTrue(csv[1].startsWith("pa7-01,DEVICE,DEVICE,"), csv[1])
    }

    @Test fun aPhoneWithNoModelGivesAFailedRowNotACloudAnswer() = runTest {
        gate.ready = false
        val out = BatchProof.run(router(), listOf(ProofRow("g01", "F2_line", "Take in waist 2 cm.")))
        val r = out.single()
        assertEquals("NONE", r.source)
        assertEquals(false, r.ok)
        assertTrue(r.error.startsWith("DEVICE_MISSING"), r.error)
    }

    @Test fun anyLetsTheFeatureModeChooseAndRecordsIt() = runTest {
        gate.ready = false
        world.deviceAvailable = false
        val out = BatchProof.run(router(), listOf(ProofRow("e1", "F2_line", "pot lights")), side = BatchProof.Side.ANY)
        assertEquals("PREFER_ON_DEVICE", out.single().requestedMode)
        assertEquals("CLOUD", out.single().source)
        assertEquals("gemini-a", out.single().model)
    }

    @Test fun anUnknownFeatureIsAFailedRowAndTheRunGoesOn() = runTest {
        val out = BatchProof.run(router(), listOf(ProofRow("x", "nope", "a"), ProofRow("y", "F2_line", "b")))
        assertEquals(listOf(false, true), out.map { it.ok })
        assertTrue(out[0].error.contains("nope"), out[0].error)
    }

    @Test fun commasQuotesAndNewlinesAreEscaped() {
        val line = BatchProof.csvLine(ProofResult("a,b", "DEVICE", "NONE", "", 5, false, "OTHER: said \"no\"\nthen"))
        assertEquals("\"a,b\",DEVICE,NONE,,5,false,\"OTHER: said \"\"no\"\" then\"", line)
    }

    @Test fun fixtureRowsComeFromAJsonArrayOrObjectByAPath() {
        val asks = """[{"id":"E1","ask":"add two pot lights"},{"id":"E2","ask":"move the outlet"}]"""
        assertEquals(listOf(ProofRow("E1", "draft", "add two pot lights"), ProofRow("E2", "draft", "move the outlet")),
            BatchProof.rowsFromJson(asks, "draft", "ask"))
        val golden = """{"id":"g01","fittings":[{"note":"Take in waist 2 cm."}]}"""
        assertEquals(listOf(ProofRow("g01", "read", "Take in waist 2 cm.")), BatchProof.rowsFromJson(golden, "read", "fittings.0.note"))
    }

    @Test fun repeatNamesEachRun() {
        val r = BatchProof.repeat(listOf(ProofRow("E1", "draft", "a")), 3)
        assertEquals(listOf("E1-r1", "E1-r2", "E1-r3"), r.map { it.id })
    }
}
