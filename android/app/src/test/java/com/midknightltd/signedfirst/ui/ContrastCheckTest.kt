package com.midknightltd.signedfirst.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertTrue

/**
 * Drawn text stands out from what is behind it, measured on the pixels (CaptureKit.contrastProblems, part of
 * layoutProblems, which ScreensTest runs on every screen). A palette test checks only the pairs it lists.
 */
@RunWith(RobolectricTestRunner::class)
class ContrastCheckTest {
    @get:Rule val rule = createComposeRule()

    /** The check catches what it is for: pale words on white are named, dark words on white are not. */
    @Test fun aPlantedPaleTextIsNamed() {
        rule.setContent {
            Column(Modifier.background(Color.White)) {
                Text("Pale words", color = Color(0xFFCDEFE6))
                Text("Dark words", color = Color(0xFF0B2233))
                Text("Gone words", color = Color.White)
                Text("!", color = Color(0xFF0B2233))
            }
        }
        val named = CaptureKit.contrastProblems(rule)
        assertTrue(named.size == 2 && "Pale words" in named[0] && "Gone words" in named[1],
            "the pale and the white on white words are named, the dark words and the dark \"!\" are not: $named")
    }
}
