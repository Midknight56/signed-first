package com.midknightltd.signedfirst.logic

import org.junit.Before
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A phone model answered "1. **Circle**" and the screen showed the marks (Pixel, 25 Nov 2026). Every field a model writes
 * in its own words is taken in as plain text (kit plainAnswer), as on the web: the draft's work and material names, what
 * was left out, the second reader's missed work, and the client note's first line. The client's quoted words stay.
 */
class PlainModelWordsTest {
    @Before fun setUp() = TestShared.install()

    private val ask = "add two pot lights in the hall"

    private fun line(work: String, source: String) = """{"work":"$work","source":"$source","trade":"electrical","qty":2,"unit":"each",
        "credit":false,"materials":[{"name":"`Pot light` fixture","qty":2,"unit":"each","clientSupplies":true}]}"""

    private fun draft(vararg lines: String) = checkScopeDraft(
        """{"lines":[${lines.joinToString(",")}]}""",
        ScopeContext(askScrubbed = ask, tradesWithRate = listOf("electrical"), book = emptyList(), currency = "CAD"),
    )

    @Test fun theDraftsWorkAndMaterialNamesArePlain() {
        val r = draft(line("**Install** pot lights in the *hall*", ask))
        assertTrue(!r.failed)
        assertEquals(listOf("Install pot lights in the hall"), r.lines.map { it.work })
        assertEquals(listOf("Pot light fixture"), r.lines.single().materials.map { it.name })
        assertEquals(ask, r.lines.single().source)
    }

    @Test fun theWordsOfALineLeftOutArePlain() {
        val r = draft(line("Install pot lights", ask), line("__Paint__ the ceiling", "paint the ceiling"))
        assertEquals(listOf("Paint the ceiling"), r.droppedLines)
    }

    @Test fun theSecondReadersMissedWorkIsPlain() {
        val r = checkSecondReader("""{"missed":[{"item":"**Move** the outlet","quote":"$ask"}]}""", ReaderContext(ask, emptyList(), emptyList(), "CAD"))
        assertEquals(listOf("Move the outlet" to ask), r.missed.map { it.item to it.quote })
    }

    @Test fun theClientNotesFirstLineIsPlain() {
        val r = checkIntro("We will install the **door**.", listOf("Install the door"))
        assertEquals("We will install the door.", r.text)
        assertTrue(r.ok)
    }
}
