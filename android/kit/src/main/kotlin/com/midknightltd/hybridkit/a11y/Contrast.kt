package com.midknightltd.hybridkit.a11y

import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * WCAG 2.2 colour contrast (success criterion 1.4.3): normal text needs 4.5 to 1, large text 3 to 1. Colours are ARGB
 * Ints (Compose: `Color.toArgb()`); alpha is ignored, so mix a see-through colour first with [over].
 * An app's theme test lists its text and background pairs and asserts `faults(pairs)` is empty.
 */
object Contrast {
    const val NORMAL = 4.5
    const val LARGE = 3.0

    /** One text colour on one background. [large]: 18 pt, or 14 pt bold, and up. */
    data class Pair(val name: String, val text: Int, val background: Int, val large: Boolean = false)

    private fun channel(v: Int): Double {
        val c = v / 255.0
        return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    }

    /** Relative luminance, 0 (black) to 1 (white). */
    fun luminance(argb: Int): Double =
        0.2126 * channel((argb shr 16) and 0xFF) + 0.7152 * channel((argb shr 8) and 0xFF) + 0.0722 * channel(argb and 0xFF)

    /** The contrast ratio, 1 to 21. The order of the two colours does not matter. */
    fun ratio(a: Int, b: Int): Double {
        val x = luminance(a)
        val y = luminance(b)
        return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05)
    }

    /** The colour seen where [top] at [alpha] lies over [bottom]. */
    fun over(top: Int, bottom: Int, alpha: Float): Int {
        fun mix(shift: Int): Int {
            val t = (top shr shift) and 0xFF
            val b = (bottom shr shift) and 0xFF
            return (b + (t - b) * alpha).roundToInt().coerceIn(0, 255)
        }
        return (0xFF shl 24) or (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
    }

    /**
     * Each pair under its floor, as "name: 4.48, needs 4.5". Empty when every pair passes. The ratio is cut, not
     * rounded, to 2 places, so a fault never prints as its floor (2.995 shows 2.99, not 3.00).
     */
    fun faults(pairs: List<Pair>): List<String> = pairs.mapNotNull { p ->
        val r = ratio(p.text, p.background)
        val need = if (p.large) LARGE else NORMAL
        if (r < need) "${p.name}: ${"%.2f".format(java.util.Locale.ROOT, kotlin.math.floor(r * 100) / 100)}, needs $need" else null
    }
}
