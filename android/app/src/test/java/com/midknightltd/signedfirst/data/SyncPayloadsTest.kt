package com.midknightltd.signedfirst.data

import com.midknightltd.hybridkit.core.SyncPayloads
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.logic.TestShared
import com.midknightltd.signedfirst.ui.Seed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import java.io.File
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * What the Android sync sends to Firestore, one record of every kind, saved as shared/fixtures/sync-payloads/android.json.
 * web/tests/rules/sync-payloads.rules.test.ts replays it through the emulator with firebase/firestore.rules.
 * After a change to what the sync writes: run this test with UPDATE_SYNC_PAYLOADS=1, then the rules suite, then commit.
 */
class SyncPayloadsTest {
    @BeforeTest fun setUp() = TestShared.install()

    private val kindOf = mapOf("config/business" to "business", "config/clause" to "clause", "config/erase" to "erase", "priceBook" to "price-item")

    private fun kind(path: String): String {
        val rest = path.substringAfter("users/uid-test/")
        kindOf.entries.firstOrNull { rest.startsWith(it.key) }?.let { return it.value }
        return if ("/orders/" in rest) "order" else "job"
    }

    @Test fun theSavedPayloadsAreWhatTheSyncWritesNow() = runTest {
        var n = 0
        Ids.fixed = { "K" + (++n).toString().padStart(19, '0') }
        try { record() } finally { Ids.fixed = null }
    }

    private suspend fun kotlinx.coroutines.test.TestScope.record() {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val w = DebugWorld(scope, signedIn = true)
        w.core.start()
        suspend fun sync() {
            advanceUntilIdle()
            w.core.syncNow()
            advanceUntilIdle()
            assertEquals(emptySet(), w.core.workspace.value.unsynced, "the test account took every write")
        }
        // The ready workspace: business, price book, a job and its orders (one signed: the server stamps signedAtServer).
        Seed.ready(w.core)
        Seed.clause(w.core)
        sync()
        // A signed order already up there, then voided: only its void fields go up, as an update.
        val signed = w.core.workspace.value.orders.values.first { it.status == "signed" }
        assertTrue(w.core.voidOrder(signed, "Owner changed their mind"))
        sync()
        // Delete my data: the erase marker goes up first.
        assertTrue(w.core.deleteMyData())
        advanceUntilIdle()

        val writes = w.account.log.map { SyncPayloads.Write(kind(it.path), it.path, it.op, it.data) }
        assertEquals(setOf("business", "price-item", "job", "order", "clause", "erase"), writes.map { it.kind }.toSet(), "one record of every kind")
        assertTrue(writes.any { it.op == "update" && it.kind == "order" }, "the void goes up as an update")
        assertTrue(writes.any { it.data?.containsKey("signedAtServer") == true }, "a signed order carries the server stamp")

        val text = SyncPayloads.file("signed-first", "android", writes, "uid-test")
        val saved = File(System.getProperty("kit.fixtures") ?: "../../shared/fixtures", "sync-payloads/android.json")
        SyncPayloads.checkSaved(saved, text)?.let { fail(it) }
        scope.cancel()
    }
}
