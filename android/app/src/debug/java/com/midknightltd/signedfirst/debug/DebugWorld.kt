package com.midknightltd.signedfirst.debug

import com.midknightltd.hybridkit.base.SignInState
import com.midknightltd.hybridkit.core.Clock
import com.midknightltd.hybridkit.core.DeviceOption
import com.midknightltd.hybridkit.core.FixedSignal
import com.midknightltd.hybridkit.core.MemoryKeyValueStore
import com.midknightltd.hybridkit.fake.FakeAnswer
import com.midknightltd.hybridkit.fake.FakeEngine
import com.midknightltd.hybridkit.fake.FakeWorld
import com.midknightltd.hybridkit.gate.DeviceModelControl
import com.midknightltd.hybridkit.gate.DeviceStatus
import com.midknightltd.hybridkit.gate.DownloadEvent
import com.midknightltd.hybridkit.ledger.MemoryLedgerStore
import com.midknightltd.hybridkit.queue.MemoryJobStore
import com.midknightltd.signedfirst.data.Core
import com.midknightltd.signedfirst.data.Env
import com.midknightltd.signedfirst.data.LocalOnlyAccount
import com.midknightltd.signedfirst.data.MemoryStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

class FakeDeviceControl(var status: DeviceStatus = DeviceStatus.UNAVAILABLE, var name: String? = "nano-v4-full") : DeviceModelControl {
    var downloadPercents: List<Int> = listOf(25, 60, 100)
    /** When set, the download stops after its progress with this failure. */
    var downloadFailure: com.midknightltd.hybridkit.core.KitFailure? = null
    /** When set, the download waits here after its progress, so a test can read the screen mid download. */
    var holdAfterProgress: kotlinx.coroutines.CompletableDeferred<Unit>? = null
    var failStatusCheck = false
    @Volatile var statusChecks = 0
    override suspend fun status(option: DeviceOption): DeviceStatus {
        statusChecks++
        check(!failStatusCheck) { "Readiness check failed" }
        return if (option == DeviceOption.STABLE || option == DeviceOption.PREVIEW) status else DeviceStatus.UNAVAILABLE
    }
    override fun download(option: DeviceOption): Flow<DownloadEvent> = flow {
        emit(DownloadEvent.Started(100))
        for (p in downloadPercents) emit(DownloadEvent.Progress(p.toLong()))
        holdAfterProgress?.await()
        downloadFailure?.let { emit(DownloadEvent.Failed(it)); return@flow }
        status = DeviceStatus.AVAILABLE
        emit(DownloadEvent.Completed)
    }
    override suspend fun warmUp(option: DeviceOption) {}
    override suspend fun modelName(option: DeviceOption): String? = name
}

class StepClock(var ms: Long = 1_794_945_600_000L) : Clock {
    override fun nowMs(): Long = ms++
}

class DebugWorld(
    val scope: CoroutineScope,
    val device: FakeDeviceControl = FakeDeviceControl(),
    val world: FakeWorld = FakeWorld(),
    answers: List<FakeAnswer> = emptyList(),
    val config: MutableMap<String, String> = mutableMapOf("cloud_enabled" to "true"),
    online: Boolean = true,
    signedIn: Boolean = false,
    today: String = "2026-11-17",
    /** The 18 or older answer already given; null asks it as a new install does. */
    adult: Boolean? = true,
    val store: MemoryStore = MemoryStore(),
    refreshAuth: (suspend () -> Unit)? = null,
    fontBytes: () -> ByteArray? = { null },
    refreshConfig: (suspend () -> Boolean)? = null,
) {
    val engine = FakeEngine(world, answers)
    val signal = FixedSignal(online)
    val account = LocalOnlyAccount(if (signedIn) SignInState.SignedIn("uid-test", null) else SignInState.NeedsSignal, acceptWrites = signedIn)
    val clock = StepClock()
    /** How many times Delete my data cleared the (stand in) Firestore offline cache. */
    var cacheCleared = 0
    val env = Env(
        store = store,
        account = account,
        engine = engine,
        deviceControl = device,
        prefs = MemoryKeyValueStore(),
        signal = signal,
        configValue = { config[it] },
        refreshConfig = refreshConfig ?: { signal.online.value },
        ledgerStore = MemoryLedgerStore(),
        jobStore = MemoryJobStore(),
        clock = clock,
        deviceId = "debug-device",
        scope = scope,
        localCache = com.midknightltd.hybridkit.core.LocalCache { cacheCleared++ },
        today = { today },
        refreshAuth = refreshAuth,
        fontBytes = fontBytes,
    )
    val core = Core(env).also { c ->
        if (adult != null) c.save({ w -> w.copy(preferences = w.preferences?.copy(adultConfirmed = adult)) })
    }
}
