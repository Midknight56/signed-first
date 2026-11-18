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
import kotlin.test.assertTrue

/**
 * Spec 3.8 "Also asked" chip, "Add it": runs the draft on the quote alone and appends its lines, keeping the lines
 * already there, the days and the ask (web: runDraft(orderKey, { quote }) and applyDraft(..., append = true)).
 */
class ReaderAddItTest {
    @BeforeTest fun setUp() = TestShared.install()

    private fun raw(path: String) = Shared.json(path).getValue("raw").jsonPrimitive.content

    @Test fun addItDraftsTheQuoteAloneAndAppendsItsLines() = runTest {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val w = DebugWorld(scope, answers = listOf(
            FakeAnswer(feature = Features.SCOPE_DRAFT, text = raw("fixtures/model/scope_draft/g1.json")),
            FakeAnswer(feature = Features.CLIENT_SUMMARY, text = raw("fixtures/model/client_summary/ok.json")),
            FakeAnswer(feature = Features.SECOND_READER, text = raw("fixtures/model/second_reader/g12.json")),
        ))
        w.core.start()
        listOf(Features.SCOPE_DRAFT, Features.SECOND_READER, Features.CLAUSE_CARDS, Features.JOB_SUMMARY).forEach { f -> w.core.giveConsent(f) }
        assertTrue(w.core.loadReadyWorkspace())
        val o = w.core.makeDraft(w.core.workspace.value.jobs.values.first(), "add two pot lights in the hall")!!
        w.core.draftExtra(o.id)
        advanceUntilIdle()
        val first = w.core.workspace.value.orders[o.id]!!
        assertTrue(first.lines.isNotEmpty())
        w.core.draftExtra(o.id, quote = "add two pot lights in the hall")
        advanceUntilIdle()
        val after = w.core.workspace.value.orders[o.id]!!
        assertEquals(first.lines.size * 2, after.lines.size, "the quote's lines come after the lines already there")
        assertEquals(first.lines.map { it.work }, after.lines.take(first.lines.size).map { it.work })
        assertEquals(first.daysAdded, after.daysAdded)
        assertEquals("add two pot lights in the hall", after.ask)
        assertEquals(after.lines.size, after.lines.map { it.id }.toSet().size, "line ids stay unique")
        val prompts = w.engine.calls.filter { it.spec.feature == Features.SCOPE_DRAFT }
        assertEquals(2, prompts.size)
        scope.cancel()
    }
}
