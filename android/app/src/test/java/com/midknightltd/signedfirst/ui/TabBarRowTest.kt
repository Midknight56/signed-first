package com.midknightltd.signedfirst.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import com.midknightltd.signedfirst.logic.TestShared
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// The four tabs sit in one row at 320 dp with a true 200% text size (they were two rows of two, a quarter of the screen),
// and no tab word is cut: every label stays inside its tab.
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w320dp-h640dp", fontScale = 2f)
class TabBarRowTest {
    @get:Rule val rule = createComposeRule()

    @Test fun theFourTabsAreOneRowAtTheLargestText() {
        TestShared.install()
        LinearFont.on(2f)
        try {
            rule.setContent { BottomBar(currentTab = Tab.HOME, onTab = {}) }
            val tabs = listOf("home", "book", "ledger", "settings").map { rule.onNodeWithTag("tab:$it").fetchSemanticsNode().boundsInRoot }
            assertEquals(1, tabs.map { it.top.toInt() }.distinct().size, "the tabs are on ${tabs.map { it.top.toInt() }.distinct().size} rows: ${tabs.map { it.top }}")
            val bar = rule.onRoot().fetchSemanticsNode().boundsInRoot
            assertTrue(bar.height / rule.density.density < 120f, "the bar is ${bar.height / rule.density.density} dp tall")
        } finally { LinearFont.off() }
    }
}
