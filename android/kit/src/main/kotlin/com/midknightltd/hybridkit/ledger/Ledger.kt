package com.midknightltd.hybridkit.ledger

import com.midknightltd.hybridkit.ai.RunListener
import com.midknightltd.hybridkit.ai.RunRecord
import com.midknightltd.hybridkit.core.Clock
import com.midknightltd.hybridkit.core.Side
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One AI call as the ledger keeps it. No prompt text, no answer text. */
@Serializable
data class LedgerEntry(
    val feature: String,
    val side: Side?,
    val ok: Boolean,
    val rejectReason: String?,
    val failure: String?,
    val ms: Long,
    val cloudModel: String?,
    val payloadBytes: Int,
    val at: Long,
)

interface LedgerStore {
    suspend fun add(entry: LedgerEntry)
    suspend fun all(): List<LedgerEntry>
    suspend fun clear()
}

class MemoryLedgerStore : LedgerStore {
    private val list = mutableListOf<LedgerEntry>()
    override suspend fun add(entry: LedgerEntry) { synchronized(list) { list += entry } }
    override suspend fun all(): List<LedgerEntry> = synchronized(list) { list.toList() }
    override suspend fun clear() { synchronized(list) { list.clear() } }
}

/** One JSON line per entry in the app's private files. Never synced. */
class FileLedgerStore(private val file: File) : LedgerStore {
    private val lock = Mutex()
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun add(entry: LedgerEntry) = lock.withLock {
        withContext(Dispatchers.IO) {
            file.parentFile?.mkdirs()
            file.appendText(json.encodeToString(LedgerEntry.serializer(), entry) + "\n", Charsets.UTF_8)
        }
    }

    override suspend fun all(): List<LedgerEntry> = lock.withLock {
        withContext(Dispatchers.IO) {
            if (!file.exists()) return@withContext emptyList()
            file.readLines(Charsets.UTF_8).filter { it.isNotBlank() }
                .mapNotNull { runCatching { json.decodeFromString(LedgerEntry.serializer(), it) }.getOrNull() }
        }
    }

    /** Deletes the file ("Delete my data"); the next add makes a new one. */
    override suspend fun clear() = lock.withLock {
        withContext(Dispatchers.IO) { if (file.exists() && !file.delete()) error("could not delete ${file.name}") }
    }
}

/** The ledger screen's row for one feature. */
data class FeatureCounts(
    val feature: String,
    val onDevice: Int,
    val inCloud: Int,
    val byApp: Int,
    val rejected: Int,
    val waiting: Int,
)

/** The hybrid ledger: listens to the router and counts, per feature, which side answered. */
class HybridLedger(
    private val store: LedgerStore,
    private val clock: Clock = Clock.SYSTEM,
) : RunListener {
    override suspend fun onRun(record: RunRecord) {
        store.add(
            LedgerEntry(
                feature = record.feature,
                side = record.side,
                ok = record.ok,
                rejectReason = record.rejectReason,
                failure = record.failure?.word,
                ms = record.ms,
                cloudModel = record.cloudModel,
                payloadBytes = record.payloadBytes,
                at = clock.nowMs(),
            ),
        )
    }

    /** Writes a plain code answer (Side.APP) or a check rejection the router did not see. */
    suspend fun note(feature: String, side: Side, ok: Boolean, rejectReason: String? = null) {
        store.add(LedgerEntry(feature, side, ok, rejectReason, null, 0, null, 0, clock.nowMs()))
    }

    /** [waitingByFeature] comes from the cloud queue's counts by kind. */
    suspend fun counts(features: List<String>, waitingByFeature: Map<String, Int> = emptyMap()): List<FeatureCounts> {
        val all = store.all()
        return features.map { f ->
            val mine = all.filter { it.feature == f }
            FeatureCounts(
                feature = f,
                onDevice = mine.count { it.ok && it.side == Side.DEVICE },
                inCloud = mine.count { it.ok && it.side == Side.CLOUD },
                byApp = mine.count { it.ok && it.side == Side.APP },
                rejected = mine.count { !it.ok && it.rejectReason != null },
                waiting = waitingByFeature[f] ?: 0,
            )
        }
    }

    /** Bytes sent to the cloud, summed over cloud entries. */
    suspend fun sentBytes(): Long = store.all().filter { it.side == Side.CLOUD }.sumOf { it.payloadBytes.toLong() }
}
