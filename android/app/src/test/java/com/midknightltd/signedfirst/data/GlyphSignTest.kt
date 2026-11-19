package com.midknightltd.signedfirst.data

import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.logic.Line
import com.midknightltd.signedfirst.logic.Stroke
import com.midknightltd.signedfirst.logic.TestShared
import kotlinx.coroutines.test.runTest
import java.io.File
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull

/** V57 on the signing path: a character that would not print is named before signing and signing refuses it. */
class GlyphSignTest {
    @BeforeTest fun setUp() = TestShared.install()

    private val strokes = listOf(
        Stroke(listOf(100L, 500L, 0L, 150L, 450L, 20L, 200L, 500L, 40L)),
        Stroke(listOf(220L, 500L, 60L, 300L, 450L, 80L, 380L, 500L, 100L)),
        Stroke(listOf(400L, 500L, 120L, 500L, 450L, 140L, 600L, 500L, 160L)),
    )

    private suspend fun session(w: DebugWorld, work: String): SigningSession {
        val core = w.core
        kotlin.test.assertTrue(core.loadReadyWorkspace())
        val draft = core.makeDraft(core.workspace.value.jobs.values.first(), "add closet shelf")!!
        val line = Line(id = "l-1", work = work, source = "", trade = "carpentry", qtyMilli = 1000L, unit = "each", taskItemId = "t-shelf", minutes = 40L, minutesFrom = "book", bundledUnitCents = 600L)
        kotlin.test.assertTrue(core.saveOrder(draft.copy(lines = listOf(line))))
        core.approveDetails(core.workspace.value.order(draft.id)!!)
        return assertNotNull(core.beginSigning(core.workspace.value.order(draft.id)!!))
    }

    private fun world(scope: kotlinx.coroutines.CoroutineScope) =
        DebugWorld(scope, fontBytes = { File("src/main/assets/fonts/Barlow-Regular.ttf").readBytes() })

    @Test fun v57AWorkWithACharacterTheFontLacksIsNamedAndSigningRefusesIt() = runTest {
        val w = world(backgroundScope)
        val s = session(w, "Snow ☃ guard, 2 m²")
        assertEquals(listOf("☃"), s.cantPrint)
        assertFailsWith<IllegalStateException> { w.core.sign(s, "Dana Whitfield", strokes) }
        assertEquals("draft", w.core.workspace.value.order(s.orderId)!!.status)
    }

    @Test fun v57ASignerNameWithAControlCharacterIsRefused() = runTest {
        val w = world(backgroundScope)
        val s = session(w, "Patch 12 m² for Renée, £40")
        assertEquals(emptyList(), s.cantPrint)
        assertEquals(listOf("\u0007"), w.core.cantPrint("Dana\u0007 Whitfield"))
        assertFailsWith<IllegalStateException> { w.core.sign(s, "Dana\u0007 Whitfield", strokes) }
        assertEquals("signed", w.core.sign(s, "Renée Côté", strokes).status)
    }
}
