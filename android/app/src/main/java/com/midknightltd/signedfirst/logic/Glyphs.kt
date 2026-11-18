package com.midknightltd.signedfirst.logic

/**
 * V57 (spec Fonts, line 2432): which characters the embedded Barlow can draw, read from the font's own cmap table
 * (formats 4 and 12, the ones TrueType fonts use for Unicode). Web asks fontkit the same question
 * (files.ts missingGlyphs). Pure Kotlin, so it runs in unit tests and on any Android version.
 */
class FontMap(bytes: ByteArray) {
    private val b = bytes
    private fun u16(o: Int) = ((b[o].toInt() and 0xFF) shl 8) or (b[o + 1].toInt() and 0xFF)
    private fun u32(o: Int) = (u16(o).toLong() shl 16 or u16(o + 2).toLong()).toInt()

    private var format4 = -1
    private var format12 = -1

    init {
        val tables = u16(4)
        var cmap = -1
        for (i in 0 until tables) {
            val rec = 12 + i * 16
            if (String(b, rec, 4, Charsets.US_ASCII) == "cmap") cmap = u32(rec + 8)
        }
        require(cmap >= 0) { "no cmap" }
        val subs = u16(cmap + 2)
        for (i in 0 until subs) {
            val rec = cmap + 4 + i * 8
            val platform = u16(rec)
            val encoding = u16(rec + 2)
            val off = cmap + u32(rec + 4)
            val unicode = platform == 0 || (platform == 3 && (encoding == 1 || encoding == 10))
            if (!unicode) continue
            when (u16(off)) {
                4 -> if (format4 < 0) format4 = off
                12 -> if (format12 < 0) format12 = off
            }
        }
        require(format4 >= 0 || format12 >= 0) { "no Unicode cmap" }
    }

    /** True when the font maps this code point to a real glyph (not glyph 0, the empty box). */
    fun has(codePoint: Int): Boolean = glyph(codePoint) != 0

    private fun glyph(cp: Int): Int {
        if (format12 >= 0) {
            val groups = u32(format12 + 12)
            for (g in 0 until groups) {
                val o = format12 + 16 + g * 12
                val start = u32(o)
                val end = u32(o + 4)
                if (cp in start..end) return u32(o + 8) + (cp - start)
            }
            return 0
        }
        if (cp > 0xFFFF) return 0
        val t = format4
        val segX2 = u16(t + 6)
        val ends = t + 14
        val starts = ends + segX2 + 2
        val deltas = starts + segX2
        val offsets = deltas + segX2
        for (s in 0 until segX2 / 2) {
            val end = u16(ends + s * 2)
            if (cp > end) continue
            val start = u16(starts + s * 2)
            if (cp < start) return 0
            val delta = u16(deltas + s * 2)
            val ro = u16(offsets + s * 2)
            if (ro == 0) return (cp + delta) and 0xFFFF
            val at = offsets + s * 2 + ro + (cp - start) * 2
            val g = u16(at)
            return if (g == 0) 0 else (g + delta) and 0xFFFF
        }
        return 0
    }
}

/**
 * The characters of these texts that would not print, in first seen order: control characters (never printed as
 * text) and characters the font cannot draw. A missing font (null) still refuses control characters.
 */
fun missingGlyphs(font: FontMap?, texts: List<String>): List<String> {
    val bad = LinkedHashSet<String>()
    for (s in texts) {
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            val ch = String(Character.toChars(cp))
            if (Character.getType(cp) == Character.CONTROL.toInt() || (font != null && !font.has(cp))) bad += ch
            i += Character.charCount(cp)
        }
    }
    return bad.toList()
}
