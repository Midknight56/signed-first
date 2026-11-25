package com.midknightltd.signedfirst.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextLayoutResult
import com.midknightltd.signedfirst.logic.TestShared
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// The board draws the four tabs two by two at 320 dp with a true 200% text size (Home, Price book / Ledger, Settings), with
// every label at full size. So: two rows of two, no label smaller than the tab size the board uses at large text (1.1 times
// the tab size), and no label breaks inside a word.
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w320dp-h640dp", fontScale = 2f)
class TabBarLargeTextTest {
    @get:Rule val rule = createComposeRule()

    @Test fun theFourTabsAreTwoByTwoWithFullSizeLabelsAndNoBrokenWord() {
        TestShared.install()
        LinearFont.on(2f)
        try {
            rule.setContent { BottomBar(currentTab = Tab.HOME, onTab = {}) }
            val names = listOf("home", "book", "ledger", "settings")
            val b = names.map { rule.onNodeWithTag("tab:$it").fetchSemanticsNode().boundsInRoot }
            assertEquals(b[0].top, b[1].top, "Home and Price book share a row")
            assertEquals(b[2].top, b[3].top, "Ledger and Settings share a row")
            assertTrue(b[2].top > b[0].top, "the second pair is under the first")
            for (title in listOf(S("home.title"), S("book.title"), S("ledger.title"), S("settings.title"))) {
                val node = rule.onAllNodes(hasText(title), useUnmergedTree = true).fetchSemanticsNodes().first()
                val layouts = mutableListOf<TextLayoutResult>()
                node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
                val r = layouts.first()
                val drawn = r.layoutInput.style.fontSize.value * r.layoutInput.density.fontScale
                assertTrue(drawn >= Type.tab.fontSize.value * 1.09f, "\"$title\" is drawn at $drawn, under the full size ${Type.tab.fontSize.value * 1.1f}")
                val text = r.layoutInput.text.text
                for (i in 0 until r.lineCount - 1) {
                    val end = r.getLineEnd(i, visibleEnd = false)
                    assertTrue(!(end in 1 until text.length && text[end - 1].isLetterOrDigit() && text[end].isLetterOrDigit()), "\"$title\" breaks inside a word at $end")
                }
            }
        } finally { LinearFont.off() }
    }
}
