package com.midknightltd.signedfirst.ui

import androidx.compose.ui.test.junit4.createComposeRule
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.logic.TestShared
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
class ScreenCallsTest {
    @get:Rule val rule = createComposeRule()

    @Before fun setUp() {
        TestShared.install()
    }

    @Test fun theAppStartsTheCoreAndFetchesTheSettings() {
        val w = DebugWorld(CoroutineScope(SupervisorJob() + Dispatchers.Main))
        assertEquals(false, w.core.config.freshThisSession)
        rule.setContent { SignedApp(core = w.core, initialDest = ScreenDest.Tour) }
        rule.waitUntil(5_000) { w.core.config.freshThisSession }
    }
}
