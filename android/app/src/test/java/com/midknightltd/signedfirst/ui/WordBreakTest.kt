package com.midknightltd.signedfirst.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import com.midknightltd.hybridkit.gate.DeviceStatus
import com.midknightltd.signedfirst.data.approveDetails
import com.midknightltd.signedfirst.data.beginSigning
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
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertTrue

/**
 * At 320 dp with a true 200% text size no line of text ends in the middle of a word. A line that breaks inside "Remove" or
 * "Settings" means a control is too narrow for its words; the text layout of every text on the screen is read for it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w320dp-h3600dp", fontScale = 2f)
class WordBreakTest {
    @get:Rule val rule = createComposeRule()

    @Before fun setUp() {
        TestShared.install()
        LinearFont.on(2f)
    }

    @After fun tearDown() = LinearFont.off()

    private fun world() = DebugWorld(
        CoroutineScope(SupervisorJob() + Dispatchers.Main),
        FakeDeviceControl(DeviceStatus.UNAVAILABLE),
        online = true,
        config = mutableMapOf("cloud_enabled" to "true"),
    ).also { Seed.ready(it.core) }

    private fun breaks(): List<String> {
        val out = mutableListOf<String>()
        val hasLayout = SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult)
        for (n in rule.onAllNodes(hasLayout, useUnmergedTree = true).fetchSemanticsNodes()) {
            val layouts = mutableListOf<TextLayoutResult>()
            n.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
            val r = layouts.firstOrNull() ?: continue
            val text = r.layoutInput.text.text
            for (i in 0 until r.lineCount - 1) {
                val end = r.getLineEnd(i, visibleEnd = false)
                if (end in 1 until text.length && text[end - 1].isLetterOrDigit() && text[end].isLetterOrDigit()) {
                    out += "\"${text.substring(maxOf(0, end - 14), end)}|${text.substring(end, minOf(text.length, end + 14))}\""
                }
            }
        }
        return out
    }

    private fun check(screen: String, w: DebugWorld, start: ScreenDest, act: () -> Unit = {}) {
        rule.setContent { SignedApp(w.core, start) }
        rule.waitForIdle()
        act()
        rule.waitForIdle()
        val bad = breaks()
        assertTrue(bad.isEmpty(), "$screen at 320 dp, 200% text: ${bad.size} words break inside the word: ${bad.joinToString(", ")}")
    }

    @Test fun home() = check("home", world(), ScreenDest.Home)

    @Test fun job() = world().let { w ->
        val job = Seed.job(w.core)
        Seed.draft(w.core, job)
        check("job", w, ScreenDest.JobLedger(job.id))
    }

    @Test fun card() = world().let { w -> check("card", w, ScreenDest.PriceCard(Seed.draft(w.core).id)) }

    @Test fun sign() = world().let { w ->
        val d = Seed.draft(w.core)
        w.core.approveDetails(d)
        val session = w.core.beginSigning(w.core.workspace.value.orders[d.id]!!)!!
        check("sign", w, ScreenDest.Sign(session)) { rule.onNodeWithText(S("sign.notStarted")).performClick() }
    }

    @Test fun signed() = world().let { w -> check("signed", w, ScreenDest.Signed(Seed.signed(w.core).id)) }

    @Test fun priceBook() = check("price book", world(), ScreenDest.PriceBook)

    @Test fun settings() = check("settings", world(), ScreenDest.Settings)

    @Test fun setup() = world().let { w ->
        rule.setContent { SetupScreen(w.core, fromSettings = false) {} }
        rule.waitForIdle()
        val bad = breaks()
        assertTrue(bad.isEmpty(), "setup at 320 dp, 200% text: ${bad.size} words break inside the word: ${bad.joinToString(", ")}")
    }
}
