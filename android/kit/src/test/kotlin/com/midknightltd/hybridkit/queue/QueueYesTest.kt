package com.midknightltd.hybridkit.queue

import com.midknightltd.hybridkit.core.TestClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/**
 * A queued cloud job sends only with the yes: the person pressed Send for this job, or a standing yes exists NOW
 * (it may have been withdrawn or deleted since the job was queued).
 */
class QueueYesTest {
    private val clock = TestClock(1_763_400_000_000L)
    private val store = MemoryJobStore()
    private var standing = false
    private val seen = mutableListOf<String?>()

    private fun queue() = CloudQueue(
        store, StepBackoff(), { listOf("gemini-a") }, "phone-1", clock,
        sleeper = { clock.advance(it) }, hasStandingYes = { standing },
    ).also { q -> q.register("summary") { job, _ -> seen += job.payload; HandlerResult.Done("ok") } }

    @Test fun aQueuedJobWithNoYesNeverSendsUntilAStandingYesIsGiven() = runTest {
        val q = queue()
        val job = q.enqueue("summary", payload = "a")
        assertEquals(0, q.runDue(online = true))
        q.runNow(job.id)
        assertEquals(0, q.runDue(online = true))
        assertTrue(seen.isEmpty())
        assertEquals(JobStatus.WAITING, store.all().single().status)
        assertEquals(0, store.all().single().tries)
        standing = true
        assertEquals(1, q.runDue(online = true))
        assertEquals(listOf<String?>("a"), seen)
    }

    @Test fun aStandingYesWithdrawnAfterQueueingStopsTheJob() = runTest {
        standing = true
        val q = queue()
        q.enqueue("summary", payload = "a")
        standing = false
        assertEquals(0, q.runDue(online = true))
        assertTrue(seen.isEmpty())
        assertEquals(JobStatus.WAITING, store.all().single().status)
    }

    @Test fun aJobThePersonApprovedWithSendRunsWithoutAStandingYes() = runTest {
        val q = queue()
        val job = q.enqueue("summary", payload = "a", approved = true)
        assertTrue(job.approved)
        assertEquals(1, q.runDue(online = true))
        assertEquals(listOf<String?>("a"), seen)
    }

    @Test fun aJobWithNoYesDoesNotHoldUpAnApprovedJobBehindIt() = runTest {
        val q = queue()
        q.enqueue("summary", payload = "a")
        clock.advance(1)
        q.enqueue("summary", payload = "b", approved = true)
        assertEquals(1, q.runDue(online = true))
        assertEquals(listOf<String?>("b"), seen)
    }

    @Test fun aNewSendOnTheSameTargetCarriesItsOwnYes() = runTest {
        val q = queue()
        q.enqueue("summary", payload = "a", target = "doc-1", approved = true)
        q.enqueue("summary", payload = "b", target = "doc-1")
        assertEquals(0, q.runDue(online = true))
        assertTrue(seen.isEmpty())
    }
}
