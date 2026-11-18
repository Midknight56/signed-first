package com.midknightltd.hybridkit.queue

import com.midknightltd.hybridkit.core.Clock
import com.midknightltd.hybridkit.core.FailureKind
import com.midknightltd.hybridkit.core.Failures
import com.midknightltd.hybridkit.core.Ids
import com.midknightltd.hybridkit.core.KitFailure
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class JobStatus(val word: String) {
    WAITING("waiting"),
    RUNNING("running"),
    /** Every cloud model is out of its free daily quota. The app shows "Waiting for the cloud". */
    WAITING_QUOTA("waiting_quota"),
    DONE("done"),
    FAILED("failed"),
    /**
     * Sign in or App Check still refused after the one refresh (V48). It does not run by itself and steps no model;
     * the app shows it and "Try now" runs it again once access is back.
     */
    BLOCKED("blocked"),
    /**
     * The source draft was edited or confirmed before the answer came back (spec C 3747). The result is kept for
     * "Review returned lines" and never applied; it never runs again. Listed apart from waiting and failed.
     */
    SUPERSEDED("superseded");

    companion object {
        fun fromWord(word: String?): JobStatus = entries.firstOrNull { it.word == word } ?: WAITING
    }
}

/**
 * One cloud job. Each app maps this to its own Firestore document through a [JobCodec], so the field names match
 * that app's security rules. [payload] is the exact text that goes up; [payloadRef] points at a payload kept only on
 * this device (photos, PDF pages), which only [deviceId] can run.
 */
data class CloudJob(
    val id: String,
    val kind: String,
    val status: JobStatus = JobStatus.WAITING,
    val tries: Int = 0,
    val modelIndex: Int = 0,
    /** 429s in a row on the current model. */
    val quotaHits: Int = 0,
    val nextTryAt: Long = 0,
    val lastError: String? = null,
    val payload: String? = null,
    val payloadRef: String? = null,
    val deviceId: String? = null,
    val target: String? = null,
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
    val leaseUntil: Long = 0,
    val result: String? = null,
    /** The person pressed Send on the What goes up sheet for this job. Without it the job needs a standing yes. */
    val approved: Boolean = false,
    /**
     * A run lapsed with no saved answer (the app died after the call went out). The call may have reached the cloud,
     * so with `holdLapsed` the job is FAILED and never sent again by itself; Try now (runNow) clears it (spec C R10).
     * A JobCodec that keeps it must add the field to the app's rules.
     */
    val uncertain: Boolean = false,
    /**
     * The source draft's version when the job was queued. A different version when the answer comes back makes the job
     * SUPERSEDED (spec C 3747). Null on old jobs, which are never superseded. A JobCodec that keeps it adds it to the rules.
     */
    val sourceVersion: String? = null,
)

interface JobStore {
    suspend fun all(): List<CloudJob>
    suspend fun put(job: CloudJob)
    suspend fun remove(id: String)
    /**
     * Takes the job for this device if it is not already running under a live lease. Firestore does this in a
     * transaction. Returns the claimed job (status RUNNING, lease set) or null.
     */
    suspend fun claim(id: String, deviceId: String, nowMs: Long, leaseMs: Long): CloudJob?
    fun observe(): Flow<List<CloudJob>>

    /**
     * Empties the jobs this store holds on the device ("Delete my data"). A store of the app's own (FileJobStore keeps
     * local/jobs.json) must say how: there is no silent default. A store backed only by Firestore overrides it with
     * nothing to do, since KitFirebase.clearLocalCache clears Firestore's offline cache.
     */
    suspend fun clearLocal(): Unit =
        throw UnsupportedOperationException("${this::class.simpleName ?: "this job store"} does not say how to clear itself")
}

/** What to do after a failed try. Each app picks the numbers in its spec. */
fun interface BackoffPolicy {
    fun afterFailure(job: CloudJob, failure: KitFailure, modelCount: Int, nowMs: Long): CloudJob
}

sealed interface HandlerResult {
    data class Done(val result: String? = null) : HandlerResult
    data class Retry(val failure: KitFailure) : HandlerResult
    data class Fail(val reason: String) : HandlerResult
}

fun interface JobHandler {
    suspend fun run(job: CloudJob, cloudModel: String): HandlerResult
}

data class QueueCounts(
    val waiting: Int = 0,
    val running: Int = 0,
    val waitingQuota: Int = 0,
    val failed: Int = 0,
    val done: Int = 0,
    /** Jobs stopped by sign in or App Check after the one refresh: the app asks the person to sign in again. */
    val blocked: Int = 0,
    /** FAILED jobs held after a lapsed run (spec C R10): shown with a Try now, never resent by itself. */
    val uncertain: Int = 0,
    /** Jobs whose draft was edited or confirmed before the answer came back: listed apart, never applied (spec C). */
    val superseded: Int = 0,
    val byKind: Map<String, Int> = emptyMap(),
) {
    /** True when jobs wait only because the free cloud quota is used up. */
    val waitingForCloud: Boolean get() = waitingQuota > 0
    val pending: Int get() = waiting + running + waitingQuota
}

/**
 * The cloud queue. Jobs wait in the store (Firestore's offline cache on the phone), run when there is signal and the
 * app is in front, back off on 429 and step down the model list, and go to WAITING_QUOTA when every model is out.
 */
class CloudQueue(
    private val store: JobStore,
    private val policy: BackoffPolicy,
    private val models: (kind: String) -> List<String>,
    val deviceId: String,
    private val clock: Clock = Clock.SYSTEM,
    /** At most one cloud call per [minGapMs] from this device. */
    private val minGapMs: Long = 4_000,
    private val leaseMs: Long = 600_000,
    /**
     * A run whose lease lapsed with no answer saved. False (the default): it is claimed again (spec B V45). True: it
     * may have reached the cloud, so it is held FAILED with uncertain = true until runNow (spec C R10).
     */
    private val holdLapsed: Boolean = false,
    private val sleeper: suspend (Long) -> Unit = { delay(it) },
    /** Delete a job once it is done (the app keeps the answer elsewhere). */
    private val removeWhenDone: Boolean = false,
    /**
     * Read at each run: is there a standing yes to send this job kind to the cloud now (for example "do not ask again"
     * on the What goes up sheet)? A job runs only when the person approved it with Send, or this says yes. A yes
     * withdrawn or deleted after the job was queued stops it; the job waits, untouched, until a yes comes back.
     */
    private val hasStandingYes: (kind: String) -> Boolean,
    /** Refresh App Check and sign in after an App Check or sign in failure; the job is tried once more. */
    private val refreshAuth: (suspend () -> Unit)? = null,
    /**
     * Read at each run: may this app call the cloud now (the person's Device model only switch, the region rule, a
     * fresh config)? Off: no job runs and none is touched; it runs once this says yes again (spec C R-15, as the web
     * queue's isCloudOn). Pass the app's cloud state; the default keeps old callers as they were.
     */
    private val isCloudOn: () -> Boolean = { true },
    /**
     * The source draft's version now, for a job queued with a sourceVersion. A different value when the answer comes
     * back makes the job SUPERSEDED with its result kept (spec C 3747). Null: no job is ever superseded this way.
     */
    private val sourceVersion: (suspend (CloudJob) -> String?)? = null,
) {
    private val handlers = ConcurrentHashMap<String, JobHandler>()
    private val runLock = Mutex()
    private var lastCallAt: Long? = null
    private val countsFlow = MutableStateFlow(QueueCounts())

    val counts: StateFlow<QueueCounts> get() = countsFlow.asStateFlow()

    fun register(kind: String, handler: JobHandler) {
        handlers[kind] = handler
    }

    suspend fun enqueue(
        kind: String,
        payload: String? = null,
        payloadRef: String? = null,
        target: String? = null,
        id: String? = null,
        /** The person pressed Send for this job. A new send on the same target carries its own yes, not the old one. */
        approved: Boolean = false,
        /** The source draft's version now (spec C 3747); see [sourceVersion]. */
        sourceVersion: String? = null,
    ): CloudJob {
        val now = clock.nowMs()
        val live = target?.let { t ->
            store.all().firstOrNull {
                it.kind == kind && it.target == t && it.status != JobStatus.DONE && it.status != JobStatus.FAILED &&
                    it.status != JobStatus.SUPERSEDED
            }
        }
        val job = live?.copy(
            payload = payload,
            payloadRef = payloadRef,
            status = JobStatus.WAITING,
            tries = 0,
            modelIndex = 0,
            quotaHits = 0,
            nextTryAt = now,
            lastError = null,
            updatedAt = now,
            approved = approved,
            sourceVersion = sourceVersion,
            // A call already running is for the old words: its claim ends here, so its answer is dropped (V46).
            leaseUntil = 0,
        ) ?: CloudJob(
            id = id ?: Ids.ulid(clock),
            kind = kind,
            nextTryAt = now,
            payload = payload,
            payloadRef = payloadRef,
            deviceId = deviceId,
            target = target,
            createdAt = now,
            updatedAt = now,
            approved = approved,
            sourceVersion = sourceVersion,
        )
        store.put(job)
        refreshCounts()
        return job
    }

    /** Runs every due job once, oldest first. Returns how many ran. Does nothing when [online] or [isCloudOn] is false. */
    suspend fun runDue(online: Boolean): Int {
        // Held before the signal and cloud checks, so the app can show the job as uncertain offline too (lane A).
        if (holdLapsed) runLock.withLock {
            val now = clock.nowMs()
            val lapsed = store.all().filter { it.status == JobStatus.RUNNING && it.leaseUntil <= now }
            lapsed.forEach { store.put(it.copy(status = JobStatus.FAILED, uncertain = true, leaseUntil = 0, nextTryAt = 0, updatedAt = now)) }
            if (lapsed.isNotEmpty()) refreshCounts()
        }
        if (!online || !isCloudOn()) return 0
        return runLock.withLock {
            var ran = 0
            val now = clock.nowMs()
            val due = store.all().filter { isDue(it, now) }.sortedWith(compareBy({ it.createdAt }, { it.id }))
            for (candidate in due) {
                val handler = handlers[candidate.kind] ?: continue
                lastCallAt?.let { last ->
                    val wait = minGapMs - (clock.nowMs() - last)
                    if (wait > 0) sleeper(wait)
                }
                val job = store.claim(candidate.id, deviceId, clock.nowMs(), leaseMs) ?: continue
                val list = models(job.kind)
                if (list.isEmpty()) {
                    store.put(job.copy(status = JobStatus.FAILED, lastError = "no_model", leaseUntil = 0, updatedAt = clock.nowMs()))
                    continue
                }
                val model = list[job.modelIndex.mod(list.size)]
                lastCallAt = clock.nowMs()
                suspend fun attempt(): HandlerResult = try {
                    handler.run(job, model)
                } catch (e: CancellationException) {
                    store.put(job.copy(status = JobStatus.WAITING, leaseUntil = 0))
                    throw e
                } catch (e: Throwable) {
                    HandlerResult.Retry(Failures.tooBigForQuota(Failures.classify(e), job.payload?.toByteArray()?.size?.toLong() ?: 0L))
                }
                var result = attempt()
                if (result.isNoAccess() && refreshAuth != null) {
                    refreshAuth.invoke()
                    result = attempt()
                }
                val at = clock.nowMs()
                // The answer counts only while this run still holds the job: still RUNNING with this claim's lease. A
                // lapsed lease another claim took (V45), a Remove or a new send on the same target (V46) drop it.
                val current = store.all().firstOrNull { it.id == job.id }
                if (current == null || current.status != JobStatus.RUNNING || current.leaseUntil != job.leaseUntil) continue
                when (result) {
                    is HandlerResult.Done ->
                        if (job.sourceVersion != null && sourceVersion != null && sourceVersion.invoke(job) != job.sourceVersion)
                            store.put(job.copy(status = JobStatus.SUPERSEDED, result = result.result, lastError = null, leaseUntil = 0, updatedAt = at))
                        else if (removeWhenDone) store.remove(job.id)
                        else store.put(job.copy(status = JobStatus.DONE, result = result.result, lastError = null, leaseUntil = 0, updatedAt = at))
                    is HandlerResult.Retry ->
                        if (result.isNoAccess()) {
                            // Still refused after the one refresh: no access, not a bad job. No try counted, no model step.
                            store.put(job.copy(status = JobStatus.BLOCKED, lastError = result.failure.kind.word, nextTryAt = 0, leaseUntil = 0, updatedAt = at))
                        } else {
                            store.put(policy.afterFailure(job.copy(leaseUntil = 0), result.failure, list.size, at))
                        }
                    is HandlerResult.Fail ->
                        store.put(job.copy(status = JobStatus.FAILED, lastError = result.reason, leaseUntil = 0, updatedAt = at))
                }
                ran++
            }
            refreshCounts()
            ran
        }
    }

    private fun HandlerResult.isNoAccess() =
        this is HandlerResult.Retry && (failure.kind == FailureKind.APP_CHECK || failure.kind == FailureKind.UNAUTHENTICATED)

    private fun isDue(job: CloudJob, now: Long): Boolean {
        if (job.payloadRef != null && job.deviceId != null && job.deviceId != deviceId) return false
        if (!job.approved && !hasStandingYes(job.kind)) return false
        return when (job.status) {
            JobStatus.WAITING, JobStatus.WAITING_QUOTA -> job.nextTryAt <= now
            JobStatus.RUNNING -> !holdLapsed && job.leaseUntil <= now
            JobStatus.DONE, JobStatus.FAILED, JobStatus.BLOCKED, JobStatus.SUPERSEDED -> false
        }
    }

    /** "Run now" / "Try now": makes the job due at once and resets FAILED to WAITING. */
    suspend fun runNow(id: String) {
        val job = store.all().firstOrNull { it.id == id } ?: return
        if (job.status == JobStatus.SUPERSEDED) return // never replaces manual work
        val now = clock.nowMs()
        store.put(job.copy(status = JobStatus.WAITING, nextTryAt = now, leaseUntil = 0, uncertain = false, updatedAt = now))
        refreshCounts()
    }

    /** The person edited or confirmed the draft by hand: the job stops for good; a running call's answer is dropped. */
    suspend fun supersede(id: String) {
        val job = store.all().firstOrNull { it.id == id } ?: return
        if (job.status == JobStatus.DONE) return
        store.put(job.copy(status = JobStatus.SUPERSEDED, leaseUntil = 0, nextTryAt = 0, updatedAt = clock.nowMs()))
        refreshCounts()
    }

    suspend fun remove(id: String) {
        store.remove(id)
        refreshCounts()
    }

    /** "Delete my data": empties the jobs held on this device and the counts. Handlers stay registered. */
    suspend fun clearLocal() {
        store.clearLocal()
        lastCallAt = null
        refreshCounts()
    }

    suspend fun refreshCounts(): QueueCounts {
        val all = store.all()
        fun n(s: JobStatus) = all.count { it.status == s }
        val pendingStatuses = setOf(JobStatus.WAITING, JobStatus.RUNNING, JobStatus.WAITING_QUOTA)
        val counts = QueueCounts(
            waiting = n(JobStatus.WAITING),
            running = n(JobStatus.RUNNING),
            waitingQuota = n(JobStatus.WAITING_QUOTA),
            failed = n(JobStatus.FAILED),
            blocked = n(JobStatus.BLOCKED),
            uncertain = all.count { it.status == JobStatus.FAILED && it.uncertain },
            done = n(JobStatus.DONE),
            superseded = n(JobStatus.SUPERSEDED),
            byKind = all.filter { it.status in pendingStatuses }.groupingBy { it.kind }.eachCount(),
        )
        countsFlow.value = counts
        return counts
    }
}
