package com.midknightltd.signedfirst.data

import com.midknightltd.hybridkit.fake.FakeAnswer
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.logic.Shared
import com.midknightltd.signedfirst.logic.TestShared
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Spec 3.8 loading: a draft answer that fails its check is asked once more on the same side with the rule it broke,
 * and the card says "That took a while. Trying once more." (web: ai.ts runOnceMore). A second failure is the error.
 */
class DraftRetryTest {
    @BeforeTest fun setUp() = TestShared.install()

    private fun raw(path: String) = Shared.json(path).getValue("raw").jsonPrimitive.content

    private suspend fun kotlinx.coroutines.test.TestScope.run(first: FakeAnswer): Pair<List<DraftRun.Phase>, DebugWorld> {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val w = DebugWorld(scope, answers = listOf(
            first,
            FakeAnswer(feature = Features.SCOPE_DRAFT, side = "IN_CLOUD", text = raw("fixtures/model/scope_draft/g1.json")),
            FakeAnswer(feature = Features.CLIENT_SUMMARY, text = raw("fixtures/model/client_summary/ok.json")),
            FakeAnswer(feature = Features.SECOND_READER, text = raw("fixtures/model/second_reader/g12.json")),
        ))
        w.core.start()
        listOf(Features.SCOPE_DRAFT, Features.SECOND_READER, Features.CLAUSE_CARDS, Features.JOB_SUMMARY).forEach { f -> w.core.giveConsent(f) }
        assertTrue(w.core.loadReadyWorkspace())
        val o = w.core.makeDraft(w.core.workspace.value.jobs.values.first(), "add two pot lights in the hall")!!
        val seen = mutableListOf<DraftRun.Phase>()
        val watch = launch(UnconfinedTestDispatcher(testScheduler)) { w.core.draftRuns.collect { m -> m[o.id]?.let { seen += it.phase } } }
        w.core.draftExtra(o.id)
        advanceUntilIdle()
        watch.cancel()
        assertTrue(w.core.workspace.value.orders[o.id]!!.lines.isNotEmpty(), "phases: $seen")
        val calls = w.engine.calls.filter { it.spec.feature == Features.SCOPE_DRAFT }
        assertEquals(2, calls.size)
        assertTrue("Your last answer broke this rule" in calls[1].prompt || "Follow every rule" in calls[1].prompt, calls[1].prompt.take(200))
        scope.cancel()
        return seen to w
    }

    @Test fun anAnswerThatFailsItsCheckIsAskedOnceMore() = runTest {
        val (seen, _) = run(FakeAnswer(feature = Features.SCOPE_DRAFT, side = "IN_CLOUD", text = "this is not a draft", times = 1))
        assertTrue(seen.any { it is DraftRun.Phase.Running && it.retrying }, "phases: $seen")
    }
}
