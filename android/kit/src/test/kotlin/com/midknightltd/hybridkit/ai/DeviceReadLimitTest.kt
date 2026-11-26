package com.midknightltd.hybridkit.ai

import com.midknightltd.hybridkit.core.DeviceOption
import com.midknightltd.hybridkit.core.Clock
import com.midknightltd.hybridkit.core.FailureKind
import com.midknightltd.hybridkit.core.FixedSignal
import com.midknightltd.hybridkit.core.KitFailure
import com.midknightltd.hybridkit.core.MemoryKeyValueStore
import com.midknightltd.hybridkit.core.Mode
import com.midknightltd.hybridkit.core.Side
import com.midknightltd.hybridkit.fake.FakeEngine
import com.midknightltd.hybridkit.fake.FakeWorld
import com.midknightltd.hybridkit.gate.DeviceModelControl
import com.midknightltd.hybridkit.gate.DeviceStatus
import com.midknightltd.hybridkit.gate.GateState
import com.midknightltd.hybridkit.gate.ModelGate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout

@OptIn(ExperimentalCoroutinesApi::class)
class DeviceReadLimitTest {
    private class Control : DeviceModelControl {
        var readStatus: suspend () -> DeviceStatus = { DeviceStatus.AVAILABLE }
        override suspend fun status(option: DeviceOption) = readStatus()
        override fun download(option: DeviceOption) = emptyFlow<Nothing>()
        override suspend fun warmUp(option: DeviceOption) = Unit
        override suspend fun modelName(option: DeviceOption) = null
    }

    private class Engine : ModelEngine by FakeEngine(FakeWorld(deviceAvailable = true)) {
        var createSession: suspend () -> Unit = {}
        var answer: suspend () -> Unit = {}
        override suspend fun generateText(spec: InstanceSpec, prompt: KitPrompt): EngineReply<String> {
            createSession()
            answer()
            return EngineReply("ok", "ok", Side.DEVICE)
        }

        override fun streamText(spec: InstanceSpec, prompt: KitPrompt) = flow {
            createSession()
            answer()
            emit(EngineChunk("ok", Side.DEVICE))
        }
    }

    private val control = Control()
    private val engine = Engine()
    private val gate = ModelGate(control, MemoryKeyValueStore()) { DeviceOption.STABLE }
    private val prompt = KitPrompt("shift line")

    private fun TestScope.router(limitMs: Long = 90_000) =
        HybridRouter(engine, gate, FixedSignal(true), CloudSwitch { false }, deviceClock = Clock { currentTime }).apply {
            register(Feature("read", Mode.ONLY_ON_DEVICE, { emptyList() }, deviceTimeoutMs = limitMs))
        }

    private suspend fun TestScope.expectTimeout(router: HybridRouter, ms: Long) {
        val start = currentTime
        val result = withTimeout(ms + 1) { router.text("read", prompt) }
        assertEquals(FailureKind.TIMEOUT, assertIs<RunResult.Failed>(result).failure.kind)
        assertEquals(ms, currentTime - start)
    }

    @Test fun hungStatusGivesTimeoutAtFiveSeconds() = runTest {
        gate.refresh()
        control.readStatus = { awaitCancellation() }
        expectTimeout(router(), 5000)
    }

    @Test fun featureLimitCoversStatusAndCancelsIt() = runTest {
        gate.refresh()
        var cancelled = false
        control.readStatus = {
            try { awaitCancellation() } finally { cancelled = true }
        }
        expectTimeout(router(1000), 1000)
        assertTrue(cancelled)
    }

    @Test fun featureLimitIncludesStatusBeforeHungSessionCreation() = runTest {
        gate.refresh()
        control.readStatus = { delay(400); DeviceStatus.AVAILABLE }
        var cancelled = false
        var sessionStarted = -1L
        engine.createSession = {
            sessionStarted = currentTime
            try { awaitCancellation() } finally { cancelled = true }
        }
        expectTimeout(router(1000), 1000)
        assertEquals(400, sessionStarted)
        assertTrue(cancelled)
    }

    @Test fun featureLimitIncludesStatusAndSessionBeforeHungAnswer() = runTest {
        gate.refresh()
        control.readStatus = { delay(300); DeviceStatus.AVAILABLE }
        engine.createSession = { delay(400) }
        var cancelled = false
        var answerStarted = -1L
        engine.answer = {
            answerStarted = currentTime
            try { awaitCancellation() } finally { cancelled = true }
        }
        expectTimeout(router(1000), 1000)
        assertEquals(700, answerStarted)
        assertTrue(cancelled)
    }

    @Test fun timedOutGateReportsCheckFailureAndNextCallCanRun() = runTest {
        control.readStatus = { awaitCancellation() }
        assertEquals(GateState.CheckFailed(timedOut = true), withTimeout(5001) { gate.refresh() })
        assertEquals(5000, currentTime)
        control.readStatus = { DeviceStatus.AVAILABLE }
        assertEquals("ok", assertIs<RunResult.Ok<String>>(router().text("read", prompt)).reply.text)
    }

    @Test fun hungDeviceStreamReturnsTimeoutAtTheFeatureLimit() = runTest {
        gate.refresh()
        control.readStatus = { delay(300); DeviceStatus.AVAILABLE }
        engine.answer = { awaitCancellation() }
        val failure = assertFailsWith<KitFailure> {
            withTimeout(1001) { router(1000).stream("read", prompt).toList() }
        }
        assertEquals(FailureKind.TIMEOUT, failure.kind)
        assertEquals(1000, currentTime)
    }
}
