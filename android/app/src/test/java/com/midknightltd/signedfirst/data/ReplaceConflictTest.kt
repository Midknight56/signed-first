package com.midknightltd.signedfirst.data

import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.logic.TestShared
import com.midknightltd.signedfirst.ui.Seed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * V59 (spec 6.8 step 9, 9.8): two replacements of one signed order. The first wins and voids the old one; the second
 * is kept on the device as a conflict, never counted in the job and never sent (web db.ts sign, sync.ts flushJournal).
 */
class ReplaceConflictTest {
    @BeforeTest fun setUp() = TestShared.install()

    private fun signIt(core: Core, o: OrderRecord): OrderRecord {
        core.approveDetails(core.workspace.value.orders[o.id]!!)
        val session = core.beginSigning(core.workspace.value.orders[o.id]!!)!!
        return core.sign(session, "Dana Whitfield", Seed.validStrokes)
    }

    @Test fun twoReplacementsOfOneOrderTheFirstWinsTheSecondIsAConflictAndCountsNothing() = runTest {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val w = DebugWorld(scope, signedIn = true)
        w.core.start()
        Seed.ready(w.core)
        val a = Seed.signed(w.core)
        val job = w.core.workspace.value.jobs[a.jobId]!!
        val before = w.core.rollup(job)
        val b = w.core.replaceDraft(a)!!
        val c = w.core.replaceDraft(a)!!
        signIt(w.core, b)
        signIt(w.core, c)

        val ws = w.core.workspace.value
        assertEquals("void", ws.orders[a.id]!!.status)
        assertEquals(b.displayLabel, ws.orders[a.id]!!.replacedBy)
        assertEquals("signed", ws.orders[c.id]!!.status, "the second copy is kept on the device")
        assertEquals("conflict", ws.journal.values.single { it.target.endsWith("/${c.id}") }.state)
        assertTrue(w.core.verify(ws.orders[c.id]!!), "the kept copy still verifies")
        val saved = ws.jobs[job.id]!!.rollup!!
        assertEquals(before.signedCount, saved.signedCount, "the job counts one replacement")
        assertEquals(before.signedTotalCents, saved.signedTotalCents)
        assertEquals(before.signedCount, w.core.rollup(ws.jobs[job.id]!!).signedCount, "a later recount agrees")

        w.core.syncNow()
        advanceUntilIdle()
        assertTrue(w.account.orderWrites.any { it.path.endsWith("/${b.id}") }, "the winner goes up")
        assertTrue(w.account.orderWrites.none { it.path.endsWith("/${c.id}") }, "the conflict copy is not sent")
        assertEquals("conflict", w.core.workspace.value.journal.values.single { it.target.endsWith("/${c.id}") }.state)
        scope.cancel()
    }
}
