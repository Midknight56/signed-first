package com.midknightltd.hybridkit.queue

import com.midknightltd.hybridkit.core.TestClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest

/**
 * Spec C 3747: "If the source draft was edited or confirmed since the job began, mark superseded. Offer 'Review
 * returned lines' separately. Never replace manual work." Spec C 4048: superseded jobs are listed apart from waiting.
 */
class QueueSupersededTest {
    private val clock = TestClock(1_763_480_000_000L)
    private val store = MemoryJobStore()
    private val drafts = mutableMapOf("d1" to "v1")

    private fun queue() = CloudQueue(
        store, StepBackoff(), { listOf("gemini-a") }, "dev-a", clock,
        minGapMs = 0, sleeper = { clock.advance(it) }, hasStandingYes = { true },
        sourceVersion = { job -> drafts[job.target] },
    )

    @Test fun aDraftEditedWhileTheCallRanIsSupersededWithItsResultKeptAndNeverApplied() = runTest {
        val q = queue().also { it.register("read", JobHandler { _, _ -> drafts["d1"] = "v2"; HandlerResult.Done("lines") }) }
        val job = q.enqueue("read", payload = "x", target = "d1", sourceVersion = "v1")
        q.runDue(online = true)
        val after = store.all().single { it.id == job.id }
        assertEquals(Triple(JobStatus.SUPERSEDED, "lines", "v1"), Triple(after.status, after.result, after.sourceVersion))
        assertEquals(1, q.counts.value.superseded)
        assertEquals(0, q.counts.value.pending)
        q.runNow(job.id)
        assertEquals(JobStatus.SUPERSEDED, store.all().single { it.id == job.id }.status, "Try now never replaces manual work")
    }

    @Test fun anUnchangedDraftFinishesAndAnOldJobWithNoVersionIsNeverSuperseded() = runTest {
        val q = queue().also { it.register("read", JobHandler { j, _ -> if (j.sourceVersion == null) drafts["d1"] = "v9"; HandlerResult.Done("lines") }) }
        val same = q.enqueue("read", payload = "x", target = "d1", sourceVersion = "v1")
        q.runDue(online = true)
        val old = q.enqueue("read", payload = "y", target = "d2")
        q.runDue(online = true)
        assertEquals(listOf(JobStatus.DONE, JobStatus.DONE), listOf(same.id, old.id).map { id -> store.all().single { it.id == id }.status })
    }

    @Test fun supersedeStopsAWaitingJobForGoodAndANewSendMakesANewJob() = runTest {
        var calls = 0
        val q = queue().also { it.register("read", JobHandler { _, _ -> calls++; HandlerResult.Done("lines") }) }
        val job = q.enqueue("read", payload = "x", target = "d1", sourceVersion = "v1")
        q.supersede(job.id)
        q.runDue(online = true)
        assertEquals(0, calls)
        assertEquals(JobStatus.SUPERSEDED, store.all().single { it.id == job.id }.status)
        val again = q.enqueue("read", payload = "x2", target = "d1", sourceVersion = "v2")
        assertEquals(true, again.id != job.id, "the superseded job stays for review")
    }
}
