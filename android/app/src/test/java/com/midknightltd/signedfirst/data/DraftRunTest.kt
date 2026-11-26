package com.midknightltd.signedfirst.data

import com.midknightltd.hybridkit.fake.FakeAnswer
import com.midknightltd.hybridkit.fake.FakeWorld
import com.midknightltd.hybridkit.gate.DeviceStatus
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.debug.FakeDeviceControl
import com.midknightltd.signedfirst.logic.Line
import com.midknightltd.signedfirst.logic.TestShared
import com.midknightltd.signedfirst.logic.fmtQty
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A cloud answer that fails the check is an error state, never "nothing found" or zero lines. */
class DraftRunTest {
    @BeforeTest fun setUp() = TestShared.install()

    private suspend fun TestScope.draftWith(answer: FakeAnswer, ask: String = "add two pot lights in the hall"): Pair<Core, String> {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val w = DebugWorld(scope, answers = listOf(answer))
        w.core.start()
        // These tests are about the draft states, not the consent step (ConsentTest): the cloud has a standing yes.
        listOf(Features.SCOPE_DRAFT, Features.SECOND_READER, Features.CLAUSE_CARDS, Features.JOB_SUMMARY).forEach { f -> w.core.giveConsent(f) }
        assertTrue(w.core.loadReadyWorkspace())
        val job = w.core.workspace.value.jobs.values.first()
        val order = w.core.makeDraft(job, ask)!!
        w.core.draftExtra(order.id)
        advanceUntilIdle()
        scope.cancel()
        return w.core to order.id
    }

    @Test fun anAnswerThatFailsTheCheckShowsTheErrorState() = runTest {
        val (core, id) = draftWith(FakeAnswer(feature = Features.SCOPE_DRAFT, side = "IN_CLOUD", text = "this is not the answer shape"))
        assertEquals(DraftRun.Phase.Failed, core.draftRuns.value[id]?.phase)
        assertTrue(core.workspace.value.orders[id]!!.lines.isEmpty())
    }

    @Test fun aCloudErrorShowsTheErrorState() = runTest {
        val (core, id) = draftWith(FakeAnswer(feature = Features.SCOPE_DRAFT, side = "IN_CLOUD", error = "forbidden", http = 403))
        assertEquals(DraftRun.Phase.Failed, core.draftRuns.value[id]?.phase)
    }

    @Test fun aWrongOutletCountStaysBlankUntilEntered() = runTest {
        val rows = TestShared.cases(TestShared.fixture("client-scope-phone-replies.json"), "scope")
        val row = rows.first { it.getValue("id").jsonPrimitive.content == "scope_draft-01" }
        val reply = FakeAnswer(Features.SCOPE_DRAFT, side = "IN_CLOUD", text = row.getValue("raw").jsonPrimitive.content)
        val (core, id) = draftWith(reply, row.getValue("input").jsonPrimitive.content)
        val order = core.workspace.value.orders.getValue(id)
        assertEquals(listOf(0L, 1000L), order.lines.map { it.qtyMilli })
        val outlets = order.lines.first()
        assertEquals("", fmtQty(outlets.qtyMilli, outlets.unit))
        assertEquals("qty", outlets.needs.first())
        assertEquals("block.qty", core.signBlocker(order))
        assertFalse(order.totals.complete)
        assertTrue(core.saveOrder(order.copy(lines = listOf(outlets.copy(qtyMilli = 2000L)) + order.lines.drop(1))))
        val entered = core.workspace.value.orders.getValue(id).lines.first()
        assertEquals(2000L, entered.qtyMilli)
        assertEquals(listOf("hours"), entered.needs)
    }

    @Test fun theOnlyRefusedScopeLineIsNamed() = runTest {
        val ask = "Remove old fan, not the vent"
        val raw = """{"lines":[{"work":"Remove old fan and vent","source":"$ask","trade":"hvac","qty":1,"unit":"each","credit":false,"materials":[]}]}"""
        val (core, id) = draftWith(FakeAnswer(Features.SCOPE_DRAFT, side = "IN_CLOUD", text = raw), ask)
        assertTrue(core.draftRuns.value[id]?.phase is DraftRun.Phase.NothingFound)
        assertEquals(listOf("Remove old fan and vent"), core.workspace.value.orders.getValue(id).droppedLines)
    }

    @Test fun theSavedSummaryUsesTheCheckedPhoneReplyOrTheBuiltInText() = runTest {
        val rows = TestShared.cases(TestShared.fixture("client-scope-phone-replies.json"), "note")
        for (row in rows) {
            val id = row.getValue("id").jsonPrimitive.content
            val reply = FakeAnswer(Features.CLIENT_SUMMARY, side = "ON_DEVICE", text = row.getValue("raw").jsonPrimitive.content)
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            try {
                val w = DebugWorld(scope, device = FakeDeviceControl(status = DeviceStatus.AVAILABLE),
                    world = FakeWorld(deviceAvailable = true, online = false), answers = listOf(reply), online = false)
                w.core.start()
                w.core.gate.refresh()
                assertTrue(w.core.loadReadyWorkspace())
                val order = w.core.makeDraft(w.core.workspace.value.jobs.values.first(), "")!!
                val lines = row.getValue("works").jsonArray.mapIndexed { index, work ->
                    Line(id = "l${index + 1}", work = work.jsonPrimitive.content, trade = "carpentry", qtyMilli = 1000L, unit = "each")
                }
                assertTrue(w.core.saveOrder(order.copy(lines = lines)))
                w.core.draftNoteIntro(order.id)
                advanceUntilIdle()
                val note = w.core.workspace.value.orders.getValue(order.id).note!!
                val expected = row.getValue("check").jsonPrimitive.contentOrNull
                assertEquals(expected ?: "The work below is the agreed change.", note.intro, id)
                assertEquals(if (expected == null) "APP" else "ON_DEVICE", note.introSource, id)
            } finally {
                scope.cancel()
            }
        }
    }
}
