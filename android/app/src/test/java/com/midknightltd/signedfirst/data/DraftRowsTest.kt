package com.midknightltd.signedfirst.data

import com.midknightltd.hybridkit.fake.FakeAnswer
import com.midknightltd.hybridkit.fake.FakeWorld
import com.midknightltd.hybridkit.gate.DeviceStatus
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.debug.FakeDeviceControl
import com.midknightltd.signedfirst.logic.Line
import com.midknightltd.signedfirst.logic.Shared
import com.midknightltd.signedfirst.logic.TestShared
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Spec 9.8 rows about a draft answer on Android (web: tests/unit/db.test.ts). */
class DraftRowsTest {
    @BeforeTest fun setUp() = TestShared.install()

    private fun raw(path: String) = Shared.json(path).getValue("raw").jsonPrimitive.content

    // V26 (line 3287): an A1 answer that arrives after a hand edit is dropped (the revision moved); the hand edit stays.
    @Test fun v26ADraftAnswerThatArrivesAfterAHandEditIsDroppedAndTheHandEditStays() = runTest {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val w = DebugWorld(
            scope,
            device = FakeDeviceControl(status = DeviceStatus.AVAILABLE),
            world = FakeWorld(deviceAvailable = true, online = false),
            answers = listOf(
                FakeAnswer(feature = Features.SCOPE_DRAFT, side = "ON_DEVICE", text = raw("fixtures/model/scope_draft/g1.json"), delayMs = 5_000),
            ),
            online = false,
        )
        w.core.start()
        w.core.gate.refresh()
        assertTrue(w.core.loadReadyWorkspace())
        val job = w.core.workspace.value.jobs.values.first()
        val o = w.core.makeDraft(job, "add two pot lights in the hall")!!

        w.core.draftExtra(o.id)
        advanceTimeBy(1_000)
        val hand = Line(id = "l-hand", work = "Hand line", source = "", trade = "electrical", qtyMilli = 1000L, unit = "each")
        val mid = w.core.workspace.value.orders[o.id]!!
        assertTrue(w.core.saveOrder(mid.copy(lines = listOf(hand))))
        advanceUntilIdle()

        assertEquals(1, w.engine.calls.count { it.spec.feature == Features.SCOPE_DRAFT }, "the model did answer")
        assertEquals(listOf("Hand line"), w.core.workspace.value.orders[o.id]!!.lines.map { it.work })
        scope.cancel()
    }
}
