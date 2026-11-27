package com.midknightltd.signedfirst.data

import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.logic.TestShared
import kotlinx.coroutines.test.runTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A business is set up once (20 Nov: the Highwater preview ran its setup again and made a second list). As web db.ts. */
class SetupOnceTest {
    @BeforeTest fun setUp() = TestShared.install()

    @Test fun readyOrdersHaveNoReaderResult() = runTest {
        val core = DebugWorld(backgroundScope).core
        assertTrue(core.loadReadyWorkspace())
        val orders = core.workspace.value.orders.values
        assertTrue(orders.isNotEmpty())
        assertTrue(orders.all { it.secondReader?.status == "off" })
    }

    @Test fun checkNowReportsAnOnlineFetchFailure() = runTest {
        val core = DebugWorld(backgroundScope, refreshConfig = { false }).core
        assertTrue(core.online)
        assertFalse(core.checkConfigNow())
        assertEquals(null, core.configFetchedAt.value)
    }

    @Test fun theReadyWorkspaceTwiceKeepsOneJob() = runTest {
        val core = DebugWorld(backgroundScope).core
        assertTrue(core.loadReadyWorkspace())
        val jobs = core.workspace.value.jobs.keys
        assertFalse(core.loadReadyWorkspace())
        assertEquals(jobs, core.workspace.value.jobs.keys)
    }

    @Test fun theReadyWorkspaceAfterASetupAddsNothing() = runTest {
        val core = DebugWorld(backgroundScope).core
        assertTrue(core.saveSetup(SetupForm("Apex Renos", "USD", mapOf("carpentry" to 7500L), 0L, "Tax", 0L, starter = false)))
        assertFalse(core.loadReadyWorkspace())
        assertEquals("Apex Renos", core.business?.businessName)
        assertEquals(0, core.workspace.value.jobs.size)
    }
}
