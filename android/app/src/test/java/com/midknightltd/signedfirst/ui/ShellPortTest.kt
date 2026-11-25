package com.midknightltd.signedfirst.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextLayoutResult
import com.midknightltd.hybridkit.gate.DeviceStatus
import com.midknightltd.signedfirst.data.PreviewAnswer
import com.midknightltd.signedfirst.data.PreviewAsk
import com.midknightltd.signedfirst.data.SheetRequest
import com.midknightltd.signedfirst.data.makeJob
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.debug.FakeDeviceControl
import com.midknightltd.signedfirst.logic.TestShared
import kotlinx.coroutines.CompletableDeferred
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
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// The kit's screen fixes (KIT-PORT-LIST-2026-11-25.md: kit 236e572, dd4fd64, c84694b), ported to this app's own screens.
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w320dp-h1600dp")
class ShellPortTest {
    @get:Rule val rule = createComposeRule()

    @Before fun setUp() = TestShared.install()

    @After fun tearDown() = LinearFont.off()

    private fun world() = DebugWorld(
        CoroutineScope(SupervisorJob() + Dispatchers.Main),
        FakeDeviceControl(DeviceStatus.UNAVAILABLE),
        online = true,
        config = mutableMapOf("cloud_enabled" to "true"),
    ).also { Seed.ready(it.core) }

    private fun layouts(text: String): List<TextLayoutResult> =
        rule.onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().mapNotNull { n ->
            val out = mutableListOf<TextLayoutResult>()
            n.config.getOrElseNullable(SemanticsActions.GetTextLayoutResult) { null }?.action?.invoke(out)
            out.firstOrNull()
        }

    private fun breaksInside(r: TextLayoutResult): Boolean {
        val text = r.layoutInput.text.text
        return (0 until r.lineCount - 1).any { line ->
            val end = r.getLineEnd(line, visibleEnd = false)
            end in 1 until text.length && text[end - 1].isLetterOrDigit() && text[end].isLetterOrDigit()
        }
    }

    // A title of at most three lines steps down before it ends in an ellipsis (kit 236e572).
    @Test @Config(fontScale = 1.3f)
    fun aLongTitleStepsDownBeforeItIsCut() {
        val title = "Kitchen and bathroom work for the Henderson family on Birch Lane in Dartmouth"
        rule.setContent { TopBar(title = title) }
        val r = layouts(title).single()
        assertTrue((0 until r.lineCount).none { r.isLineEllipsized(it) }, "the title ends in an ellipsis")
        assertTrue(!breaksInside(r), "the title breaks inside a word")
    }

    // A job name with one long word stays whole at the largest text (kit 236e572, list row names).
    @Test @Config(fontScale = 2f)
    fun aLongJobNameStaysWholeInTheHomeList() {
        LinearFont.on(2f)
        val name = "Counterrevolutionaries"
        val w = world()
        w.core.makeJob(name = name, clientName = "Dana Whitfield", siteAddress = "14 Birch Lane", clientContact = "902 555 0143", contractCents = 4850000L)!!
        rule.setContent { SignedApp(w.core, ScreenDest.Home) }
        rule.waitForIdle()
        val found = layouts(name)
        assertTrue(found.isNotEmpty(), "the job name shows on Home")
        for (r in found) {
            assertTrue(!breaksInside(r), "the job name breaks inside the word")
            assertTrue((0 until r.lineCount).none { r.isLineEllipsized(it) }, "the job name is cut")
        }
    }

    // A text box keeps 12 dp above and below its words (kit dd4fd64).
    @Test @Config(fontScale = 2f)
    fun aFilledFieldKeepsRoomAboveAndBelow() {
        val value = "A long value that wraps across several lines in a narrow field at the largest text size"
        rule.setContent { SFField(label = "Long value", value = value, onValueChange = {}, singleLine = false, tag = "room") }
        val box = rule.onNodeWithTag("field-box:room", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val text = layouts(value).first()
        assertTrue(text.lineCount >= 3, "the value wraps to three lines or more")
        val room = (box.height - text.size.height) / rule.density.density
        assertTrue(room >= 23.9f, "the box has $room dp of room around the words (12 above and 12 below)")
    }

    // "Send this kind of request without asking" shows only for a feature that may be remembered (kit c84694b).
    @Test fun theStandingYesShowsOnlyWhereItMayBeRemembered() {
        val w = world()
        val feature = androidx.compose.runtime.mutableStateOf("scope_draft")
        rule.setContent {
            androidx.compose.runtime.key(feature.value) {
                PreviewBody(w.core, SheetRequest(PreviewAsk(feature.value, "Rules", "words", "schema", "words", false), CompletableDeferred<PreviewAnswer>()))
            }
        }
        assertEquals(1, rule.onAllNodesWithTag("switch:previewAlways").fetchSemanticsNodes().size, "a cloud feature has the box")
        rule.runOnIdle { feature.value = "client_line" }
        rule.waitForIdle()
        assertEquals(0, rule.onAllNodesWithTag("switch:previewAlways").fetchSemanticsNodes().size, "an on device feature has none")
    }
}
