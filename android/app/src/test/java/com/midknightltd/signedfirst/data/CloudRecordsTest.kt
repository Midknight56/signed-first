package com.midknightltd.signedfirst.data

import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.logic.Line
import com.midknightltd.signedfirst.logic.Stroke
import com.midknightltd.signedfirst.logic.TestShared
import kotlinx.coroutines.test.runTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/** Every record a normal flow makes must fit its shared schema, so the account accepts it. */
class CloudRecordsTest {
    @BeforeTest fun setUp() = TestShared.install()

    @Test fun aWholeWorkspaceFitsTheSchemas() = runTest {
        val w = DebugWorld(backgroundScope)
        val core = w.core
        assertTrue(core.loadReadyWorkspace())

        val job = core.workspace.value.jobs.values.first()
        val draft = core.makeDraft(job, "add two pot lights in the hall")!!
        val line = Line(
            id = "l-new",
            work = "Add two pot lights in the hall",
            source = "add two pot lights in the hall",
            trade = "electrical",
            qtyMilli = 2000L,
            unit = "each",
            minutes = 180L,
            minutesFrom = "book",
            bundledUnitCents = 1500L,
        )
        assertTrue(core.saveOrder(draft.copy(lines = listOf(line))))
        core.approveDetails(core.workspace.value.order(draft.id)!!)

        val ready = core.workspace.value.order(draft.id)!!
        val session = core.beginSigning(ready)!!
        val strokes = listOf(
            Stroke(listOf(100L, 500L, 0L, 150L, 450L, 20L, 200L, 500L, 40L)),
            Stroke(listOf(220L, 500L, 60L, 300L, 450L, 80L, 380L, 500L, 100L)),
            Stroke(listOf(400L, 500L, 120L, 500L, 450L, 140L, 600L, 500L, 160L)),
        )
        core.sign(session, "Dana Whitfield", strokes)

        val clause = ClauseRecord(
            schemaVersion = 1,
            text = "Changes must be in writing and signed before work starts.",
            cards = listOf(
                com.midknightltd.signedfirst.logic.ClauseCard(kind = "written_order", quote = "in writing"),
                com.midknightltd.signedfirst.logic.ClauseCard(kind = "signed_before_work", quote = "signed before work starts"),
            ),
            status = "read",
            draftRevision = 1,
            reviewedRevision = 1,
            updatedAt = core.now(),
        )
        core.saveClause(clause)

        val keys = core.workspace.value.unsynced
        val kinds = keys.map { it.substringBefore('/') }.toSet()
        assertTrue("business" in kinds, "has business in $kinds")
        assertTrue("job" in kinds, "has job in $kinds")
        assertTrue("order" in kinds, "has order in $kinds")
        assertTrue("price-item" in kinds, "has price-item in $kinds")
        assertTrue("clause" in kinds, "has clause in $kinds")

        val bad = keys.mapNotNull { k ->
            (core.cloudRecord("uid-test", k) as? Core.CloudRecord.Bad)?.let { "$k ${it.problems}" }
        }
        if (bad.isNotEmpty()) fail(bad.joinToString("\n"))
    }

    @Test fun aRefusedRecordStaysOnTheDeviceAndIsNamed() = runTest {
        val w = DebugWorld(backgroundScope, signedIn = true)
        val core = w.core
        assertTrue(core.loadReadyWorkspace())

        // Save a business record with taxBp = 5000 (schema maximum is 3000)
        val badBusiness = core.workspace.value.business!!.copy(taxBp = 5000L)
        core.save({ it.copy(business = badBusiness) }, "business")

        core.syncNow()
        assertTrue("business" in core.workspace.value.unsynced)
        assertTrue(core.syncProblems.value.containsKey("business"))
        val problems = core.syncProblems.value.getValue("business")
        assertTrue(problems.any { it.contains("maximum") || it.contains("taxBp") }, "problems: $problems")
        assertTrue(w.account.written.keys.any { it.contains("jobs") || it.contains("priceBook") })
    }
}
