package com.midknightltd.signedfirst.ui

import com.midknightltd.signedfirst.data.waitingCount
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.logic.TestShared
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Spec B top bar (lead 18 Nov): with signal, records the account has not taken yet are "not saved to your account yet";
 * "waiting for signal" is only for no signal (it said "waiting for signal" while online after refused writes).
 */
@RunWith(RobolectricTestRunner::class)
class SyncChipWordsTest {
    @Before fun setUp() { TestShared.install() }

    @Test fun onlineWithRefusedWritesSaysNotSavedYet() = runTest {
        val w = DebugWorld(CoroutineScope(coroutineContext + SupervisorJob()), online = true, signedIn = true)
        w.core.start()
        w.account.acceptWrites = false
        Seed.ready(w.core)
        runCurrent()
        val n = w.core.waitingCount
        assertTrue(n > 0)
        assertEquals("$n not saved to your account yet", w.core.syncWords())
    }

    @Test fun offlineWithRecordsWaitingSaysWaitingForSignal() = runTest {
        val w = DebugWorld(CoroutineScope(coroutineContext + SupervisorJob()), online = false, signedIn = true)
        w.core.start()
        Seed.ready(w.core)
        runCurrent()
        val n = w.core.waitingCount
        assertTrue(n > 0)
        assertEquals("$n waiting for signal", w.core.syncWords())
    }

    @Test fun nothingWaitingSaysSavedOrNoSignal() = runTest {
        val on = DebugWorld(CoroutineScope(coroutineContext + SupervisorJob()), online = true, signedIn = true)
        assertEquals(0, on.core.waitingCount)
        assertEquals("Saved", on.core.syncWords())
        val off = DebugWorld(CoroutineScope(coroutineContext + SupervisorJob()), online = false, signedIn = true)
        assertEquals("No signal", off.core.syncWords())
    }
}
