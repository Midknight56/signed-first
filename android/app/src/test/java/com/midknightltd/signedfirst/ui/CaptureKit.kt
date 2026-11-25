package com.midknightltd.signedfirst.ui

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onRoot
import java.io.File

/** The phones the screens must fit: small and common sizes from the last five years, in dp. */
data class Phone(val name: String, val w: Int, val h: Int, val fontScale: Float = 1f)

val PHONES = listOf(
    Phone("small-360x640", 360, 640),
    Phone("pixel4a-393x851", 393, 851),
    Phone("galaxyA51-412x915", 412, 915),
)

object CaptureKit {
    val dir: File = File(System.getProperty("captures.dir") ?: "build/captures")

    /**
     * The words on the screen that break inside themselves: a line ends between two letters or digits of one word, or a
     * number splits after its point or comma, read from each text's own layout, in every window. A long code (25 or more
     * letters and digits, a record code) may wrap.
     */
    fun brokenWords(rule: ComposeContentTestRule): List<String> {
        val out = mutableListOf<String>()
        val hasLayout = androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult)
        for (n in rule.onAllNodes(hasLayout, useUnmergedTree = true).fetchSemanticsNodes()) {
            val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            n.config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
            val r = layouts.firstOrNull() ?: continue
            val text = r.layoutInput.text.text
            for (i in 0 until r.lineCount - 1) {
                val end = r.getLineEnd(i, visibleEnd = false)
                if (end !in 1 until text.length) continue
                val inNumber = end >= 2 && text[end - 1] in ".," && text[end - 2].isDigit() && text[end].isDigit()
                if (!inNumber && (!text[end - 1].isLetterOrDigit() || !text[end].isLetterOrDigit())) continue
                var from = end
                while (from > 0 && text[from - 1].isLetterOrDigit()) from--
                var to = end
                while (to < text.length && text[to].isLetterOrDigit()) to++
                if (!inNumber && to - from >= 25) continue
                out += "\"${text.substring(maxOf(0, end - 14), end)}|${text.substring(end, minOf(text.length, end + 10))}\""
            }
        }
        return out.distinct()
    }

    fun save(rule: ComposeContentTestRule, name: String) {
        val bmp = rule.onRoot().captureToImage().asAndroidBitmap()
        val f = File(dir, "$name.png")
        f.parentFile?.mkdirs()
        f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /**
     * The layout rules, measured on the live tree, in dp. Each problem names the control.
     * Touch size at least 48; every control 16 from the screen's left and right edges; text inside its button with
     * 8 of padding on each side; controls never overlap; neighbours on one row at least 12 apart.
     */
    fun layoutProblems(rule: ComposeContentTestRule, widthDp: Int, density: Float): List<String> {
        val root = rule.onRoot(useUnmergedTree = true).fetchSemanticsNode()
        val out = mutableListOf<String>()
        val clickable = mutableListOf<SemanticsNode>()
        fun walk(n: SemanticsNode) {
            if (n.config.contains(SemanticsActions.OnClick) && n.boundsInRoot.width > 0) clickable += n
            n.children.forEach { walk(it) }
        }
        walk(root)
        fun dp(r: Rect) = Rect(r.left / density, r.top / density, r.right / density, r.bottom / density)
        fun name(n: SemanticsNode): String = n.config.getOrNull(SemanticsProperties.TestTag)
            ?: textOf(n) ?: n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString() ?: "node ${n.id}"
        val screen = dp(root.boundsInRoot)
        // The whole control, even the part a scroll edge hides: a control half under the footer is still 48 tall.
        fun whole(n: SemanticsNode): Rect = dp(Rect(n.positionInRoot, androidx.compose.ui.geometry.Size(n.size.width.toFloat(), n.size.height.toFloat())))
        for (n in clickable) {
            val seen = dp(n.boundsInRoot)
            if (seen.width <= 0f || seen.height <= 0f) continue
            val b = whole(n)
            val label = name(n)
            if (b.height < 47.5f || b.width < 47.5f) out += "$label: touch size ${b.width.toInt()}x${b.height.toInt()} (needs 48)"
            if (!inSideScroll(n) && (b.left < 15.5f || b.right > widthDp - 15.5f)) out += "$label: ${b.left.toInt()} / ${(widthDp - b.right).toInt()} from the edges (needs 16)"
            for (t in textNodes(n)) {
                val tb = whole(t)
                if (tb.width <= 0f) continue
                if (tb.left - b.left < 7.5f || b.right - tb.right < 7.5f) out += "$label: text ${(tb.left - b.left).toInt()} / ${(b.right - tb.right).toInt()} inside (needs 8)"
            }
        }
        val pairs = clickable.filter { dp(it.boundsInRoot).let { b -> b.bottom > screen.top && b.top < screen.bottom } }
        for (i in pairs.indices) for (j in i + 1 until pairs.size) {
            val a = pairs[i]; val c = pairs[j]
            if (isAncestor(a, c) || isAncestor(c, a)) continue
            val ra = dp(a.boundsInRoot); val rc = dp(c.boundsInRoot)
            val overlapX = minOf(ra.right, rc.right) - maxOf(ra.left, rc.left)
            val overlapY = minOf(ra.bottom, rc.bottom) - maxOf(ra.top, rc.top)
            if (overlapX > 0.5f && overlapY > 0.5f) out += "${name(a)} overlaps ${name(c)}"
            else if (overlapY > 0.5f && -overlapX < 11.5f) out += "${name(a)} and ${name(c)}: ${(-overlapX).toInt()} apart on one row (needs 12)"
            else if (overlapX > 0.5f && -overlapY < 11.5f) out += "${name(a)} and ${name(c)}: ${(-overlapY).toInt()} apart in one column (needs 12)"
        }
        // No raw date on screen: every date reads like "Tue 17 Nov".
        fun allText(n: SemanticsNode): List<String> = listOfNotNull(textOf(n)) + n.children.flatMap { allText(it) }
        for (t in allText(root)) if (Regex("""\b\d{4}-\d{2}-\d{2}""").containsMatchIn(t)) out += "raw date on screen: \"$t\""
        // No word key on screen: a missing key shows itself ("card.total"), so text shaped like a key is a gap.
        val keyLike = Regex("""^[a-zA-Z]+(\.[a-zA-Z0-9_]+)+$""")
        for (t in allText(root)) if (keyLike.matches(t.trim())) out += "word key on screen: \"$t\""
        out += contrastProblems(rule)
        return out.distinct()
    }

    /**
     * Accessibility rules, on the merged tree TalkBack reads. Each problem names the control.
     * Every control (tap, toggle, text field) has a spoken name. No text is cut off: no "..." and no line wider or
     * taller than its box (ScreensTest runs this at font size 200% too). Focus moves in reading order: within one
     * column, the next stop is never wholly above the last one.
     */
    /**
     * Unfilled string slots (kit UnfilledSlots, the same rule as web layout_gate): every text, content description and
     * typed value on every root (dialogs and sheets too); a "{name}" left in one means a string was shown before its
     * value was put in.
     */
    fun slotProblems(rule: ComposeContentTestRule, where: String): List<String> {
        val texts = rule.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().flatMap { root ->
            generateSequence(listOf(root)) { l -> l.flatMap { it.children }.ifEmpty { null } }.flatten()
                .flatMap {
                    (it.config.getOrNull(SemanticsProperties.Text)?.map { t -> t.text } ?: emptyList()) +
                        (it.config.getOrNull(SemanticsProperties.ContentDescription) ?: emptyList()) +
                        listOfNotNull(it.config.getOrNull(SemanticsProperties.EditableText)?.text)
                }.toList()
        }
        return com.midknightltd.hybridkit.a11y.UnfilledSlots.faults(texts, where)
    }

    fun a11yProblems(rule: ComposeContentTestRule, density: Float): List<String> {
        val root = rule.onRoot().fetchSemanticsNode()
        val out = mutableListOf<String>()
        val order = mutableListOf<SemanticsNode>()
        fun spoken(n: SemanticsNode): String = listOfNotNull(
            n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" "),
            n.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text },
            n.config.getOrNull(SemanticsProperties.EditableText)?.text,
        ).joinToString(" ").trim()
        fun tag(n: SemanticsNode) = n.config.getOrNull(SemanticsProperties.TestTag) ?: "node ${n.id}"
        fun visit(n: SemanticsNode) {
            val c = n.config
            val shown = n.boundsInRoot.width > 0f && n.boundsInRoot.height > 0f
            val control = c.contains(SemanticsActions.OnClick) || c.contains(SemanticsProperties.ToggleableState) ||
                c.contains(SemanticsActions.SetText)
            if (shown && control) {
                val name = spoken(n)
                if (name.none { it.isLetterOrDigit() }) out += "${tag(n)}: no spoken name for TalkBack (\"$name\")"
                else if (name.any { it in "‹›" }) out += "${tag(n)}: TalkBack reads a mark aloud (\"${name.take(40)}\")"
                val role = c.getOrNull(SemanticsProperties.Role)
                if ((role == androidx.compose.ui.semantics.Role.Tab || role == androidx.compose.ui.semantics.Role.RadioButton) &&
                    !c.contains(SemanticsProperties.Selected)
                ) out += "${tag(n)}: a $role that never says whether it is selected"
            }
            if (shown && (control || c.contains(SemanticsProperties.Text))) order += n
            if (shown && c.contains(SemanticsActions.GetTextLayoutResult)) {
                val results = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
                runCatching { c[SemanticsActions.GetTextLayoutResult].action?.invoke(results) }
                for (r in results) {
                    val mp = r.multiParagraph
                    // The paragraph is as wide as the space it was given, so measure each line's own width.
                    val widest = (0 until mp.lineCount).maxOfOrNull { mp.getLineRight(it) - mp.getLineLeft(it) } ?: 0f
                    val overW = (widest - r.size.width) / density
                    val overH = (mp.height - r.size.height) / density
                    val dots = mp.didExceedMaxLines || (0 until mp.lineCount).any { mp.isLineEllipsized(it) }
                    val text = r.layoutInput.text.text
                    // A word broken across two lines ("Whitfiel" / "d") is cut off for a reader at large font sizes.
                    val split = (0 until mp.lineCount - 1).any { i ->
                        val end = mp.getLineEnd(i, visibleEnd = true)
                        end in 1 until text.length && text[end - 1].isLetter() && text[end].isLetter()
                    }
                    if (split) out += "\"${text.take(40)}\": a word is broken across two lines"
                    if (dots || overW > 1f || overH > 1f) {
                        val why = when {
                            dots -> "ends in ... after ${mp.lineCount} line(s)"
                            overW > 1f -> "${"%.0f".format(overW)} dp wider than its box"
                            else -> "${"%.0f".format(overH)} dp taller than its box"
                        }
                        out += "\"${r.layoutInput.text.text.take(40)}\": text cut off ($why)"
                    }
                }
            }
            n.children.forEach { visit(it) }
        }
        visit(root)
        for (i in 1 until order.size) {
            val a = order[i - 1].boundsInRoot; val b = order[i].boundsInRoot
            val sameColumn = minOf(a.right, b.right) - maxOf(a.left, b.left) > 0f
            if (sameColumn && b.bottom <= a.top - density) {
                out += "focus goes up: \"${spoken(order[i - 1]).take(30)}\" then \"${spoken(order[i]).take(30)}\""
            }
        }
        return out.distinct()
    }

    /**
     * Drawn text stands out from what is behind it, measured on the pixels (WCAG 2.2 1.4.3): 4.5 to 1 or more, 3 to 1
     * for large text (24 sp, or 18.66 sp bold). The ground is the commonest colour in the text's box; the ink is the
     * colour there, seen on 3 pixels or more (any pixel when none is), that stands out most. Not measured: a control that is off, a text cut by a
     * scroll edge, and the screen behind an open sheet (a node tagged "sheet:..."). A palette test cannot catch a text
     * drawn in a colour no pair lists: "Ready to send." in a chip's fill on a white card was 1.05 to 1.
     */
    fun contrastProblems(rule: ComposeContentTestRule): List<String> {
        val root = rule.onRoot(useUnmergedTree = true).fetchSemanticsNode()
        val picture = rule.onRoot().captureToImage().asAndroidBitmap()
        fun all(n: SemanticsNode): List<SemanticsNode> = listOf(n) + n.children.flatMap { all(it) }
        val nodes = all(root)
        val sheet = nodes.lastOrNull { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("sheet:") == true }
        fun off(n: SemanticsNode): Boolean = n.config.contains(SemanticsProperties.Disabled) || n.parent?.let { off(it) } == true
        val out = mutableListOf<String>()
        for (n in if (sheet != null) all(sheet) else nodes) {
            val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            n.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
            val layout = layouts.firstOrNull() ?: continue
            val words = layout.layoutInput.text.text
            if (words.isBlank() || off(n)) continue
            val box = n.boundsInRoot
            if (box.height + 1 < n.size.height || box.width + 1 < n.size.width) continue
            val x0 = box.left.toInt().coerceAtLeast(0)
            val x1 = box.right.toInt().coerceAtMost(picture.width)
            val y0 = box.top.toInt().coerceAtLeast(0)
            val y1 = box.bottom.toInt().coerceAtMost(picture.height)
            if (x1 - x0 < 4 || y1 - y0 < 4) continue
            val seen = HashMap<Int, Int>()
            for (y in y0 until y1) for (x in x0 until x1) picture.getPixel(x, y).let { seen[it] = (seen[it] ?: 0) + 1 }
            val ground = seen.maxByOrNull { it.value }!!.key
            // A one letter text ("!") at a low test density is all edge pixels, none seen 3 times: then every colour
            // counts. Text drawn in the ground's own colour leaves only the ground, and reads 1 to 1.
            val others = seen.filterKeys { it != ground }
            val inks = others.filterValues { it >= 3 }.keys.ifEmpty { others.keys }
            val best = inks.maxOfOrNull { com.midknightltd.hybridkit.a11y.Contrast.ratio(it, ground) } ?: 1.0
            val style = layout.layoutInput.style
            val size = if (style.fontSize.isSp) style.fontSize.value else 14f
            val large = size >= 24f || (size >= 18.66f && (style.fontWeight?.weight ?: 400) >= 700)
            val needs = if (large) 3.0 else 4.5
            if (best < needs) out += "\"${words.take(40)}\": ${"%.2f".format(best)} to 1 (needs $needs)"
        }
        return out
    }

    /** True inside a row that scrolls sideways, where a control may run past the edge on purpose. */
    private fun inSideScroll(n: SemanticsNode): Boolean {
        var p = n.parent
        while (p != null) {
            if (p.config.contains(SemanticsProperties.HorizontalScrollAxisRange)) return true
            p = p.parent
        }
        return false
    }

    private fun textOf(n: SemanticsNode): String? = n.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }
    private fun textNodes(n: SemanticsNode): List<SemanticsNode> =
        n.children.flatMap { c -> (if (c.config.contains(SemanticsProperties.Text)) listOf(c) else emptyList()) + textNodes(c) }
    private fun isAncestor(a: SemanticsNode, c: SemanticsNode): Boolean {
        var p = c.parent
        while (p != null) {
            if (p.id == a.id) return true
            p = p.parent
        }
        return false
    }
}

/**
 * A true 200%: every size doubles, as on Android 13 and older and on the design board. Android 14 and newer scale large
 * text less than that (the system's nonlinear curve, held in Compose's FontScaleConverterFactory), so a unit test at
 * font scale 2.0 alone is the easier case. [on] swaps the curve for a straight line at [scale]; [off] puts it back.
 */
object LinearFont {
    private var saved: androidx.collection.SparseArrayCompat<androidx.compose.ui.unit.fontscaling.FontScaleConverter>? = null

    fun on(scale: Float) {
        if (scale < 1.05f) return
        val factory = androidx.compose.ui.unit.fontscaling.FontScaleConverterFactory
        saved = factory.sLookupTables
        val table = androidx.collection.SparseArrayCompat<androidx.compose.ui.unit.fontscaling.FontScaleConverter>()
        table.put((scale * 100f).toInt(), androidx.compose.ui.unit.fontscaling.FontScaleConverterTable(floatArrayOf(1f, 200f), floatArrayOf(scale, 200f * scale)))
        factory.sLookupTables = table
    }

    fun off() {
        saved?.let { androidx.compose.ui.unit.fontscaling.FontScaleConverterFactory.sLookupTables = it }
        saved = null
    }
}
