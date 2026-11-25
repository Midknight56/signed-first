package com.midknightltd.signedfirst.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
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
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertTrue

/**
 * At 320 dp with a true 200% text size: the signed chip of a signed extra shows all its words, the "By the app" chip stays on
 * one line, and the device model's state has the card's width (not a narrow column beside Open).
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w320dp-h2400dp", fontScale = 2f)
class LargeTextFitTest {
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

    private fun layout(words: String): TextLayoutResult {
        val node = rule.onAllNodes(hasText(words, substring = true), useUnmergedTree = true).fetchSemanticsNodes().first()
        val out = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(out)
        return out.first()
    }

    @Test fun theSignedChipShowsAllItsWords() {
        val w = world()
        val s = Seed.signed(w.core)
        rule.setContent { SignedApp(w.core, ScreenDest.SignedExtra(s.id)) }
        rule.waitForIdle()
        val sig = s.signature!!
        val words = S("job.status.signed", "time" to Fmt.timeText(sig.signedAtDevice, sig.signedZoneOffsetMinutes), "date" to Fmt.dateText(sig.signedAtDevice))
        val r = layout(words)
        val cut = (0 until r.lineCount).any { r.isLineEllipsized(it) } || r.didOverflowHeight
        assertTrue(!cut, "\"$words\" is cut (${r.lineCount} lines)")
    }

    @Test fun theByTheAppChipStaysOnOneLine() {
        val w = world()
        val s = Seed.signed(w.core)
        rule.setContent { SignedApp(w.core, ScreenDest.SignedExtra(s.id)) }
        rule.waitForIdle()
        val r = layout(S("chip.byApp"))
        assertTrue(r.lineCount == 1, "\"${S("chip.byApp")}\" takes ${r.lineCount} lines")
    }

    @Test fun theDeviceModelsStateHasTheCardsWidth() {
        val w = world()
        rule.setContent { SignedApp(w.core, ScreenDest.Models) }
        rule.waitForIdle()
        val words = "${S("models.device")}: ${S("models.state.missing")}"
        val node = rule.onAllNodes(hasText(words), useUnmergedTree = true).fetchSemanticsNodes().first()
        val wide = node.size.width / rule.density.density
        assertTrue(wide >= 220f, "\"$words\" has $wide dp of the 320, in ${layout(words).lineCount} lines")
    }
}
