package com.midknightltd.signedfirst.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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
import org.robolectric.RuntimeEnvironment
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Delete my data on the phone (spec 3.22, web more.tsx): a failed delete says "Deletion paused" and the button becomes
 * Retry deletion, nothing is called deleted; a retry that works leaves the screen.
 */
@RunWith(RobolectricTestRunner::class)
class DeleteScreenTest {
    @get:Rule val rule = createComposeRule()

    @Before fun setUp() {
        TestShared.install()
        RuntimeEnvironment.setQualifiers("w360dp-h640dp-xxhdpi")
    }

    @Test fun aFailedDeleteIsPausedAndARetryThatWorksLeaves() {
        val w = DebugWorld(CoroutineScope(SupervisorJob() + Dispatchers.Main), signedIn = true)
        Seed.ready(w.core)
        runBlocking { w.core.start(); w.core.syncNow() }
        var left = 0
        rule.setContent { DeleteMyDataScreen(w.core, onDeleted = { left++ }, onBack = {}) }
        rule.waitForIdle()

        w.account.acceptWrites = false // the account cannot be reached
        rule.onNodeWithTag("btn:delete-go").performScrollTo().performClick()
        rule.onNodeWithTag("btn:confirm-yes").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("delete-paused").assertIsDisplayed()
        rule.onNodeWithText(S("delete.paused")).assertIsDisplayed()
        rule.onNodeWithText(S("delete.retry")).assertIsDisplayed()
        assertEquals(0, left, "a failed delete is not called deleted")
        assertFalse(w.account.userDeleted)
        assertTrue(w.core.workspace.value.jobs.isNotEmpty(), "the device copy stays")

        w.account.acceptWrites = true
        rule.onNodeWithText(S("delete.retry")).performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(1, left, "the retry finished and left the screen")
        assertTrue(w.account.userDeleted)
    }
}
