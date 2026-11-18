package com.midknightltd.signedfirst.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Palette A, "Duplicate book" (spec 11): cream paper, navy ink, a yellow copy and a red stamp.
 * No grey anywhere: quiet text is a lighter navy, rules are form blue.
 */
object Tokens {
    val paper = Color(0xFFFBF7EE)
    val sheet = Color(0xFFFFFFFF)
    val ink = Color(0xFF16324F)
    /** Secondary text: solid navy, not an opacity. 6.9 to 1 contrast on paper. */
    val inkSoft = Color(0xFF3E5873)
    val inkFaint = Color(0xFF16324F).copy(alpha = 0.28f)
    /** The hint words in an empty text box: navy at 70% on white, 5.1 to 1, lighter than typed words (the 28% navy read 1.7). */
    val placeholder = Color(0xFF5C7084)
    val copy = Color(0xFFF6D55C)
    val copyWash = Color(0xFFFCF1BF)
    val stamp = Color(0xC8372D.toInt() or (0xFF shl 24))
    val stampWash = Color(0xFFFBEBEA)
    /** Green for signed: 4.75 to 1 on its own wash, 5.6 under white words (ThemeContrastTest). */
    val pencil = Color(0x2A7454 or (0xFF shl 24))
    val pencilWash = Color(0xDDF0E6 or (0xFF shl 24))
    val rule = Color(0x9DB7D5 or (0xFF shl 24))
    val ruleWash = Color(0xE4EDF7 or (0xFF shl 24))
    val refused = Color(0xF4B6C2 or (0xFF shl 24))
    /** A disabled control, never grey: the rule blue at 55% on the paper (web --off-fill), navy words at 8.7 to 1. */
    val offFill = Color(0xFFC7D4E0)

    // Spacing rules: 16 from screen edges, 12 between controls, 8 inside padding, 48 minimum touch target
    val edge = 16.dp
    val gap = 12.dp
    val pad = 8.dp
    val touch = 48.dp
    val corner = 4.dp
    val tight = 6.dp
    val nudge = 4.dp
    val none = 0.dp
    val dot = 10.dp
    val hero = 24.dp
    val emptyPad = 40.dp
    val outline = 1.5.dp
}
