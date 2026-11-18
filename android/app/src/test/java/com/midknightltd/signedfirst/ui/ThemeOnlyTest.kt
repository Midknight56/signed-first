package com.midknightltd.signedfirst.ui

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Screens take every colour, type size, shape and spacing from the theme files (Tokens.kt, Type.kt, Components.kt,
 * Garments.kt), so a redesign is a theme swap. This fails on a raw colour or a literal dp or sp in a screen file.
 */
class ThemeOnlyTest {
    private val dir = File("src/main/java/com/midknightltd/signedfirst/ui")
    private val themeFiles = setOf("Tokens.kt", "Type.kt", "Components.kt", "Strings.kt", "Dates.kt")
    private val raw = listOf(
        Regex("""Color\(0x""") to "raw colour",
        Regex("""Color\.(Red|Blue|Green|Black|White|Gray|Yellow|Cyan|Magenta|DarkGray|LightGray)\b""") to "named colour",
        Regex("""\b\d+(\.\d+)?\.dp\b""") to "literal dp",
        Regex("""\b\d+(\.\d+)?\.sp\b""") to "literal sp",
        Regex("""RoundedCornerShape\(\s*\d""") to "literal shape",
        Regex("""fontSize\s*=""") to "font size outside Type.kt",
    )

    @Test fun screensUseOnlyTheTheme() {
        val files = dir.listFiles { f -> f.extension == "kt" && f.name !in themeFiles }.orEmpty()
        assertTrue(files.size >= 6, "screen files found: ${files.map { it.name }}")
        val hits = files.flatMap { f ->
            f.readLines().withIndex().flatMap { (i, line) ->
                val code = line.substringBefore("//")
                raw.filter { (re, _) -> re.containsMatchIn(code) }.map { (_, why) -> "${f.name}:${i + 1} $why: ${line.trim()}" }
            }
        }
        assertTrue(hits.isEmpty(), "${hits.size} raw values in screen files:\n" + hits.joinToString("\n"))
    }
}
