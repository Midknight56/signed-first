package com.midknightltd.signedfirst.data

import com.midknightltd.hybridkit.fake.FakeAnswer
import com.midknightltd.hybridkit.fake.FakeWorld
import com.midknightltd.hybridkit.gate.DeviceStatus
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.debug.FakeDeviceControl
import com.midknightltd.signedfirst.logic.Line
import com.midknightltd.signedfirst.logic.Shared
import com.midknightltd.signedfirst.logic.Stroke
import com.midknightltd.signedfirst.logic.TestShared
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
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

    // V68 (line 3326): every cloud model answers 429. The draft says the limit is used up, no model outside the free
    // list is tried (no paid fallback), and hand lines still price, sign, verify and export.
    @Test fun v68EveryCloudModel429HandDraftingPricingSigningAndExportStillWork() = runTest {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val free = Shared.json("rules/model-defaults.json").getValue("cloud_model_list").jsonArray.map { it.jsonPrimitive.content }.toSet()
        val w = DebugWorld(
            scope,
            device = FakeDeviceControl(status = DeviceStatus.UNAVAILABLE),
            world = FakeWorld(deviceAvailable = false, online = true),
            answers = listOf(FakeAnswer(feature = Features.SCOPE_DRAFT, error = "rate_limited", http = 429)),
        )
        w.core.start()
        w.core.giveConsent(Features.SCOPE_DRAFT)
        assertTrue(w.core.loadReadyWorkspace())
        val job = w.core.workspace.value.jobs.values.first()
        val o = w.core.makeDraft(job, "add closet shelf")!!
        w.core.draftExtra(o.id)
        advanceUntilIdle()

        assertEquals(DraftRun.Phase.Quota, w.core.draftRuns.value[o.id]?.phase)
        val cloud = w.engine.calls.filter { it.spec.feature == Features.SCOPE_DRAFT }.map { it.spec.cloudModel }
        assertTrue(cloud.isNotEmpty() && cloud.all { it in free }, "models tried: $cloud, free list: $free")
        assertTrue(w.core.workspace.value.orders[o.id]!!.lines.isEmpty())

        val line = Line(
            id = "l-shelf", work = "Add closet shelf", source = "add closet shelf", trade = "carpentry", qtyMilli = 1000L,
            unit = "each", taskItemId = "t-shelf", minutes = 40L, minutesFrom = "book", bundledUnitCents = 600L,
        )
        assertTrue(w.core.saveOrder(w.core.workspace.value.orders[o.id]!!.copy(lines = listOf(line))))
        val priced = w.core.workspace.value.orders[o.id]!!
        assertTrue(priced.totals.totalCents > 0, "the hand line is priced")
        w.core.approveDetails(priced)
        val session = assertNotNull(w.core.beginSigning(w.core.workspace.value.orders[o.id]!!))
        val strokes = listOf(
            Stroke(listOf(100L, 500L, 0L, 150L, 450L, 20L, 200L, 500L, 40L)),
            Stroke(listOf(220L, 500L, 60L, 300L, 450L, 80L, 380L, 500L, 100L)),
            Stroke(listOf(400L, 500L, 120L, 500L, 450L, 140L, 600L, 500L, 160L)),
        )
        val signed = w.core.sign(session, "Dana Whitfield", strokes)
        assertEquals("signed", signed.status)
        assertTrue(w.core.verify(signed))
        assertNotNull(w.core.pdfSource(signed), "export has its source")
        scope.cancel()
    }
}
