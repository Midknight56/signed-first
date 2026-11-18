package com.midknightltd.signedfirst.data

import com.midknightltd.hybridkit.base.CloudState
import com.midknightltd.hybridkit.fake.FakeAnswer
import com.midknightltd.hybridkit.gate.DeviceStatus
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.debug.FakeDeviceControl
import com.midknightltd.signedfirst.logic.Shared
import com.midknightltd.signedfirst.logic.TestShared
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The 18 or older question (spec 3.18, 4.7 "Cloud off", R G13; web tests/unit/age-question.test.ts): asked once, before
 * the first cloud send, on every path, the ready workspace too. "No" keeps the cloud off and is not asked again. Before
 * 18 Nov the phone never asked it, and a standing yes went to the cloud with no answer.
 */
class AgeQuestionTest {
    @BeforeTest fun setUp() = TestShared.install()

    private fun raw(path: String) = Shared.json(path).getValue("raw").jsonPrimitive.content

    private fun TestScope.world(online: Boolean = true): Pair<CoroutineScope, DebugWorld> {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val answers = listOf(FakeAnswer(feature = Features.SCOPE_DRAFT, side = "IN_CLOUD", text = raw("fixtures/model/scope_draft/g1.json")))
        return scope to DebugWorld(scope, device = FakeDeviceControl(status = DeviceStatus.UNAVAILABLE), answers = answers, online = online, adult = null)
    }

    private fun DebugWorld.cloudCalls(feature: String) = engine.calls.count { it.spec.feature == feature }

    private suspend fun DebugWorld.draft(): String {
        core.start()
        assertTrue(core.loadReadyWorkspace())
        val job = core.workspace.value.jobs.values.first()
        return core.makeDraft(job, "add two pot lights in the hall")!!.id
    }

    @Test fun theReadyWorkspaceAsksBeforeThePreviewSheetAndYesIsKept() = runTest {
        val (scope, w) = world()
        val o = w.draft()
        w.core.draftExtra(o)
        advanceUntilIdle()
        val ask = assertNotNull(w.core.ageAsk.value, "the age question is up before anything else")
        assertNull(w.core.sheet.value, "the preview sheet waits for the answer")
        ask.complete(true)
        advanceUntilIdle()
        assertEquals("scope_draft", assertNotNull(w.core.sheet.value).ask.feature)
        w.core.sheet.value!!.answer.complete(PreviewAnswer("send", always = true))
        advanceUntilIdle()
        assertEquals(1, w.cloudCalls(Features.SCOPE_DRAFT))
        assertEquals(true, w.core.workspace.value.preferences?.adultConfirmed)
        scope.cancel()
    }

    @Test fun noSendsNothingTurnsTheCloudOffAndIsNotAskedAgain() = runTest {
        val (scope, w) = world()
        val o = w.draft()
        w.core.draftExtra(o)
        advanceUntilIdle()
        assertNotNull(w.core.ageAsk.value).complete(false)
        advanceUntilIdle()
        assertNull(w.core.sheet.value, "no preview sheet after No")
        assertEquals(0, w.cloudCalls(Features.SCOPE_DRAFT))
        assertEquals(emptyList(), w.core.whatGoesUp.log.entries())
        val p = w.core.workspace.value.preferences!!
        assertEquals(false, p.adultConfirmed)
        assertFalse(p.useCloud)
        assertTrue(w.core.cloudState() != CloudState.ON)
        w.core.draftExtra(o)
        advanceUntilIdle()
        assertNull(w.core.ageAsk.value, "not asked again")
        scope.cancel()
    }

    @Test fun aStandingYesFromBeforeTheQuestionStillAsks() = runTest {
        val (scope, w) = world()
        val o = w.draft()
        w.core.giveConsent(Features.SCOPE_DRAFT)
        w.core.draftExtra(o)
        advanceUntilIdle()
        assertNotNull(w.core.ageAsk.value, "a standing yes is not an answer to 18 or older")
        assertEquals(0, w.cloudCalls(Features.SCOPE_DRAFT))
        scope.cancel()
    }

    @Test fun aDraftQueuedForLaterAsksFirstAndNoQueuesNothing() = runTest {
        val (scope, w) = world(online = false)
        val o = w.draft()
        w.core.queueDraft(o)
        advanceUntilIdle()
        assertNotNull(w.core.ageAsk.value).complete(false)
        advanceUntilIdle()
        assertNull(w.core.sheet.value)
        assertTrue(w.env.jobStore.all().isEmpty(), "nothing is queued")
        scope.cancel()
    }
}
