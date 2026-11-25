package com.midknightltd.signedfirst.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.logic.TestShared
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertTrue

// Setup at 320 dp with a true 200% text size: a field's label and its letter counter ("Tax name" and "3/12") never run
// together on one line. When they share a row they keep 8 dp between them; at this size they stack.
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w320dp-h640dp", fontScale = 2f)
class SetupLabelsTest {
    @get:Rule val rule = createComposeRule()

    @Test fun aLabelAndItsCounterDoNotRunTogether() {
        TestShared.install()
        LinearFont.on(2f)
        try {
            val w = DebugWorld(CoroutineScope(SupervisorJob() + Dispatchers.Main))
            runBlocking { w.core.start() }
            rule.setContent { SetupScreen(w.core, fromSettings = false) {} }
            rule.waitForIdle()
            val d = rule.density.density
            val counters = rule.onAllNodes(isCounter).fetchSemanticsNodes()
            assertTrue(counters.size >= 2, "the setup screen shows its counters (found ${counters.size})")
            val texts = rule.onAllNodes(hasText("", substring = true)).fetchSemanticsNodes()
            for (c in counters) {
                val cb = c.boundsInRoot
                for (t in texts) {
                    val tb = t.boundsInRoot
                    if (tb == cb || tb.width <= 0f || tb.height <= 0f) continue
                    val sameRow = tb.top < cb.bottom && tb.bottom > cb.top
                    val left = tb.right <= cb.left + 1f && tb.right > cb.left - 200f * d
                    // only a short label can run into the counter; a field's whole box is not a label
                    if (sameRow && left && tb.height < cb.height * 2.5f) assertTrue((cb.left - tb.right) / d >= 7.5f, "a label ends ${(cb.left - tb.right) / d} dp before its counter")
                }
            }
            // The tax name and tax rate fields: each has its box (48 dp or more) and the second is under the first.
            rule.onNodeWithTag("field:taxName").performScrollTo()
            rule.onNodeWithTag("field:taxRate").performScrollTo()
            val name = rule.onNodeWithTag("field:taxName").fetchSemanticsNode().boundsInRoot
            val rate = rule.onNodeWithTag("field:taxRate").fetchSemanticsNode().boundsInRoot
            assertTrue(name.height / d >= 47.5f, "the tax name box is ${name.height / d} dp high")
            assertTrue(rate.height / d >= 47.5f, "the tax rate box is ${rate.height / d} dp high")
            assertTrue(rate.top >= name.bottom - 1f, "the two fields sit side by side at the largest text (name ${name.top}..${name.bottom}, rate ${rate.top})")
        } finally { LinearFont.off() }
    }
}

private val isCounter = SemanticsMatcher("a letter counter such as 3/12") { node ->
    node.config.getOrNull(SemanticsProperties.Text)?.any { Regex("""\d+/\d+""").matches(it.text) } == true
}
