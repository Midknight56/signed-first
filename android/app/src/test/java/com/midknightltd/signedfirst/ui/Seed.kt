package com.midknightltd.signedfirst.ui

import com.midknightltd.signedfirst.data.BusinessRecord
import com.midknightltd.signedfirst.data.ClauseRecord
import com.midknightltd.signedfirst.data.Core
import com.midknightltd.signedfirst.data.JobRecord
import com.midknightltd.signedfirst.data.OrderRecord
import com.midknightltd.signedfirst.data.SetupForm
import com.midknightltd.signedfirst.data.approveDetails
import com.midknightltd.signedfirst.data.beginSigning
import com.midknightltd.signedfirst.data.completeTour
import com.midknightltd.signedfirst.data.decline
import com.midknightltd.signedfirst.data.loadReadyWorkspace
import com.midknightltd.signedfirst.data.makeDraft
import com.midknightltd.signedfirst.data.makeJob
import com.midknightltd.signedfirst.data.saveClause
import com.midknightltd.signedfirst.data.saveOrder
import com.midknightltd.signedfirst.data.saveSetup
import com.midknightltd.signedfirst.data.sign
import com.midknightltd.signedfirst.data.voidOrder
import com.midknightltd.signedfirst.logic.ClauseCard
import com.midknightltd.signedfirst.logic.Line
import com.midknightltd.signedfirst.logic.Material
import com.midknightltd.signedfirst.logic.Stroke

object Seed {
    val validStrokes = listOf(
        Stroke(listOf(100L, 500L, 0L, 150L, 450L, 20L, 200L, 500L, 40L)),
        Stroke(listOf(220L, 500L, 60L, 300L, 450L, 80L, 380L, 500L, 100L)),
        Stroke(listOf(400L, 500L, 120L, 500L, 450L, 140L, 600L, 500L, 160L)),
    )

    fun business(core: Core) {
        val form = SetupForm(
            businessName = "Apex Renos",
            currency = "CAD",
            tradeRatesCents = mapOf("electrical" to 9500L, "carpentry" to 7500L),
            markupBp = 1500L,
            taxLabel = "HST",
            taxBp = 1300L,
            starter = true,
        )
        core.saveSetup(form)
        core.completeTour()
    }

    fun ready(core: Core) {
        core.loadReadyWorkspace()
        core.completeTour()
    }

    fun job(core: Core): JobRecord {
        return core.workspace.value.jobs.values.firstOrNull() ?: core.makeJob(
            name = "Basement Reno",
            clientName = "Dana Whitfield",
            siteAddress = "14 Birch Lane",
            clientContact = "902 555 0143",
            contractCents = 4850000L,
        )!!
    }

    fun draft(core: Core, job: JobRecord = job(core)): OrderRecord {
        val existing = core.workspace.value.ordersOf(job.id).firstOrNull { it.status == "draft" }
        if (existing != null) return existing
        val d = core.makeDraft(job, "2 pot lights in hall")!!
        val l1 = Line(
            id = "l1",
            work = "Pot light, install in finished ceiling",
            source = "2 pot lights in hall",
            trade = "electrical",
            qtyMilli = 2000L,
            unit = "each",
            credit = false,
            taskItemId = "t-potlight",
            minutes = 90L,
            minutesFrom = "book",
            bundledUnitCents = 1500L,
            materials = listOf(
                Material(
                    name = "Pot light fixture, LED 4 inch",
                    qtyMilli = 2000L,
                    unit = "each",
                    clientSupplies = false,
                    itemId = "m-potlight-fixture",
                    unitPriceCents = 3400L,
                    priceFrom = "book",
                )
            ),
        )
        val updated = d.copy(
            lines = listOf(l1),
            daysAdded = 1L,
            detailsApprovedRevision = d.draftRevision,
        )
        core.saveOrder(updated, bumpRevision = false)
        return core.workspace.value.orders[d.id]!!
    }

    fun blockerDraft(core: Core, job: JobRecord = job(core)): OrderRecord {
        val d = core.makeDraft(job, "New outlet in ceiling")!!
        // Leave lines empty or details unapproved so it has a blocker
        return core.workspace.value.orders[d.id]!!
    }

    fun signed(core: Core, job: JobRecord = job(core)): OrderRecord {
        val existing = core.workspace.value.ordersOf(job.id).firstOrNull { it.status == "signed" }
        if (existing != null) return existing
        val d = draft(core, job)
        core.approveDetails(d)
        val fresh = core.workspace.value.orders[d.id]!!
        val session = core.beginSigning(fresh)!!
        return core.sign(session, "Dana Whitfield", validStrokes)
    }

    fun refused(core: Core, job: JobRecord = job(core)): OrderRecord {
        val existing = core.workspace.value.ordersOf(job.id).firstOrNull { it.status == "refused" || it.status == "declined" }
        if (existing != null) return existing
        val d = core.makeDraft(job, "Additional shelf")!!
        core.decline(d)
        return core.workspace.value.orders[d.id]!!
    }

    fun voided(core: Core, job: JobRecord = job(core)): OrderRecord {
        val existing = core.workspace.value.ordersOf(job.id).firstOrNull { it.status == "void" }
        if (existing != null) return existing
        val s = signed(core, job)
        core.voidOrder(s, "Owner changed their mind")
        return core.workspace.value.orders[s.id]!!
    }

    fun clause(core: Core) {
        val cards = listOf(
            ClauseCard("written_notice", "Notice must be given in writing within 5 days", 5L),
            ClauseCard("payment_schedule", "Payment due within 30 days of completion", 30L),
            ClauseCard("no_verbal", "No verbal agreements are binding", null),
        )
        val record = ClauseRecord(
            text = "Notice must be given in writing within 5 days. Payment due within 30 days of completion. No verbal agreements are binding.",
            cards = cards,
            draftRevision = 1,
            reviewedRevision = 1,
            status = "read",
            source = "ON_DEVICE",
            model = "Gemini Nano",
            readAt = "2026-11-17T12:00:00Z",
            updatedAt = core.now(),
        )
        core.saveClause(record)
    }
}
