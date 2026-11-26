package com.midknightltd.hybridkit.gate

import com.midknightltd.hybridkit.core.DeviceOption
import com.midknightltd.hybridkit.core.Failures
import com.midknightltd.hybridkit.core.KeyValueStore
import com.midknightltd.hybridkit.core.KitFailure
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.withTimeoutOrNull

/** The SDK's OnDeviceModelStatus. */
enum class DeviceStatus { UNAVAILABLE, DOWNLOADABLE, DOWNLOADING, AVAILABLE }

sealed interface DownloadEvent {
    data class Started(val bytesToDownload: Long) : DownloadEvent
    data class Progress(val bytesDownloaded: Long) : DownloadEvent
    data object Completed : DownloadEvent
    data class Failed(val failure: KitFailure) : DownloadEvent
}

/** The thin layer over FirebaseAIOnDevice and OnDeviceExtension. */
interface DeviceModelControl {
    suspend fun status(option: DeviceOption): DeviceStatus
    /** The SDK "will not automatically trigger the download", so only a user tap calls this. */
    fun download(option: DeviceOption): Flow<DownloadEvent>
    suspend fun warmUp(option: DeviceOption)
    /** The model's own name (OnDeviceExtension.getModelName), or null when it cannot be read. */
    suspend fun modelName(option: DeviceOption): String?
}

sealed interface GateState {
    data object Checking : GateState
    /** No on device model on this phone (the SDK says UNAVAILABLE for every category tried). */
    data object Missing : GateState
    /** The model could not be checked. Offer to check again. */
    data class CheckFailed(val timedOut: Boolean = false) : GateState
    data class CanDownload(val option: DeviceOption) : GateState
    data class Downloading(val option: DeviceOption, val bytesDownloaded: Long, val bytesTotal: Long?) : GateState {
        /** 0 to 100, or null when the total is not known. */
        val percent: Int?
            get() = bytesTotal?.takeIf { it > 0 }?.let { ((bytesDownloaded * 100) / it).toInt().coerceIn(0, 100) }
    }
    data class Ready(val option: DeviceOption, val modelName: String?) : GateState
    data class DownloadFailed(val option: DeviceOption, val failure: KitFailure) : GateState
}

/** What the router needs to know about the device model. */
interface DeviceStatusSource {
    val isReady: Boolean
    /** Returns null when the readiness check times out. */
    suspend fun checkReady(): Boolean? = isReady
    /** The category in use: the remembered one, else the preferred one. */
    val option: DeviceOption
    /** Called by the router when an ONLY_ON_DEVICE call fails although the gate said ready (step to STABLE). */
    fun onOptionFailed(option: DeviceOption) {}
}

/**
 * The model gate: reads the device model's state per category, falls back from PREVIEW to STABLE when the preview
 * model is not on the phone, downloads only from a user tap, and remembers the category that works.
 */
class ModelGate(
    private val control: DeviceModelControl,
    private val prefs: KeyValueStore,
    private val preferred: () -> DeviceOption,
) : DeviceStatusSource {
    private val stateFlow = MutableStateFlow<GateState>(GateState.Checking)
    private val warmed = AtomicBoolean(false)

    val state: StateFlow<GateState> get() = stateFlow.asStateFlow()

    override val isReady: Boolean get() = stateFlow.value is GateState.Ready

    override val option: DeviceOption
        get() = prefs.getString(KEY_OPTION)?.let { DeviceOption.parse(it) } ?: preferred()

    override suspend fun checkReady(): Boolean? {
        val next = readWithinLimit()
        publish(next)
        if (next is GateState.CheckFailed && next.timedOut) return null
        return next is GateState.Ready
    }

    suspend fun refresh(): GateState = publish(readWithinLimit())

    private suspend fun readWithinLimit(): GateState =
        withTimeoutOrNull(READY_TIMEOUT_MS) { readState() } ?: GateState.CheckFailed(timedOut = true)

    private fun publish(next: GateState): GateState = stateFlow.updateAndGet { current ->
        if (next is GateState.CheckFailed && current is GateState.DownloadFailed) current else next
    }

    private suspend fun readState(): GateState {
        val tried = linkedSetOf(option, DeviceOption.STABLE)
        var failed = false
        for (o in tried) {
            val next = when (readOrNull { control.status(o) }) {
                null -> {
                    failed = true
                    continue
                }
                DeviceStatus.UNAVAILABLE -> continue
                DeviceStatus.AVAILABLE -> GateState.Ready(o, readOrNull { control.modelName(o) })
                DeviceStatus.DOWNLOADING -> (stateFlow.value as? GateState.Downloading)
                    ?.takeIf { it.option == o } ?: GateState.Downloading(o, 0, null)
                DeviceStatus.DOWNLOADABLE -> GateState.CanDownload(o)
            }
            if (o != preferred()) prefs.putString(KEY_OPTION, o.name)
            return next
        }
        return if (failed) GateState.CheckFailed() else GateState.Missing
    }

    private suspend fun <T> readOrNull(read: suspend () -> T): T? = try {
        read()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    /** Call from a user tap only. Collects the SDK's download flow into [state]. */
    suspend fun download(): GateState {
        val o = (stateFlow.value as? GateState.CanDownload)?.option ?: option
        var total: Long? = null
        var failed: KitFailure? = null
        stateFlow.value = GateState.Downloading(o, 0, null)
        try {
            control.download(o).collect { event ->
                when (event) {
                    is DownloadEvent.Started -> {
                        total = event.bytesToDownload
                        stateFlow.value = GateState.Downloading(o, 0, total)
                    }
                    is DownloadEvent.Progress -> stateFlow.value = GateState.Downloading(o, event.bytesDownloaded, total)
                    is DownloadEvent.Completed -> Unit
                    is DownloadEvent.Failed -> failed = event.failure
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            failed = Failures.classify(e)
        }
        failed?.let {
            val end = GateState.DownloadFailed(o, it)
            stateFlow.value = end
            return end
        }
        return refresh()
    }

    /** Loads the model into memory once per process, the first time a feature needs it. */
    suspend fun warmUpOnce() {
        val ready = stateFlow.value as? GateState.Ready ?: return
        if (warmed.compareAndSet(false, true)) runCatching { control.warmUp(ready.option) }
    }

    override fun onOptionFailed(option: DeviceOption) {
        if (option == DeviceOption.STABLE) return
        prefs.putString(KEY_OPTION, DeviceOption.STABLE.name)
        val now = stateFlow.value
        if (now is GateState.Ready) stateFlow.value = GateState.Ready(DeviceOption.STABLE, null)
    }

    companion object {
        const val KEY_OPTION = "kit.device_option"
        // Give the app time to respond when a status read stalls.
        private const val READY_TIMEOUT_MS = 5_000L
    }
}
