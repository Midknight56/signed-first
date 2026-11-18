package com.midknightltd.signedfirst.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.midknightltd.signedfirst.data.savePrefs
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.debug.FakeDeviceControl
import com.midknightltd.signedfirst.logic.TestShared
import com.midknightltd.hybridkit.gate.DeviceStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.shadows.ShadowDialog
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The system Back goes back one screen. A tab other than Home goes to Home. Only Back on Home (or a first run screen)
 * closes the app. Back on an open sheet closes the sheet and leaves the screen behind it as it was.
 */
@RunWith(RobolectricTestRunner::class)
class BackAndSheetTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun setUp() {
        TestShared.install()
        RuntimeEnvironment.setQualifiers("w360dp-h640dp-xxhdpi")
    }

    private fun world(adult: Boolean? = true) = DebugWorld(
        CoroutineScope(SupervisorJob() + Dispatchers.Main),
        FakeDeviceControl(DeviceStatus.UNAVAILABLE),
        config = mutableMapOf("cloud_enabled" to "true"),
        adult = adult,
    ).also { Seed.ready(it.core) }

    private fun systemBack() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }

    @Test fun backOnAnotherTabGoesHomeAndOnlyHomeCloses() {
        val w = world()
        val nav = Navigator(ScreenDest.Home)
        rule.setContent { SignedApp(w.core, nav = nav) }
        rule.waitForIdle()
        for (tab in listOf("book", "ledger", "settings")) {
            rule.onNodeWithTag("tab:$tab").performClick(); rule.waitForIdle()
            systemBack()
            assertFalse(rule.activity.isFinishing, "Back on the $tab tab must not close the app")
            assertEquals(ScreenDest.Home, nav.current, "Back on the $tab tab goes Home")
            assertEquals(Tab.HOME, nav.currentTab, "the Home tab is the chosen one")
        }
        systemBack()
        assertTrue(rule.activity.isFinishing, "Back on Home closes the app, as on any Android app")
    }

    @Test fun backOnAPushedScreenGoesBackOne() {
        val w = world()
        val nav = Navigator(ScreenDest.Home).also { it.switchTab(Tab.BOOK); it.navigate(ScreenDest.RateCard) }
        rule.setContent { SignedApp(w.core, nav = nav) }
        rule.waitForIdle()
        systemBack()
        assertEquals(ScreenDest.PriceBook, nav.current)
        systemBack()
        assertEquals(ScreenDest.Home, nav.current)
        assertFalse(rule.activity.isFinishing)
    }

    @Test fun backOnTheAgeSheetClosesItAndKeepsTheScreen() {
        val w = world(adult = null)
        w.core.savePrefs(w.core.workspace.value.preferences!!.copy(adultConfirmed = null, useCloud = false))
        val nav = Navigator(ScreenDest.Home).also { it.switchTab(Tab.SETTINGS); it.navigate(ScreenDest.Models) }
        rule.setContent { SignedApp(w.core, nav = nav) }
        rule.waitForIdle()
        rule.onNodeWithTag("switch:useCloud").performScrollTo().performClick()
        rule.waitForIdle()
        rule.waitUntil(5_000) { w.core.ageAsk.value != null }
        rule.waitForIdle()
        val dialog = assertNotNull(ShadowDialog.getLatestDialog(), "the age sheet is a dialog window")
        rule.runOnUiThread { dialog.onBackPressed() }
        rule.waitForIdle()
        assertNull(w.core.ageAsk.value, "Back closed the sheet")
        assertEquals(ScreenDest.Models, nav.current, "the screen behind did not move")
        assertFalse(rule.activity.isFinishing)
    }
}
