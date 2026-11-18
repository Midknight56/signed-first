package com.midknightltd.signedfirst.data

import com.midknightltd.hybridkit.fake.FakeAnswer
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.logic.TestShared
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A cloud answer that fails the check is an error state, never "nothing found" or zero lines. */
class DraftRunTest {
    @BeforeTest fun setUp() = TestShared.install()

    private suspend fun TestScope.draftWith(answer: FakeAnswer): Pair<Core, String> {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val w = DebugWorld(scope, answers = listOf(answer))
        w.core.start()
        // These tests are about the draft states, not the consent step (ConsentTest): the cloud has a standing yes.
        listOf(Features.SCOPE_DRAFT, Features.SECOND_READER, Features.CLAUSE_CARDS, Features.JOB_SUMMARY).forEach { f -> w.core.giveConsent(f) }
        assertTrue(w.core.loadReadyWorkspace())
        val job = w.core.workspace.value.jobs.values.first()
        val order = w.core.makeDraft(job, "add two pot lights in the hall")!!
        w.core.draftExtra(order.id)
        advanceUntilIdle()
        scope.cancel()
        return w.core to order.id
    }

    @Test fun anAnswerThatFailsTheCheckShowsTheErrorState() = runTest {
        val (core, id) = draftWith(FakeAnswer(feature = Features.SCOPE_DRAFT, side = "IN_CLOUD", text = "this is not the answer shape"))
        assertEquals(DraftRun.Phase.Failed, core.draftRuns.value[id]?.phase)
        assertTrue(core.workspace.value.orders[id]!!.lines.isEmpty())
    }

    @Test fun aCloudErrorShowsTheErrorState() = runTest {
        val (core, id) = draftWith(FakeAnswer(feature = Features.SCOPE_DRAFT, side = "IN_CLOUD", error = "forbidden", http = 403))
        assertEquals(DraftRun.Phase.Failed, core.draftRuns.value[id]?.phase)
    }
}
