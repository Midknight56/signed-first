package com.midknightltd.signedfirst.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.debug.FakeDeviceControl
import com.midknightltd.signedfirst.logic.TestShared
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.*

@RunWith(RobolectricTestRunner::class)
class CheckFailedTest {
    @get:Rule val rule = createComposeRule()

    @Test fun failedCheckOffersRetryAndManualEntry() {
        TestShared.install()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val device = FakeDeviceControl().apply { failStatusCheck = true }
        val world = DebugWorld(scope, device)
        var typed = false
        try {
            runBlocking { world.core.gate.refresh() }
            rule.setContent { ModelGateScreen(world.core) { typed = true } }
            rule.onNodeWithText("Could not check the model. Try again.").assertExists()
            val checks = device.statusChecks
            rule.onNodeWithTag("btn:gate-tryAgain").performSemanticsAction(SemanticsActions.OnClick)
            rule.waitForIdle()
            assertTrue(device.statusChecks > checks)
            rule.onNodeWithText("Could not check the model. Try again.").assertExists()
            rule.onNodeWithText("Type it in").performSemanticsAction(SemanticsActions.OnClick)
            rule.runOnIdle { assertTrue(typed) }
        } finally {
            scope.cancel()
        }
    }
}
