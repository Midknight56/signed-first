package com.midknightltd.signedfirst.data

import com.midknightltd.hybridkit.core.Mode
import com.midknightltd.hybridkit.fake.FakeAnswer
import com.midknightltd.hybridkit.fake.FakeWorld
import com.midknightltd.hybridkit.gate.DeviceStatus
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.debug.FakeDeviceControl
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
 * Spec B 5.0 (lines 1685 to 1686) and the A1, A4, A5 modes (lines 1764, 2019, 2059): without the person's yes a
 * draft, a clause read and a job summary run ONLY_ON_DEVICE. PREFER_ON_DEVICE would let the SDK fall back to the cloud
 * with no ask when the device answer fails. With the standing yes they take their spec modes.
 */
class DeviceUntilYesTest {
    @BeforeTest fun setUp() = TestShared.install()

    private fun raw(path: String) = Shared.json(path).getValue("raw").jsonPrimitive.content

    @Test fun withNoYesTheThreeFeaturesAreDeviceOnlyAndTheYesGivesTheirSpecModes() = runTest {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val w = DebugWorld(scope)
        w.core.start()
        for (f in listOf(Features.SCOPE_DRAFT, Features.CLAUSE_CARDS, Features.JOB_SUMMARY)) {
            assertEquals(Mode.ONLY_ON_DEVICE, w.core.router.feature(f).mode, "$f before the yes")
        }
        w.core.giveConsent(Features.SCOPE_DRAFT)
        w.core.giveConsent(Features.CLAUSE_CARDS)
        w.core.giveConsent(Features.JOB_SUMMARY)
        assertEquals(Mode.PREFER_ON_DEVICE, w.core.router.feature(Features.SCOPE_DRAFT).mode)
        assertEquals(Mode.PREFER_IN_CLOUD, w.core.router.feature(Features.CLAUSE_CARDS).mode)
        assertEquals(Mode.PREFER_IN_CLOUD, w.core.router.feature(Features.JOB_SUMMARY).mode)
        scope.cancel()
    }

    @Test fun aDraftWithTheDeviceReadyAndNoYesIsBuiltDeviceOnly() = runTest {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val w = DebugWorld(
            scope,
            device = FakeDeviceControl(status = DeviceStatus.AVAILABLE),
            world = FakeWorld(deviceAvailable = true, online = true),
            answers = listOf(
                FakeAnswer(feature = Features.SCOPE_DRAFT, text = raw("fixtures/model/scope_draft/g1.json")),
                FakeAnswer(feature = Features.CLIENT_SUMMARY, text = raw("fixtures/model/client_summary/ok.json")),
            ),
        )
        w.core.start()
        w.core.gate.refresh()
        assertTrue(w.core.loadReadyWorkspace())
        val o = w.core.makeDraft(w.core.workspace.value.jobs.values.first(), "add two pot lights in the hall")!!
        w.core.draftExtra(o.id)
        advanceUntilIdle()
        val modes = w.engine.calls.filter { it.spec.feature == Features.SCOPE_DRAFT }.map { it.spec.mode }
        assertTrue(modes.isNotEmpty())
        assertTrue(modes.all { it == Mode.ONLY_ON_DEVICE }, "draft modes with no yes: $modes")
        scope.cancel()
    }
}
