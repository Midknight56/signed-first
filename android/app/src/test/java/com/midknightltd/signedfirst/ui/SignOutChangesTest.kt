package com.midknightltd.signedfirst.ui

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.midknightltd.hybridkit.base.SignInState
import com.midknightltd.signedfirst.data.LinkOutcome
import com.midknightltd.signedfirst.data.unsyncedSigned
import com.midknightltd.signedfirst.data.waitingCount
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
import kotlin.test.assertTrue

/**
 * SF-PARITY W4 (spec 3.19 Sign out), as web more.tsx: with no signed record waiting but drafts not synced, Sign out
 * asks "N changes have not synced. Sign out anyway?" (account.unsynced). Stay keeps the account; Sign out signs out.
 */
@RunWith(RobolectricTestRunner::class)
class SignOutChangesTest {
    @get:Rule val rule = createComposeRule()

    @Before fun setUp() = TestShared.install()

    private fun count(text: String) = rule.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().size

    @Test fun unsyncedDraftsAskSignOutAnywayAndStayKeepsTheAccount() {
        val w = DebugWorld(CoroutineScope(SupervisorJob() + Dispatchers.Main), online = true, signedIn = true)
        Seed.ready(w.core)
        runBlocking { w.core.start() }
        w.account.linkAnswer = LinkOutcome.LINKED
        runBlocking { w.account.linkGoogle("token"); w.core.syncNow() }
        w.signal.set(false)
        Seed.draft(w.core)
        rule.setContent { SignedApp(w.core, ScreenDest.AccountScreen) }
        rule.waitForIdle()
        assertEquals(0, w.core.unsyncedSigned, "no signed record waits")
        val n = w.core.waitingCount
        assertEquals(0, w.core.queue.counts.value.pending, "no cloud job is queued: only drafts written with no signal wait")
        assertTrue(n > 0, "a draft waits")
        val words = if (n == 1) "1 change has not synced. Sign out anyway?" else "$n changes have not synced. Sign out anyway?"

        rule.onNodeWithTag("btn:account-signOut").performScrollTo().performClick()
        rule.waitForIdle()
        assertTrue(count(words) > 0, "the sheet says: $words")
        rule.onNodeWithTag("btn:confirm-no").performClick()
        rule.waitForIdle()
        assertEquals(0, count(words), "Stay closes the sheet")
        assertTrue(w.account.state.value is SignInState.SignedIn, "Stay keeps the account")

        rule.onNodeWithTag("btn:account-signOut").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("btn:confirm-yes").performClick()
        rule.waitForIdle()
        assertTrue(w.account.state.value !is SignInState.SignedIn, "Sign out anyway signs out: ${w.account.state.value}")
    }
}
