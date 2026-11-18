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
 * Signed orders reach the account the way firestore.rules allow (web sync.ts syncEntry). The rules create a signed
 * order only with signedAtServer == request.time, so the server must stamp it; a signed or void order already up
 * there may change only its reader fields or its void fields. On the emulator the ready workspace's signed order
 * was refused (PERMISSION_DENIED) and Home showed "1 waiting for signal" for good.
 */
class OrderSyncTest {
    @BeforeTest fun setUp() = TestShared.install()

    @Test fun theReadyWorkspacesSignedOrderGoesUpWithAServerStampAndNothingWaits() = runTest {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val w = DebugWorld(scope, signedIn = true)
        w.core.start()
        assertTrue(w.core.loadReadyWorkspace())
        advanceUntilIdle()
        w.core.syncNow()
        advanceUntilIdle()
        val signed = w.account.orderWrites.filter { it.status == "signed" }
        assertEquals(1, signed.size, "the signed order went up once: ${w.account.orderWrites}")
        assertTrue(signed.single().firstSigned, "the server stamps signedAtServer")
        assertSignedCreateRule(signed.single().data)
        assertEquals(0, w.core.workspace.value.unsynced.size, "nothing left waiting: ${w.core.workspace.value.unsynced}")
        scope.cancel()
    }

    @Test fun aSignedThenVoidedOrderGoesUpSignedThenOnlyItsVoidFields() = runTest {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val w = DebugWorld(scope, signedIn = true)
        w.core.start()
        Seed.ready(w.core)
        val s = Seed.signed(w.core)
        w.core.syncNow()
        advanceUntilIdle()
        assertSignedCreateRule(w.account.orderWrites.single { it.path.endsWith("/${s.id}") && it.firstSigned }.data)
        w.account.orderWrites.clear()
        w.core.voidOrder(w.core.workspace.value.orders[s.id]!!, "Owner changed their mind")
        w.core.syncNow()
        advanceUntilIdle()
        val void = w.account.orderWrites.single { it.path.endsWith("/${s.id}") }
        assertEquals(setOf("status", "voidReason", "voidedAtDevice", "replacedBy", "updatedAt"), void.onlyKeys)
        assertTrue(!void.firstSigned)
        scope.cancel()
    }

    @Test fun anOrderSignedAndVoidedOfflineGoesUpInTwoSteps() = runTest {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val w = DebugWorld(scope, signedIn = true)
        w.core.start()
        Seed.ready(w.core)
        val s = Seed.signed(w.core)
        w.core.voidOrder(w.core.workspace.value.orders[s.id]!!, "Owner changed their mind")
        w.core.syncNow()
        advanceUntilIdle()
        val mine = w.account.orderWrites.filter { it.path.endsWith("/${s.id}") }
        assertEquals(listOf("signed", "void"), mine.map { it.status })
        assertTrue(mine[0].firstSigned && mine[0].onlyKeys == null)
        assertSignedCreateRule(mine[0].data)
        assertEquals(setOf("status", "voidReason", "voidedAtDevice", "replacedBy", "updatedAt"), mine[1].onlyKeys)
        scope.cancel()
    }

    /** firestore.rules, orders create with status signed: the approved revision is the draft revision, evidence 2. */
    private fun assertSignedCreateRule(d: kotlinx.serialization.json.JsonObject) {
        fun n(k: String) = (d[k] as? kotlinx.serialization.json.JsonPrimitive)?.content
        assertEquals(n("draftRevision"), n("detailsApprovedRevision"), "a signed order is created only on its approved revision")
        assertEquals("2", n("evidenceVersion"))
        assertTrue(!n("signedCoreJson").isNullOrEmpty())
    }
}
