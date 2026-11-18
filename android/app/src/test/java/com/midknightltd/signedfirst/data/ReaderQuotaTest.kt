package com.midknightltd.signedfirst.data

import com.midknightltd.hybridkit.fake.FakeAnswer
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.logic.Shared
import com.midknightltd.signedfirst.logic.TestShared
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * The second reader's model has its own free daily limit. When it answers 429, only the reader waits for the cloud
 * and says so; drafts on the draft model go on (receipt: the reader model answered 429 while the draft model
 * answered, 17 Nov 2026, signed-first docs/receipts/free-tier.md).
 */
class ReaderQuotaTest {
    @BeforeTest fun setUp() = TestShared.install()

    private fun raw(path: String) = Shared.json(path).getValue("raw").jsonPrimitive.content

    @Test fun aReader429LeavesTheReaderWaitingAndDraftsGoOn() = runTest {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val readerModel = Shared.json("rules/model-defaults.json").getValue("second_reader_model").jsonPrimitive.content
        val w = DebugWorld(scope, answers = listOf(
            FakeAnswer(feature = Features.SCOPE_DRAFT, side = "IN_CLOUD", text = raw("fixtures/model/scope_draft/g1.json")),
            FakeAnswer(feature = Features.CLIENT_SUMMARY, text = raw("fixtures/model/client_summary/ok.json")),
            FakeAnswer(feature = Features.SECOND_READER, error = "rate_limited", http = 429),
        ))
        w.core.start()
        listOf(Features.SCOPE_DRAFT, Features.SECOND_READER, Features.CLAUSE_CARDS, Features.JOB_SUMMARY).forEach { f -> w.core.giveConsent(f) }
        assertTrue(w.core.loadReadyWorkspace())
        val job = w.core.workspace.value.jobs.values.first()
        val first = w.core.makeDraft(job, "add two pot lights in the hall")!!
        w.core.draftExtra(first.id)
        advanceUntilIdle()

        val readerCalls = w.engine.calls.filter { it.spec.feature == Features.SECOND_READER }
        assertEquals(1, readerCalls.size, "the reader tries only its own model, never the draft list (V16)")
        assertEquals(readerModel, readerCalls.single().spec.cloudModel)
        assertEquals("waiting", w.core.workspace.value.orders[first.id]!!.secondReader?.status)
        assertTrue(w.core.readerQuotaSpent.value, "the reader shows its own quota state")
        assertFalse(w.core.cloudQuotaSpent.value, "the reader's 429 does not mark the draft quota spent")

        val second = w.core.makeDraft(job, "add two pot lights in the hall")!!
        w.core.draftExtra(second.id)
        advanceUntilIdle()
        assertEquals(2, w.engine.calls.count { it.spec.feature == Features.SCOPE_DRAFT }, "the next draft still goes to the cloud")
        assertNotEquals(DraftRun.Phase.Quota, w.core.draftRuns.value[second.id]?.phase)
        assertTrue(w.core.workspace.value.orders[second.id]!!.lines.isNotEmpty())
        scope.cancel()
    }

    /** V16: a draft that stepped down to the reader's model leaves the reader unavailable; it is never sent. */
    @Test fun aDraftOnTheReaderModelLeavesTheReaderUnavailable() = runTest {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val d = Shared.json("rules/model-defaults.json")
        val primary = d.getValue("cloud_model_primary").jsonPrimitive.content
        val readerModel = d.getValue("second_reader_model").jsonPrimitive.content
        val w = DebugWorld(scope, answers = listOf(
            FakeAnswer(feature = Features.SCOPE_DRAFT, model = primary, error = "rate_limited", http = 429),
            FakeAnswer(feature = Features.SCOPE_DRAFT, model = readerModel, side = "IN_CLOUD", text = raw("fixtures/model/scope_draft/g1.json")),
            FakeAnswer(feature = Features.CLIENT_SUMMARY, text = raw("fixtures/model/client_summary/ok.json")),
            FakeAnswer(feature = Features.SECOND_READER, text = raw("fixtures/model/second_reader/g12.json")),
        ))
        w.core.start()
        listOf(Features.SCOPE_DRAFT, Features.SECOND_READER, Features.CLAUSE_CARDS, Features.JOB_SUMMARY).forEach { f -> w.core.giveConsent(f) }
        assertTrue(w.core.loadReadyWorkspace())
        val job = w.core.workspace.value.jobs.values.first()
        val o = w.core.makeDraft(job, "add two pot lights in the hall")!!
        w.core.draftExtra(o.id)
        advanceUntilIdle()
        val saved = w.core.workspace.value.orders[o.id]!!
        assertEquals(readerModel, saved.draftModel)
        assertEquals("unavailable", saved.secondReader?.status)
        assertEquals(0, w.engine.calls.count { it.spec.feature == Features.SECOND_READER })
        scope.cancel()
    }

    @Test fun anotherReaderFailureSaysTheCheckFailed() = runTest {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val w = DebugWorld(scope, answers = listOf(
            FakeAnswer(feature = Features.SCOPE_DRAFT, side = "IN_CLOUD", text = raw("fixtures/model/scope_draft/g1.json")),
            FakeAnswer(feature = Features.CLIENT_SUMMARY, text = raw("fixtures/model/client_summary/ok.json")),
            FakeAnswer(feature = Features.SECOND_READER, error = "forbidden", http = 403),
        ))
        w.core.start()
        listOf(Features.SCOPE_DRAFT, Features.SECOND_READER, Features.CLAUSE_CARDS, Features.JOB_SUMMARY).forEach { f -> w.core.giveConsent(f) }
        assertTrue(w.core.loadReadyWorkspace())
        val job = w.core.workspace.value.jobs.values.first()
        val o = w.core.makeDraft(job, "add two pot lights in the hall")!!
        w.core.draftExtra(o.id)
        advanceUntilIdle()
        assertEquals("failed", w.core.workspace.value.orders[o.id]!!.secondReader?.status)
        assertFalse(w.core.readerQuotaSpent.value)
        scope.cancel()
    }
}
