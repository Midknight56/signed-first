package com.midknightltd.signedfirst.ui

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.midknightltd.hybridkit.gate.GateState
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.debug.FakeDeviceControl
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
import kotlin.test.assertTrue

/**
 * The setup model screen with no model: "Try again" checks again and then says so under the button, and TalkBack
 * reads it out (a polite live region). Before, the press showed nothing.
 */
@RunWith(RobolectricTestRunner::class)
class ModelTryAgainTest {
    @get:Rule val rule = createComposeRule()

    @Before fun setUp() {
        TestShared.install()
        RuntimeEnvironment.setQualifiers("w360dp-h640dp-xxhdpi")
    }

    @Test fun tryAgainWithNoModelSaysItIsStillMissingReadOutToScreenReaders() {
        val w = DebugWorld(scope = CoroutineScope(SupervisorJob() + Dispatchers.Main), device = FakeDeviceControl())
            .also { runBlocking { it.core.start(); it.core.gate.refresh() } }
        assertTrue(w.core.gate.state.value is GateState.Missing)
        rule.setContent { SignedApp(w.core, ScreenDest.ModelGate(ScreenDest.Home)) }
        rule.waitForIdle()
        rule.onNodeWithTag("gate-still-none").assertDoesNotExist()
        rule.onNodeWithTag("btn:gate-tryAgain").performScrollTo().performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("gate-still-none").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("gate-still-none")
            .assertTextEquals(LINE)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }
}

private const val LINE = "Checked just now: still no on device model."
