package com.midknightltd.signedfirst.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.midknightltd.hybridkit.core.FailureKind
import com.midknightltd.hybridkit.core.KitFailure
import com.midknightltd.hybridkit.gate.DeviceStatus
import com.midknightltd.hybridkit.gate.GateState
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.debug.FakeDeviceControl
import com.midknightltd.signedfirst.logic.TestShared
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The model gate (spec 3.3, web start.tsx): a model that can be downloaded shows a Download button; a tap starts it,
 * the screen shows its progress, and model_download ends with the outcome. Only a tap starts the download.
 */
@RunWith(RobolectricTestRunner::class)
class ModelDownloadTest {
    @get:Rule val rule = createComposeRule()

    @Before fun setUp() {
        TestShared.install()
        RuntimeEnvironment.setQualifiers("w360dp-h640dp-xxhdpi")
    }

    private fun world(device: FakeDeviceControl) = DebugWorld(
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main),
        device = device,
    ).also { runBlocking { it.core.start(); it.core.gate.refresh() } }

    private fun events(w: DebugWorld) = w.core.telemetry.events.value

    @Test fun aTapDownloadsTheModelWithProgressAndLogsItsEvents() {
        val device = FakeDeviceControl(status = DeviceStatus.DOWNLOADABLE)
        val w = world(device)
        assertTrue(w.core.gate.state.value is GateState.CanDownload)
        rule.setContent { SignedApp(w.core, ScreenDest.ModelGate(ScreenDest.Home)) }
        rule.waitForIdle()
        assertEquals(mapOf("state" to "can_download"), events(w).single { it.name == "model_gate_view" }.params)
        assertTrue(events(w).none { it.name == "model_download_start" }, "nothing starts without a tap")

        rule.onNodeWithTag("btn:gate-download").performClick()
        var i = 0
        while (i++ < 40 && events(w).none { it.name == "model_download_done" }) { Thread.sleep(25); rule.waitForIdle() }
        assertTrue(w.core.gate.state.value is GateState.Ready)
        assertTrue(events(w).any { it.name == "model_download_start" })
        assertEquals(mapOf("outcome" to "success"), events(w).single { it.name == "model_download_done" }.params)
        rule.onNodeWithTag("gate-ready").assertExists()
    }

    @Test fun theDownloadShowsItsProgress() {
        val hold = CompletableDeferred<Unit>()
        val device = FakeDeviceControl(status = DeviceStatus.DOWNLOADABLE).apply { downloadPercents = listOf(25, 60); holdAfterProgress = hold }
        val w = world(device)
        rule.setContent { SignedApp(w.core, ScreenDest.ModelGate(ScreenDest.Home)) }
        rule.waitForIdle()
        rule.onNodeWithTag("btn:gate-download").performClick()
        var i = 0
        while (i++ < 40 && (w.core.gate.state.value as? GateState.Downloading)?.percent != 60) { Thread.sleep(25); rule.waitForIdle() }
        rule.waitForIdle()
        val info = rule.onNodeWithTag("gate-progress").fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]
        assertEquals(0.6f, info.current, 0.001f)
        hold.complete(Unit)
        i = 0
        while (i++ < 40 && events(w).none { it.name == "model_download_done" }) { Thread.sleep(25); rule.waitForIdle() }
        assertEquals(mapOf("outcome" to "success"), events(w).single { it.name == "model_download_done" }.params)
    }

    @Test fun aFailedDownloadSaysSoAndOffersTryAgain() {
        val device = FakeDeviceControl(status = DeviceStatus.DOWNLOADABLE).apply { downloadFailure = KitFailure(FailureKind.OFFLINE) }
        val w = world(device)
        rule.setContent { SignedApp(w.core, ScreenDest.ModelGate(ScreenDest.Home)) }
        rule.waitForIdle()
        rule.onNodeWithTag("btn:gate-download").performClick()
        var i = 0
        while (i++ < 40 && events(w).none { it.name == "model_download_done" }) { Thread.sleep(25); rule.waitForIdle() }
        assertEquals(mapOf("outcome" to "failed"), events(w).single { it.name == "model_download_done" }.params)
        rule.onNodeWithTag("btn:gate-retryDownload").assertExists()
    }
}
