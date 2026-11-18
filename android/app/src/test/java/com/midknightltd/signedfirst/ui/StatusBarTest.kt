package com.midknightltd.signedfirst.ui

import android.view.WindowInsets
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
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
import org.robolectric.RuntimeEnvironment
import kotlin.test.fail

/** Every screen's top controls must sit below the status bar. */
@RunWith(RobolectricTestRunner::class)
class StatusBarTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val statusBarInsetDp = 40.dp

    @Before fun setUp() {
        TestShared.install()
        RuntimeEnvironment.setQualifiers("w360dp-h640dp-xxhdpi")
    }

    private fun world() = DebugWorld(CoroutineScope(SupervisorJob() + Dispatchers.Main)).also {
        Seed.ready(it.core)
        kotlinx.coroutines.runBlocking { it.core.start() }
    }

    private fun applyStatusBarInset() {
        val density = rule.density.density
        val insetPx = (statusBarInsetDp.value * density).toInt()
        val activity = rule.activity as ComponentActivity
        val view = activity.window.decorView
        val insets = WindowInsets.Builder()
            .setInsets(WindowInsets.Type.statusBars(), android.graphics.Insets.of(0, insetPx, 0, 0))
            .build()
        view.dispatchApplyWindowInsets(insets)
    }

    private fun checkTopControlsBelowStatusBar(screenName: String) {
        applyStatusBarInset()
        rule.waitForIdle()
        val density = rule.density.density
        val root = rule.onRoot(useUnmergedTree = true).fetchSemanticsNode()
        val clickable = mutableListOf<SemanticsNode>()
        fun walk(n: SemanticsNode) {
            if (n.config.contains(SemanticsActions.OnClick) && n.boundsInRoot.width > 0) clickable += n
            n.children.forEach { walk(it) }
        }
        walk(root)

        val violations = mutableListOf<String>()
        for (n in clickable) {
            val topDp = n.positionInRoot.y / density
            val name = n.config.getOrNull(SemanticsProperties.TestTag)
                ?: n.config.getOrNull(SemanticsProperties.Text)?.joinToString()
                ?: "node ${n.id}"
            if (topDp < statusBarInsetDp.value - 0.5f) {
                violations += "Control '$name' top is ${topDp.toInt()}dp, inside status bar (inset ${statusBarInsetDp.value.toInt()}dp)"
            }
        }
        if (violations.isNotEmpty()) {
            fail("Screen $screenName has controls inside status bar:\n" + violations.joinToString("\n"))
        }
    }

    @Test fun tourScreenControlsSitBelowStatusBar() {
        val w = world()
        rule.setContent { SignedApp(w.core, ScreenDest.Tour) }
        checkTopControlsBelowStatusBar("Tour")
    }

    @Test fun homeScreenControlsSitBelowStatusBar() {
        val w = world()
        rule.setContent { SignedApp(w.core, ScreenDest.Home) }
        checkTopControlsBelowStatusBar("Home")
    }

    @Test fun askScreenControlsSitBelowStatusBar() {
        val w = world()
        val job = Seed.job(w.core)
        rule.setContent { SignedApp(w.core, ScreenDest.Ask(job.id)) }
        checkTopControlsBelowStatusBar("Ask")
    }

    @Test fun priceBookScreenControlsSitBelowStatusBar() {
        val w = world()
        rule.setContent { SignedApp(w.core, ScreenDest.PriceBook) }
        checkTopControlsBelowStatusBar("PriceBook")
    }
}
