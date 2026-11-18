package com.midknightltd.hybridkit.queue

import com.midknightltd.hybridkit.core.TestClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/**
 * Spec C R-15 (16.A11 step 6), as the web queue's isCloudOn: with the cloud off (Device model only, the region, or no
 * fresh config) a waiting job makes no cloud call when signal comes back. It waits, untouched, and runs once the
 * cloud is on again.
 */
class QueueCloudSwitchTest {
    private val clock = TestClock(1_763_500_000_000L)
    private val store = MemoryJobStore()
    private var cloudOn = true
    private val seen = mutableListOf<String?>()

    private fun queue() = CloudQueue(
        store, StepBackoff(), { listOf("gemini-a") }, "phone-1", clock,
        sleeper = { clock.advance(it) }, hasStandingYes = { true }, isCloudOn = { cloudOn },
    ).also { q -> q.register("read") { job, _ -> seen += job.payload; HandlerResult.Done("ok") } }

    @Test fun deviceModelOnlyTurnedOnWithAWaitingJobThenSignalBackMakesNoCloudCall() = runTest {
        val q = queue()
        q.enqueue("read", payload = "a", approved = true)
        cloudOn = false
        assertEquals(0, q.runDue(online = true))
        assertTrue(seen.isEmpty())
        val job = store.all().single()
        assertEquals(JobStatus.WAITING, job.status)
        assertEquals(0, job.tries)
    }

    @Test fun tryNowWithTheCloudOffStillMakesNoCall() = runTest {
        val q = queue()
        val job = q.enqueue("read", payload = "a", approved = true)
        cloudOn = false
        q.runNow(job.id)
        assertEquals(0, q.runDue(online = true))
        assertTrue(seen.isEmpty())
    }

    @Test fun theCloudOnAgainRunsTheJobOnce() = runTest {
        cloudOn = false
        val q = queue()
        q.enqueue("read", payload = "a", approved = true)
        assertEquals(0, q.runDue(online = true))
        cloudOn = true
        assertEquals(1, q.runDue(online = true))
        assertEquals(0, q.runDue(online = true))
        assertEquals(listOf<String?>("a"), seen)
    }
}
