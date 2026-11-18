package com.midknightltd.signedfirst.data

import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.logic.TestShared
import com.midknightltd.signedfirst.ui.Seed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A write the account refused is tried again by itself while the phone is online, after 5 s, 15 s, 60 s and 5 min. It
 * does not wait for an app restart (the emulator run of 18 Nov: 20 first writes refused, nothing sent until restart).
 */
@RunWith(RobolectricTestRunner::class)
class SyncRetryTest {
    @Before fun setUp() { TestShared.install() }

    @Test fun refusedWritesAreTriedAgainWithNoRestart() = runTest {
        val w = DebugWorld(CoroutineScope(coroutineContext + SupervisorJob()), signedIn = true)
        w.core.start()
        w.account.acceptWrites = false
        Seed.ready(w.core)
        runCurrent()
        val refused = w.core.workspace.value.unsynced.size
        assertTrue(refused > 0, "the first writes were refused")

        // The account takes writes again (as after the restart on the emulator); no edit, no restart, no signal change.
        w.account.acceptWrites = true
        advanceTimeBy(5_001)
        runCurrent()
        assertEquals(emptySet(), w.core.workspace.value.unsynced, "the retry 5 s later sent all $refused")
    }

    @Test fun theRetriesStopAfterTheLastWait() = runTest {
        val w = DebugWorld(CoroutineScope(coroutineContext + SupervisorJob()), signedIn = true)
        w.core.start()
        w.account.acceptWrites = false
        Seed.ready(w.core)
        advanceUntilIdle() // ends: the retries are a fixed list, not a loop
        val tries = w.account.refusals
        assertTrue(tries > 0)
        advanceTimeBy(3_600_000)
        assertEquals(tries, w.account.refusals, "no more tries after the last wait")
    }
}
