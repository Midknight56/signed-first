package com.midknightltd.signedfirst.ui

import android.app.Activity
import android.content.ContextWrapper
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.midknightltd.signedfirst.data.LinkOutcome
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
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/**
 * Link Google (spec 3.19 and 4.7, web Account): in every build, the picker gets an Activity, and the four answers
 * (linked, cancelled, in use, other) show as web shows them, with link_google logged.
 */
@RunWith(RobolectricTestRunner::class)
class LinkGoogleTest {
    @get:Rule val rule = createComposeRule()

    @Before fun setUp() {
        TestShared.install()
        RuntimeEnvironment.setQualifiers("w360dp-h640dp-xxhdpi")
    }

    private fun world(online: Boolean = true) = DebugWorld(CoroutineScope(SupervisorJob() + Dispatchers.Main), signedIn = true, online = online)
        .also { Seed.ready(it.core); runBlocking { it.core.start() } }

    private var gotActivity: Boolean? = null

    /** The app under a wrapped context, as Compose can give one, with a stand in for the Credential Manager picker. */
    private fun show(w: DebugWorld, token: String?, throws: Boolean = false) {
        rule.setContent {
            val ctx = LocalContext.current
            CompositionLocalProvider(
                LocalContext provides ContextWrapper(ctx),
                LocalGoogleToken provides { a: Activity -> gotActivity = true; if (throws) error("no credentials") else token },
            ) { SignedApp(w.core, ScreenDest.AccountScreen) }
        }
        rule.waitForIdle()
    }

    private fun tapLink() {
        rule.onNodeWithTag("btn:account-link").performScrollTo().performClick()
        rule.waitForIdle()
    }

    private fun outcome(w: DebugWorld) = w.core.telemetry.events.value.single { it.name == "link_google_done" }.params["outcome"]

    @Test fun linkGoogleIsInEveryBuildNotOnlyDebug() {
        for (path in listOf("ui/ScreensSettings.kt", "data/LinkGoogle.kt", "data/Account.kt")) {
            val f = File("src/main/java/com/midknightltd/signedfirst/$path").takeIf { it.exists() }
                ?: File("app/src/main/java/com/midknightltd/signedfirst/$path")
            val text = f.readText()
            val part = if (path.endsWith("ScreensSettings.kt")) text.substringAfter("fun AccountScreen(").substringBefore("\n@Composable") else text
            assertFalse("BuildConfig.DEBUG" in part, "Link Google must work in the release build too ($path)")
        }
    }

    @Test fun activityOfUnwrapsContextWrappers() {
        val activity = Robolectric.buildActivity(Activity::class.java).get()
        assertEquals(activity, activityOf(ContextWrapper(ContextWrapper(activity))))
    }

    @Test fun aLinkGivesThePickerAnActivityAndShowsTheGoogleAddress() {
        val w = world()
        w.account.linkAnswer = LinkOutcome.LINKED
        show(w, "token-1")
        tapLink()
        rule.waitUntil(5_000) { w.account.linkedWith != null }
        rule.waitForIdle()
        assertEquals(true, gotActivity)
        assertEquals("token-1", w.account.linkedWith)
        rule.onNodeWithTag("account-linkedEmail").assertExistsWithText("dana@example.com")
        assertEquals("success", outcome(w))
    }

    @Test fun aCancelledPickerLinksNothing() {
        val w = world()
        show(w, null)
        tapLink()
        rule.waitUntil(5_000) { w.core.telemetry.events.value.any { it.name == "link_google_done" } }
        assertNull(w.account.linkedWith)
        assertEquals("cancelled", outcome(w))
        // 20 Nov: a picker that closed with no token showed nothing at all; it says so now.
        rule.waitForIdle()
        rule.onNodeWithTag("account-cancelled").assertExistsWithText(S("account.cancelled"))
    }

    @Test fun aGoogleAccountWithItsOwnJobsSaysSoAndKeepsThisSignIn() {
        val w = world()
        w.account.linkAnswer = LinkOutcome.IN_USE
        show(w, "token-2")
        tapLink()
        rule.waitUntil(5_000) { w.core.telemetry.events.value.any { it.name == "link_google_done" } }
        rule.waitForIdle()
        rule.onNodeWithTag("account-used").assertExists()
        assertEquals("failed", outcome(w))
        rule.onNodeWithTag("btn:account-usedOk").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("account-used").assertDoesNotExist()
        rule.onNodeWithTag("btn:account-link").assertExists()
    }

    // V36 to V39 replacement (spec 9.8 line 3297, 4.7 step 3, R E15): a Google account already in use copies nothing.
    // Both accounts stay as they were: this device keeps its own sign in and its records, and nothing goes up or down.
    @Test fun v36To39AGoogleAccountAlreadyInUseLeavesBothAccountsUnchangedAndCopiesNothing() {
        val w = world()
        runBlocking { w.core.syncNow() }
        rule.waitForIdle()
        val stateBefore = w.account.state.value
        val workspaceBefore = w.core.workspace.value
        val storedBefore = w.store.workspace
        val logBefore = w.account.log.size
        val writesBefore = w.account.orderWrites.size
        w.account.linkAnswer = LinkOutcome.IN_USE
        show(w, "token-in-use")
        tapLink()
        rule.waitUntil(5_000) { w.core.telemetry.events.value.any { it.name == "link_google_done" } }
        rule.waitForIdle()
        rule.onNodeWithTag("account-used").assertExists()
        assertEquals(stateBefore, w.account.state.value, "this device keeps its own sign in (same uid, no Google address)")
        assertEquals(workspaceBefore.jobs, w.core.workspace.value.jobs, "no job copied in or out")
        assertEquals(workspaceBefore.orders, w.core.workspace.value.orders, "no order copied in or out")
        assertEquals(storedBefore.jobs, w.store.workspace.jobs)
        assertEquals(logBefore, w.account.log.size, "nothing written to either account")
        assertEquals(writesBefore, w.account.orderWrites.size)
    }

    @Test fun anyOtherFailureSaysLinkingDidNotWork() {
        val w = world()
        show(w, null, throws = true)
        tapLink()
        rule.waitUntil(5_000) { w.core.telemetry.events.value.any { it.name == "link_google_done" } }
        rule.waitForIdle()
        rule.onNodeWithText("Linking did not work. Try again.").assertExists()
        assertEquals("failed", outcome(w))
    }

    @Test fun withNoSignalTheButtonIsOffAndSaysWhy() {
        val w = world(online = false)
        show(w, "token-3")
        rule.onNodeWithTag("btn:account-link").assertIsNotEnabled()
        rule.onNodeWithText("Connect to link.").assertExists()
    }

    private fun androidx.compose.ui.test.SemanticsNodeInteraction.assertExistsWithText(text: String) {
        assertExists()
        val got = fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString("") { it.text }
        assertEquals(text, got)
    }
}
