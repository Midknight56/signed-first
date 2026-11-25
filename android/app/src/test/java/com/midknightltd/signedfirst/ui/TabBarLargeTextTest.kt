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
// every label at full size: its 13 grows with the text, to 26 dp at 200%. So: two rows of two, every label at least that
// size, none cut short, and none broken inside a word.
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
                val density = r.layoutInput.density
                val drawn = with(density) { r.layoutInput.style.fontSize.toPx() } / density.density
                assertTrue(drawn >= 25.9f, "\"$title\" is drawn at $drawn dp, the board draws it at 26")
                assertTrue((0 until r.lineCount).none { r.isLineEllipsized(it) }, "\"$title\" is cut short")
                val text = r.layoutInput.text.text
                for (i in 0 until r.lineCount - 1) {
                    val end = r.getLineEnd(i, visibleEnd = false)
                    assertTrue(!(end in 1 until text.length && text[end - 1].isLetterOrDigit() && text[end].isLetterOrDigit()), "\"$title\" breaks inside a word at $end")
                }
            }
        } finally { LinearFont.off() }
    }
}
