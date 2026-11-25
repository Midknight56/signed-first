package com.midknightltd.signedfirst.ui

import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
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
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import kotlin.test.assertTrue

/**
 * A 320 x 568 dp phone at a normal text size with the keyboard up (42% of the height): after a tap in a text field of the
 * Ask screen (the note of a change) and the Line screen, the field shows (a touch row of it at least) above the keyboard,
 * and the screen's main button (Draft on Ask, Done on the line) shows whole, with no scrolling by hand.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
class KeyboardSaveTest(private val name: String) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun screens(): List<Array<Any>> = listOf("ask", "line-first-field", "line-last-field").map { arrayOf<Any>(it) }
    }

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun setUp() {
        TestShared.install()
        RuntimeEnvironment.setQualifiers("w320dp-h568dp-xxhdpi")
    }

    @Test fun theFieldAndTheMainButtonShowAboveTheKeyboard() {
        val w = DebugWorld(
            CoroutineScope(SupervisorJob() + Dispatchers.Main),
            FakeDeviceControl(DeviceStatus.UNAVAILABLE),
            config = mutableMapOf("cloud_enabled" to "true"),
        ).also { Seed.ready(it.core) }
        val start = if (name == "ask") ScreenDest.Ask(Seed.job(w.core).id) else ScreenDest.LineEdit(Seed.draft(w.core).id, "l1")
        rule.setContent { SignedApp(w.core, start) }
        rule.waitForIdle()
        val fields = rule.onAllNodes(hasSetTextAction())
        val at = if (name == "line-last-field") fields.fetchSemanticsNodes().size - 1 else 0
        fields[at].performScrollTo().performClick()
        if (name == "ask") fields[at].performTextInput("add two pot lights")
        rule.waitForIdle()
        val high = rule.onRoot().fetchSemanticsNode().size.height
        val px = (high * 0.42f).toInt()
        rule.runOnUiThread {
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, px))
                .setVisible(WindowInsetsCompat.Type.ime(), true)
                .build()
            ViewCompat.dispatchApplyWindowInsets(rule.activity.findViewById<ViewGroup>(android.R.id.content), insets)
        }
        rule.waitForIdle()
        // A picture for the review; the keyboard would cover everything under the line at 58% of the height.
        CaptureKit.save(rule, "keyboard/$name")
        val d = rule.density.density
        val top = (high - px).toFloat()
        val field = rule.onAllNodes(hasSetTextAction())[at].fetchSemanticsNode().boundsInRoot
        val tag = if (name == "ask") "btn:ask-draft" else "btn:line-done"
        val buttons = rule.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes()
        assertTrue(buttons.size == 1, "$name: one main button, found ${buttons.size}")
        val shown = buttons[0].boundsInRoot
        val measured = "field shows ${field.height / d} dp (to ${field.bottom / d}), button shows ${shown.height / d} of ${buttons[0].size.height / d} dp (to ${shown.bottom / d}), keyboard top ${top / d}"
        assertTrue(field.height / d >= 47.5f && field.bottom <= top + 1f, "$name: the field does not show: $measured")
        assertTrue(shown.height >= buttons[0].size.height - 1f && shown.height > 0f && shown.bottom <= top + 1f, "$name: the main button does not show: $measured")
    }
}
