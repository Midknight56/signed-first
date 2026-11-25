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
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * "Draft when signal is back" (spec 3.7, web app/ai.ts queueDraft and runQueued): with no signal, draft, reader and
 * clause wait in the cloud queue and run for real when signal returns; nothing is queued without the consent step.
 */
class CloudQueueTest {
    @BeforeTest fun setUp() = TestShared.install()

    private fun raw(path: String) = Shared.json(path).getValue("raw").jsonPrimitive.content

    private fun TestScope.offlineWorld(device: Boolean = false): Pair<CoroutineScope, DebugWorld> {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val w = DebugWorld(
            scope,
            device = FakeDeviceControl(status = if (device) DeviceStatus.AVAILABLE else DeviceStatus.UNAVAILABLE),
            world = FakeWorld(deviceAvailable = device, online = false),
            answers = listOf(
                FakeAnswer(feature = Features.SCOPE_DRAFT, side = if (device) "ON_DEVICE" else "IN_CLOUD", text = raw("fixtures/model/scope_draft/g1.json")),
                FakeAnswer(feature = Features.CLIENT_SUMMARY, text = raw("fixtures/model/client_summary/ok.json")),
                FakeAnswer(feature = Features.SECOND_READER, text = raw("fixtures/model/second_reader/g12.json")),
                FakeAnswer(feature = Features.CLAUSE_CARDS, side = "IN_CLOUD", text = raw("fixtures/model/clause_cards/c1.json")),
            ),
            online = false,
        )
        return scope to w
    }

    private fun DebugWorld.signalBack() { world.online = true; signal.set(true) }
    private fun DebugWorld.calls(f: String) = engine.calls.count { it.spec.feature == f }

    @Test fun aDraftWaitsForSignalAfterSendAndRunsWhenSignalReturns() = runTest {
        val (scope, w) = offlineWorld()
        w.core.start()
        assertTrue(w.core.loadReadyWorkspace())
        val job = w.core.workspace.value.jobs.values.first()
        val o = w.core.makeDraft(job, "add two pot lights in the hall")!!
        w.core.draftExtra(o.id)
        advanceUntilIdle()
        assertEquals(DraftRun.Phase.NoSignalNoModel, w.core.draftRuns.value[o.id]?.phase)

        w.core.queueDraft(o.id)
        advanceUntilIdle()
        // No standing yes: the sheet asks before anything is queued.
        w.core.sheet.value!!.answer.complete(PreviewAnswer("send"))
        advanceUntilIdle()
        assertEquals(DraftRun.Phase.Waiting, w.core.draftRuns.value[o.id]?.phase)
        // The order says it waits, so its chip and the Ledger's Waiting count do (web setAsk).
        assertEquals("WAITING", w.core.workspace.value.orders[o.id]!!.draftSource)
        assertEquals(1, w.core.queue.refreshCounts().waiting)
        assertEquals(0, w.calls(Features.SCOPE_DRAFT))

        w.signalBack()
        w.core.onSignal()
        advanceUntilIdle()
        assertEquals(1, w.calls(Features.SCOPE_DRAFT), "the queued draft went up when signal returned")
        val saved = w.core.workspace.value.orders[o.id]!!
        assertTrue(saved.lines.isNotEmpty())
        assertEquals("IN_CLOUD", saved.draftSource)
        assertNull(w.core.draftRuns.value[o.id])
        assertEquals(listOf("scope_draft"), w.core.whatGoesUp.log.entries().map { it.feature })
        scope.cancel()
    }

    // Spec C R-15 (kit 0f0a83a): Device model only, switched on after the job was queued, keeps it waiting when
    // signal returns; switched off again, the same job sends once.
    /** A draft queued with no signal, ready for what happens to it next. */
    private suspend fun TestScope.queuedDraft(): Triple<CoroutineScope, DebugWorld, String> {
        val (scope, w) = offlineWorld()
        w.core.start()
        assertTrue(w.core.loadReadyWorkspace())
        val job = w.core.workspace.value.jobs.values.first()
        val o = w.core.makeDraft(job, "add two pot lights in the hall")!!
        w.core.queueDraft(o.id)
        advanceUntilIdle()
        w.core.sheet.value!!.answer.complete(PreviewAnswer("send"))
        advanceUntilIdle()
        return Triple(scope, w, o.id)
    }

    @Test fun aRemovedDraftNoLongerWaits() = runTest {
        val (scope, w, id) = queuedDraft()
        w.core.removeWaiting(w.env.jobStore.all().single { it.kind == Features.SCOPE_DRAFT })
        advanceUntilIdle()
        assertEquals("HAND", w.core.workspace.value.orders[id]!!.draftSource)
        assertNull(w.core.draftRuns.value[id])
        scope.cancel()
    }

    @Test fun aQueuedDraftTheOrderMovedOnFromNoLongerWaits() = runTest {
        val (scope, w, id) = queuedDraft()
        assertTrue(w.core.saveOrder(w.core.workspace.value.orders[id]!!.copy(daysAdded = 1)))
        w.signalBack()
        w.core.onSignal()
        advanceUntilIdle()
        assertEquals(0, w.calls(Features.SCOPE_DRAFT))
        assertEquals("HAND", w.core.workspace.value.orders[id]!!.draftSource)
        scope.cancel()
    }

    /** The app starts again with no signal: the job from the last run is in the count at the top of every screen. */
    @Test fun aJobFromTheLastRunIsCountedAtStartWithNoSignal() = runTest {
        val (first, was, _) = queuedDraft()
        val left = was.env.jobStore.all().single { it.kind == Features.SCOPE_DRAFT }
        first.cancel()
        val (scope, w) = offlineWorld()
        w.env.jobStore.put(left)
        w.core.start()
        advanceUntilIdle()
        assertEquals(w.core.workspace.value.unsynced.size + 1, w.core.waitingCount)
        scope.cancel()
    }

    @Test fun aWaitingJobDoesNotSendWhileDeviceModelOnlyIsOn() = runTest {
        val (scope, w) = offlineWorld()
        w.core.start()
        assertTrue(w.core.loadReadyWorkspace())
        val job = w.core.workspace.value.jobs.values.first()
        val o = w.core.makeDraft(job, "add two pot lights in the hall")!!
        w.core.queueDraft(o.id)
        advanceUntilIdle()
        w.core.sheet.value!!.answer.complete(PreviewAnswer("send"))
        advanceUntilIdle()
        assertEquals(1, w.core.queue.refreshCounts().waiting)

        val prefs = w.core.workspace.value.preferences!!
        w.core.savePrefs(prefs.copy(useCloud = false))
        w.signalBack()
        w.core.onSignal()
        advanceUntilIdle()
        assertEquals(0, w.calls(Features.SCOPE_DRAFT), "Device model only: nothing goes up")
        assertEquals(1, w.core.queue.refreshCounts().waiting, "the job still waits")

        w.core.savePrefs(prefs.copy(useCloud = true))
        w.core.onSignal()
        advanceUntilIdle()
        assertEquals(1, w.calls(Features.SCOPE_DRAFT), "cloud back on: it sends once")
        scope.cancel()
    }

    @Test fun aCancelledSheetQueuesNothing() = runTest {
        val (scope, w) = offlineWorld()
        w.core.start()
        assertTrue(w.core.loadReadyWorkspace())
        val job = w.core.workspace.value.jobs.values.first()
        val o = w.core.makeDraft(job, "add two pot lights in the hall")!!
        w.core.queueDraft(o.id)
        advanceUntilIdle()
        w.core.sheet.value!!.answer.complete(PreviewAnswer("cancel"))
        advanceUntilIdle()
        assertEquals(0, w.core.queue.refreshCounts().waiting)
        w.signalBack()
        w.core.onSignal()
        advanceUntilIdle()
        assertEquals(0, w.calls(Features.SCOPE_DRAFT))
        scope.cancel()
    }

    @Test fun anOfflineReaderWaitsAndRunsWhenSignalReturns() = runTest {
        val (scope, w) = offlineWorld(device = true)
        w.core.start()
        w.core.gate.refresh()
        assertTrue(w.core.loadReadyWorkspace())
        w.core.giveConsent(Features.SECOND_READER)
        val job = w.core.workspace.value.jobs.values.first()
        val o = w.core.makeDraft(job, "add two pot lights in the hall")!!
        w.core.draftExtra(o.id)
        advanceUntilIdle()
        assertTrue(w.core.workspace.value.orders[o.id]!!.lines.isNotEmpty(), "the device drafted with no signal")
        assertEquals("waiting", w.core.workspace.value.orders[o.id]!!.secondReader?.status)
        assertEquals(0, w.calls(Features.SECOND_READER))

        w.signalBack()
        w.core.onSignal()
        advanceUntilIdle()
        assertEquals(1, w.calls(Features.SECOND_READER))
        val status = w.core.workspace.value.orders[o.id]!!.secondReader?.status
        assertTrue(status != "waiting" && status != null, "the reader answered: $status")
        scope.cancel()
    }

    // V25 (spec 9.8): the reader for the device draft waits for the signal; the device goes away and the person asks
    // again, so A1 is queued for the same order. When the signal is back, A3 waits for the accepted draft: no reader
    // call goes up before the draft call, and only the reader of the new draft goes up.
    @Test fun v25AQueuedReaderWaitsForTheQueuedDraftOfItsOrder() = runTest {
        val (scope, w) = offlineWorld(device = true)
        w.core.start()
        w.core.gate.refresh()
        assertTrue(w.core.loadReadyWorkspace())
        w.core.giveConsent(Features.SECOND_READER)
        w.core.giveConsent(Features.SCOPE_DRAFT)
        val job = w.core.workspace.value.jobs.values.first()
        val o = w.core.makeDraft(job, "add two pot lights in the hall")!!
        w.core.draftExtra(o.id)
        advanceUntilIdle()
        val first = w.core.workspace.value.orders[o.id]!!
        assertEquals("waiting", first.secondReader?.status)

        w.device.status = DeviceStatus.UNAVAILABLE
        w.world.deviceAvailable = false
        w.core.gate.refresh()
        w.core.draftExtra(o.id)
        advanceUntilIdle()
        w.core.queueDraft(o.id)
        advanceUntilIdle()
        assertEquals(2, w.core.queue.refreshCounts().waiting, "the reader and the draft both wait")

        val before = w.engine.calls.size
        w.signalBack()
        w.core.onSignal()
        advanceUntilIdle()
        val order = w.engine.calls.drop(before).map { it.spec.feature }.filter { it == Features.SCOPE_DRAFT || it == Features.SECOND_READER }
        assertEquals(listOf(Features.SCOPE_DRAFT, Features.SECOND_READER), order, "calls after the signal, in order")
        val now = w.core.workspace.value.orders[o.id]!!
        assertTrue(now.draftRevision != first.draftRevision, "the queued draft was accepted")
        assertEquals(now.draftRevision, now.secondReader?.forRevision)
        scope.cancel()
    }

    @Test fun anOfflineClauseReadWaitsAndRunsWhenSignalReturns() = runTest {
        val (scope, w) = offlineWorld()
        w.core.start()
        assertTrue(w.core.loadReadyWorkspace())
        val run = async { w.core.readClause("Completion date within 14 days.") }
        advanceUntilIdle()
        w.core.sheet.value!!.answer.complete(PreviewAnswer("send"))
        advanceUntilIdle()
        assertTrue(run.await())
        assertEquals("waiting", w.core.workspace.value.clause?.status)
        assertEquals(0, w.calls(Features.CLAUSE_CARDS))

        w.signalBack()
        w.core.onSignal()
        advanceUntilIdle()
        assertEquals(1, w.calls(Features.CLAUSE_CARDS))
        assertEquals("read", w.core.workspace.value.clause?.status)
        scope.cancel()
    }
}
