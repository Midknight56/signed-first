package com.midknightltd.signedfirst.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Palette A, "Duplicate book" (spec 11): cream paper, navy ink, a yellow copy and a red stamp, and since the redesign of
 * 24 Nov 2026 a dark set: carbon navy with paper coloured ink. Yellow and the stamp keep their jobs.
 * No grey anywhere: quiet text is a lighter navy, rules are form blue.
 * Each colour reads [dark] when it is asked for, and [dark] is state, so a screen that draws one redraws when the phone
 * changes between light and dark. SignedApp sets it from the phone's setting.
 */
object Tokens {
    /** True when the phone is in dark mode. SignedApp writes it. */
    var dark by mutableStateOf(false)

    private fun pick(light: Long, night: Long): Color = Color(((if (dark) night else light) or (0xFFL shl 24)).toInt())

    val paper get() = pick(0xFBF7EE, 0x0F1B28)
    val sheet get() = pick(0xFFFFFF, 0x182A3D)
    val ink get() = pick(0x16324F, 0xF4EFE1)
    /** Secondary text: solid navy, not an opacity. 6.9 to 1 contrast on paper. */
    val inkSoft get() = pick(0x3E5873, 0xAFC0D1)
    val inkFaint get() = ink.copy(alpha = 0.28f)
    /** The hint words in an empty text box: navy at 70% on white, 5.1 to 1, lighter than typed words (the 28% navy read 1.7). */
    val placeholder get() = pick(0x5C7084, 0x8DA2B8)
    val copy get() = pick(0xF6D55C, 0xF6D55C)
    /** Words on the yellow copy: navy in both modes. */
    val onCopy get() = pick(0x16324F, 0x16324F)
    val copyWash get() = pick(0xFCF1BF, 0x3A3314)
    val stamp get() = pick(0xC8372D, 0xFF9385)
    val stampWash get() = pick(0xFBEBEA, 0x3D2226)
    /** Green for signed: 4.75 to 1 on its own wash, 5.6 under white words (ThemeContrastTest). */
    val pencil get() = pick(0x2A7454, 0x84D9B0)
    val pencilWash get() = pick(0xDDF0E6, 0x1F3B30)
    val rule get() = pick(0x9DB7D5, 0x3F5D7E)
    val ruleWash get() = pick(0xE4EDF7, 0x223850)
    val refused get() = pick(0xF4B6C2, 0x5B2A38)
    /** A disabled control, never grey: the rule blue at 55% on the paper (web --off-fill), navy words at 8.7 to 1. */
    val offFill get() = pick(0xC7D4E0, 0x293F57)

    // Spacing rules: 16 from screen edges, 12 between controls, 8 inside padding, 48 minimum touch target
    val edge = 16.dp
    val gap = 12.dp
    val pad = 8.dp
    val touch = 48.dp
    /** A row, a tab: at least 56 tall. */
    val rowMin = 56.dp
    /** The hairline between rows and lines. */
    val hair = 1.dp
    /** The widest the business name may be in the header (it wraps to two lines). */
    val leadMax = 200.dp
    /** The box of an icon vector. */
    val iconBox = 24.dp
    /** Filled and outlined buttons (the board: 52). */
    val bigButton = 52.dp
    val corner = 4.dp
    val tight = 6.dp
    val nudge = 4.dp
    val none = 0.dp
    val dot = 10.dp
    val hero = 24.dp
    val emptyPad = 40.dp
    val outline = 2.dp
}
