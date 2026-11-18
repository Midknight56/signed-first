package com.midknightltd.signedfirst.data

import com.midknightltd.hybridkit.core.FailureKind
import com.midknightltd.hybridkit.core.KitFailure
import com.midknightltd.hybridkit.queue.HandlerResult
import com.midknightltd.hybridkit.queue.JobStatus
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.logic.TestShared
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * V48 (spec 9.8, kit 2b48d07): an App Check or sign in refusal refreshes App Check and the sign in once (the app's
 * refreshAuth), tries once more, and a second refusal leaves the job blocked: no attempt counted, no model step.
 */
class BlockedJobTest {
    @BeforeTest fun setUp() = TestShared.install()

    @Test fun anAppCheckRefusalRefreshesOnceThenTheJobIsBlocked() = runTest {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        var refreshed = 0
        val w = DebugWorld(scope, refreshAuth = { refreshed++ })
        w.core.start()
        kotlin.test.assertTrue(w.core.loadReadyWorkspace())
        assertEquals(com.midknightltd.hybridkit.base.CloudState.ON, w.core.cloudState(), "the cloud is on, so the queue runs")
        var calls = 0
        w.core.queue.register("probe") { _, _ -> calls++; HandlerResult.Retry(KitFailure(FailureKind.APP_CHECK, httpStatus = 401)) }
        val job = w.core.queue.enqueue("probe", payload = "a", approved = true)
        w.core.queue.runDue(online = true)
        assertEquals(1, refreshed, "the app's refresh runs once")
        assertEquals(2, calls, "one try after the refresh")
        val now = w.env.jobStore.all().single { it.id == job.id }
        assertEquals(listOf(JobStatus.BLOCKED, 0, 0), listOf(now.status, now.modelIndex, now.tries))
        scope.cancel()
    }
}
