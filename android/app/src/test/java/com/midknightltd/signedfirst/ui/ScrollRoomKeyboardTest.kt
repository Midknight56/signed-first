package com.midknightltd.signedfirst.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.midknightltd.hybridkit.gate.DeviceStatus
import com.midknightltd.hybridkit.gate.GateState
import com.midknightltd.signedfirst.data.approveDetails
import com.midknightltd.signedfirst.data.beginSigning
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.debug.FakeDeviceControl
import com.midknightltd.signedfirst.logic.TestShared
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A 320 x 568 dp phone at a true 200% text size, with its own bars (24 dp above, 48 dp below), the model download
 * running and a 260 dp keyboard: on every screen with a text field, each field with focus shows whole (as tall on
 * screen as it is) inside the part the keyboard leaves, nothing pinned on it, every area that scrolls keeps a quarter of
 * the screen, and the main button can be brought there, whole. The tab screens with no field keep that quarter too.
 * A box shrunk to nothing is still "inside" its scroll area, so the shown height is held against the real one.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScrollRoomKeyboardTest(private val name: String) {
    companion object {
        const val KEYBOARD = 260f

        /** Screens with a text field, each with its main button's words (a string key). */
        private val FORMS = mapOf(
            "setup" to "setup.save", "jobNew" to "common.save", "ask" to "ask.draft", "lineNew" to "common.done",
            "lineEdit" to "common.done", "priceItem" to "common.save", "rates" to "common.save", "clause" to "clause.read",
            "sign" to "sign.sign", "book" to "book.add",
        )
        private val NO_FIELD = listOf("home", "ledger", "jobLedger", "signed", "settings")

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun screens(): List<Array<Any>> = (FORMS.keys + NO_FIELD).map { arrayOf<Any>(it) }
    }

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private var view: android.view.View? = null

    @Before fun setUp() {
        TestShared.install()
        RuntimeEnvironment.setQualifiers("w320dp-h568dp-xxhdpi")
        RuntimeEnvironment.setFontScale(2f)
        LinearFont.on(2f)
    }

    @After fun tearDown() = LinearFont.off()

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
        "book" -> ScreenDest.PriceBook
        "home" -> ScreenDest.Home
        "ledger" -> ScreenDest.LedgerScreen
        "jobLedger" -> ScreenDest.JobLedger(Seed.signed(w.core).jobId)
        "signed" -> ScreenDest.Signed(Seed.signed(w.core).id)
        "settings" -> ScreenDest.Settings
        else -> error(name)
    }

    private fun bars(keyboard: Boolean) = SystemBars.show(rule, view!!, if (keyboard) KEYBOARD else 0f)

    private fun SemanticsNode.viewport(): Rect? {
        var p = parent
        while (p != null) {
            if (p.config.contains(SemanticsProperties.VerticalScrollAxisRange)) return p.boundsInRoot
            p = p.parent
        }
        return null
    }

    private fun SemanticsNode.inside(tag: String): Boolean {
        var p: SemanticsNode? = this
        while (p != null) {
            if (p.config.getOrNull(SemanticsProperties.TestTag) == tag) return true
            p = p.parent
        }
        return false
    }

    /** What hides [node]: the keyboard, the edge of its scroll area, or a pinned bottom bar. Empty when it shows whole. */
    private fun covers(node: SemanticsNode, what: String): List<String> {
        val d = rule.density.density
        val shown = rule.onRoot(useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.bottom - KEYBOARD * d
        val r = node.boundsInRoot
        val out = mutableListOf<String>()
        fun dp(v: Float) = (v / d).toInt()
        // Shown whole: what is on screen is as tall as the thing itself. A box taller than the room over the keyboard
        // (a long note) cannot be, so a quarter of the screen of it is enough.
        val tall = node.size.height > shown - 24 * d
        val whole = if (tall) r.height / d >= 568f / 4f else r.height + 1f >= node.size.height && node.size.height > 0
        if (!whole) out += "$what shows ${dp(r.height)} of ${dp(node.size.height.toFloat())} dp"
        if (r.bottom > shown + 0.5f) out += "$what ends at ${dp(r.bottom)} dp, under the keyboard (from ${dp(shown)})"
        node.viewport()?.let { v ->
            if (r.top < v.top - 0.5f || r.bottom > v.bottom + 0.5f) out += "$what ${dp(r.top)} to ${dp(r.bottom)} dp, its scroll area shows ${dp(v.top)} to ${dp(v.bottom)}"
            if (v.bottom > shown + 0.5f) out += "$what: its scroll area runs under the keyboard (to ${dp(v.bottom)}, keyboard from ${dp(shown)})"
        }
        if (!node.inside("bottom-action")) {
            rule.onAllNodes(hasTestTag("bottom-action"), useUnmergedTree = true).fetchSemanticsNodes().forEach { bar ->
                if (bar.boundsInRoot.overlaps(r)) out += "$what ${dp(r.top)} to ${dp(r.bottom)} dp, the pinned bar covers it from ${dp(bar.boundsInRoot.top)}"
            }
        }
        return out
    }

    private fun smallAreas(how: String): List<String> {
        val d = rule.density.density
        val areas = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange), useUnmergedTree = true)
            .fetchSemanticsNodes().filter { !it.config.contains(SemanticsProperties.EditableText) }.map { it.boundsInRoot.height / d }
        if (areas.isEmpty()) return listOf("$name $how: nothing scrolls")
        return areas.filter { it < 568f / 4f }.map { "$name $how: the page is ${it.toInt()} dp (needs 142)" }
    }

    @Test fun fieldsAndTheMainButtonShowWholeAndThePageKeepsRoom() {
        // The model download is running, held at 60 percent, so its line shows.
        val hold = CompletableDeferred<Unit>()
        val device = FakeDeviceControl(status = DeviceStatus.DOWNLOADABLE).apply { downloadPercents = listOf(25, 60); holdAfterProgress = hold }
        val w = DebugWorld(CoroutineScope(SupervisorJob() + Dispatchers.Main), device, config = mutableMapOf("cloud_enabled" to "true"))
            .also { Seed.ready(it.core); runBlocking { it.core.start(); it.core.gate.refresh() } }
        val start = dest(w)
        rule.setContent {
            view = androidx.compose.ui.platform.LocalView.current
            SignedApp(w.core, start)
        }
        rule.waitForIdle()
        w.core.env.scope.launch { runCatching { w.core.gate.download() } }
        var i = 0
        while (i++ < 40 && (w.core.gate.state.value as? GateState.Downloading)?.percent != 60) { Thread.sleep(25); rule.waitForIdle() }
        assertTrue(w.core.gate.state.value is GateState.Downloading, "the download is running")
        bars(keyboard = false)
        val faults = smallAreas("with the bars").toMutableList()

        val editable = SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText)
        val count = rule.onAllNodes(editable).fetchSemanticsNodes().size
        val button = FORMS[name]
        if (button == null) {
            assertEquals(0, count, "$name is listed as a screen with no field")
        } else {
            assertTrue(count > 0, "$name: text fields")
            for (at in 0 until count) {
                bars(keyboard = false)
                val field = rule.onAllNodes(editable)[at]
                runCatching { field.performScrollTo() }
                field.performClick()
                rule.waitForIdle()
                bars(keyboard = true)
                runCatching { field.performScrollTo() }
                rule.waitForIdle()
                faults += covers(field.fetchSemanticsNode(), "field ${at + 1}")
                if (at == 0) {
                    CaptureKit.save(rule, "keyboard/$name")
                    faults += smallAreas("with the keyboard")
                }
            }
            bars(keyboard = true)
            // The whole button (its frame, not only its words), as one node of the merged tree.
            val b = rule.onAllNodes(hasText(S(button)) and hasClickAction())[0]
            if (b.fetchSemanticsNode().viewport() != null) runCatching { b.performScrollTo() }
            rule.waitForIdle()
            faults += covers(b.fetchSemanticsNode(), "the ${S(button)} button")
            CaptureKit.save(rule, "keyboard/$name-button")
        }
        hold.complete(Unit)
        assertEquals(emptyList(), faults, name)
    }
}
