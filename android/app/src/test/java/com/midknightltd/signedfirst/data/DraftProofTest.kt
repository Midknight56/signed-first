package com.midknightltd.signedfirst.data

import com.midknightltd.signedfirst.logic.Shared
import com.midknightltd.signedfirst.logic.TestShared
import com.midknightltd.signedfirst.logic.buildPrompt
import com.midknightltd.signedfirst.logic.PromptFacts
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The batch proof's draft runner (spec 9.7 Android step 4) on the recorded answers e1 to e8, as the phone runs it. */
class DraftProofTest {
    @BeforeTest fun setUp() = TestShared.install()

    private fun text(path: String) = Shared.text(path)
    private fun raw(id: String) = Shared.json("fixtures/model/scope_draft/${id.lowercase()}.json").getValue("raw").jsonPrimitive.content
    private val setup by lazy { DraftProof.setup(text("fixtures/workspace.w1.json")) }
    private val asks by lazy { DraftProof.asks(text("fixtures/asks.json")) }

    @Test fun theEightAsksOfTheSpecAreAllThere() {
        assertEquals(listOf("E1", "E2", "E3", "E4", "E5", "E6", "E7", "E8"), asks.map { it.id })
        assertTrue(asks.single { it.id == "E3" }.nothingFound)
        assertEquals(24, DraftProof.repeat(asks, 3).size)
    }

    @Test fun thePromptIsTheAppsOwnScopeDraftPrompt() {
        val e1 = asks.first()
        assertEquals(buildPrompt("scope_draft", PromptFacts(ask = e1.ask, trades = setup.trades)).text, DraftProof.prompt(e1.ask, setup))
        assertFalse("hvac" in setup.trades, "a trade with no rate is not offered")
    }

    @Test fun recordedAnswersKeepTheExpectedLinesOrLeaveOutWorkThatDropsNo() = runTest {
        val sent = mutableListOf<String>()
        val results = DraftProof.run(asks, setup, "DEVICE", "Your last answer broke this rule: {rule}. Follow every rule.", { p, _ ->
            sent += p
            val id = asks.first { DraftProof.prompt(it.ask, setup) == p }.id
            DraftProof.Answer(true, "DEVICE", "nano-test", 1200, raw(id), "")
        })
        assertEquals(8, sent.size, "one call per ask, no retry")
        results.forEach { r ->
            assertTrue(r.checkPass, "${r.id} passes the check")
            assertFalse(r.retried, r.id)
            if (r.id == "E6" || r.id == "E8") {
                assertFalse(r.itemsMatch, r.id)
                assertEquals(1, r.linesDropped, r.id)
                assertEquals(r.linesExpected - 1, r.linesKept, r.id)
            } else {
                assertTrue(r.itemsMatch, "${r.id} keeps the expected lines: ${r.linesKept} of ${r.linesExpected}")
            }
        }
        assertEquals(0, results.single { it.id == "E3" }.linesKept, "E3 finds nothing")
        val csv = DraftProof.csv(results).lines()
        assertEquals(DraftProof.HEADER, csv.first())
        assertEquals("E1,DEVICE,DEVICE,nano-test,1200,true,true,false,,1,0,1,true,false,", csv[1])
    }

    @Test fun anAnswerThatFailsTheCheckIsAskedOnceMoreOnTheSameSideAsTheAppDoes() = runTest {
        val e1 = asks.first()
        val seen = mutableListOf<Pair<String, String?>>()
        val results = DraftProof.run(listOf(e1), setup, "ANY", "Your last answer broke this rule: {rule}. Follow every rule.", { p, side ->
            seen += p to side
            if (seen.size == 1) DraftProof.Answer(true, "CLOUD", "flash", 900, "this is not a draft", "")
            else DraftProof.Answer(true, "CLOUD", "flash", 800, raw("E1"), "")
        })
        val r = results.single()
        assertFalse(r.checkPass)
        assertTrue(r.retried)
        assertEquals(true, r.retryCheckPass)
        assertTrue(r.itemsMatch)
        assertEquals("CLOUD", seen[1].second, "the retry stays on the side that answered")
        assertTrue(seen[1].first.startsWith("Your last answer broke this rule: answer only with the JSON"))
    }

    @Test fun aFailedCallIsARowThatSaysWhy() = runTest {
        val r = DraftProof.run(listOf(asks.first()), setup, "DEVICE", "{rule}", { _, _ ->
            DraftProof.Answer(false, "NONE", "", 0, "", "MODEL_UNAVAILABLE: no on device model")
        }).single()
        assertFalse(r.ok)
        assertFalse(r.checkPass)
        assertTrue(DraftProof.csvLine(r).endsWith("MODEL_UNAVAILABLE: no on device model"))
    }
}
