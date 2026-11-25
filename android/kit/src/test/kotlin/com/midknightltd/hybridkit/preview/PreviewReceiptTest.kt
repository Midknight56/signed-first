package com.midknightltd.hybridkit.preview

import com.midknightltd.hybridkit.core.MemoryKeyValueStore
import com.midknightltd.hybridkit.core.TestClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/**
 * Spec C 16.A7 (line 3441) and R-16, lead ruling 18 Nov: a feature the app declares canRemember false never shows
 * "do not ask again" and never stores a standing yes. Its yes is a receipt bound to the exact payload (account,
 * feature, text, files): the same payload sends again with its receipt, one changed character asks again. A feature
 * with no declaration keeps today's behaviour (Highwater and Signed First).
 */
class PreviewReceiptTest {
    private val prefs = MemoryKeyValueStore()
    private val shown = mutableListOf<String>()
    private var answer = Decision.SEND
    private var account: String? = "uid-1"

    private fun wgu() = WhatGoesUp(prefs, DenyList(emptyList()), PayloadLog(prefs), TestClock()) { p -> shown += p.text; answer }
        .apply { canRememberFor = { it == "copy" }; account = { this@PreviewReceiptTest.account } }

    @Test fun theSamePayloadSendsWithItsReceiptAndOneChangedCharacterAsksAgain() = runTest {
        val w = wgu()
        assertEquals(Decision.SEND, w.ask(Payload("read_note", "Take in waist 2 cm.")))
        assertEquals(Decision.SEND, w.ask(Payload("read_note", "Take in waist 2 cm.")))
        assertEquals(listOf("Take in waist 2 cm."), shown)
        assertEquals(Decision.SEND, w.ask(Payload("read_note", "Take in waist 3 cm.")))
        assertEquals(listOf("Take in waist 2 cm.", "Take in waist 3 cm."), shown)
    }

    @Test fun aReceiptSurvivesARestartAndIsBoundToTheFeatureAndTheAccount() = runTest {
        wgu().ask(Payload("read_note", "Hem up 1 in."))
        val again = wgu()
        again.ask(Payload("read_note", "Hem up 1 in."))
        assertEquals(1, shown.size)
        again.ask(Payload("second_read", "Hem up 1 in."))
        assertEquals(2, shown.size)
        account = "uid-2"
        again.ask(Payload("read_note", "Hem up 1 in."))
        assertEquals(3, shown.size)
    }

    @Test fun notNowAndPrivateLeaveNoReceipt() = runTest {
        val w = wgu()
        answer = Decision.NOT_NOW
        w.ask(Payload("read_note", "a"))
        answer = Decision.PRIVATE
        w.ask(Payload("read_note", "a"))
        answer = Decision.SEND
        w.ask(Payload("read_note", "a"))
        assertEquals(3, shown.size)
    }

    @Test fun neverStoresAStandingYesAndTheSheetIsToldNotToShowTheBox() = runTest {
        val w = wgu()
        w.setSkip("read_note", true)
        assertFalse(w.skipFor("read_note"))
        assertFalse(w.canRemember("read_note"))
        w.ask(Payload("read_note", "b"))
        w.ask(Payload("read_note", "c"))
        assertEquals(listOf("b", "c"), shown)
    }

    @Test fun theReceiptASavedJobCarriesIsTheDigestOfThePayload() {
        val w = wgu()
        val a = w.receipt(Payload("read_note", "Shorten sleeve 2 cm."))
        assertTrue(Regex("^[0-9a-f]{64}$").matches(a))
        assertEquals(a, w.receipt(Payload("read_note", "Shorten sleeve 2 cm.")))
        assertNotEquals(a, w.receipt(Payload("read_note", "Shorten sleeve 2 cm!")))
    }

    @Test fun aDeclaredFeatureKeepsDoNotAskAgain() = runTest {
        val w = wgu()
        assertTrue(w.canRemember("copy"))
        w.setSkip("copy", true)
        w.ask(Payload("copy", "one"))
        w.ask(Payload("copy", "two"))
        assertTrue(shown.isEmpty())
    }

    // An app that declares nothing gets no "do not ask again" (25 Nov 2026: with the old default every feature offered
    // it, and a saved yes let a queued job send without the sheet).
    @Test fun noCanRememberFromTheAppMeansNoStandingYes() = runTest {
        val w = WhatGoesUp(prefs, DenyList(emptyList()), PayloadLog(prefs), TestClock()) { p -> shown += p.text; Decision.SEND }
        assertFalse(w.canRemember("anything"))
        w.setSkip("anything", true)
        w.ask(Payload("anything", "Part 1 against part 2."))
        w.ask(Payload("anything", "Part 3 against part 4."))
        assertEquals(listOf("Part 1 against part 2.", "Part 3 against part 4."), shown)
    }
}
