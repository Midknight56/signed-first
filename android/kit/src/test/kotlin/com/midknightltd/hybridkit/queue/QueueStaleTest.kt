package com.midknightltd.hybridkit.queue

import com.midknightltd.hybridkit.core.FailureKind
import com.midknightltd.hybridkit.core.KitFailure
import com.midknightltd.hybridkit.core.TestClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield

/**
 * Spec B rows V45, V46 and V48 (lane B's acceptance audit, 18 Nov): an answer that comes back after its claim is gone
 * is dropped, and a sign in or App Check failure after the one refresh blocks the job instead of failing it.
 */
class QueueStaleTest {
    private val clock = TestClock(1_763_480_000_000L)
    private val store = MemoryJobStore()
    private val lease = 600_000L

    private fun queue(device: String, refreshAuth: (suspend () -> Unit)? = null, holdLapsed: Boolean = false) = CloudQueue(
        store, StepBackoff(), { listOf("gemini-a", "gemini-b", "gemini-c") }, device, clock,
        minGapMs = 0, leaseMs = lease, sleeper = { clock.advance(it) }, hasStandingYes = { true },
        refreshAuth = refreshAuth, holdLapsed = holdLapsed,
    )

    /**
     * Spec C R10: the app died after the call went out and no answer was saved. The call may have reached the cloud,
     * so with holdLapsed the lapsed run is never sent again by itself: it is FAILED and uncertain until Try now.
     */
    @Test fun r10HoldLapsedKeepsALapsedRunAsUncertainUntilTryNow() = runTest {
        var calls = 0
        val handler = JobHandler { _, _ -> calls++; HandlerResult.Done("answer") }
        val job = queue("dev-a").enqueue("summary", payload = "words", approved = true)
        assertEquals(JobStatus.RUNNING, store.claim(job.id, "dev-b", clock.nowMs(), lease)!!.status)
        clock.advance(lease + 1)
        val q = queue("dev-a", holdLapsed = true).also { it.register("summary", handler) }
        assertEquals(0, q.runDue(online = false))
        assertEquals(JobStatus.FAILED, store.all().single { it.id == job.id }.status, "held while offline too")
        assertEquals(0, q.runDue(online = true))
        assertEquals(0, q.runDue(online = true))
        assertEquals(0, calls)
        val held = store.all().single { it.id == job.id }
        assertEquals(Triple(JobStatus.FAILED, true, 0L), Triple(held.status, held.uncertain, held.leaseUntil))
        assertEquals(1, q.refreshCounts().uncertain)
        q.runNow(job.id)
        assertEquals(1, q.runDue(online = true))
        val done = store.all().single { it.id == job.id }
        assertEquals(Triple(JobStatus.DONE, false, 1), Triple(done.status, done.uncertain, calls))
        assertEquals(0, q.refreshCounts().uncertain)
    }

    /** Answers handed out by the test, so an answer can arrive late. */
    private class Gate {
        val calls = mutableListOf<Pair<CloudJob, CompletableDeferred<HandlerResult>>>()
        val handler = JobHandler { job, _ -> CompletableDeferred<HandlerResult>().also { calls += job to it }.await() }
    }

    private suspend fun settle() = repeat(20) { yield() }

    @Test fun v45ALapsedLeaseANewClaimThenTheOldAnswerIsDroppedAndTheNewOneAppliedOnce() = runTest {
        val ga = Gate()
        val gb = Gate()
        val a = queue("dev-a").also { it.register("summary", ga.handler) }
        val b = queue("dev-b").also { it.register("summary", gb.handler) }
        val job = a.enqueue("summary", payload = "words", approved = true)
        val oldRun = async { a.runDue(online = true) }
        settle()
        assertEquals(1, ga.calls.size)
        clock.advance(lease + 1)
        val newRun = async { b.runDue(online = true) }
        settle()
        assertEquals(1, gb.calls.size)
        gb.calls[0].second.complete(HandlerResult.Done("new"))
        newRun.await()
        ga.calls[0].second.complete(HandlerResult.Done("old"))
        oldRun.await()
        val now = store.all().single { it.id == job.id }
        assertEquals(JobStatus.DONE to "new", now.status to now.result)
    }

    @Test fun v45AnOldFailureAfterANewClaimDoesNotTouchTheJob() = runTest {
        val ga = Gate()
        val gb = Gate()
        val a = queue("dev-a").also { it.register("summary", ga.handler) }
        val b = queue("dev-b").also { it.register("summary", gb.handler) }
        val job = a.enqueue("summary", payload = "words", approved = true)
        val oldRun = async { a.runDue(online = true) }
        settle()
        clock.advance(lease + 1)
        val newRun = async { b.runDue(online = true) }
        settle()
        gb.calls[0].second.complete(HandlerResult.Done("new"))
        newRun.await()
        ga.calls[0].second.complete(HandlerResult.Retry(KitFailure(FailureKind.OTHER)))
        oldRun.await()
        val now = store.all().single { it.id == job.id }
        assertEquals(Triple(JobStatus.DONE, "new", null), Triple(now.status, now.result, now.lastError))
    }

    @Test fun v46RemoveWhileTheCallRunsThenTheOldAnswerIsDropped() = runTest {
        val ga = Gate()
        val a = queue("dev-a").also { it.register("summary", ga.handler) }
        val job = a.enqueue("summary", payload = "words", approved = true)
        val run = async { a.runDue(online = true) }
        settle()
        a.remove(job.id)
        ga.calls[0].second.complete(HandlerResult.Done("old"))
        run.await()
        assertNull(store.all().firstOrNull { it.id == job.id }, "a removed job must not come back with the old answer")
    }

    @Test fun v46EditWhileTheCallRunsThenTheOldAnswerIsDroppedAndTheNewWordsRunOnce() = runTest {
        val ga = Gate()
        val a = queue("dev-a").also { it.register("summary", ga.handler) }
        val first = a.enqueue("summary", payload = "old words", target = "doc-1", approved = true)
        val run = async { a.runDue(online = true) }
        settle()
        a.enqueue("summary", payload = "new words", target = "doc-1", approved = true)
        ga.calls[0].second.complete(HandlerResult.Done("answer to old words"))
        run.await()
        assertEquals(JobStatus.WAITING, store.all().single { it.id == first.id }.status)
        val second = async { a.runDue(online = true) }
        settle()
        assertEquals("new words", ga.calls[1].first.payload)
        ga.calls[1].second.complete(HandlerResult.Done("answer to new words"))
        second.await()
        val now = store.all().single { it.id == first.id }
        assertEquals(JobStatus.DONE to "answer to new words", now.status to now.result)
        assertEquals(2, ga.calls.size)
    }

    private suspend fun authRun(kinds: List<FailureKind>, refresh: Boolean): Triple<CloudQueue, CloudJob, MutableList<String>> {
        val models = mutableListOf<String>()
        var refreshed = 0
        val left = kinds.toMutableList()
        val q = queue("dev-a", if (refresh) suspend { refreshed++ } else null)
        q.register("summary") { _, model ->
            models += model
            left.removeFirstOrNull()?.let { HandlerResult.Retry(KitFailure(it, httpStatus = 401)) } ?: HandlerResult.Done("ok")
        }
        val job = q.enqueue("summary", payload = "a", approved = true)
        q.runDue(online = true)
        models += "refreshed=$refreshed"
        return Triple(q, job, models)
    }

    @Test fun v48AppCheckAfterTheOneRefreshEndsBlockedWithNoModelStep() = runTest {
        val (q, job, models) = authRun(listOf(FailureKind.APP_CHECK, FailureKind.APP_CHECK), refresh = true)
        assertEquals(listOf("gemini-a", "gemini-a", "refreshed=1"), models)
        val now = store.all().single { it.id == job.id }
        assertEquals(listOf(JobStatus.BLOCKED, 0, 0), listOf(now.status, now.modelIndex, now.tries))
        assertEquals("app_check", now.lastError)
        assertEquals(1, q.refreshCounts().blocked)
        assertEquals(0, q.refreshCounts().failed)
    }

    @Test fun v48SignInAfterTheOneRefreshEndsBlocked() = runTest {
        val (_, job, _) = authRun(listOf(FailureKind.UNAUTHENTICATED, FailureKind.UNAUTHENTICATED), refresh = true)
        assertEquals(JobStatus.BLOCKED, store.all().single { it.id == job.id }.status)
    }

    @Test fun v48ABlockedJobDoesNotRunByItselfAndTryNowRunsItAgain() = runTest {
        val (q, job, models) = authRun(listOf(FailureKind.APP_CHECK, FailureKind.APP_CHECK), refresh = true)
        clock.advance(86_400_000)
        assertEquals(0, q.runDue(online = true))
        q.runNow(job.id)
        assertEquals(1, q.runDue(online = true))
        assertEquals(JobStatus.DONE, store.all().single { it.id == job.id }.status)
        assertEquals(3, models.count { it.startsWith("gemini") })
    }

    @Test fun v48AnOtherFailureControlIsNotBlocked() = runTest {
        val (_, job, _) = authRun(listOf(FailureKind.OTHER), refresh = true)
        val now = store.all().single { it.id == job.id }
        assertEquals(false, now.status == JobStatus.BLOCKED)
    }
}
