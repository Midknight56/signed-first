package com.midknightltd.hybridkit.queue

import com.midknightltd.hybridkit.core.FailureKind
import com.midknightltd.hybridkit.core.KitFailure
import kotlin.random.Random

/**
 * Fixed waits by try number, stepping one model down the list on each failure and wrapping around; FAILED after
 * [failAfterTries]. The defaults are 1, 5, 30, 120, 120, 120, 120 minutes, failed at try 8.
 */
class StepBackoff(
    private val waitsMs: List<Long> = listOf(1, 5, 30, 120, 120, 120, 120).map { it * 60_000L },
    private val failAfterTries: Int = 8,
) : BackoffPolicy {
    override fun afterFailure(job: CloudJob, failure: KitFailure, modelCount: Int, nowMs: Long): CloudJob {
        val tries = job.tries + 1
        if (tries >= failAfterTries) {
            return job.copy(tries = tries, status = JobStatus.FAILED, lastError = failure.kind.word, updatedAt = nowMs)
        }
        val wait = waitsMs[(tries - 1).coerceIn(0, waitsMs.lastIndex)]
        val next = if (modelCount > 0) (job.modelIndex + 1) % modelCount else 0
        return job.copy(
            tries = tries,
            modelIndex = next,
            status = JobStatus.WAITING,
            nextTryAt = nowMs + wait,
            lastError = failure.kind.word,
            updatedAt = nowMs,
        )
    }
}

/**
 * Doubling waits with a cap and a little jitter, moving to the next model after [stepAfterHits] 429s in a row, and
 * WAITING_QUOTA until the top of the next hour when the list is spent. The defaults are min(15 s x 2^n, 15 min) plus 0 to
 * 5 s, two 429s in a row per model.
 */
class ExponentialBackoff(
    private val baseMs: Long = 15_000,
    private val capMs: Long = 900_000,
    private val jitterMs: Long = 5_000,
    private val stepAfterHits: Int = 2,
    private val failAfterTries: Int = Int.MAX_VALUE,
    private val random: Random = Random.Default,
) : BackoffPolicy {
    override fun afterFailure(job: CloudJob, failure: KitFailure, modelCount: Int, nowMs: Long): CloudJob {
        val tries = job.tries + 1
        if (tries >= failAfterTries) {
            return job.copy(tries = tries, status = JobStatus.FAILED, lastError = failure.kind.word, updatedAt = nowMs)
        }
        if (failure.kind == FailureKind.RATE_LIMITED) {
            // A wait longer than the backoff cap means this model is spent now (spec A 9a, T22): step down at once,
            // and on a spent list wait for the quota. Another model does not inherit this model's wait.
            val asked = failure.retryAfterMs
            val spentNow = asked != null && asked > capMs
            val hits = if (spentNow) maxOf(job.quotaHits + 1, stepAfterHits) else job.quotaHits + 1
            if (hits >= stepAfterHits) {
                val nextIndex = job.modelIndex + 1
                if (nextIndex >= modelCount) {
                    return job.copy(
                        tries = tries,
                        status = JobStatus.WAITING_QUOTA,
                        modelIndex = 0,
                        quotaHits = 0,
                        nextTryAt = if (asked != null) nowMs + asked else topOfNextHour(nowMs),
                        lastError = failure.kind.word,
                        updatedAt = nowMs,
                    )
                }
                return job.copy(
                    tries = tries,
                    status = JobStatus.WAITING,
                    modelIndex = nextIndex,
                    quotaHits = 0,
                    nextTryAt = nowMs + if (spentNow) waitFor(job.tries) else maxOf(waitFor(job.tries), asked ?: 0L),
                    lastError = failure.kind.word,
                    updatedAt = nowMs,
                )
            }
            return job.copy(
                tries = tries,
                status = JobStatus.WAITING,
                quotaHits = hits,
                nextTryAt = nowMs + maxOf(waitFor(job.tries), asked ?: 0L),
                lastError = failure.kind.word,
                updatedAt = nowMs,
            )
        }
        // Busy past its quick retries, or too slow: the next try uses the next model in the config's order, wrapping at
        // the end. Before, the job kept a busy first model and never reached the next one. failAfterTries still caps it.
        val busyOrSlow = failure.kind == FailureKind.SERVER_BUSY || failure.kind == FailureKind.TIMEOUT
        return job.copy(
            tries = tries,
            status = JobStatus.WAITING,
            modelIndex = if (busyOrSlow) (job.modelIndex + 1) % maxOf(1, modelCount) else job.modelIndex,
            quotaHits = 0,
            nextTryAt = nowMs + waitFor(job.tries),
            lastError = failure.kind.word,
            updatedAt = nowMs,
        )
    }

    /** min(base x 2^n, cap) plus 0 to jitter. */
    private fun waitFor(n: Int): Long {
        val doubled = if (n >= 40) capMs else (baseMs shl n).coerceAtMost(capMs)
        val jitter = if (jitterMs > 0) random.nextLong(0, jitterMs + 1) else 0L
        return doubled + jitter
    }
}

/** The top of the hour after [nowMs], in UTC. */
fun topOfNextHour(nowMs: Long): Long = (nowMs / 3_600_000L + 1) * 3_600_000L
