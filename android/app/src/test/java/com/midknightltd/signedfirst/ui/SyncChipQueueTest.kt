package com.midknightltd.signedfirst.ui

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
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

/**
 * The chip at the top draws the queue's count when the queue counts it. At a start with no signal the jobs from the last
 * run are counted after the first screen is already up, and nothing else on that screen changes.
 */
@RunWith(RobolectricTestRunner::class)
class SyncChipQueueTest {
    @get:Rule val rule = createComposeRule()

    @Before fun setUp() = TestShared.install()

    private fun chips(text: String) = rule.onAllNodes(hasText(text)).fetchSemanticsNodes().size

    @Test fun theChipDrawsAJobTheQueueCountsLater() {
        val w = DebugWorld(CoroutineScope(SupervisorJob() + Dispatchers.Main), online = false)
        Seed.ready(w.core)
        runBlocking { w.core.start() }
        rule.setContent { SignedApp(w.core, ScreenDest.Home) }
        rule.waitForIdle()
        val before = w.core.waitingCount
        assertEquals(1, chips("$before waiting for signal"))

        // Only the queue's counts change: no record of the workspace does.
        runBlocking { w.core.queue.enqueue("scope_draft", payload = null, target = "an-order", approved = true) }
        rule.waitForIdle()
        assertEquals(1, chips("${before + 1} waiting for signal"))
    }
}
