package com.midknightltd.signedfirst.ui

import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.midknightltd.signedfirst.data.makeJob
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

// A font size change recreates the activity. The person stays on the screen they were on (the emulator walk found the app
// sending them back to Home from a job screen). The saved state is rebuilt the way Android rebuilds it.
@RunWith(RobolectricTestRunner::class)
class NavRestoreTest {
    @get:Rule val rule = createComposeRule()

    @Before fun setUp() = TestShared.install()

    @Test fun aJobScreenSurvivesARecreation() {
        val w = DebugWorld(CoroutineScope(SupervisorJob() + Dispatchers.Main)).also { Seed.ready(it.core); runBlocking { it.core.start() } }
        Seed.signed(w.core)
        val other = w.core.makeJob(name = "Kitchen", clientName = "", siteAddress = "", clientContact = "", contractCents = null)!!
        val restorer = StateRestorationTester(rule)
        restorer.setContent { SignedApp(w.core, ScreenDest.Home) }
        rule.waitForIdle()
        rule.onNodeWithTag("btn:home-newExtra").performClick()
        rule.onNodeWithTag("btn:pick-${other.id}").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("field:askInput").assertExists()
        restorer.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        rule.onNodeWithTag("field:askInput").assertExists()
    }
}
