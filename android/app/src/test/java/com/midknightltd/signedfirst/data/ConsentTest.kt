package com.midknightltd.signedfirst.data

import com.midknightltd.hybridkit.fake.FakeAnswer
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
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Consent before the cloud (spec 3.11, web app/ai.ts): a cloud call with no standing yes shows the preview sheet and
 * sends nothing until the answer is "send". Edited words are the words sent. "Always" is a standing yes.
 */
class ConsentTest {
    @BeforeTest fun setUp() = TestShared.install()

    private fun raw(path: String) = Shared.json(path).getValue("raw").jsonPrimitive.content

    private val cloudAnswers by lazy {
        listOf(
            FakeAnswer(feature = Features.SCOPE_DRAFT, side = "IN_CLOUD", text = raw("fixtures/model/scope_draft/g1.json")),
            FakeAnswer(feature = Features.CLIENT_SUMMARY, text = raw("fixtures/model/client_summary/ok.json")),
            FakeAnswer(feature = Features.SECOND_READER, text = raw("fixtures/model/second_reader/g12.json")),
        )
    }

    private fun TestScope.world(device: DeviceStatus = DeviceStatus.UNAVAILABLE, answers: List<FakeAnswer> = cloudAnswers): Pair<CoroutineScope, DebugWorld> {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        return scope to DebugWorld(scope, device = FakeDeviceControl(status = device), answers = answers,
            world = com.midknightltd.hybridkit.fake.FakeWorld(deviceAvailable = device == DeviceStatus.AVAILABLE, online = true))
    }

    private fun DebugWorld.cloudCalls(feature: String) = engine.calls.count { it.spec.feature == feature }

    @Test fun aCloudDraftWithNoYesShowsTheSheetAndSendsNothing() = runTest {
        val (scope, w) = world()
        w.core.start()
        assertTrue(w.core.loadReadyWorkspace())
        val job = w.core.workspace.value.jobs.values.first()
        val o = w.core.makeDraft(job, "add two pot lights in the hall")!!
        w.core.draftExtra(o.id)
        advanceUntilIdle()

        val sheet = assertNotNull(w.core.sheet.value, "the preview sheet is up")
        assertEquals("scope_draft", sheet.ask.feature)
        assertEquals(0, w.cloudCalls(Features.SCOPE_DRAFT), "nothing went to the cloud before the answer")
        assertEquals(emptyList(), w.core.whatGoesUp.log.entries())

        sheet.answer.complete(PreviewAnswer("cancel"))
        advanceUntilIdle()
        assertNull(w.core.sheet.value)
        assertEquals(0, w.cloudCalls(Features.SCOPE_DRAFT), "a cancel sends nothing")
        assertTrue(w.core.workspace.value.orders[o.id]!!.lines.isEmpty())
        scope.cancel()
    }

    @Test fun sendSendsTheEditedWordsAndLogsThem() = runTest {
        val (scope, w) = world()
        w.core.start()
        assertTrue(w.core.loadReadyWorkspace())
        val job = w.core.workspace.value.jobs.values.first()
        val o = w.core.makeDraft(job, "add two pot lights in the hall")!!
        w.core.draftExtra(o.id)
        advanceUntilIdle()
        w.core.sheet.value!!.answer.complete(PreviewAnswer("send", words = "add two pot lights in the hall, white trim"))
        advanceUntilIdle()

        val call = w.engine.calls.single { it.spec.feature == Features.SCOPE_DRAFT }
        assertTrue("add two pot lights in the hall, white trim" in call.prompt, "the edited words are the words sent")
        assertEquals("add two pot lights in the hall, white trim", w.core.workspace.value.orders[o.id]!!.askScrubbed)
        assertEquals(listOf("scope_draft"), w.core.whatGoesUp.log.entries().map { it.feature })
        assertTrue(w.core.workspace.value.orders[o.id]!!.lines.isNotEmpty())
        // No standing yes for the reader: it is off and sends nothing.
        assertEquals("off", w.core.workspace.value.orders[o.id]!!.secondReader?.status)
        assertEquals(0, w.cloudCalls(Features.SECOND_READER))
        scope.cancel()
    }

    @Test fun alwaysIsAStandingYesForThatFeatureOnly() = runTest {
        val (scope, w) = world()
        w.core.start()
        assertTrue(w.core.loadReadyWorkspace())
        val job = w.core.workspace.value.jobs.values.first()
        val first = w.core.makeDraft(job, "add two pot lights in the hall")!!
        w.core.draftExtra(first.id)
        advanceUntilIdle()
        w.core.sheet.value!!.answer.complete(PreviewAnswer("send", always = true))
        advanceUntilIdle()
        assertTrue(w.core.consent(Features.SCOPE_DRAFT))
        assertTrue(!w.core.consent(Features.SECOND_READER))

        val second = w.core.makeDraft(job, "add two pot lights in the hall")!!
        w.core.draftExtra(second.id)
        advanceUntilIdle()
        assertNull(w.core.sheet.value, "no sheet with a standing yes")
        assertEquals(2, w.cloudCalls(Features.SCOPE_DRAFT))
        scope.cancel()
    }

    @Test fun theReaderAsksOnlyWhenItsChipIsTapped() = runTest {
        val (scope, w) = world()
        w.core.start()
        assertTrue(w.core.loadReadyWorkspace())
        w.core.giveConsent(Features.SCOPE_DRAFT)
        val job = w.core.workspace.value.jobs.values.first()
        val o = w.core.makeDraft(job, "add two pot lights in the hall")!!
        w.core.draftExtra(o.id)
        advanceUntilIdle()
        assertEquals("off", w.core.workspace.value.orders[o.id]!!.secondReader?.status)
        assertNull(w.core.sheet.value)

        w.core.runSecondReader(o.id, fromTap = true)
        advanceUntilIdle()
        assertEquals("second_reader", w.core.sheet.value?.ask?.feature)
        assertEquals(0, w.cloudCalls(Features.SECOND_READER))
        w.core.sheet.value!!.answer.complete(PreviewAnswer("send"))
        advanceUntilIdle()
        assertEquals(1, w.cloudCalls(Features.SECOND_READER))
        scope.cancel()
    }

    @Test fun theDeviceDraftsFirstWithNoSheet() = runTest {
        val (scope, w) = world(DeviceStatus.AVAILABLE, listOf(
            FakeAnswer(feature = Features.SCOPE_DRAFT, side = "ON_DEVICE", text = raw("fixtures/model/scope_draft/g1.json")),
            FakeAnswer(feature = Features.CLIENT_SUMMARY, text = raw("fixtures/model/client_summary/ok.json")),
        ))
        w.core.start()
        w.core.gate.refresh()
        assertTrue(w.core.loadReadyWorkspace())
        val job = w.core.workspace.value.jobs.values.first()
        val o = w.core.makeDraft(job, "add two pot lights in the hall")!!
        w.core.draftExtra(o.id)
        advanceUntilIdle()
        assertNull(w.core.sheet.value)
        assertEquals("ON_DEVICE", w.core.workspace.value.orders[o.id]!!.draftSource)
        assertEquals(emptyList(), w.core.whatGoesUp.log.entries())
        scope.cancel()
    }

    @Test fun aClauseReadWithNoYesShowsTheSheetFirst() = runTest {
        val (scope, w) = world(answers = listOf(
            FakeAnswer(feature = Features.CLAUSE_CARDS, side = "IN_CLOUD", text = raw("fixtures/model/clause_cards/c1.json")),
        ))
        w.core.start()
        assertTrue(w.core.loadReadyWorkspace())
        val run = async { w.core.readClause("completion date within 14 days") }
        advanceUntilIdle()
        assertEquals("clause_cards", w.core.sheet.value?.ask?.feature)
        assertEquals(0, w.cloudCalls(Features.CLAUSE_CARDS))
        w.core.sheet.value!!.answer.complete(PreviewAnswer("hand"))
        advanceUntilIdle()
        assertEquals(false, run.await())
        assertEquals(0, w.cloudCalls(Features.CLAUSE_CARDS))
        scope.cancel()
    }
}
