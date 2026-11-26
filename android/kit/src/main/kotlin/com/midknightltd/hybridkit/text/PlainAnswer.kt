package com.midknightltd.hybridkit.text

/**
 * A model's words as plain text, for any place a screen shows them. Phone and cloud models write markdown ("1. **Circle**"),
 * and a screen drew the marks (Pixel, 25 Nov 2026). The marks go and the words stay: bold, italic, strike and code marks,
 * heading and quote marks at a line's start, link targets, and fence lines; a bullet becomes "•". A mark needs words
 * against it on its inner side, so snake_case, "2 * 3" and "#tag" stay as written. The web kit's plainAnswer is the same
 * rules. A pair takes as few words as can be, so a pair around one character closes at its own end mark.
 */
fun plainAnswer(text: String): String = text
    .split('\n')
    .filterNot { FENCE.containsMatchIn(it) }
    .joinToString("\n") { line ->
        STEPS.fold(line) { s, (re, to) -> re.replace(s, to) }
    }

private val FENCE = Regex("""^\s*```""")

private val STEPS = listOf(
    Regex("""^\s{0,3}#{1,6}\s+""") to "",
    Regex("""^\s*>\s?""") to "",
    Regex("""^(\s*)[*+-]\s+""") to "$1• ",
    Regex("""\[([^\]]+)\]\([^)\s]+\)""") to "$1",
    Regex("""`([^`]+)`""") to "$1",
    Regex("""(\*\*\*|___)(\S(?:.*?\S)??)\1""") to "$2",
    Regex("""(\*\*|__)(\S(?:.*?\S)??)\1""") to "$2",
    Regex("""~~(\S(?:.*?\S)??)~~""") to "$1",
    Regex("""(^|[^\w*])\*(\S(?:[^*]*?\S)?)\*(?![\w*])""") to "$1$2",
    Regex("""(^|[^\w_])_(\S(?:[^_]*?\S)?)_(?![\w_])""") to "$1$2",
)
