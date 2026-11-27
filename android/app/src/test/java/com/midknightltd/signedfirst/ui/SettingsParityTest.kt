package com.midknightltd.signedfirst.ui

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.midknightltd.hybridkit.base.SignInState
import com.midknightltd.hybridkit.queue.CloudJob
import com.midknightltd.signedfirst.data.LinkOutcome
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.logic.TestShared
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
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Parity row A16 (spec 3.18 to 3.23), as web has it (web/src/ui/screens/more.tsx): the live model setup, Sign out with
 * the unsynced blocks, What goes up's two tabs with Waiting and Sent, the Ledger's four columns and mode lines, Delete
 * my data's second sheet and its no signal line, and About's list of what the app counts.
 */
@RunWith(RobolectricTestRunner::class)
class SettingsParityTest {
    @get:Rule val rule = createComposeRule()

    @Before fun setUp() = TestShared.install()

    private fun world(online: Boolean = true, start: Boolean = true) =
        DebugWorld(CoroutineScope(SupervisorJob() + Dispatchers.Main), online = online).also {
            Seed.ready(it.core)
            if (start) runBlocking { it.core.start() }
        }

    private fun count(text: String) = rule.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().size

    @Test fun modelsShowsTheLiveSetup() {
        val w = world()
        rule.setContent { SignedApp(w.core, ScreenDest.Models) }
        rule.waitForIdle()
        for (s in listOf(
            "On device model", "Cloud model: gemini-3.5-flash-lite", "Second reader: gemini-4-hydrogen",
            "If the cloud is busy: gemini-4-hydrogen, gemini-3.8-flash", "Cloud in your region: on",
            "On device model type: Stable", "Settings last fetched", "Check now",
        )) assertTrue(count(s) > 0, s)
    }

    @Test fun modelsShowsEachStandingYesWithAnOffSwitch() {
        val w = world()
        w.core.save({ ws -> ws.copy(preferences = ws.preferences!!.copy(adultConfirmed = true)) })
        w.core.giveConsent("scope_draft")
        w.core.giveConsent("clause_cards")
        rule.setContent { SignedApp(w.core, ScreenDest.Models) }
        rule.waitForIdle()
        assertTrue(count("Sent without asking") > 0)
        rule.onNodeWithTag("switch:consent-scope_draft").performScrollTo().performClick()
        rule.waitForIdle()
        assertFalse(w.core.consent("scope_draft"), "the yes is taken back")
        assertTrue(w.core.consent("clause_cards"))
        rule.onNodeWithTag("switch:consent-scope_draft").assertDoesNotExist()
    }

    @Test fun modelsShowsNoStandingListWithNoYes() {
        val w = world()
        rule.setContent { SignedApp(w.core, ScreenDest.Models) }
        rule.waitForIdle()
        assertEquals(0, count("Sent without asking"))
    }

    @Test fun modelsBeforeAnyFetchUseBuiltInSettings() {
        val w = world(online = false, start = false)
        rule.setContent { SignedApp(w.core, ScreenDest.Models) }
        rule.waitForIdle()
        assertTrue(count("Using built in settings") > 0)
        rule.onNodeWithTag("btn:models-check").performScrollTo().performClick()
        rule.waitForIdle()
        assertTrue(count("No signal. Using the last settings.") > 0)
    }

    @Test fun signOutIsBlockedBySignedChangesThatHaveNotSynced() {
        val w = world()
        w.account.linkAnswer = LinkOutcome.LINKED
        runBlocking { w.account.linkGoogle("token") }
        Seed.signed(w.core)
        rule.setContent { SignedApp(w.core, ScreenDest.AccountScreen) }
        rule.waitForIdle()
        rule.onNodeWithTag("btn:account-signOut").performScrollTo().performClick()
        rule.waitForIdle()
        assertTrue(count("1 signed change has not synced.") > 0)
        rule.onNodeWithText("Export saved records").assertExists()
        rule.onNodeWithText("Stay").assertExists()
        rule.onNodeWithTag("btn:signout-remove").performClick()
        rule.onNodeWithText("Remove the local copy and sign out?").assertExists()
        rule.onNodeWithTag("btn:confirm-no").performClick()
        rule.waitForIdle()
        assertTrue(w.account.state.value is SignInState.SignedIn)
    }

    @Test fun whatGoesUpHasTwoTabsWaitingSentAndSync() {
        val w = world(online = false, start = false)
        runBlocking { w.env.jobStore.put(CloudJob(id = "j1", kind = "scope_draft", payload = """{"revision":0,"words":"two pot lights in the hall"}""")) }
        rule.setContent { SignedApp(w.core, ScreenDest.WhatGoesUp) }
        rule.waitForIdle()
        for (s in listOf("Model requests", "Account sync", "Waiting", "two pot lights in the hall", "Waiting for signal", "Waiting. Open the app with signal to continue.", "Sent")) assertTrue(count(s) > 0, s)
        rule.onNodeWithTag("btn:wgu-remove-j1").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(0, runBlocking { w.env.jobStore.all() }.size)
        rule.onNodeWithTag("btn:wgu-tab-sync").performClick()
        rule.waitForIdle()
        assertTrue(count("Signed records with strokes") > 0)
    }

    // V48: a job stopped by App Check or sign in after the one refresh says Blocked, not that it waits for signal.
    @Test fun aBlockedJobSaysBlocked() {
        val w = world(online = false, start = false)
        runBlocking { w.env.jobStore.put(CloudJob(id = "j1", kind = "scope_draft", status = com.midknightltd.hybridkit.queue.JobStatus.BLOCKED, lastError = "app_check", payload = """{"revision":0,"words":"two pot lights in the hall"}""")) }
        rule.setContent { SignedApp(w.core, ScreenDest.WhatGoesUp) }
        rule.waitForIdle()
        assertTrue(count("Blocked") > 0)
        assertEquals(0, count("Waiting for signal"))
    }

    @Test fun ledgerHasFourColumnsModeLinesAndCounts() {
        val w = world()
        rule.setContent { SignedApp(w.core, ScreenDest.LedgerScreen) }
        rule.waitForIdle()
        for (s in listOf(
            "On this device", "In the cloud", "By the app", "Waiting", "Draft: this device first, the cloud if it must.",
            "Left out by checks: 0", "Failed tries: 0", "No model calls yet.",
        )) assertTrue(count(s) > 0, s)
    }

    @Test fun anUnusedFeatureExplainsItsEmptyCallHistory() {
        val w = world()
        rule.setContent { SignedApp(w.core, ScreenDest.LedgerScreen) }
        rule.waitForIdle()
        rule.onNodeWithText("Second reader").performScrollTo().performClick()
        rule.onNodeWithText("No calls for this feature yet.").assertExists()
    }

    @Test fun deleteAsksTwiceAndNeedsSignal() {
        val off = world(online = false, start = false)
        rule.setContent { SignedApp(off.core, ScreenDest.DeleteMyDataScreen) }
        rule.waitForIdle()
        assertTrue(count("Connect to delete your cloud copy.") > 0)
        rule.onNodeWithTag("btn:delete-go").assertIsNotEnabled()
    }

    @Test fun deleteShowsTheSecondSheetAndKeepKeeps() {
        val w = world()
        rule.setContent { SignedApp(w.core, ScreenDest.DeleteMyDataScreen) }
        rule.waitForIdle()
        rule.onNodeWithText("Keep my data").assertExists()
        rule.onNodeWithTag("btn:delete-go").performScrollTo().performClick()
        rule.onNodeWithText("Delete everything now?").assertExists()
        rule.onNodeWithTag("btn:confirm-no").performClick()
        rule.waitForIdle()
        assertNotNull(w.core.workspace.value.business)
    }

    @Test fun aboutListsWhatTheAppCounts() {
        val w = world()
        rule.setContent { SignedApp(w.core, ScreenDest.About) }
        rule.waitForIdle()
        assertTrue(count("What this app counts") > 0)
        assertTrue(count("Events kept on this device:") > 0)
        assertTrue(count("The app counts when you open it") > 0)
        assertEquals(0, count("setup_done"))
    }
}
