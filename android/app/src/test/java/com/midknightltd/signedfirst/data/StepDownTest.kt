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
import kotlin.test.assertTrue

/**
 * Spec 3.8 Error, quota: while the router steps down the cloud model list after a 429, the card says "Trying another
 * cloud model." The kit tells the app through RunListener.onStepDown; the running draft shows it.
 */
class StepDownTest {
    @BeforeTest fun setUp() = TestShared.install()

    private fun raw(path: String) = Shared.json(path).getValue("raw").jsonPrimitive.content

    @Test fun aDraft429OnTheFirstModelMarksTheRunningDraftAsSteppingDown() = runTest {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val d = Shared.json("rules/model-defaults.json")
        val primary = d.getValue("cloud_model_primary").jsonPrimitive.content
        val w = DebugWorld(scope, answers = listOf(
            FakeAnswer(feature = Features.SCOPE_DRAFT, model = primary, error = "rate_limited", http = 429),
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
        assertTrue(seen.any { it is DraftRun.Phase.Running && it.steppedDown }, "phases seen: $seen")
        assertTrue(w.core.workspace.value.orders[o.id]!!.lines.isNotEmpty())
        scope.cancel()
    }
}
