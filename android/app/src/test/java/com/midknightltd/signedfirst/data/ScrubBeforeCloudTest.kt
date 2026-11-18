package com.midknightltd.signedfirst.data

import com.midknightltd.hybridkit.fake.FakeAnswer
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.logic.Shared
import com.midknightltd.signedfirst.logic.TestShared
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Personal data never leaves the phone (spec 6.4, web app/ai.ts scrubFor): every cloud text is scrubbed before the
 * preview sheet shows it, so the words on the sheet are the words that go.
 */
class ScrubBeforeCloudTest {
    @BeforeTest fun setUp() = TestShared.install()

    private fun raw(path: String) = Shared.json(path).getValue("raw").jsonPrimitive.content
    private val phone = Regex("""902\D?555\D?0134""")

    @Test fun aPhoneNumberInAClauseIsScrubbedOnTheSheetAndInTheSend() = runTest {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val w = DebugWorld(scope, answers = listOf(
            FakeAnswer(feature = Features.CLAUSE_CARDS, side = "IN_CLOUD", text = raw("fixtures/model/clause_cards/c1.json")),
        ))
        w.core.start()
        val run = async { w.core.readClause("Call 902 555 0134 before work. Completion date within 14 days.") }
        advanceUntilIdle()
        val ask = w.core.sheet.value!!.ask
        assertTrue(!phone.containsMatchIn(ask.words) && "[phone]" in ask.words, "the sheet shows ${ask.words}")
        assertTrue(!phone.containsMatchIn(ask.input))
        w.core.sheet.value!!.answer.complete(PreviewAnswer("send"))
        advanceUntilIdle()
        run.await()
        val sent = w.engine.calls.single { it.spec.feature == Features.CLAUSE_CARDS }.prompt
        assertTrue(!phone.containsMatchIn(sent), "no phone number in the words sent")
        assertTrue(w.core.whatGoesUp.log.entries().none { phone.containsMatchIn(it.text) })
        scope.cancel()
    }

    @Test fun aPhoneNumberTypedOnTheSheetIsScrubbedBeforeTheSend() = runTest {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val w = DebugWorld(scope, answers = listOf(
            FakeAnswer(feature = Features.SCOPE_DRAFT, side = "IN_CLOUD", text = raw("fixtures/model/scope_draft/g1.json")),
            FakeAnswer(feature = Features.CLIENT_SUMMARY, text = raw("fixtures/model/client_summary/ok.json")),
        ))
        w.core.start()
        assertTrue(w.core.loadReadyWorkspace())
        val job = w.core.workspace.value.jobs.values.first()
        val o = w.core.makeDraft(job, "add two pot lights in the hall")!!
        w.core.draftExtra(o.id)
        advanceUntilIdle()
        w.core.sheet.value!!.answer.complete(PreviewAnswer("send", words = "add two pot lights in the hall, call 902 555 0134"))
        advanceUntilIdle()
        val sent = w.engine.calls.single { it.spec.feature == Features.SCOPE_DRAFT }.prompt
        assertTrue(!phone.containsMatchIn(sent), "no phone number in the words sent")
        assertTrue("[phone]" in sent)
        assertTrue(!phone.containsMatchIn(w.core.workspace.value.orders[o.id]!!.askScrubbed ?: ""))
        scope.cancel()
    }
}
