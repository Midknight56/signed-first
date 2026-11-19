package com.midknightltd.signedfirst.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.midknightltd.signedfirst.data.DraftRun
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

/**
 * SF-PARITY W3 (spec 3.8, Error, quota), as web draft.tsx: while the router steps down the cloud model list after a
 * 429, the price card says "Trying another cloud model." (StepDownTest proves the 429 marks the run stepped down.)
 */
@RunWith(RobolectricTestRunner::class)
class SteppedDownCardTest {
    @get:Rule val rule = createComposeRule()

    @Before fun setUp() = TestShared.install()

    @Test fun aSteppedDownCloudDraftSaysTryingAnotherCloudModel() {
        val w = DebugWorld(CoroutineScope(SupervisorJob() + Dispatchers.Main)).also { Seed.ready(it.core); runBlocking { it.core.start() } }
        val d = Seed.draft(w.core)
        w.core.setDraftRun(d.id, DraftRun(DraftRun.Phase.Running(onDevice = false, steppedDown = true), d.draftRevision, w.core.env.clock.nowMs()))
        rule.setContent { SignedApp(w.core, ScreenDest.PriceCard(d.id)) }
        rule.waitForIdle()
        rule.onNodeWithText("Trying another cloud model.").assertIsDisplayed()
    }
}
