package com.midknightltd.signedfirst.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.midknightltd.signedfirst.data.approveDetails
import com.midknightltd.signedfirst.data.beginSigning
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.debug.FakeDeviceControl
import com.midknightltd.signedfirst.logic.TestShared
import com.midknightltd.hybridkit.gate.DeviceStatus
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
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.input.InputMode
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import java.io.File
import kotlin.test.assertTrue

/**
 * The five screens the overhaul draws (Home, Job, Price card, Sign, Signed) as pictures, light and dark, at 390 x 844 dp
 * with normal text and at 320 x 568 dp with the text at 200%. They are written to build/captures/overhaul/<variant>/<screen>.png;
 * tools/dev/android_overhaul_receipts.py puts each beside the board's picture. The font scale is read back from the
 * running configuration, so a picture that did not render at 200% fails here instead of passing as a normal one.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
class OverhaulPicturesTest(private val variant: Variant) {
    data class Variant(val name: String, val w: Int, val h: Int, val fontScale: Float, val dark: Boolean) {
        override fun toString() = name
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun variants(): List<Array<Any>> = listOf(
            Variant("390-light", 390, 844, 1f, false),
            Variant("390-dark", 390, 844, 1f, true),
            Variant("320-text200-light", 320, 568, 2f, false),
            Variant("320-text200-dark", 320, 568, 2f, true),
        ).map { arrayOf<Any>(it) }
    }

    @get:Rule val rule = createComposeRule()

    @Before fun setUp() {
        TestShared.install()
        Tokens.dark = variant.dark
        // A true 200%, as on the board: every size doubles (Android 14 and newer grow large text less than that).
        LinearFont.on(variant.fontScale)
    }

    /** A tall screen shows a scrolling page from top to bottom in one picture, as the board's picture does. */
    private fun screenSize(tall: Boolean) {
        val h = if (!tall) variant.h else if (variant.fontScale > 1f) 3600 else 1500
        RuntimeEnvironment.setQualifiers("w${variant.w}dp-h${h}dp-${if (variant.dark) "night" else "notnight"}-xxhdpi")
        RuntimeEnvironment.setFontScale(variant.fontScale)
    }

    @After fun tearDown() {
        Tokens.dark = false
        LinearFont.off()
    }

    private fun world() = DebugWorld(
        CoroutineScope(SupervisorJob() + Dispatchers.Main),
        FakeDeviceControl(DeviceStatus.UNAVAILABLE),
        online = true,
        config = mutableMapOf("cloud_enabled" to "true"),
    ).also { Seed.ready(it.core) }

    /** Touch mode: a tab or button is never drawn with the test runner's keyboard focus mark. */
    @OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
    @Composable
    private fun TouchMode(content: @Composable () -> Unit) {
        val modes = LocalInputModeManager.current
        SideEffect { modes.requestInputMode(InputMode.Touch) }
        // Robolectric never ends a press ripple, so a tab would show a grey patch: no ripple in these pictures.
        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalRippleConfiguration provides null) { content() }
    }

    private fun shoot(screen: String, w: DebugWorld, start: ScreenDest, tall: Boolean = true, act: () -> Unit = {}) {
        screenSize(tall)
        // The board shows the saved state: nothing waits to go up.
        w.core.save({ it.copy(unsynced = emptySet()) })
        rule.setContent { TouchMode { SignedApp(w.core, start) } }
        rule.waitForIdle()
        act()
        rule.waitForIdle()
        val scale = rule.density.fontScale
        assertTrue(scale == variant.fontScale, "the picture ${variant.name}/$screen rendered at font scale $scale, not ${variant.fontScale}")
        CaptureKit.save(rule, "overhaul/${variant.name}/$screen")
        assertTrue(File(CaptureKit.dir, "overhaul/${variant.name}/$screen.png").exists(), "no picture written for ${variant.name}/$screen")
    }

    @Test fun home() = shoot("home", world(), ScreenDest.Home, tall = false)

    @Test fun job() = world().let { w ->
        val job = Seed.job(w.core)
        Seed.draft(w.core, job)
        shoot("job", w, ScreenDest.JobLedger(job.id))
    }

    @Test fun card() = world().let { w ->
        val d = Seed.draft(w.core)
        shoot("card", w, ScreenDest.PriceCard(d.id))
    }

    @Test fun sign() = world().let { w ->
        val d = Seed.draft(w.core)
        w.core.approveDetails(d)
        val fresh = w.core.workspace.value.orders[d.id]!!
        val session = w.core.beginSigning(fresh)!!
        shoot("sign", w, ScreenDest.Sign(session), tall = true) { rule.onNodeWithText(S("sign.notStarted")).performClick() }
    }

    @Test fun signed() = world().let { w ->
        val s = Seed.signed(w.core)
        shoot("signed", w, ScreenDest.Signed(s.id))
    }
}
