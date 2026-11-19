package com.midknightltd.hybridkit.fake

import com.midknightltd.hybridkit.ai.CloudSwitch
import com.midknightltd.hybridkit.ai.Feature
import com.midknightltd.hybridkit.ai.HybridRouter
import com.midknightltd.hybridkit.ai.KitPrompt
import com.midknightltd.hybridkit.ai.RunResult
import com.midknightltd.hybridkit.ai.TestGate
import com.midknightltd.hybridkit.core.FailureKind
import com.midknightltd.hybridkit.core.FixedSignal
import com.midknightltd.hybridkit.core.Mode
import com.midknightltd.hybridkit.core.TestClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlinx.coroutines.test.runTest

/**
 * A scripted answer may carry the service's own text, so the fake throws what the SDK throws and the kit reads it the
 * real way: the raw body (ServerException) or the quota message (QuotaExceededException). Spec C R15: on the free tier
 * a prompt that alone could pass the 250,000 input tokens per minute quota fails once as TOO_BIG; a small one stays a
 * 429. Same texts as core/InputTokensTest.kt.
 */
class FakeServiceTextTest {
    private val body = """Unexpected Response: {"error":{"code":429,"message":"Quota exceeded","status":"RESOURCE_EXHAUSTED","details":[""" +
        """{"@type":"type.googleapis.com/google.rpc.QuotaFailure","violations":[{"quotaMetric":"generativelanguage.googleapis.com/""" +
        """generate_content_free_tier_input_token_count","quotaId":"GenerateContentInputTokensPerModelPerMinute-FreeTier",""" +
        """"quotaDimensions":{"location":"global","model":"gemini-3.5-flash-lite"},"quotaValue":"250000"}]},""" +
        """{"@type":"type.googleapis.com/google.rpc.RetryInfo","retryDelay":"16s"}]}}"""
    private val message = "You exceeded your current quota, please check your plan and billing details.\n* Quota exceeded for " +
        "metric: generativelanguage.googleapis.com/generate_content_free_tier_input_token_count, limit: 250000, model: " +
        "gemini-3.5-flash-lite.\nPlease retry in 16.917853573s."

    private fun run(answer: FakeAnswer, textBytes: Int): Pair<FailureKind, Int> = kotlinx.coroutines.runBlocking {
        val fake = FakeEngine(FakeWorld(deviceAvailable = false), listOf(answer))
        val router = HybridRouter(fake, TestGate(ready = false), FixedSignal(true), CloudSwitch { true }, TestClock(), { })
        router.register(Feature("f", Mode.ONLY_IN_CLOUD, { listOf("gemini-a") }, stepDownOnQuota = false))
        val r = router.text("f", KitPrompt("a".repeat(textBytes)))
        assertIs<RunResult.Failed>(r).failure.kind to fake.calls.size
    }

    @Test fun theRawBodyMakesABigPromptTooBigAfterOneCall() = runTest {
        assertEquals(FailureKind.TOO_BIG to 1, run(FakeAnswer("f", error = "rate_limited", body = body), 800_000))
    }

    @Test fun theQuotaMessageMakesABigPromptTooBigAfterOneCall() = runTest {
        assertEquals(FailureKind.TOO_BIG to 1, run(FakeAnswer("f", error = "rate_limited", quotaMessage = message), 800_000))
    }

    @Test fun aSmallPromptStaysRateLimited() = runTest {
        assertEquals(FailureKind.RATE_LIMITED, run(FakeAnswer("f", error = "rate_limited", body = body), 1_000).first)
    }
}
