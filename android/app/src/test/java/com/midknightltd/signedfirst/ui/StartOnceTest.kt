package com.midknightltd.signedfirst.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import com.midknightltd.signedfirst.data.Core
import com.midknightltd.signedfirst.data.Env
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.logic.TestShared
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The first settings fetch belongs to the core, not to the screen: an activity made again right after launch (seen on
 * the emulator, 20 Nov: the release start logged "settings fetch failed: ForgottenCoroutineScopeException") must not
 * stop it, and the app starts once, not once per screen.
 */
@RunWith(RobolectricTestRunner::class)
class StartOnceTest {
    @get:Rule val rule = createComposeRule()

    @Before fun setUp() = TestShared.install()

    @Test fun aScreenRebuiltRightAfterLaunchDoesNotStopTheFirstSettingsFetch() {
        val e = DebugWorld(CoroutineScope(SupervisorJob() + Dispatchers.Main)).env
        val answer = CompletableDeferred<Boolean>()
        var calls = 0
        var stopped = 0
        val fetch: suspend () -> Boolean = {
            calls++
            try { answer.await() } catch (c: CancellationException) { stopped++; throw c }
        }
        val core = Core(Env(
            store = e.store, account = e.account, engine = e.engine, deviceControl = e.deviceControl, prefs = e.prefs,
            signal = e.signal, configValue = e.configValue, refreshConfig = fetch, ledgerStore = e.ledgerStore,
            jobStore = e.jobStore, clock = e.clock, deviceId = e.deviceId, scope = e.scope, today = e.today,
        ))
        var screen by mutableIntStateOf(0)
        rule.setContent { key(screen) { SignedApp(core) } }
        rule.waitForIdle()
        assertTrue(calls >= 1, "the first fetch is out")
        screen++ // the activity is made again while the fetch is out
        rule.waitForIdle()
        answer.complete(true)
        rule.waitForIdle()
        assertEquals(0, stopped, "a rebuilt screen stopped the settings fetch")
        assertEquals(1, calls, "one fetch per launch, not one per screen")
        assertTrue(core.config.freshThisSession, "the fetch reached the server, so the cloud may open")
    }

    /** 20 Nov emulator, 4 of 5 release starts: "settings fetch ok" twice, 27 ms apart (the start and the signal step). */
    @Test fun oneLaunchWithSignalFetchesTheSettingsOnce() {
        val e = DebugWorld(CoroutineScope(SupervisorJob() + Dispatchers.Main)).env
        val answer = CompletableDeferred<Boolean>()
        var calls = 0
        val core = Core(Env(
            store = e.store, account = e.account, engine = e.engine, deviceControl = e.deviceControl, prefs = e.prefs,
            signal = e.signal, configValue = e.configValue, refreshConfig = { calls++; answer.await() }, ledgerStore = e.ledgerStore,
            jobStore = e.jobStore, clock = e.clock, deviceId = e.deviceId, scope = e.scope, today = e.today,
        ))
        rule.setContent { SignedApp(core) }
        rule.waitForIdle()
        answer.complete(true)
        rule.waitForIdle()
        assertEquals(1, calls, "a launch with signal fetches the settings once")
        assertTrue(core.config.freshThisSession)
    }
}
