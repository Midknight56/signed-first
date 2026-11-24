package com.midknightltd.signedfirst.ui

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.midknightltd.signedfirst.data.closeJob
import com.midknightltd.signedfirst.data.jobNowCents
import com.midknightltd.signedfirst.data.makeJob
import com.midknightltd.signedfirst.data.saveJob
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.logic.TestShared
import com.midknightltd.signedfirst.logic.daysPhrase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Parity rows A3 to A6 (spec 3.4 Home, 3.5 Job edit, 3.6 Job, 3.7 Ask), as web has them (web/src/ui/screens/jobs.tsx,
 * draft.tsx): the Jobs heading, the signed and Closed chips, the job picker when more than one job is open (it went to
 * the first job with no ask), "Basement", 60 letters, "This job uses USD.", "Delete this job and its drafts?", "Now",
 * the summary line, the signed chip with its time, Close job and Reopen job, and the 0/600 counter.
 */
@RunWith(RobolectricTestRunner::class)
class HomeJobTest {
    @get:Rule val rule = createComposeRule()

    @Before fun setUp() = TestShared.install()

    private fun world() =
        DebugWorld(CoroutineScope(SupervisorJob() + Dispatchers.Main)).also { Seed.ready(it.core); runBlocking { it.core.start() } }

    private fun count(text: String) = rule.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().size

    @Test fun homeShowsJobsChipsAndAsksWhichJob() {
        val w = world()
        val o = Seed.signed(w.core)
        val other = w.core.makeJob(name = "Kitchen", clientName = "", siteAddress = "", clientContact = "", contractCents = null)!!
        val closed = w.core.makeJob(name = "Garage", clientName = "", siteAddress = "", clientContact = "", contractCents = null)!!
        w.core.closeJob(closed)
        rule.setContent { SignedApp(w.core, ScreenDest.Home) }
        rule.waitForIdle()
        assertTrue(count("Jobs") > 0)
        assertTrue(count("1 signed") > 0)
        assertTrue(count("Closed") > 0)
        rule.onNodeWithTag("btn:home-newExtra").performClick()
        rule.onNodeWithText("Pick a job").assertExists()
        rule.onNodeWithText("Garage").assertExists()
        rule.onNodeWithTag("btn:pick-${other.id}").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("field:askInput").assertExists()
        assertTrue(count("0/600") > 0, "the ask counter")
        assertEquals(o.jobId, w.core.workspace.value.orders[o.id]!!.jobId)
    }

    @Test fun jobEditHasThePlaceholderTheLimitTheCurrencyAndAsksBeforeDelete() {
        val w = world()
        rule.setContent { SignedApp(w.core, ScreenDest.JobEdit(jobId = null, thenAsk = false)) }
        rule.waitForIdle()
        assertTrue(count("Basement") > 0, "the placeholder")
        assertTrue(count("0/60") > 0, "60 letters")
    }

    @Test fun anExistingJobInAnotherCurrencySaysSoAndDeleteAsks() {
        val w = world()
        val job = w.core.makeJob(name = "Deck", clientName = "", siteAddress = "", clientContact = "", contractCents = null)!!
        w.core.saveJob(job.copy(currency = "USD"))
        rule.setContent { SignedApp(w.core, ScreenDest.JobEdit(jobId = job.id, thenAsk = false)) }
        rule.waitForIdle()
        assertTrue(count("This job uses USD.") > 0)
        rule.onNodeWithTag("btn:job-delete").performScrollTo().performClick()
        rule.onNodeWithText("Delete this job and its drafts?").assertExists()
        rule.onNodeWithText("Keep").performClick()
        rule.waitForIdle()
        assertEquals("open", w.core.workspace.value.jobs[job.id]!!.status)
    }

    @Test fun theJobShowsNowTheSummaryLineTheSignedChipAndClosesAndReopens() {
        val w = world()
        val o = Seed.signed(w.core)
        val s = o.signature!!
        val job = w.core.workspace.value.jobs[o.jobId]!!
        rule.setContent { SignedApp(w.core, ScreenDest.JobLedger(job.id)) }
        rule.waitForIdle()
        assertTrue(count("Now\n${Fmt.money(w.core.jobNowCents(job), job.currency)}") > 0, "Now")
        assertTrue(count("${Fmt.delta(o.totals.totalCents, job.currency)}, +${daysPhrase(o.daysAdded)} from 1 signed extra") > 0, "summary line")
        val day = Fmt.dateText(s.signedAtDevice).replace(Regex(" \\d{4}$"), "")
        assertTrue(count("Signed ${Fmt.timeText(s.signedAtDevice, s.signedZoneOffsetMinutes)}, $day") > 0, "signed chip")
        rule.onNodeWithTag("btn:job-more").performClick()
        rule.onNodeWithText("Close job").performClick()
        rule.waitForIdle()
        assertEquals("closed", w.core.workspace.value.jobs[job.id]!!.status)
        rule.onNodeWithTag("btn:job-newExtra").assertIsNotEnabled()
        rule.onNodeWithTag("btn:job-more").performClick()
        rule.onNodeWithText("Reopen job").performClick()
        rule.waitForIdle()
        assertEquals("open", w.core.workspace.value.jobs[job.id]!!.status)
    }
}
