package com.midknightltd.hybridkit.text

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A phone model answered "1. **Circle**" and the screen showed the asterisks (Pixel, 25 Nov 2026). Model words are
 * shown as plain text: the marks go, the words stay. The same cases are in the web kit's plainAnswer.test.ts.
 */
class PlainAnswerTest {
    private val cases = listOf(
        "1. **Circle**\n2. **Square**" to "1. Circle\n2. Square",
        "__Bold__ and *soft* and _also_" to "Bold and soft and also",
        "***both***" to "both",
        // A real answer (25 Nov 2026): bold around one character paired with a later mark and left single stars.
        "**8** items expected. **7** items were returned. **1** Battery charger was missing." to "8 items expected. 7 items were returned. 1 Battery charger was missing.",
        "__a__ and __bc__, ~~d~~ and ~~ef~~" to "a and bc, d and ef",
        "# Title\n## Sub" to "Title\nSub",
        "* one\n- two\n+ three" to "• one\n• two\n• three",
        "Use `code` here" to "Use code here",
        "See [the guide](https://example.com/a) now" to "See the guide now",
        "~~old~~ new" to "old new",
        "> quoted" to "quoted",
        "```\nline\n```" to "line",
        // Not marks: left as they are.
        "snake_case_name and 2 * 3 = 6, 5 * 4 * 3" to "snake_case_name and 2 * 3 = 6, 5 * 4 * 3",
        "#hashtag and -5 degrees" to "#hashtag and -5 degrees",
        "A plain answer." to "A plain answer.",
    )

    @Test fun marksGoWordsStay() {
        for ((given, shown) in cases) assertEquals(shown, plainAnswer(given), given)
    }
}
