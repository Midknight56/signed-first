package com.midknightltd.signedfirst.ui

import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.midknightltd.hybridkit.gate.DeviceStatus
import com.midknightltd.signedfirst.data.approveDetails
import com.midknightltd.signedfirst.data.beginSigning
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
import kotlin.test.fail

/**
 * Every screen with a text field: with the field focused and a keyboard over the lower 42% of the phone, every enabled
 * button of the screen (its Save, Send or Next among them) can be seen above the keyboard, at once or after a scroll.
 * A button under the keyboard, or one that no scroll can bring above it, fails with its name.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
class KeyboardCoverTest(private val name: String) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun screens(): List<Array<Any>> = listOf(
            "control", "setup", "jobNew", "ask", "lineNew", "lineEdit", "priceItem", "rates", "clause", "sign",
        ).map { arrayOf<Any>(it) }
    }

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun setUp() {
        TestShared.install()
        RuntimeEnvironment.setQualifiers("w360dp-h640dp-xxhdpi")
    }

    private fun world(): DebugWorld = DebugWorld(
        CoroutineScope(SupervisorJob() + Dispatchers.Main),
        FakeDeviceControl(DeviceStatus.UNAVAILABLE),
        config = mutableMapOf("cloud_enabled" to "true"),
    ).also { Seed.ready(it.core) }

    private fun dest(w: DebugWorld): ScreenDest = when (name) {
        "setup" -> ScreenDest.Setup(false)
        "jobNew" -> ScreenDest.JobEdit(null)
        "ask" -> ScreenDest.Ask(Seed.job(w.core).id)
        "lineNew" -> ScreenDest.LineEdit(Seed.draft(w.core).id, null)
        "lineEdit" -> ScreenDest.LineEdit(Seed.draft(w.core).id, "l1")
        "priceItem" -> ScreenDest.PriceItemEdit("t-potlight")
        "rates" -> ScreenDest.RateCard
        "clause" -> ScreenDest.ContractClause
        "sign" -> {
            val d = Seed.draft(w.core)
            w.core.approveDetails(d)
            ScreenDest.Sign(w.core.beginSigning(w.core.workspace.value.orders[d.id]!!)!!)
        }
        else -> error(name)
    }

    /** A keyboard as Android reports it: an ime inset over the bottom of the window. Returns the keyboard's top. */
    private fun keyboard(): Float {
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
        return (high - px).toFloat()
    }

    @Test fun nothingIsUnderTheKeyboard() {
        if (name == "control") {
            // The harness itself: a box that keeps its child above the keyboard must see the keyboard.
            rule.setContent { Box(Modifier.fillMaxSize().imePadding()) { Box(Modifier.align(Alignment.BottomCenter).size(10.dp).testTag("probe")) } }
            rule.waitForIdle()
            val top = keyboard()
            val probe = rule.onNodeWithTag("probe").fetchSemanticsNode().boundsInRoot
            assertTrue(probe.bottom <= top + 1f, "the test keyboard reached the layout (probe bottom ${probe.bottom}, keyboard top $top)")
            return
        }
        val w = world()
        val start = dest(w)
        rule.setContent { SignedApp(w.core, start) }
        rule.waitForIdle()
        val fields = rule.onAllNodes(hasSetTextAction())
        if (fields.fetchSemanticsNodes().isEmpty()) fail("$name: no text field on the screen")
        fields[0].performScrollTo().performClick()
        rule.waitForIdle()
        val top = keyboard()
        val buttons = hasClickAction() and isEnabled() and hasSetTextAction().not()
        val count = rule.onAllNodes(buttons).fetchSemanticsNodes().size
        val bad = mutableListOf<String>()
        for (i in 0 until count) {
            val node = rule.onAllNodes(buttons)[i]
            runCatching { node.performScrollTo() }
            rule.waitForIdle()
            val n = node.fetchSemanticsNode()
            val label = n.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ")
                ?: n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ")
                ?: n.config.getOrNull(SemanticsProperties.TestTag) ?: "button $i"
            val b = n.boundsInRoot
            if (b.height < 1f) bad += "$label: hidden (no scroll brings it into view)"
            else if (b.bottom > top + 1f) bad += "$label: under the keyboard (bottom ${b.bottom}, keyboard top $top)"
        }
        if (bad.isNotEmpty()) fail("$name, $count buttons checked:\n" + bad.joinToString("\n"))
        assertTrue(count > 0, "$name: no buttons found")
    }
}
