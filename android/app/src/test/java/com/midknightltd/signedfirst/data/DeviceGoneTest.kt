package com.midknightltd.signedfirst.data

import com.midknightltd.hybridkit.fake.FakeAnswer
import com.midknightltd.hybridkit.fake.FakeWorld
import com.midknightltd.hybridkit.gate.DeviceStatus
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.debug.FakeDeviceControl
import com.midknightltd.signedfirst.logic.Shared
import com.midknightltd.signedfirst.logic.TestShared
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * V20 (spec 9.8, line 3281): the device model is ready when the preview shows and gone when the call runs. Nothing goes
 * to the cloud without the envelope the person approved, and the record names the side that really ran.
 * Web: tests/unit/device-gone.test.ts, same two cases.
 */
class DeviceGoneTest {
    @BeforeTest fun setUp() = TestShared.install()

    private fun raw(path: String) = Shared.json(path).getValue("raw").jsonPrimitive.content

    private suspend fun kotlinx.coroutines.test.TestScope.run(decision: String): Triple<DebugWorld, OrderRecord, PreviewAsk> {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val world = FakeWorld(deviceAvailable = true, online = true)
        val device = FakeDeviceControl(status = DeviceStatus.AVAILABLE)
        val w = DebugWorld(
            scope, device = device, world = world,
            answers = listOf(FakeAnswer(feature = Features.SCOPE_DRAFT, text = raw("fixtures/model/scope_draft/g1.json"))),
        )
        w.core.start()
        w.core.gate.refresh()
        assertTrue(w.core.loadReadyWorkspace())
        val o = w.core.makeDraft(w.core.workspace.value.jobs.values.first(), "add two pot lights in the hall, client supplies fixtures, adds one day")!!
        var asked: PreviewAsk? = null
        launch {
            val req = w.core.sheet.first { it != null }!!
            asked = req.ask
            // The model goes away while the sheet is open.
            world.deviceAvailable = false
            device.status = DeviceStatus.UNAVAILABLE
            w.core.gate.refresh()
            req.answer.complete(PreviewAnswer(decision))
        }
        w.core.draftExtra(o.id, forceCloud = true)
        advanceUntilIdle()
        scope.cancel()
        return Triple(w, w.core.workspace.value.orders[o.id]!!, asked!!)
    }

    private fun cloudCalls(w: DebugWorld) = w.engine.calls.count { it.spec.feature == Features.SCOPE_DRAFT && "CLOUD" in it.spec.mode.name }

    @Test fun v20ThePersonPicksTheDeviceTheDeviceIsGoneAtTheCallNoCloudRequest() = runTest {
        val (w, order, asked) = run("device")
        assertTrue(asked.deviceReady, "the sheet offered the device")
        assertEquals(0, cloudCalls(w), "calls: ${w.engine.calls.map { it.spec.mode }}")
        assertEquals(emptyList<String>(), w.core.whatGoesUp.log.entries().map { it.feature }, "nothing in What goes up")
        assertEquals(emptyList(), order.lines)
    }

    @Test fun v20ThePersonApprovesTheCloudTheDeviceIsGoneAtTheCallOneRequestRecordedAsTheCloud() = runTest {
        val (w, order, asked) = run("send")
        assertTrue(asked.deviceReady)
        assertEquals(1, w.core.whatGoesUp.log.entries().count { it.feature == Features.SCOPE_DRAFT }, "one approved request")
        assertTrue(order.lines.isNotEmpty())
        assertEquals("IN_CLOUD", order.draftSource)
    }
}
