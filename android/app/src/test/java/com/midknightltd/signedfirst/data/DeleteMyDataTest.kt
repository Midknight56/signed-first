package com.midknightltd.signedfirst.data

import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.logic.TestShared
import com.midknightltd.signedfirst.ui.Seed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Delete my data (spec 4.8) deletes the cloud records the way web does (src/app/sync.ts erase): the marker first, every
 * order and job, the price book, cloud jobs and AI runs, the business and clause, a check that only the marker is
 * left, then the sign in, and only then the device copy. Before 18 Nov the phone wrote the marker and deleted the sign
 * in, and every record stayed in the account with no one able to reach it.
 */
class DeleteMyDataTest {
    @BeforeTest fun setUp() = TestShared.install()

    private suspend fun TestScope.synced(): DebugWorld {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val w = DebugWorld(scope, signedIn = true)
        w.core.start()
        Seed.ready(w.core)
        Seed.clause(w.core)
        advanceUntilIdle()
        w.core.syncNow()
        advanceUntilIdle()
        assertTrue(w.account.written.keys.any { "/jobs/" in it && "/orders/" in it }, "the account holds orders before the delete")
        return w
    }

    @Test fun everyCloudRecordGoesAndOnlyTheMarkerStaysThenTheSignInGoes() = runTest {
        val w = synced()
        val before = w.account.log.size
        assertTrue(w.core.deleteMyData())
        assertEquals(setOf("users/uid-test/config/erase"), w.account.written.keys.filter { it.startsWith("users/uid-test/") }.toSet())
        assertTrue(w.account.userDeleted, "the sign in is deleted")
        assertTrue(w.core.workspace.value.jobs.isEmpty(), "the device copy is cleared")
        val steps = w.account.log.drop(before)
        assertEquals("set users/uid-test/config/erase", steps.first().let { "${it.op} ${it.path}" }, "the marker goes first")
        val lastOrder = steps.indexOfLast { "/orders/" in it.path }
        val firstJob = steps.indexOfFirst { it.op == "delete" && Regex("/jobs/[^/]+$").containsMatchIn(it.path) }
        assertTrue(lastOrder in 0 until steps.size && firstJob > steps.indexOfFirst { "/orders/" in it.path }, "a job's orders go before the job")
        assertEquals(listOf("delete users/uid-test/config/business", "delete users/uid-test/config/clause"), steps.takeLast(2).map { "${it.op} ${it.path}" })
    }

    @Test fun aRefusedMarkerKeepsTheSignInAndTheDeviceCopy() = runTest {
        val w = synced()
        w.account.acceptWrites = false
        assertFalse(w.core.deleteMyData())
        assertFalse(w.account.userDeleted, "the sign in stays, so a retry can still reach the records")
        assertTrue(w.core.workspace.value.jobs.isNotEmpty(), "the device copy stays")
    }

    @Test fun aRetryAfterTheMarkerDoesNotWriteItAgain() = runTest {
        val w = synced()
        assertTrue(w.account.markErase("users/uid-test/config/erase"))
        val before = w.account.log.size
        assertTrue(w.core.deleteMyData())
        assertTrue(w.account.log.drop(before).none { it.path.endsWith("/config/erase") }, "the rules create the marker once and never change it")
        assertTrue(w.account.userDeleted)
    }
}
