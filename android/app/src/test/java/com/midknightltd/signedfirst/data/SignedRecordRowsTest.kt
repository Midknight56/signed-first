package com.midknightltd.signedfirst.data

import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.logic.Line
import com.midknightltd.signedfirst.logic.Stroke
import com.midknightltd.signedfirst.logic.TestShared
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Spec 9.8 rows about a signed record on Android (web: tests/unit/db.test.ts). */
class SignedRecordRowsTest {
    @BeforeTest fun setUp() = TestShared.install()

    private val strokes = listOf(
        Stroke(listOf(100L, 500L, 0L, 150L, 450L, 20L, 200L, 500L, 40L)),
        Stroke(listOf(220L, 500L, 60L, 300L, 450L, 80L, 380L, 500L, 100L)),
        Stroke(listOf(400L, 500L, 120L, 500L, 450L, 140L, 600L, 500L, 160L)),
    )

    private suspend fun signedOrder(core: Core): OrderRecord {
        assertTrue(core.loadReadyWorkspace())
        val job = core.workspace.value.jobs.values.first()
        val draft = core.makeDraft(job, "add closet shelf")!!
        val line = Line(
            id = "l-shelf", work = "Add closet shelf", source = "add closet shelf", trade = "carpentry", qtyMilli = 1000L,
            unit = "each", taskItemId = "t-shelf", minutes = 40L, minutesFrom = "book", bundledUnitCents = 600L,
        )
        assertTrue(core.saveOrder(draft.copy(lines = listOf(line))))
        core.approveDetails(core.workspace.value.order(draft.id)!!)
        val session = assertNotNull(core.beginSigning(core.workspace.value.order(draft.id)!!))
        return core.sign(session, "Dana Whitfield", strokes)
    }

    // V31 (line 3292): renaming the job, the business or the address after signing leaves the PDF text and the hash.
    @Test fun v31RenamingTheJobBusinessOrAddressAfterSigningLeavesThePdfTextAndTheHash() = runTest {
        val core = DebugWorld(backgroundScope).core
        val signed = signedOrder(core)
        val pdfBefore = assertNotNull(core.pdfSource(signed))
        val hashBefore = signed.signature!!.recordHash
        val coreBefore = signed.signedCoreJson

        val job = core.workspace.value.jobs[signed.jobId]!!
        assertTrue(core.saveJob(job.copy(name = "Renamed job", siteAddress = "1 New Street")))
        assertTrue(core.saveBusiness(core.business!!.copy(businessName = "Renamed Business Ltd")))

        val after = core.workspace.value.order(signed.id)!!
        assertEquals("Renamed job", core.workspace.value.jobs[signed.jobId]!!.name, "the rename took")
        val pdfAfter = assertNotNull(core.pdfSource(after))
        assertEquals(pdfBefore, pdfAfter, "the signed PDF's words are the ones signed")
        assertTrue(pdfAfter.core.jobName != "Renamed job" && pdfAfter.core.businessName != "Renamed Business Ltd")
        assertEquals(hashBefore, after.signature!!.recordHash)
        assertEquals(coreBefore, after.signedCoreJson)
        assertTrue(core.verify(after), "the record still verifies")
    }

    // V29 (line 3290): signed with no signal, the app closed and opened again: the signed record and its PDF are there,
    // and the journal still holds the sign entry to send.
    @Test fun v29SignedOfflineThenReopenedTheSignedRecordAndPdfAreThere() = runTest {
        val first = DebugWorld(backgroundScope, online = false)
        val signed = signedOrder(first.core)
        assertEquals("signed", signed.status)
        advanceUntilIdle()

        val again = DebugWorld(backgroundScope, online = false, store = first.store)
        again.core.start()
        advanceUntilIdle()
        val back = assertNotNull(again.core.workspace.value.order(signed.id), "the signed order is there after reopening")
        assertEquals("signed", back.status)
        assertEquals(signed.signature!!.recordHash, back.signature!!.recordHash)
        assertTrue(again.core.verify(back))
        assertEquals(first.core.pdfSource(signed), again.core.pdfSource(back), "the same PDF")
        val entry = again.core.workspace.value.journal.values.filter { it.kind == "sign" && it.target.endsWith("/${signed.id}") }
        assertEquals(1, entry.size, "one sign entry kept")
        assertTrue(entry.single().state != "synced" && entry.single().state != "conflict", "not sent yet: ${entry.single().state}")
    }
}
