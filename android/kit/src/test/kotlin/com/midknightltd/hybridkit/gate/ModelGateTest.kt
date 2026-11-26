package com.midknightltd.hybridkit.gate

import com.midknightltd.hybridkit.core.DeviceOption
import com.midknightltd.hybridkit.core.FailureKind
import com.midknightltd.hybridkit.core.KitFailure
import com.midknightltd.hybridkit.core.MemoryKeyValueStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest

class FakeControl : DeviceModelControl {
    val statuses = mutableMapOf<DeviceOption, DeviceStatus>()
    val statusReads = mutableMapOf<DeviceOption, suspend () -> DeviceStatus>()
    var events: List<DownloadEvent> = emptyList()
    var warmUps = 0
    var downloads = 0
    override suspend fun status(option: DeviceOption) = statusReads[option]?.invoke() ?: statuses[option] ?: DeviceStatus.UNAVAILABLE
    override fun download(option: DeviceOption): Flow<DownloadEvent> {
        downloads++
        return flowOf(*events.toTypedArray())
    }
    override suspend fun warmUp(option: DeviceOption) { warmUps++ }
    override suspend fun modelName(option: DeviceOption) = if (option == DeviceOption.PREVIEW) "nano-v4-full" else "nano-v3"
}

class ModelGateTest {
    private val control = FakeControl()
    private val prefs = MemoryKeyValueStore()
    private fun gate() = ModelGate(control, prefs) { DeviceOption.PREVIEW }

    @Test fun previewAvailableIsReadyWithItsName() = runTest {
        control.statuses[DeviceOption.PREVIEW] = DeviceStatus.AVAILABLE
        val g = gate()
        assertEquals(GateState.Ready(DeviceOption.PREVIEW, "nano-v4-full"), g.refresh())
        assertTrue(g.isReady)
    }

    @Test fun noModelAtAllIsMissing() = runTest {
        val g = gate()
        assertEquals(GateState.Missing, g.refresh())
        assertFalse(g.isReady)
    }

    @Test fun unavailableAndThrowingIsACheckFailureAndCanBeRetried() = runTest {
        control.statusReads[DeviceOption.STABLE] = { error("Status read failed") }
        val g = gate()
        assertEquals(false, g.checkReady())
        assertEquals(GateState.CheckFailed(), g.state.value)
        assertEquals(g.state.value, g.refresh())
        assertFalse(g.isReady)
        control.statusReads.clear()
        control.statuses[DeviceOption.STABLE] = DeviceStatus.AVAILABLE
        assertEquals(GateState.Ready(DeviceOption.STABLE, "nano-v3"), g.refresh())
    }

    @Test fun aTimedOutCheckStillReturnsNullForRoutingAndCanBeRetried() = runTest {
        control.statusReads[DeviceOption.STABLE] = { awaitCancellation() }
        val g = gate()
        assertNull(g.checkReady())
        assertEquals(GateState.CheckFailed(timedOut = true), g.state.value)
        assertEquals(g.state.value, g.refresh())
        assertFalse(g.isReady)
        control.statusReads.clear()
        assertEquals(GateState.Missing, g.refresh())
    }

    @Test fun aFailedCheckDoesNotHideAKnownStableModel() = runTest {
        control.statusReads[DeviceOption.PREVIEW] = { error("Status read failed") }
        control.statuses[DeviceOption.STABLE] = DeviceStatus.AVAILABLE
        val g = gate()
        assertEquals(true, g.checkReady())
        assertEquals(GateState.Ready(DeviceOption.STABLE, "nano-v3"), g.state.value)
    }

    @Test fun previewMissingButStableThereUsesStableAndRemembersIt() = runTest {
        control.statuses[DeviceOption.STABLE] = DeviceStatus.AVAILABLE
        val g = gate()
        assertEquals(GateState.Ready(DeviceOption.STABLE, "nano-v3"), g.refresh())
        assertEquals(DeviceOption.STABLE, g.option)
        assertEquals("STABLE", prefs.getString(ModelGate.KEY_OPTION))
    }

    @Test fun downloadableWaitsForATap() = runTest {
        control.statuses[DeviceOption.PREVIEW] = DeviceStatus.DOWNLOADABLE
        val g = gate()
        assertEquals(GateState.CanDownload(DeviceOption.PREVIEW), g.refresh())
        assertEquals(0, control.downloads, "the gate never starts a download by itself")
    }

    @Test fun downloadShowsProgressThenReady() = runTest {
        control.statuses[DeviceOption.PREVIEW] = DeviceStatus.DOWNLOADABLE
        val g = gate()
        g.refresh()
        val seen = mutableListOf<GateState>()
        control.events = listOf(
            DownloadEvent.Started(2_000),
            DownloadEvent.Progress(500),
            DownloadEvent.Progress(2_000),
            DownloadEvent.Completed,
        )
        control.statuses[DeviceOption.PREVIEW] = DeviceStatus.AVAILABLE
        val end = g.download()
        assertEquals(GateState.Ready(DeviceOption.PREVIEW, "nano-v4-full"), end)
        assertEquals(1, control.downloads)
        assertEquals(25, GateState.Downloading(DeviceOption.PREVIEW, 500, 2_000).percent)
    }

    @Test fun aFailedDownloadSaysSo() = runTest {
        control.statuses[DeviceOption.PREVIEW] = DeviceStatus.DOWNLOADABLE
        val g = gate()
        g.refresh()
        control.events = listOf(DownloadEvent.Started(10), DownloadEvent.Failed(KitFailure(FailureKind.OFFLINE)))
        val end = assertIs<GateState.DownloadFailed>(g.download())
        assertEquals(FailureKind.OFFLINE, end.failure.kind)
    }

    @Test fun anInconclusiveCheckKeepsTheDownloadFailureUntilADefiniteStatus() = runTest {
        val g = gate()
        control.events = listOf(DownloadEvent.Failed(KitFailure(FailureKind.OFFLINE)))
        val failure = g.download()
        control.statusReads[DeviceOption.PREVIEW] = { error("Status read failed") }
        assertEquals(failure, g.refresh())
        control.statusReads[DeviceOption.PREVIEW] = { awaitCancellation() }
        assertNull(g.checkReady())
        assertEquals(failure, g.state.value)
        control.statusReads.clear()
        assertEquals(GateState.Missing, g.refresh())
    }

    @Test fun warmUpRunsOnce() = runTest {
        control.statuses[DeviceOption.PREVIEW] = DeviceStatus.AVAILABLE
        val g = gate()
        g.refresh()
        g.warmUpOnce()
        g.warmUpOnce()
        assertEquals(1, control.warmUps)
    }

    @Test fun anOptionThatFailsStepsToStable() = runTest {
        control.statuses[DeviceOption.PREVIEW] = DeviceStatus.AVAILABLE
        control.statuses[DeviceOption.STABLE] = DeviceStatus.AVAILABLE
        val g = gate()
        g.refresh()
        g.onOptionFailed(DeviceOption.PREVIEW)
        assertEquals(DeviceOption.STABLE, g.option)
        assertEquals("STABLE", prefs.getString(ModelGate.KEY_OPTION))
    }
}
