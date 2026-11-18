package com.midknightltd.hybridkit.queue

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/** A job store in memory, for tests and for a first run before sign in finishes. */
class MemoryJobStore : JobStore {
    private val jobs = MutableStateFlow<Map<String, CloudJob>>(emptyMap())

    override suspend fun all(): List<CloudJob> = jobs.value.values.toList()

    override suspend fun put(job: CloudJob) = jobs.update { it + (job.id to job) }

    override suspend fun remove(id: String) = jobs.update { it - id }

    override suspend fun claim(id: String, deviceId: String, nowMs: Long, leaseMs: Long): CloudJob? {
        var claimed: CloudJob? = null
        jobs.update { map ->
            val job = map[id] ?: return@update map
            if (job.status == JobStatus.RUNNING && job.leaseUntil > nowMs) return@update map
            if (job.status == JobStatus.DONE) return@update map
            val taken = job.copy(status = JobStatus.RUNNING, leaseUntil = nowMs + leaseMs, updatedAt = nowMs)
            claimed = taken
            map + (id to taken)
        }
        return claimed
    }

    override fun observe(): Flow<List<CloudJob>> = jobs.map { it.values.toList() }

    override suspend fun clearLocal() { jobs.value = emptyMap() }
}
