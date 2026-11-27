package com.midknightltd.signedfirst.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import com.midknightltd.signedfirst.logic.TestShared
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertTrue

// Back keeps 12 dp from the sync chip. The header row spreads them apart with no gap of its own, so when they only
// just fit on one row they met. Checked at 320 dp with a true 200% text size, for every length of sync words.
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w320dp-h640dp", fontScale = 2f)
class HeaderGapTest {
    @get:Rule val rule = createComposeRule()

    @Test fun backAndTheSyncChipKeep12DpBetween() {
        TestShared.install()
        LinearFont.on(2f)
        try { walk() } finally { LinearFont.off() }
    }

    private fun walk() {
        val full = "Saved on this device a moment ago"
        var words by mutableStateOf(full.take(1))
        rule.setContent { TopBar(title = "Jobs", onBack = {}, syncWords = words, onSyncClick = {}) }
        val d = rule.density.density
        for (n in 1..full.length) {
            rule.runOnIdle { words = full.take(n) }
            val back = rule.onNodeWithTag("btn:back").fetchSemanticsNode().boundsInRoot
            val chip = rule.onNode(hasText(full.take(n), substring = true)).fetchSemanticsNode().boundsInRoot
            val sameRow = chip.top < back.bottom && chip.bottom > back.top
            if (sameRow) assertTrue((chip.left - back.right) / d >= 11.5f, "\"${full.take(n)}\": the chip is ${(chip.left - back.right) / d} dp from Back")
        }
    }
}
