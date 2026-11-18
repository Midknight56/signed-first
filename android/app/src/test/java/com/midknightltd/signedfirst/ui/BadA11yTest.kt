package com.midknightltd.signedfirst.ui

import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The accessibility check must fail a screen that breaks each rule, or a green screen test proves nothing. */
@RunWith(RobolectricTestRunner::class)
class BadA11yTest {
    @get:Rule val rule = createComposeRule()

    @Test fun eachBrokenRuleIsNamed() {
        RuntimeEnvironment.setQualifiers("w360dp-h640dp-xxhdpi")
        rule.setContent {
            Column {
                BasicTextField("", {}, Modifier.width(200.dp).testTag("nameless"))
                Box(Modifier.size(48.dp).clickable {}.testTag("mark")) { Text("‹") }
                Box(Modifier.size(80.dp, 48.dp).clickable(role = Role.Tab) {}.testTag("tab")) { Text("Home") }
                Box(Modifier.size(200.dp, 48.dp).clickable {}.testTag("arrow")) { Text("Price book ›") }
                Text("A long line of words that cannot fit", Modifier.width(60.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("Whitfield basement", Modifier.width(70.dp), fontSize = 28.sp)
                Text("Below", Modifier.offset(y = 100.dp))
                Text("Above", Modifier.offset(y = (-200).dp))
            }
        }
        val p = CaptureKit.a11yProblems(rule, rule.density.density)
        assertTrue(p.any { it.startsWith("nameless: no spoken name") }, p.toString())
        assertTrue(p.any { it.startsWith("mark: no spoken name") }, p.toString())
        assertTrue(p.any { it.startsWith("arrow: TalkBack reads a mark") }, p.toString())
        assertTrue(p.any { it.startsWith("tab: a Tab that never says") }, p.toString())
        assertTrue(p.any { it.startsWith("\"A long line") && it.contains("ends in ...") }, p.toString())
        assertTrue(p.any { it.startsWith("\"Whitfield basement\": a word is broken") }, p.toString())
        assertTrue(p.any { it.startsWith("focus goes up") && it.contains("Above") }, p.toString())
    }

    @Test fun aCleanScreenHasNoProblems() {
        RuntimeEnvironment.setQualifiers("w360dp-h640dp-xxhdpi")
        rule.setContent {
            Column {
                Text("Title")
                Box(Modifier.size(200.dp, 48.dp).clickable {}.testTag("ok")) { Text("Price book") }
            }
        }
        assertEquals(emptyList(), CaptureKit.a11yProblems(rule, rule.density.density))
    }
}
