package com.midknightltd.hybridkit.a11y

import kotlin.test.Test
import kotlin.test.assertEquals

/** WCAG 2.2 contrast (1.4.3): 4.5 to 1 for normal text, 3 to 1 for large text. The numbers are WCAG's own formula. */
class ContrastTest {
    private val white = 0xFFFFFFFF.toInt()
    private val black = 0xFF000000.toInt()

    @Test fun ratiosMatchTheWcagFormula() {
        assertEquals("21.00", "%.2f".format(Contrast.ratio(black, white)))
        assertEquals("1.00", "%.2f".format(Contrast.ratio(white, white)))
        assertEquals("4.54", "%.2f".format(Contrast.ratio(0xFF767676.toInt(), white)))
        assertEquals("4.48", "%.2f".format(Contrast.ratio(0xFF777777.toInt(), white)))
        assertEquals(Contrast.ratio(black, white), Contrast.ratio(white, black), "the order does not matter")
    }

    @Test fun faultsNameEachPairUnderItsFloor() {
        val pairs = listOf(
            Contrast.Pair("grey 767676 on white", 0xFF767676.toInt(), white),
            Contrast.Pair("grey 777777 on white", 0xFF777777.toInt(), white),
            Contrast.Pair("large grey 949494 on white", 0xFF949494.toInt(), white, large = true),
            Contrast.Pair("large grey 959595 on white", 0xFF959595.toInt(), white, large = true),
        )
        assertEquals(
            // 4.478 and 2.995, cut to 2 places so a fault never prints as its floor.
            listOf("grey 777777 on white: 4.47, needs 4.5", "large grey 959595 on white: 2.99, needs 3.0"),
            Contrast.faults(pairs),
        )
    }

    @Test fun overMixesAColourOnItsBackground() {
        assertEquals(0xFF808080.toInt(), Contrast.over(white, black, 0.5f), "half white on black, rounded")
        assertEquals(white, Contrast.over(white, black, 1f))
        assertEquals(black, Contrast.over(white, black, 0f))
    }

    /** Found in an app audit: a 28% navy placeholder read as solid navy (12 to 1) when it looks like 1.72 to 1. */
    @Test fun aSeeThroughTextIsMixedOverItsBackgroundAndASeeThroughBackgroundIsAFault() {
        val navy28 = (0x47 shl 24) or 0x1B2A4A
        val white = 0xFFFFFFFF.toInt()
        val f = Contrast.faults(listOf(Contrast.Pair("placeholder", navy28, white)))
        kotlin.test.assertEquals(1, f.size)
        kotlin.test.assertTrue(f.single().startsWith("placeholder: 1."), f.single())
        val wash = Contrast.faults(listOf(Contrast.Pair("on wash", 0xFF000000.toInt(), (0x20 shl 24) or 0xFF0000)))
        kotlin.test.assertEquals(listOf("on wash: the background is see-through; mix it with Contrast.over first"), wash)
    }
}
