package com.midknightltd.signedfirst.ui

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.midknightltd.signedfirst.data.jobNowCents
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.logic.TestShared
import com.midknightltd.signedfirst.logic.fmtDaysDelta
import com.midknightltd.signedfirst.logic.recordCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertTrue

/**
 * Spec 3.11 Signed, as web has it (web/src/ui/screens/sign.tsx Signed): the stamp with "2:14 PM, 17 Nov 2026",
 * "+$372.60, +1 day", "Signed by", one save line, "Job now", the record code "3FA9 C21B", primary "Share the PDF" and the
 * text buttons "Back to the job" and "New extra".
 */
@RunWith(RobolectricTestRunner::class)
class SignedTest {
    @get:Rule val rule = createComposeRule()

    @Before fun setUp() = TestShared.install()

    private fun world(online: Boolean = true) =
        DebugWorld(CoroutineScope(SupervisorJob() + Dispatchers.Main), online = online).also { Seed.ready(it.core); runBlocking { it.core.start() } }

    private fun count(text: String) = rule.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().size

    @Test fun saysWhatJustChanged() {
        val w = world()
        val o = Seed.signed(w.core)
        val s = o.signature!!
        val job = w.core.workspace.value.jobs[o.jobId]!!
        rule.setContent { SignedApp(w.core, ScreenDest.Signed(o.id)) }
        rule.waitForIdle()
        val stamp = "${Fmt.timeText(s.signedAtDevice, s.signedZoneOffsetMinutes)}, ${Fmt.dateText(s.signedAtDevice)}"
        assertTrue(count(stamp) > 0, "stamp time: $stamp")
        assertTrue(count("${Fmt.delta(o.totals.totalCents, o.rates.currency)}, ${fmtDaysDelta(o.daysAdded)}") > 0, "total and days")
        assertTrue(count("Signed by Dana Whitfield") > 0)
        assertTrue(count("Record code ${recordCode(s.recordHash)}") > 0, "record code")
        assertTrue(count("Saved on this device. Syncing.") > 0 || count("Saved and synced.") > 0, "the save line")
        if (job.contractCents != null) assertTrue(count("Job now ${Fmt.money(w.core.jobNowCents(w.core.workspace.value.jobs[o.jobId]!!), o.rates.currency)}") > 0)
        assertTrue(count("Back to the job") > 0)
        rule.onNodeWithTag("btn:signed-newExtra").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("field:askInput").assertExists()
    }

    @Test fun offlineSaysSavedOnThisPhone() {
        val w = world(online = false)
        val o = Seed.signed(w.core)
        rule.setContent { SignedApp(w.core, ScreenDest.Signed(o.id)) }
        rule.waitForIdle()
        assertTrue(count("No signal. Saved on this device.") > 0)
    }

    @Test fun aSyncedRecordSaysSo() {
        val w = world()
        val o = Seed.signed(w.core)
        w.core.save({ ws -> ws.copy(journal = ws.journal.mapValues { (_, e) -> e.copy(state = "synced") }) })
        rule.setContent { SignedApp(w.core, ScreenDest.Signed(o.id)) }
        rule.waitForIdle()
        assertTrue(count("Saved and synced.") > 0)
    }
}
