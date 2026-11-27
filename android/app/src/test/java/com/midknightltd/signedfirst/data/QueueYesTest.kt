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
import com.midknightltd.hybridkit.queue.CloudJob
import java.io.File
import kotlin.test.assertFalse

/**
 * Kit 882ee5a: a queued cloud job runs only with its own Send (approved) or a standing yes that still exists when it
 * runs. A yes taken back after queueing stops it; FileJobStore keeps "approved" across a restart.
 */
class QueueYesTest {
    @BeforeTest fun setUp() = TestShared.install()

    private fun raw(path: String) = Shared.json(path).getValue("raw").jsonPrimitive.content

    private fun TestScope.offlineWorld(): Pair<CoroutineScope, DebugWorld> {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val w = DebugWorld(
            scope,
            device = FakeDeviceControl(status = DeviceStatus.UNAVAILABLE),
            world = FakeWorld(deviceAvailable = false, online = false),
            answers = listOf(FakeAnswer(feature = Features.CLAUSE_CARDS, side = "IN_CLOUD", text = raw("fixtures/model/clause_cards/c1.json"))),
            online = false,
        )
        return scope to w
    }

    private fun DebugWorld.signalBack() { world.online = true; signal.set(true) }
    private fun DebugWorld.calls(f: String) = engine.calls.count { it.spec.feature == f }

    @Test fun aYesTakenBackAfterQueueingStopsTheJob() = runTest {
        val (scope, w) = offlineWorld()
        w.core.start()
        assertTrue(w.core.loadReadyWorkspace())
        w.core.save({ ws -> ws.copy(preferences = ws.preferences!!.copy(adultConfirmed = true)) })
        w.core.giveConsent(Features.CLAUSE_CARDS)
        assertTrue(w.core.readClause("Completion date within 14 days."))
        assertEquals(null, w.core.sheet.value, "a standing yes needs no sheet")
        assertFalse(w.env.jobStore.all().single().approved)
        w.core.save({ ws -> ws.copy(preferences = ws.preferences!!.copy(standingConsent = emptyList())) })
        w.signalBack()
        w.core.onSignal()
        advanceUntilIdle()
        assertEquals(0, w.calls(Features.CLAUSE_CARDS), "no yes, no send")
        assertEquals(0, w.env.jobStore.all().single().tries)
        scope.cancel()
    }

    @Test fun aJobSentWithItsOwnSendIsApprovedAndRuns() = runTest {
        val (scope, w) = offlineWorld()
        w.core.start()
        assertTrue(w.core.loadReadyWorkspace())
        val run = async { w.core.readClause("Completion date within 14 days.") }
        advanceUntilIdle()
        w.core.sheet.value!!.answer.complete(PreviewAnswer("send"))
        advanceUntilIdle()
        assertTrue(run.await())
        assertTrue(w.env.jobStore.all().single().approved)
        w.signalBack()
        w.core.onSignal()
        advanceUntilIdle()
        assertEquals(1, w.calls(Features.CLAUSE_CARDS))
        scope.cancel()
    }

    @Test fun waitingDraftEditsKeepWorkAndRemoveContactDetails() = runTest {
        val w = DebugWorld(backgroundScope, online = false)
        val core = w.core
        assertTrue(core.loadReadyWorkspace())
        val job = core.workspace.value.jobs.values.single()
        val order = core.makeDraft(job, "Move the outlet")!!
        w.env.jobStore.put(CloudJob(id = "edit", kind = Features.SCOPE_DRAFT, target = order.id,
            payload = """{"revision":0,"words":"Move the outlet"}"""))
        core.editQueuedWords("edit", "Add a light. Call 416-555-0142.")
        val words = queuedWords(w.env.jobStore.all().single().payload)
        assertTrue(words.contains("Add a light"))
        assertFalse(words.contains("416-555-0142"))
    }

    @Test fun fileJobStoreKeepsApprovedAcrossARestart() = runTest {
        val f = File.createTempFile("jobs", ".json").also { it.delete() }
        FileJobStore(f).put(CloudJob(id = "j1", kind = "clause_cards", payload = "p", approved = true))
        assertTrue(FileJobStore(f).all().single().approved)
        f.delete()
    }
}
