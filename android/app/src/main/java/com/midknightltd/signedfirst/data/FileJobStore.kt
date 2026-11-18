package com.midknightltd.signedfirst.data

import com.midknightltd.hybridkit.queue.CloudJob
import com.midknightltd.hybridkit.queue.JobStatus
import com.midknightltd.hybridkit.queue.JobStore
import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

/**
 * Jobs kept in one file on this device, so a draft or check saved with no signal is still queued after a restart.
 */
class FileJobStore(private val file: File) : JobStore {
    @Serializable
    private data class Row(
        val id: String,
        val kind: String,
        val status: String,
        val tries: Int,
        val modelIndex: Int,
        val quotaHits: Int,
        val nextTryAt: Long,
        val lastError: String? = null,
        val payload: String? = null,
        val payloadRef: String? = null,
        val deviceId: String? = null,
        val target: String? = null,
        val createdAt: Long,
        val updatedAt: Long,
        val leaseUntil: Long,
        val result: String? = null,
        val approved: Boolean = false,
    )

    private val lock = Mutex()
    private val jobs = MutableStateFlow(load())

    /** Delete my data (the kit's deleteDeviceData): the file and its temp copy go, and memory is emptied. */
    override suspend fun clearLocal() = lock.withLock {
        File(file.path + ".tmp").delete()
        if (file.exists() && !file.delete()) error("could not delete ${file.name}")
        jobs.value = emptyMap()
    }

    private fun load(): Map<String, CloudJob> = runCatching {
        StoreJson.decodeFromString(ListSerializer(Row.serializer()), file.readText()).associate { r ->
            r.id to CloudJob(
                r.id, r.kind, JobStatus.fromWord(r.status), r.tries, r.modelIndex, r.quotaHits, r.nextTryAt, r.lastError,
                r.payload, r.payloadRef, r.deviceId, r.target, r.createdAt, r.updatedAt, r.leaseUntil, r.result, r.approved
            )
        }
    }.getOrDefault(emptyMap())

    private fun write(next: Map<String, CloudJob>) {
        val rows = next.values.map { j ->
            Row(
                j.id, j.kind, j.status.word, j.tries, j.modelIndex, j.quotaHits, j.nextTryAt, j.lastError,
                j.payload, j.payloadRef, j.deviceId, j.target, j.createdAt, j.updatedAt, j.leaseUntil, j.result, j.approved
            )
        }
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        tmp.writeText(StoreJson.encodeToString(ListSerializer(Row.serializer()), rows))
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
        jobs.value = next
    }

    override suspend fun all(): List<CloudJob> = jobs.value.values.toList()
    override suspend fun put(job: CloudJob) = lock.withLock { write(jobs.value + (job.id to job)) }
    override suspend fun remove(id: String) = lock.withLock { write(jobs.value - id) }
    override suspend fun claim(id: String, deviceId: String, nowMs: Long, leaseMs: Long): CloudJob? = lock.withLock {
        val job = jobs.value[id] ?: return@withLock null
        if (job.status == JobStatus.DONE || (job.status == JobStatus.RUNNING && job.leaseUntil > nowMs)) return@withLock null
        val taken = job.copy(status = JobStatus.RUNNING, leaseUntil = nowMs + leaseMs, updatedAt = nowMs, deviceId = deviceId)
        write(jobs.value + (id to taken))
        taken
    }
    override fun observe(): Flow<List<CloudJob>> = jobs.map { it.values.toList() }
}
