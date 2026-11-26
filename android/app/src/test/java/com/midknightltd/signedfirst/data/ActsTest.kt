package com.midknightltd.signedfirst.data

import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.logic.Line
import com.midknightltd.signedfirst.logic.Material
import com.midknightltd.signedfirst.logic.Shared
import com.midknightltd.signedfirst.logic.Stroke
import com.midknightltd.signedfirst.logic.TestShared
import com.midknightltd.signedfirst.ui.S
import kotlinx.coroutines.test.runTest
import java.io.File
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ActsTest {
    @BeforeTest fun setUp() = TestShared.install()

    private val validStrokes = listOf(
        Stroke(listOf(100L, 500L, 0L, 150L, 450L, 20L, 200L, 500L, 40L)),
        Stroke(listOf(220L, 500L, 60L, 300L, 450L, 80L, 380L, 500L, 100L)),
        Stroke(listOf(400L, 500L, 120L, 500L, 450L, 140L, 600L, 500L, 160L)),
    )

    @Test fun createActs() = runTest {
        val core = DebugWorld(backgroundScope).core
        val form = SetupForm(
            businessName = "Apex Renos",
            currency = "USD",
            tradeRatesCents = mapOf("electrical" to 9500L, "carpentry" to 7500L),
            markupBp = 1500L,
            taxLabel = "HST",
            taxBp = 1300L,
            starter = true,
        )
        assertTrue(core.saveSetup(form))
        assertEquals("Apex Renos", core.business?.businessName)
        assertEquals("USD", core.business?.currency)
        assertTrue(core.workspace.value.book.isNotEmpty(), "starter book loaded")

        val job = core.makeJob("Kitchen Reno", "Sarah Connor", "42 Elm St", "555-0199", 5000000L)
        assertNotNull(job)
        assertEquals("Kitchen Reno", job.name)
        assertEquals("USD", job.currency)

        val draft = core.makeDraft(job, "install two dimmer switches")
        assertNotNull(draft)
        assertEquals(1L, draft.number)
        assertEquals("Change order 1", draft.displayLabel)

        val item = PriceBookRecord(
            kind = "task",
            currency = "USD",
            name = "Custom cabinet install",
            trade = "carpentry",
            minutesPerUnit = 120L,
            unitPriceCents = 5000L,
            confirmed = true,
        )
        assertTrue(core.savePriceItem(item))
        assertTrue(core.workspace.value.book.values.any { it.name == "Custom cabinet install" })
    }

    @Test fun editActs() = runTest {
        val core = DebugWorld(backgroundScope).core
        assertTrue(core.loadReadyWorkspace())
        val job = core.workspace.value.jobs.values.first()

        // Edit job
        val editedJob = job.copy(name = "Whitfield basement finished")
        assertTrue(core.saveJob(editedJob))
        assertEquals("Whitfield basement finished", core.workspace.value.job(job.id)?.name)

        // Make and edit draft
        val draft = core.makeDraft(job, "add pot lights")!!
        val line = Line(
            id = "l1",
            work = "Install pot lights",
            source = "add pot lights",
            trade = "electrical",
            qtyMilli = 2000L,
            unit = "each",
            taskItemId = "t-potlight",
            minutes = 180L,
            minutesFrom = "book",
            bundledUnitCents = 1500L,
        )
        val withLine = draft.copy(lines = listOf(line), daysAdded = 2L)
        assertTrue(core.saveOrder(withLine))

        val saved = core.workspace.value.order(draft.id)!!
        assertEquals(2L, saved.daysAdded)
        assertEquals(1, saved.lines.size)
        assertTrue(saved.totals.totalCents > 0L)
        assertTrue(saved.note?.text?.contains("Days added: 2 days.") == true)

        // Edit price item
        val potlight = core.workspace.value.book["t-potlight"]!!
        assertTrue(core.savePriceItem(potlight.copy(unitPriceCents = 2000L)))
        assertEquals(2000L, core.workspace.value.book["t-potlight"]?.unitPriceCents)

        // Review new rates
        core.saveBusiness(core.business!!.copy(tradeRates = mapOf("electrical" to 12000L, "carpentry" to 8000L)))
        assertTrue(core.ratesAreStale(saved))
        core.reviewNewRates(saved)
        assertFalse(core.ratesAreStale(core.workspace.value.order(draft.id)!!))
    }

    @Test fun signAndClaimActs() = runTest {
        val core = DebugWorld(backgroundScope).core
        assertTrue(core.loadReadyWorkspace())
        val job = core.workspace.value.jobs.values.first()
        val existing = core.workspace.value.orders.values.first { it.status == "signed" }
        assertTrue(core.verify(existing))

        val draft = core.makeDraft(job, "add closet shelf")!!
        val line = Line(
            id = "l-shelf",
            work = "Add closet shelf",
            source = "add closet shelf",
            trade = "carpentry",
            qtyMilli = 1000L,
            unit = "each",
            taskItemId = "t-shelf",
            minutes = 40L,
            minutesFrom = "book",
            bundledUnitCents = 600L,
            materials = listOf(Material("brackets", 0L, "each", clientSupplies = true, priceFrom = "client")),
        )
        assertTrue(core.saveOrder(draft.copy(lines = listOf(line))))
        val typed = "  We guarantee the shelf for 2 years.  "
        core.setIntro(draft.id, typed)
        val withClientSupply = core.workspace.value.order(draft.id)!!
        assertEquals(typed, withClientSupply.note?.intro)
        assertTrue(withClientSupply.note!!.text.startsWith("$typed You supply: brackets. We supply: other materials, $6.00."))
        val edited = line.copy(materials = listOf(
            line.materials.single().copy(name = "shelf brackets", qtyMilli = 2000L, clientSupplies = false, unitPriceCents = 200L, priceFrom = "typed"),
            line.materials.single().copy(name = "shelf clips"),
        ))
        assertTrue(core.saveOrder(withClientSupply.copy(lines = listOf(edited))))

        // Blocker before details are approved
        val saved = core.workspace.value.order(draft.id)!!
        assertEquals("block.details", core.signBlocker(saved))
        core.approveDetails(saved)
        val ready = core.workspace.value.order(draft.id)!!
        assertNull(core.signBlocker(ready))

        // Begin signing session
        val session = core.beginSigning(ready)
        assertNotNull(session)
        assertTrue(session.core.noteText.startsWith("$typed You supply: shelf clips. We supply: shelf brackets, $4.00; other materials, $6.00."))

        // Sign
        val signed = core.sign(session, "Dana Whitfield", validStrokes)
        assertEquals("signed", signed.status)
        assertNotNull(signed.signature)
        assertEquals("Dana Whitfield", signed.signature?.signerName)
        assertTrue(core.verify(signed))
        assertEquals(session.core.noteText, signed.note?.text)
        assertEquals(0L, session.core.lines.single().materials.last().qtyMilli)
        assertTrue(ledgerCsvOf(listOf(signed)).contains("Add closet shelf, shelf clips"))
        assertEquals(existing, core.workspace.value.order(existing.id))
        assertTrue(core.verify(core.workspace.value.order(existing.id)!!))

        // Void
        assertTrue(core.voidOrder(signed, "Client changed mind"))
        val voided = core.workspace.value.order(signed.id)!!
        assertEquals("void", voided.status)
        assertEquals("Client changed mind", voided.voidReason)

        // Replace
        val replaced = core.replaceDraft(voided)
        assertNotNull(replaced)
        assertEquals(voided.id, replaced.revisionOf)

        // Decline
        core.decline(replaced)
        val declined = core.workspace.value.order(replaced.id)!!
        assertEquals("declined", declined.status)
        assertNotNull(declined.declinedAtDevice)
    }

    @Test fun deleteDataAct() = runTest {
        val core = DebugWorld(backgroundScope).core
        assertTrue(core.loadReadyWorkspace())
        val job = core.workspace.value.jobs.values.first()

        // Can delete only jobs with draft extras or none
        val draftJob = core.makeJob("Draft Only Job")!!
        core.makeDraft(draftJob, "some work")
        assertTrue(core.canDelete(draftJob))
        core.deleteJob(draftJob)
        assertEquals("deleted", core.workspace.value.job(draftJob.id)?.status)

        // Delete price item
        core.deletePriceItem("t-potlight")
        assertNull(core.workspace.value.book["t-potlight"])

        // Delete my data
        assertTrue(core.deleteMyData())
        assertNull(core.business)
        assertTrue(core.workspace.value.jobs.isEmpty())
        assertTrue(core.workspace.value.book.isEmpty())
    }

    /** A greyed Get it signed points to the place that needs the person, in the same order as its words. */
    @Test fun eachBlockerPointsToItsPlace() = runTest {
        val core = DebugWorld(backgroundScope).core
        assertTrue(core.loadReadyWorkspace())
        val job = core.workspace.value.jobs.values.first()
        val draft = core.makeDraft(job, "x")!!
        assertEquals(SignFix.AddLine, core.signFix(core.workspace.value.order(draft.id)!!))

        val line = Line(id = "l1", work = "Do a thing", source = "", trade = "electrical", qtyMilli = 1000L, unit = "each")
        assertTrue(core.saveOrder(draft.copy(lines = listOf(line))))
        assertEquals(SignFix.OnLine("l1", "hours"), core.signFix(core.workspace.value.order(draft.id)!!))

        val timed = core.workspace.value.order(draft.id)!!
        assertTrue(core.saveOrder(timed.copy(lines = listOf(timed.lines[0].copy(minutes = 60L, minutesFrom = "typed")))))
        val needsDetails = core.workspace.value.order(draft.id)!!
        assertEquals("block.details", core.signBlocker(needsDetails))
        assertEquals(SignFix.Details, core.signFix(needsDetails))

        core.approveDetails(needsDetails)
        assertNull(core.signFix(core.workspace.value.order(draft.id)!!))
    }

    @Test fun noFixedDateUsedWhenImportingAnOrderWithoutDate() = runTest {
        Shared.clear()
        val originalReader = Shared.reader
        val core = DebugWorld(backgroundScope).core
        val rawW1 = File(TestShared.dir, "fixtures/workspace.w1.json").readText()
        val modifiedW1 = rawW1.replace(""""askedOn": "2026-11-12",""", "")
        Shared.reader = { path ->
            if (path == "fixtures/workspace.w1.json") modifiedW1
            else originalReader(path)
        }
        try {
            assertTrue(core.loadReadyWorkspace())
            val order1 = core.workspace.value.orders.values.first { it.number == 1L }
            assertEquals(S("date.notGiven"), order1.askedOn)
            assertFalse(order1.askedOn.contains("2026-11-12"))
        } finally {
            Shared.reader = originalReader
            Shared.clear()
        }
    }
}
