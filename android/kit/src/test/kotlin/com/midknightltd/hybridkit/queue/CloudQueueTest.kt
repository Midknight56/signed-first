package com.midknightltd.hybridkit.queue

import com.midknightltd.hybridkit.core.FailureKind
import com.midknightltd.hybridkit.core.KitFailure
import com.midknightltd.hybridkit.core.TestClock
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class CloudQueueTest {
    private val clock = TestClock(1_763_400_000_000L)
    private val store = MemoryJobStore()
    private val sleeps = mutableListOf<Long>()
    private val models = listOf("gemini-a", "gemini-b")

    private fun queue(policy: BackoffPolicy = StepBackoff(), minGap: Long = 4_000) =
        CloudQueue(store, policy, { models }, "phone-1", clock, minGapMs = minGap, sleeper = { sleeps += it; clock.advance(it) }, hasStandingYes = { true })

    @Test fun aJobRunsWhenThereIsSignal() = runTest {
        val q = queue()
        val seen = mutableListOf<String>()
        q.register("second_reader") { job, model -> seen += "${job.payload}@$model"; HandlerResult.Done("ok") }
        q.enqueue("second_reader", payload = "the ask")
        assertEquals(0, q.runDue(online = false), "nothing runs with no signal")
        assertEquals(1, q.runDue(online = true))
        assertEquals(listOf("the ask@gemini-a"), seen)
        assertEquals(JobStatus.DONE, store.all().single().status)
    }

    @Test fun jobsRunOldestFirstAtMostOneEveryFourSeconds() = runTest {
        val q = queue()
        val order = mutableListOf<String>()
        q.register("k") { job, _ -> order += job.payload!!; HandlerResult.Done() }
        q.enqueue("k", payload = "first")
        clock.advance(10)
        q.enqueue("k", payload = "second")
        clock.advance(10)
        q.enqueue("k", payload = "third")
        assertEquals(3, q.runDue(true))
        assertEquals(listOf("first", "second", "third"), order)
        assertEquals(2, sleeps.size)
        assertTrue(sleeps.all { it in 3_900..4_000 }, sleeps.toString())
    }

    @Test fun stepBackoffWaitsAndStepsDownTheList() = runTest {
        val q = queue()
        val usedModels = mutableListOf<String>()
        q.register("k") { _, model -> usedModels += model; HandlerResult.Retry(KitFailure(FailureKind.RATE_LIMITED)) }
        q.enqueue("k", payload = "p")
        q.runDue(true)
        var job = store.all().single()
        assertEquals(1, job.tries)
        assertEquals(1, job.modelIndex)
        assertEquals(clock.now + 60_000, job.nextTryAt)
        assertEquals(JobStatus.WAITING, job.status)
        assertEquals(0, q.runDue(true), "not due yet")
        clock.advance(60_000)
        q.runDue(true)
        job = store.all().single()
        assertEquals(2, job.tries)
        assertEquals(0, job.modelIndex, "wraps around the list")
        assertEquals(clock.now + 5 * 60_000, job.nextTryAt)
        assertEquals(listOf("gemini-a", "gemini-b"), usedModels)
    }

    @Test fun stepBackoffFailsAtTry8() {
        val p = StepBackoff()
        var job = CloudJob("j", "k", tries = 7)
        job = p.afterFailure(job, KitFailure(FailureKind.RATE_LIMITED), 2, 0)
        assertEquals(JobStatus.FAILED, job.status)
        assertEquals("rate_limited", job.lastError)
    }

    @Test fun exponentialBackoffDoublesAndCaps() {
        val p = ExponentialBackoff(random = Random(1), jitterMs = 0)
        val f = KitFailure(FailureKind.SERVER_BUSY)
        val waits = (0 until 8).map { n ->
            val job = p.afterFailure(CloudJob("j", "k", tries = n), f, 3, 0)
            job.nextTryAt
        }
        assertEquals(listOf(15_000L, 30_000L, 60_000L, 120_000L, 240_000L, 480_000L, 900_000L, 900_000L), waits)
    }

    // A model that is busy or slow is skipped on the next try, in the config's order, wrapping at the end; before, the
    // job kept the same model, so a busy first model left it waiting and never reached the next one.
    @Test fun exponentialBackoffMovesToTheNextModelOnTimeoutAndBusyAndWraps() {
        val p = ExponentialBackoff(random = Random(1), jitterMs = 0)
        var job = CloudJob("j", "k")
        job = p.afterFailure(job, KitFailure(FailureKind.TIMEOUT), 3, 0)
        assertEquals(1, job.modelIndex)
        assertEquals(JobStatus.WAITING, job.status)
        job = p.afterFailure(job, KitFailure(FailureKind.SERVER_BUSY), 3, 0)
        assertEquals(2, job.modelIndex)
        job = p.afterFailure(job, KitFailure(FailureKind.TIMEOUT), 3, 0)
        assertEquals(0, job.modelIndex)
        assertEquals(3, job.tries)
    }

    @Test fun exponentialBackoffStillCapsTriesOnTimeouts() {
        val p = ExponentialBackoff(random = Random(1), jitterMs = 0, failAfterTries = 2)
        var job = p.afterFailure(CloudJob("j", "k"), KitFailure(FailureKind.TIMEOUT), 3, 0)
        job = p.afterFailure(job, KitFailure(FailureKind.TIMEOUT), 3, 0)
        assertEquals(JobStatus.FAILED, job.status)
    }

    @Test fun exponentialBackoffStepsAfterTwo429sThenWaitsForTheNextHour() {
        val p = ExponentialBackoff(random = Random(1), jitterMs = 0)
        val q = KitFailure(FailureKind.RATE_LIMITED)
        val now = 1_763_400_000_000L // 17:20:00 UTC
        var job = CloudJob("j", "k")
        job = p.afterFailure(job, q, 2, now)
        assertEquals(0, job.modelIndex)
        assertEquals(1, job.quotaHits)
        job = p.afterFailure(job, q, 2, now)
        assertEquals(1, job.modelIndex)
        assertEquals(0, job.quotaHits)
        job = p.afterFailure(job, q, 2, now)
        job = p.afterFailure(job, q, 2, now)
        assertEquals(JobStatus.WAITING_QUOTA, job.status)
        assertEquals(topOfNextHour(now), job.nextTryAt)
        assertEquals(0, job.modelIndex, "starts the list again after the wait")
    }

    // Spec A 9a, T22: a wait longer than the backoff cap means this model is spent now.
    private val longWait = KitFailure(FailureKind.RATE_LIMITED, "Please retry in 11h24m11.89s.", retryAfterMs = 41_051_890L)

    @Test fun aLongWaitOnAOneNameListWaitsForTheQuotaAtOnce() {
        val p = ExponentialBackoff(random = Random(1), jitterMs = 0)
        val now = 1_763_400_000_000L
        val job = p.afterFailure(CloudJob("j", "k"), longWait, 1, now)
        assertEquals(JobStatus.WAITING_QUOTA, job.status)
        assertEquals(0, job.modelIndex)
        assertEquals(now + 41_051_890L, job.nextTryAt)
    }

    @Test fun aLongWaitHandsTheJobToTheNextModelAtOnce() {
        val p = ExponentialBackoff(random = Random(1), jitterMs = 0)
        val now = 1_763_400_000_000L
        val job = p.afterFailure(CloudJob("j", "k"), longWait, 3, now)
        assertEquals(JobStatus.WAITING, job.status)
        assertEquals(1, job.modelIndex)
        assertEquals(0, job.quotaHits)
        assertEquals(now + 15_000L, job.nextTryAt, "the next model does not inherit this model's wait")
    }

    @Test fun aShortWaitIsKeptOnTheSameModel() {
        val p = ExponentialBackoff(random = Random(1), jitterMs = 0)
        val now = 1_763_400_000_000L
        val job = p.afterFailure(CloudJob("j", "k"), KitFailure(FailureKind.RATE_LIMITED, retryAfterMs = 40_000L), 3, now)
        assertEquals(0, job.modelIndex)
        assertEquals(1, job.quotaHits)
        assertEquals(now + 40_000L, job.nextTryAt)
    }

    @Test fun topOfTheNextHour() {
        assertEquals(1_763_402_400_000L, topOfNextHour(1_763_400_000_000L))
        assertEquals(1_763_402_400_000L + 3_600_000L, topOfNextHour(1_763_402_400_000L))
    }

    @Test fun waitingForTheCloudShowsInTheCounts() = runTest {
        val q = queue(ExponentialBackoff(jitterMs = 0))
        q.register("k") { _, _ -> HandlerResult.Retry(KitFailure(FailureKind.RATE_LIMITED)) }
        q.enqueue("k", payload = "p")
        repeat(4) {
            clock.advance(1_000_000)
            q.runDue(true)
        }
        val counts = q.refreshCounts()
        assertEquals(1, counts.waitingQuota)
        assertTrue(counts.waitingForCloud)
        assertEquals(1, counts.pending)
        assertEquals(mapOf("k" to 1), counts.byKind)
    }

    @Test fun runNowRevivesAFailedJob() = runTest {
        val q = queue()
        q.register("k") { _, _ -> HandlerResult.Fail("bad") }
        val job = q.enqueue("k", payload = "p")
        q.runDue(true)
        assertEquals(JobStatus.FAILED, store.all().single().status)
        q.runNow(job.id)
        val revived = store.all().single()
        assertEquals(JobStatus.WAITING, revived.status)
        assertEquals(clock.now, revived.nextTryAt)
        q.remove(job.id)
        assertTrue(store.all().isEmpty())
    }

    @Test fun aJobRunningOnAnotherDeviceIsLeftAlone() = runTest {
        val q = queue()
        var ran = 0
        q.register("k") { _, _ -> ran++; HandlerResult.Done() }
        val job = q.enqueue("k", payload = "p")
        assertNotNull(store.claim(job.id, "laptop", clock.now, 600_000))
        assertEquals(0, q.runDue(true))
        assertEquals(0, ran)
        clock.advance(600_001)
        assertEquals(1, q.runDue(true), "a lease older than 10 minutes is taken back")
    }

    @Test fun aPayloadKeptOnAnotherPhoneIsNotRunHere() = runTest {
        val q = queue()
        q.register("k") { _, _ -> HandlerResult.Done() }
        store.put(CloudJob("j", "k", payloadRef = "photo-1", deviceId = "other-phone", createdAt = clock.now))
        assertEquals(0, q.runDue(true))
    }

    @Test fun claimIsExclusive() = runTest {
        store.put(CloudJob("j", "k"))
        assertNotNull(store.claim("j", "a", 0, 1_000))
        assertNull(store.claim("j", "b", 10, 1_000))
    }
}
