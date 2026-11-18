package com.midknightltd.hybridkit.gate

import com.google.firebase.ai.DownloadStatus as SdkDownload
import com.google.firebase.ai.OnDeviceExtension
import com.google.firebase.ai.OnDeviceModelStatus
import com.midknightltd.hybridkit.ai.FirebaseEngine
import com.midknightltd.hybridkit.ai.InstanceSpec
import com.midknightltd.hybridkit.core.DeviceOption
import com.midknightltd.hybridkit.core.FailureKind
import com.midknightltd.hybridkit.core.Failures
import com.midknightltd.hybridkit.core.KitFailure
import com.midknightltd.hybridkit.core.Mode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/**
 * The model gate's link to the SDK. It reads state through the OnDeviceExtension of an ONLY_ON_DEVICE instance
 * built with the category asked for, because `FirebaseAIOnDevice.checkStatus()` takes no category
 * (firebase-ai-ondevice 16.0.0-beta08) while the extension belongs to an instance that has one.
 */
class FirebaseDeviceControl(private val engine: FirebaseEngine) : DeviceModelControl {
    private fun extension(option: DeviceOption): OnDeviceExtension? =
        engine.model(InstanceSpec(GATE_FEATURE, Mode.ONLY_ON_DEVICE, GATE_MODEL, option)).onDeviceExtension

    override suspend fun status(option: DeviceOption): DeviceStatus {
        val ext = extension(option) ?: return DeviceStatus.UNAVAILABLE
        return when (ext.checkStatus()) {
            OnDeviceModelStatus.AVAILABLE -> DeviceStatus.AVAILABLE
            OnDeviceModelStatus.DOWNLOADING -> DeviceStatus.DOWNLOADING
            OnDeviceModelStatus.DOWNLOADABLE -> DeviceStatus.DOWNLOADABLE
            else -> DeviceStatus.UNAVAILABLE
        }
    }

    override fun download(option: DeviceOption): Flow<DownloadEvent> {
        val ext = extension(option)
            ?: return flowOf(DownloadEvent.Failed(KitFailure(FailureKind.DEVICE_MISSING, "no on device library")))
        return ext.download().map { s ->
            when (s) {
                is SdkDownload.DownloadStarted -> DownloadEvent.Started(s.bytesToDownload)
                is SdkDownload.DownloadInProgress -> DownloadEvent.Progress(s.totalBytesDownloaded)
                is SdkDownload.DownloadFailed -> DownloadEvent.Failed(Failures.classify(s.exception))
                else -> DownloadEvent.Completed
            }
        }
    }

    override suspend fun warmUp(option: DeviceOption) {
        extension(option)?.warmUp()
    }

    override suspend fun modelName(option: DeviceOption): String? =
        runCatching { extension(option)?.getModelName() }.getOrNull()

    private companion object {
        const val GATE_FEATURE = "model_gate"
        /** Never called: an ONLY_ON_DEVICE instance still takes a cloud name in the SDK's builder. */
        const val GATE_MODEL = "gemini-3.5-flash-lite"
    }
}
