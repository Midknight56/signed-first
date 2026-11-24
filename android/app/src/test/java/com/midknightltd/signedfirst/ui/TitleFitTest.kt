package com.midknightltd.signedfirst.ui

import androidx.compose.material3.Text
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import com.midknightltd.signedfirst.logic.TestShared
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// A screen title never breaks inside a word: at 320 dp with the largest text it gets smaller until its longest word fits.
@RunWith(RobolectricTestRunner::class)
class TitleFitTest {
    @get:Rule val rule = createComposeRule()

    private fun lines(title: String): TextLayoutResult {
        TestShared.install()
        rule.setContent { ScreenScaffold(title = title, onBack = {}) { Text("body") } }
        val out = mutableListOf<TextLayoutResult>()
        rule.onNodeWithText(title).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!.invoke(out)
        return out.single()
    }

    @Config(qualifiers = "w320dp-h640dp", fontScale = 2f)
    @Test fun aLongWordStaysWhole() {
        val layout = lines("Reimbursements")
        assertEquals(1, layout.lineCount, "the word broke over ${layout.lineCount} lines")
    }

    @Config(qualifiers = "w320dp-h640dp", fontScale = 2f)
    @Test fun twoWordsMayWrapBetweenThem() {
        val layout = lines("Air Passenger")
        for (i in 0 until layout.lineCount) {
            val end = layout.getLineEnd(i, visibleEnd = true)
            assertTrue(end == "Air Passenger".length || "Air Passenger"[end] == ' ' || "Air Passenger"[end - 1] == ' ', "line $i ends inside a word")
        }
    }

    @Test fun aShortTitleKeepsItsSize() {
        val layout = lines("Home")
        assertEquals(32f, layout.layoutInput.style.fontSize.value, 0.01f)
    }
}
