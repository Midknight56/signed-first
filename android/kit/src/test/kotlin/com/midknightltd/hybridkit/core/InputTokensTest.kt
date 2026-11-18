package com.midknightltd.hybridkit.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Spec C R15. The real answer to one 1,068,365 token prompt (6,410,178 bytes) on gemini-3.5-flash-lite, Gemini Developer
 * API, Spark plan, 18 Nov 2026. On the free tier any single prompt over 250,000 tokens gets this 429 before the context
 * limit is reached. The SDK raises QuotaExceededException with the message only, or ServerException with the raw body.
 */
class InputTokensTest {
    private val message = "You exceeded your current quota, please check your plan and billing details. For more information on " +
        "this error, head to: https://aistudio.google.com/docs/rate-limits. To monitor your current usage, head to: " +
        "https://ai.dev/rate-limit. \n* Quota exceeded for metric: generativelanguage.googleapis.com/" +
        "generate_content_free_tier_input_token_count, limit: 250000, model: gemini-3.5-flash-lite, description: Generate " +
        "content input tokens per minute limit exceeded on Free Tier. See https://aistudio.google.com/docs/rate-limits.\n" +
        "Please retry in 16.917853573s."
    private val body = """Unexpected Response: {"error":{"code":429,"message":"Quota exceeded","status":"RESOURCE_EXHAUSTED","details":[""" +
        """{"@type":"type.googleapis.com/google.rpc.QuotaFailure","violations":[{"quotaMetric":"generativelanguage.googleapis.com/""" +
        """generate_content_free_tier_input_token_count","quotaId":"GenerateContentInputTokensPerModelPerMinute-FreeTier",""" +
        """"quotaDimensions":{"location":"global","model":"gemini-3.5-flash-lite"},"quotaValue":"250000"}]},""" +
        """{"@type":"type.googleapis.com/google.rpc.RetryInfo","retryDelay":"16s"}]}}"""

    @Test fun theLimitIsReadFromTheMessageOrTheRawBody() {
        val fromMessage = Failures.classify(QuotaExceededException(message, null))
        assertEquals(Triple(FailureKind.RATE_LIMITED, 250_000L, 16_918L), Triple(fromMessage.kind, fromMessage.inputTokenLimit, fromMessage.retryAfterMs))
        val fromBody = Failures.classify(ServerException(body, null))
        assertEquals(Triple(FailureKind.RATE_LIMITED, 250_000L, 16_000L), Triple(fromBody.kind, fromBody.inputTokenLimit, fromBody.retryAfterMs))
    }

    @Test fun tooBigWhenThisPayloadAloneCouldPassTheLimit() {
        val f = Failures.classify(QuotaExceededException(message, null))
        assertEquals(FailureKind.TOO_BIG, Failures.tooBigForQuota(f, 6_410_178).kind)
        assertEquals(FailureKind.TOO_BIG, Failures.tooBigForQuota(f, 750_000).kind)
        assertEquals(FailureKind.RATE_LIMITED, Failures.tooBigForQuota(f, 749_999).kind)
    }

    @Test fun aRequestsPerMinute429HasNoInputTokenLimit() {
        val f = Failures.classify(ServerException("""{"error":{"code": 429,"message":"generate_content_free_tier_requests, limit: 20","status":"RESOURCE_EXHAUSTED"}}""", null))
        assertNull(f.inputTokenLimit)
        assertEquals(FailureKind.RATE_LIMITED, Failures.tooBigForQuota(f, 10_000_000).kind)
    }
}
