package com.midknightltd.signedfirst.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import com.midknightltd.hybridkit.fake.FakeAnswer
import com.midknightltd.hybridkit.fake.FakeWorld
import com.midknightltd.hybridkit.gate.DeviceStatus
import com.midknightltd.signedfirst.data.Features
import com.midknightltd.signedfirst.data.runJobSummary
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.debug.FakeDeviceControl
import com.midknightltd.signedfirst.logic.CODE_SUMMARY_INTRO
import com.midknightltd.signedfirst.logic.TestShared
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class DeviceReadTimeoutWordsTest {
    @get:Rule val rule = createComposeRule()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val words = "This device could not read it. Try again or type it."

    @Before fun setUp() = TestShared.install()
    @After fun tearDown() = scope.cancel()

    private fun world(answer: FakeAnswer) = DebugWorld(
        scope,
        device = FakeDeviceControl(DeviceStatus.AVAILABLE),
        world = FakeWorld(deviceAvailable = true, online = false),
        answers = listOf(answer),
        online = false,
    ).also {
        Seed.ready(it.core)
        runBlocking { it.core.start(); it.core.gate.refresh() }
    }

    @Test fun clientIntroShowsDeviceTimeoutAndCanBeTyped() {
        val w = world(FakeAnswer(feature = Features.CLIENT_SUMMARY, error = "timeout", onSide = "ON_DEVICE"))
        val order = Seed.draft(w.core)
        rule.setContent { SignedApp(w.core, ScreenDest.PriceCard(order.id)) }
        rule.onNodeWithTag("btn:card-writeAgain").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals("APP", w.core.workspace.value.orders.getValue(order.id).note?.introSource)
        rule.onNodeWithText(words).assertExists()
        rule.onNodeWithTag("btn:card-editIntro").performScrollTo().performClick()
        rule.onNodeWithTag("field:intro").performScrollTo().performTextReplacement("We will fit the lights.")
        rule.onNodeWithTag("btn:intro-save").performScrollTo().performClick()
        assertEquals("TYPED", w.core.workspace.value.orders.getValue(order.id).note?.introSource)
        assertEquals("We will fit the lights.", w.core.workspace.value.orders.getValue(order.id).note?.intro)
        rule.onNodeWithText(words).assertDoesNotExist()
    }

    @Test fun jobSummaryShowsDeviceTimeoutAndCanBeTyped() {
        val w = world(FakeAnswer(feature = Features.JOB_SUMMARY, error = "timeout", onSide = "ON_DEVICE"))
        val job = Seed.job(w.core)
        Seed.signed(w.core, job)
        rule.setContent { SignedApp(w.core, ScreenDest.JobLedger(job.id)) }
        rule.onNodeWithTag("btn:job-summary").performScrollTo().performClick()
        rule.waitForIdle()
        val summary = assertNotNull(w.core.workspace.value.jobs.getValue(job.id).summary)
        assertEquals("APP", summary.source)
        rule.onNodeWithText(words).assertExists()
        rule.onNodeWithText("The draft did not work.").assertDoesNotExist()
        rule.onNodeWithTag("btn:job-summary-type").performScrollTo().performClick()
        rule.onNodeWithTag("field:job-summary").performScrollTo().performTextReplacement("The hallway lighting work is complete.")
        rule.onNodeWithTag("btn:job-summary-save").performScrollTo().performClick()
        val typed = assertNotNull(w.core.workspace.value.jobs.getValue(job.id).summary)
        assertEquals("The hallway lighting work is complete." + summary.text.removePrefix(CODE_SUMMARY_INTRO), typed.text)
        assertEquals("APP", typed.source)
        rule.onNodeWithText(words).assertDoesNotExist()
    }

    @Test fun unsafeJobIntroUsesTheAppIntroAndSource() {
        val fixture = TestShared.fixture("scope-clause-intro-phone-sweep.json")
        val row = TestShared.cases(fixture, "summary").first { it.getValue("id").jsonPrimitive.content == "job_summary-08" }
        val w = world(FakeAnswer(feature = Features.JOB_SUMMARY, text = row.getValue("raw").jsonPrimitive.content, onSide = "ON_DEVICE"))
        val job = Seed.job(w.core)
        Seed.signed(w.core, job)

        assertNull(runBlocking { w.core.runJobSummary(job.id) })
        val summary = assertNotNull(w.core.workspace.value.jobs.getValue(job.id).summary)
        assertTrue(summary.text.startsWith(CODE_SUMMARY_INTRO))
        assertEquals("APP", summary.source)
        assertNull(summary.model)
    }
}
