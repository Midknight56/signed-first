package com.midknightltd.hybridkit.preview

import com.midknightltd.hybridkit.core.MemoryKeyValueStore
import com.midknightltd.hybridkit.core.TestClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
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
    private val wgu = WhatGoesUp(prefs, deny, log, TestClock()) { shown++; answer }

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
}
