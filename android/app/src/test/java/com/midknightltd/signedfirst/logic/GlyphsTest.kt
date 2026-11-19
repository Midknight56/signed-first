package com.midknightltd.signedfirst.logic

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** V57 (spec 9.8, line 3315; Fonts, line 2432). Web: tests/unit/glyphs.test.ts, same cases. */
class GlyphsTest {
    private val font = FontMap(File("src/main/assets/fonts/Barlow-Regular.ttf").readBytes())

    @Test fun v57AccentedNamesPoundEuroAndSquareMetresPrint() {
        assertEquals(emptyList(), missingGlyphs(font, listOf("Renée Côté", "Patch 12 m² of drywall", "£40 and €35")))
    }

    @Test fun v57AControlCharacterIsRefused() {
        assertEquals(listOf("\u0007"), missingGlyphs(font, listOf("Bell\u0007 wire")))
        assertEquals(listOf("\u0000"), missingGlyphs(font, listOf("Null\u0000 here")))
    }

    @Test fun v57ACharacterTheFontLacksIsNamed() {
        assertEquals(listOf("☃"), missingGlyphs(font, listOf("Snow ☃ guard")))
        assertEquals(listOf("\uD83D\uDD27"), missingGlyphs(font, listOf("Wrench \uD83D\uDD27 here")), "a character outside the first plane is one character")
    }
}
