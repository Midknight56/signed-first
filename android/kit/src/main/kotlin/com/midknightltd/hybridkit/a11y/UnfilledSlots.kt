package com.midknightltd.hybridkit.a11y

/**
 * Unfilled string slots: a "{language}" that reaches a screen means a string was shown before its value was put in.
 * The same rule as web (`unfilledSlots`, layout_gate) and iPhone (HybridKitTesting `UnfilledSlots`).
 *
 * A screen test passes every text and content description it can read. With Compose:
 * ```
 * val texts = rule.onAllNodes(isRoot()).fetchSemanticsNodes().flatMap { root ->
 *     generateSequence(listOf(root)) { l -> l.flatMap { it.children }.ifEmpty { null } }.flatten()
 *         .flatMap { (it.config.getOrNull(SemanticsProperties.Text)?.map { t -> t.text } ?: emptyList()) +
 *             (it.config.getOrNull(SemanticsProperties.ContentDescription) ?: emptyList()) +
 *             listOfNotNull(it.config.getOrNull(SemanticsProperties.EditableText)?.text) }
 * }
 * UnfilledSlots.assertNone(texts, "S18 copy")
 * ```
 */
object UnfilledSlots {
    /** A slot: a name of letters and underscores in braces. "{a: 1}", "{}" and "{1}" are not slots. */
    val SLOT = Regex("\\{[a-zA-Z_]+\\}")

    /** Each distinct slot in the text, in order. */
    fun find(text: String): List<String> = SLOT.findAll(text).map { it.value }.distinct().toList()

    /** One line per slot found in the screen's texts: "<where>: shows the unfilled slot "{x}"". */
    fun faults(texts: List<String>, where: String): List<String> =
        find(texts.joinToString("\n")).map { "$where: shows the unfilled slot \"$it\"" }

    /** Fails when the screen's texts hold an unfilled slot. */
    fun assertNone(texts: List<String>, where: String) {
        val found = find(texts.joinToString("\n"))
        if (found.isNotEmpty()) {
            throw AssertionError("$where shows the unfilled slot ${found.joinToString(", ") { "\"$it\"" }}: a string was shown before its value was put in")
        }
    }
}
