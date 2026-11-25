package com.midknightltd.signedfirst.ui

import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.midknightltd.signedfirst.R

// Bundled fonts (res/font, SIL OFL 1.1, see third_party/NOTICES.md): Barlow Condensed for titles, Barlow for the rest.
object Faces {
    val title = FontFamily(Font(R.font.barlow_condensed_semibold, FontWeight.SemiBold))
    val body = FontFamily(
        Font(R.font.barlow_regular, FontWeight.Normal),
        Font(R.font.barlow_medium, FontWeight.Medium),
        Font(R.font.barlow_semibold, FontWeight.SemiBold),
    )
}

object Type {
    val title get() = TextStyle(
        fontFamily = Faces.title,
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        color = Tokens.ink,
    )
    val titleLarge get() = TextStyle(
        fontFamily = Faces.title,
        fontWeight = FontWeight.SemiBold,
        fontSize = 26.sp,
        lineHeight = 32.sp,
        color = Tokens.ink,
    )
    val heading get() = TextStyle(
        fontFamily = Faces.body,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        color = Tokens.ink,
    )
    val body get() = TextStyle(
        fontFamily = Faces.body,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        color = Tokens.ink,
    )
    val bodyStrong get() = body.copy(fontWeight = FontWeight.SemiBold)
    val small get() = TextStyle(
        fontFamily = Faces.body,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        color = Tokens.inkSoft,
    )
    val label get() = TextStyle(
        fontFamily = Faces.body,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 20.sp,
        color = Tokens.ink,
    )
    /** Money sits right in Barlow Condensed with tabular figures, in every row (redesign of 24 Nov 2026). */
    val money get() = TextStyle(
        fontFamily = Faces.title,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 23.sp,
        fontFeatureSettings = "tnum",
        color = Tokens.ink,
    )
    val moneyLarge get() = TextStyle(
        fontFamily = Faces.title,
        fontWeight = FontWeight.SemiBold,
        fontSize = 30.sp,
        lineHeight = 33.sp,
        fontFeatureSettings = "tnum",
        color = Tokens.ink,
    )
    val moneyBig get() = TextStyle(
        fontFamily = Faces.title,
        fontWeight = FontWeight.SemiBold,
        fontSize = 44.sp,
        lineHeight = 46.sp,
        fontFeatureSettings = "tnum",
        color = Tokens.ink,
    )
    /** A button's words: Barlow 600 at 17. */
    val button get() = TextStyle(
        fontFamily = Faces.body,
        fontWeight = FontWeight.SemiBold,
        fontSize = 17.sp,
        lineHeight = 20.sp,
        color = Tokens.ink,
    )
    /** A tab's label: Barlow 500 at 13. */
    val tab get() = TextStyle(
        fontFamily = Faces.body,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 14.sp,
        color = Tokens.ink,
    )
    /** A style made smaller or larger by [factor]: its size and its line height together. */
    fun scaled(style: TextStyle, factor: Float): TextStyle = style.copy(fontSize = style.fontSize * factor, lineHeight = style.lineHeight * factor)
    /**
     * A tab label. At a large text size (the tabs two by two) it is the board's 13 and grows with the text in full. Below
     * that (four in a row) it grows up to 1.1 times, so a long label still fits a 320 dp phone.
     */
    fun tabFit(scale: Float): TextStyle =
        if (scale > 1.3f) tab.copy(fontSize = 13.sp, lineHeight = 16.sp)
        else tab.copy(fontSize = tab.fontSize * (minOf(scale, 1.1f) / scale))
    /** A row's name (a job, a change order, a line): Barlow 600 at 19. */
    val rowName get() = heading.copy(fontSize = 19.sp, lineHeight = 24.sp)
    /** A quiet line under a name: 15. */
    val meta get() = small.copy(fontSize = 15.sp, lineHeight = 20.sp)
    /** The words of a row: 17. */
    val rowText get() = small.copy(fontSize = 17.sp, lineHeight = 22.sp)
    /** The client's note on the sign screen: 22. */
    val noteBody get() = body.copy(fontSize = 22.sp, lineHeight = 31.sp)
    /** The approval line on the sign screen: 22, 600. */
    val approval get() = heading.copy(fontSize = 22.sp, lineHeight = 28.sp)
    /** The days beside the big amount: Barlow Condensed 22. */
    val daysBeside get() = heading.copy(fontFamily = Faces.title, fontSize = 22.sp)
    /** The big amount inside a sentence (Now $48,626.96): Barlow Condensed 44 with tabular figures. */
    val moneyBigSpan get() = SpanStyle(fontFamily = Faces.title, fontSize = 44.sp, fontFeatureSettings = "tnum")
    /** The icon size: 22 sp, and 17.6 sp (80%) inside a chip. */
    val iconSize get() = 22.sp
    val iconSizeChip get() = 17.6.sp
    val monoSmall get() = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        color = Tokens.inkSoft,
    )
    val backMark get() = title.copy(fontSize = 28.sp)
    val chip get() = label.copy(fontSize = 14.sp, lineHeight = 17.sp)
}
