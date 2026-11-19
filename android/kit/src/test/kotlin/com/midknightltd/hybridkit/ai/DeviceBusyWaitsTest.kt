package com.midknightltd.hybridkit.ai

import com.midknightltd.hybridkit.core.FailureKind
import com.midknightltd.hybridkit.core.FixedSignal
import com.midknightltd.hybridkit.core.Mode
import com.midknightltd.hybridkit.core.TestClock
import com.midknightltd.hybridkit.fake.FakeAnswer
import com.midknightltd.hybridkit.fake.FakeEngine
import com.midknightltd.hybridkit.fake.FakeWorld
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlinx.coroutines.test.runTest

/**
 * Android ErrorCode.BUSY waits are set per app: one app's spec says 2 s, 4 s, 8 s, then the
 * busy words; another's says 1, 2, 4 s, the default. A virtual clock moves only when the
 * router waits, so each device call's time is exact.
 */
class DeviceBusyWaitsTest {
    private val clock = TestClock(0)
    private val fake = FakeEngine(FakeWorld(deviceAvailable = true))
    private val callTimes = mutableListOf<Long>()
    private val timed = object : ModelEngine by fake {
        override suspend fun generateText(spec: InstanceSpec, prompt: KitPrompt): EngineReply<String> {
            callTimes += clock.now
            return fake.generateText(spec, prompt)
        }
    }

    private fun router(waits: List<Long>? = null) = (if (waits == null)
        HybridRouter(timed, TestGate(ready = true), FixedSignal(true), CloudSwitch { false }, clock, { clock.advance(it) })
    else
        HybridRouter(timed, TestGate(ready = true), FixedSignal(true), CloudSwitch { false }, clock, { clock.advance(it) }, deviceBusyWaitsMs = waits)
    ).apply { register(Feature("f", Mode.ONLY_ON_DEVICE, { listOf("gemini-a") })) }

    @Test fun threeBusyAnswersThenAnAnswerCallsAt0And2And6And14Seconds() = runTest {
        val router = router(listOf(2_000L, 4_000L, 8_000L))
        fake.script(FakeAnswer("f", error = "device_busy", times = 3), FakeAnswer("f", text = "ok"))
        assertEquals("ok", assertIs<RunResult.Ok<*>>(router.text("f", KitPrompt("x"))).reply.text)
        assertEquals(listOf(0L, 2_000L, 6_000L, 14_000L), callTimes)
    }

    @Test fun fourBusyAnswersGiveTheBusyFailure() = runTest {
        val router = router(listOf(2_000L, 4_000L, 8_000L))
        fake.script(FakeAnswer("f", error = "device_busy"))
        assertEquals(FailureKind.DEVICE_BUSY, assertIs<RunResult.Failed>(router.text("f", KitPrompt("x"))).failure.kind)
        assertEquals(listOf(0L, 2_000L, 6_000L, 14_000L), callTimes)
    }

    @Test fun theDefaultStays1And2And4Seconds() = runTest {
        val router = router()
        fake.script(FakeAnswer("f", error = "device_busy"))
        assertEquals(FailureKind.DEVICE_BUSY, assertIs<RunResult.Failed>(router.text("f", KitPrompt("x"))).failure.kind)
        assertEquals(listOf(0L, 1_000L, 3_000L, 7_000L), callTimes)
    }
}
