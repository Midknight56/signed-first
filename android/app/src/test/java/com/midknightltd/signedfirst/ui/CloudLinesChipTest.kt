package com.midknightltd.signedfirst.ui

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.midknightltd.hybridkit.fake.FakeAnswer
import com.midknightltd.hybridkit.fake.FakeWorld
import com.midknightltd.hybridkit.gate.DeviceStatus
import com.midknightltd.signedfirst.data.Features
import com.midknightltd.signedfirst.data.draftExtra
import com.midknightltd.signedfirst.data.makeDraft
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.debug.FakeDeviceControl
import com.midknightltd.signedfirst.logic.Shared
import com.midknightltd.signedfirst.logic.TestShared
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertTrue

/**
 * Parity rows A1 and A2 (spec 3.0), as web has them (web/src/ui/screens/draft.tsx cloudWords, ui/core.tsx SourceChip):
 * a draft with no path says why ("The cloud is off in your settings.", "Cloud is not offered in your region.",
 * "Cloud access could not be checked."), and the draft's source chip opens a sheet with the model, the time taken, the
 * checks passed and the items dropped.
 */
@RunWith(RobolectricTestRunner::class)
class CloudLinesChipTest {
    @get:Rule val rule = createComposeRule()

    @Before fun setUp() = TestShared.install()

    private fun raw(path: String) = Shared.json(path).getValue("raw").jsonPrimitive.content

    private fun count(text: String) = rule.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().size

    private fun draftOn(w: DebugWorld): String {
        Seed.ready(w.core)
        runBlocking { w.core.start(); w.core.gate.refresh() }
        val o = w.core.makeDraft(Seed.job(w.core), "add two pot lights in the hall")!!
        w.core.draftExtra(o.id)
        rule.setContent { SignedApp(w.core, ScreenDest.PriceCard(o.id)) }
        rule.waitForIdle()
        var i = 0
        while (i++ < 40 && w.core.draftRuns.value[o.id]?.phase is com.midknightltd.signedfirst.data.DraftRun.Phase.Running) { Thread.sleep(25); rule.waitForIdle() }
        return o.id
    }

    @Test fun cloudOffByThePersonSaysSo() {
        val w = DebugWorld(CoroutineScope(SupervisorJob() + Dispatchers.Main))
        w.core.save({ ws -> ws.copy(preferences = ws.preferences?.copy(useCloud = false)) })
        draftOn(w)
        assertTrue(count("The cloud is off in your settings.") > 0)
    }

    @Test fun cloudNotOfferedSaysTheRegion() {
        val w = DebugWorld(CoroutineScope(SupervisorJob() + Dispatchers.Main), config = mutableMapOf("cloud_enabled" to "false"))
        draftOn(w)
        assertTrue(count("Cloud is not offered in your region.") > 0)
    }

    @Test fun anAccessFailureSaysItCouldNotBeChecked() {
        val w = DebugWorld(
            CoroutineScope(SupervisorJob() + Dispatchers.Main),
            answers = listOf(FakeAnswer(feature = Features.SCOPE_DRAFT, error = "app_check")),
        )
        Seed.ready(w.core)
        w.core.giveConsent(Features.SCOPE_DRAFT)
        draftOn(w)
        assertTrue(count("Cloud access could not be checked.") > 0)
    }

    @Test fun theDraftChipOpensItsSheet() {
        val w = DebugWorld(
            CoroutineScope(SupervisorJob() + Dispatchers.Main),
            device = FakeDeviceControl(status = DeviceStatus.AVAILABLE),
            world = FakeWorld(deviceAvailable = true, online = true),
            answers = listOf(
                FakeAnswer(feature = Features.SCOPE_DRAFT, text = raw("fixtures/model/scope_draft/g1.json")),
                FakeAnswer(feature = Features.CLIENT_SUMMARY, text = raw("fixtures/model/client_summary/ok.json")),
            ),
        )
        draftOn(w)
        rule.onNodeWithTag("chip:draft-source").performClick()
        for (label in listOf("Model", "Time taken", "Checks passed", "Items dropped")) assertTrue(count(label) > 0, label)
        rule.onNodeWithText("OK").performClick()
    }
}
