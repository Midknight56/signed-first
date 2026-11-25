package com.midknightltd.signedfirst.ui

import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.midknightltd.hybridkit.gate.DeviceStatus
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.debug.FakeDeviceControl
import com.midknightltd.signedfirst.logic.TestShared
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import kotlin.test.assertTrue

/**
 * Every screen with the tab bar and a text field, on a 320 x 568 dp phone at 200% text with the keyboard over the lower
 * 42%: the area that scrolls keeps at least a quarter of the screen. Squeezed under that, rows are out of reach though
 * every button keeps its size.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
class ScrollRoomKeyboardTest(private val name: String) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun screens(): List<Array<Any>> = listOf("home", "book", "ledger", "jobLedger", "signed", "settings").map { arrayOf<Any>(it) }
    }

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun setUp() {
        TestShared.install()
        RuntimeEnvironment.setQualifiers("w320dp-h568dp-xxhdpi")
        RuntimeEnvironment.setFontScale(2f)
        LinearFont.on(2f)
    }

    @After fun tearDown() = LinearFont.off()

    @Test fun theScrollAreaKeepsAQuarterOfTheScreenWithTheKeyboardUp() {
        val w = DebugWorld(
            CoroutineScope(SupervisorJob() + Dispatchers.Main),
            FakeDeviceControl(DeviceStatus.UNAVAILABLE),
            config = mutableMapOf("cloud_enabled" to "true"),
        ).also { Seed.ready(it.core) }
        val signed = Seed.signed(w.core)
        val dest = when (name) {
            "home" -> ScreenDest.Home
            "book" -> ScreenDest.PriceBook
            "ledger" -> ScreenDest.LedgerScreen
            "jobLedger" -> ScreenDest.JobLedger(signed.jobId)
            "signed" -> ScreenDest.Signed(signed.id)
            else -> ScreenDest.Settings
        }
        rule.setContent { SignedApp(w.core, dest) }
        rule.waitForIdle()
        // A screen with no text field never has a keyboard over it.
        if (rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText), useUnmergedTree = true).fetchSemanticsNodes().isEmpty()) return
        val high = rule.onRoot().fetchSemanticsNode().size.height
        rule.runOnUiThread {
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, (high * 0.42f).toInt()))
                .setVisible(WindowInsetsCompat.Type.ime(), true)
                .build()
            ViewCompat.dispatchApplyWindowInsets(rule.activity.findViewById<ViewGroup>(android.R.id.content), insets)
        }
        rule.waitForIdle()
        CaptureKit.save(rule, "scroll-room/$name-keyboard")
        val areas = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange), useUnmergedTree = true)
            .fetchSemanticsNodes().filter { !it.config.contains(SemanticsProperties.EditableText) }
            .map { it.boundsInRoot.height / rule.density.density }
        assertTrue(areas.isNotEmpty(), "$name has an area that scrolls")
        assertTrue(areas.all { it >= 568f / 4f }, "$name with the keyboard up: scroll areas of $areas dp, under a quarter of 568")
    }
}
