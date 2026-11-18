package com.midknightltd.signedfirst.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.midknightltd.hybridkit.a11y.Contrast
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Every text colour on every fill the screens draw it on (Components.kt, Screens*.kt) is 4.5 to 1 or more, and a
 * failing pair is named. The ratio and the mixing are the kit's (hybridkit.a11y.Contrast, WCAG 2.2 1.4.3).
 * Not listed because no text sits on them: rule (lines, edges, the switch track), stampWash, inkFaint as a fill.
 */
class ThemeContrastTest {
    /** A see-through text colour is measured as it is seen: blended over its fill. */
    private fun pair(name: String, text: Color, background: Color): Contrast.Pair {
        val seen = if (text.alpha < 1f) Contrast.over(text.copy(alpha = 1f).toArgb(), background.toArgb(), text.alpha) else text.toArgb()
        return Contrast.Pair(name, seen, background.toArgb())
    }

    private fun buttonPairs(): List<Contrast.Pair> = PaperButtonKind.values().flatMap { kind ->
        listOf(true to false, true to true, false to false).map { (enabled, pressed) ->
            val l = paperButtonLook(kind, enabled, pressed)
            // A text button draws on the page behind it: paper.
            val bg = if (l.bg.alpha == 0f) Tokens.paper else l.bg
            pair("button $kind enabled=$enabled pressed=$pressed", l.fg, bg)
        }
    }

    private fun pairs(): List<Contrast.Pair> = buttonPairs() + listOf(
        pair("ink on paper", Tokens.ink, Tokens.paper),
        pair("ink on sheet", Tokens.ink, Tokens.sheet),
        pair("inkSoft on paper", Tokens.inkSoft, Tokens.paper),
        pair("inkSoft on sheet", Tokens.inkSoft, Tokens.sheet),
        pair("field placeholder on sheet", Tokens.placeholder, Tokens.sheet),
        pair("ErrorLine stamp on paper", Tokens.stamp, Tokens.paper),
        pair("ErrorLine stamp on sheet", Tokens.stamp, Tokens.sheet),
        pair("stamp box on sheet", Tokens.stamp, Tokens.sheet),
        pair("pill draft: ink on copy", Tokens.ink, Tokens.copy),
        pair("pill signed: sheet on pencil", Tokens.sheet, Tokens.pencil),
        pair("pill void: sheet on stamp", Tokens.sheet, Tokens.stamp),
        pair("pill declined: ink on refused", Tokens.ink, Tokens.refused),
        pair("suggestion pill: ink on copyWash", Tokens.ink, Tokens.copyWash),
        pair("chip solid: paper on ink", Tokens.paper, Tokens.ink),
        pair("chip copy: ink on copyWash", Tokens.ink, Tokens.copyWash),
        pair("chip pencil: pencil on pencilWash", Tokens.pencil, Tokens.pencilWash),
        pair("chip wash: ink on ruleWash", Tokens.ink, Tokens.ruleWash),
        pair("chip stamp: stamp on sheet", Tokens.stamp, Tokens.sheet),
        pair("chip outline: ink on sheet", Tokens.ink, Tokens.sheet),
        pair("check mark: sheet on ink", Tokens.sheet, Tokens.ink),
    )

    @Test fun everyTextAndFillPairIs45OrMoreAndAFailingPairIsNamed() {
        assertEquals(emptyList(), Contrast.faults(pairs()))
    }
}
