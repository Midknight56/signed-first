package com.midknightltd.hybridkit.preview

import com.midknightltd.hybridkit.core.MemoryKeyValueStore
import com.midknightltd.hybridkit.core.TestClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

class WhatGoesUpTest {
    private val prefs = MemoryKeyValueStore()
    private val deny = DenyList(
        rules = listOf(
            DenyRule("policy_number", Regex("""\b[A-Z]{2}\d{6,}\b""")),
            DenyRule("phone", Regex("""\b\d{3}[ -]?\d{3}[ -]?\d{4}\b""")),
        ),
        forbiddenKeys = setOf("policy_number", "signature"),
    )
    private val log = PayloadLog(prefs)
    private var shown = 0
    private var answer = Decision.SEND
    private val wgu = WhatGoesUp(prefs, deny, log, TestClock()) { shown++; answer }.apply { canRememberFor = { true } }

    @Test fun bytesAreUtf8() {
        val p = Payload("f", "naïve", listOf(Attachment("photo", 1_000, "Photo 1")))
        assertEquals(6, p.textBytes)
        assertEquals(1_006, p.totalBytes)
    }

    @Test fun aPolicyNumberNeverGoesUp() = runTest {
        val leak = Payload("letter", "Claim for policy HX1234567 please")
        assertFailsWith<PersonalDataLeak> { wgu.ask(leak) }
        assertEquals(0, shown, "the sheet is never shown for a leaking payload")
        assertTrue(log.entries().isEmpty())
    }

    @Test fun aForbiddenKeyNeverGoesUp() {
        assertEquals(listOf("key:signature"), deny.findings(Payload("x", """{"lines":[],"signature":"..."}""")))
        assertEquals(listOf("phone"), deny.findings(Payload("x", "call 902 555 0143")))
        assertTrue(deny.findings(Payload("x", "two pot lights in the hall")).isEmpty())
    }

    @Test fun theSheetShowsUntilTheUserSaysStop() = runTest {
        val p = Payload("scope", "add two pot lights")
        assertEquals(Decision.SEND, wgu.ask(p))
        assertEquals(1, shown)
        wgu.setSkip("scope", true)
        assertEquals(Decision.SEND, wgu.ask(p))
        assertEquals(1, shown, "skipped after do not show again")
        assertTrue(wgu.skipFor("scope"))
    }

    @Test fun photosAreAskedEveryTime() = runTest {
        wgu.setSkip("photo_rows", true)
        wgu.ask(Payload("photo_rows", "Photo of a room", listOf(Attachment("photo", 900_000, "Photo 1"))), alwaysAsk = true)
        assertEquals(1, shown)
    }

    @Test fun onlyASendIsLogged() = runTest {
        answer = Decision.NOT_NOW
        wgu.ask(Payload("a", "one"))
        assertNull(log.last())
        answer = Decision.SEND
        wgu.ask(Payload("a", "two"))
        assertEquals("two", log.last()!!.text)
        assertEquals(3L, log.sentBytes())
    }

    @Test fun theLogKeepsTheLast50() {
        repeat(60) { log.add(LoggedPayload("f", "p$it", 2, it.toLong())) }
        assertEquals(50, log.entries().size)
        assertEquals("p59", log.last()!!.text)
        assertEquals("p10", log.entries().first().text)
        assertEquals("p59", log.last("f")!!.text)
        assertNull(log.last("other"))
    }

    // A damaged saved log (not JSON) or byte total must not read as empty and then be written over by the next send.
    @Test fun aDamagedLogIsKeptAsDamagedBeforeTheNextSendWritesANewOne() {
        prefs.putString("kit.payload_log", "[{\"feature\":\"f\"")
        prefs.putString("kit.payload_sent_bytes", "12x")
        log.add(LoggedPayload("f", "new", 3, 1L))
        assertEquals("[{\"feature\":\"f\"", prefs.getString("kit.payload_log.damaged"))
        assertEquals("12x", prefs.getString("kit.payload_sent_bytes.damaged"))
        assertEquals(listOf("new"), log.entries().map { it.text })
        log.add(LoggedPayload("f", "next", 4, 2L))
        assertEquals("[{\"feature\":\"f\"", prefs.getString("kit.payload_log.damaged"))
        assertEquals(7L, log.sentBytes())
    }

    /** A sheet that holds one ask, as an app's sheet state does: a second ask at the same moment replaces the first. */
    private class OneSlotSheet : PreviewPresenter {
        val shown = mutableListOf<String>()
        private var slot: CompletableDeferred<Decision>? = null
        override suspend fun present(payload: Payload): Decision {
            shown += payload.feature
            return CompletableDeferred<Decision>().also { slot = it }.await()
        }
        fun tap(d: Decision) { slot!!.complete(d); slot = null }
    }

    // Two asks at once (a second reader auto ask and a copy) both resolve, in order: the kit shows one sheet at a time.
    @Test fun twoAsksAtOnceBothResolveInOrder() = runTest {
        val sheet = OneSlotSheet()
        val w = WhatGoesUp(prefs, deny, log, TestClock(), sheet)
        val first = async { w.ask(Payload("second_reader", "read the ticket")) }
        val second = async { w.ask(Payload("copy", "write the customer note")) }
        runCurrent()
        assertEquals(listOf("second_reader"), sheet.shown, "the second ask waits until the first is answered")
        sheet.tap(Decision.SEND)
        runCurrent()
        assertEquals(listOf("second_reader", "copy"), sheet.shown)
        sheet.tap(Decision.NOT_NOW)
        assertEquals(Decision.SEND, first.await())
        assertEquals(Decision.NOT_NOW, second.await())
    }
}
