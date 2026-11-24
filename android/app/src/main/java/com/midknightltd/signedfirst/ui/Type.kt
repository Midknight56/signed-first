package com.midknightltd.signedfirst.ui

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
    val money get() = TextStyle(
        fontFamily = Faces.body,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        color = Tokens.ink,
    )
    val moneyLarge get() = TextStyle(
        fontFamily = Faces.body,
        fontWeight = FontWeight.SemiBold,
        fontSize = 28.sp,
        lineHeight = 34.sp,
        color = Tokens.ink,
    )
    val monoSmall get() = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        color = Tokens.inkSoft,
    )
    val backMark get() = title.copy(fontSize = 28.sp)
    val chip get() = label.copy(fontSize = 13.sp)
}
