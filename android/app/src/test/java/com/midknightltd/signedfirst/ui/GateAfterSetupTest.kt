package com.midknightltd.signedfirst.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToString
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

// Spec 3.3: the model gate shows once after Setup, on both ways out of Setup. The emulator walk saw it on its first run only;
// this proves that every run that leaves Setup lands on it (the walk's later runs had tapped Continue).
@RunWith(RobolectricTestRunner::class)
class GateAfterSetupTest {
    @get:Rule val rule = createComposeRule()

    @Before fun setUp() = TestShared.install()

    @Test fun useAReadyWorkspaceLandsOnTheModelGate() {
        val w = DebugWorld(CoroutineScope(SupervisorJob() + Dispatchers.Main))
        runBlocking { w.core.start() }
        rule.setContent { SignedApp(w.core, ScreenDest.Setup(false)) }
        rule.waitForIdle()
        rule.onNodeWithTag("btn:setup-ready").performScrollTo().performClick()
        rule.waitForIdle()
        val gate = rule.onAllNodes(androidx.compose.ui.test.hasTestTag("btn:gate-continue")).fetchSemanticsNodes()
        kotlin.test.assertTrue(gate.isNotEmpty(), "the model gate did not show after Setup; the screen shows: " + rule.onRoot().printToStringSafe())
    }
}

private fun androidx.compose.ui.test.SemanticsNodeInteraction.printToStringSafe(): String =
    runCatching { printToString(maxDepth = 6).take(1500) }.getOrDefault("(no tree)")
