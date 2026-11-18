package com.midknightltd.hybridkit.core

import java.io.IOException
import java.net.UnknownHostException
import kotlin.test.Test
import kotlin.test.assertEquals

/** Same simple name and method as ML Kit's GenAiException, so the classifier treats it the same way. */
class GenAiException(private val code: Int) : Exception("genai $code") {
    fun getErrorCode(): Int = code
}

/** The SDK's own constructors are internal; these carry the same simple names and messages. */
class QuotaExceededException(message: String, cause: Throwable?) : RuntimeException(message, cause)
class ServerException(message: String, cause: Throwable?) : RuntimeException(message, cause)
/** firebase-ai 18.2.0: "Content generation stopped. Reason: " + the finish reason (read from its class file). */
class ResponseStoppedException(reason: String) : RuntimeException("Content generation stopped. Reason: $reason")
class PromptBlockedException(message: String) : RuntimeException(message)

class FailuresTest {
    private fun kind(t: Throwable) = Failures.classify(t).kind

    @Test fun quotaExceptionIsRateLimited() {
        assertEquals(FailureKind.RATE_LIMITED, kind(QuotaExceededException("quota exceeded", null)))
    }

    @Test fun free_tier_429_body_is_rate_limited() {
        val body = """Unexpected Response: {"error":{"code": 429,"message":"generate_content_free_tier_requests, limit: 20","status":"RESOURCE_EXHAUSTED"}}"""
        assertEquals(FailureKind.RATE_LIMITED, kind(ServerException(body, null)))
    }

    @Test fun appCheck401IsAppCheck() {
        val body = """Unexpected Response: {"error":{"code": 401,"message":"Firebase App Check token is invalid.","status":"UNAUTHENTICATED"}}"""
        assertEquals(FailureKind.APP_CHECK, kind(ServerException(body, null)))
    }

    @Test fun plain401IsUnauthenticated() {
        val body = """{"error":{"code": 401,"message":"Request had invalid authentication credentials.","status":"UNAUTHENTICATED"}}"""
        assertEquals(FailureKind.UNAUTHENTICATED, kind(ServerException(body, null)))
    }

    @Test fun highDemand500And503AreServerBusy() {
        assertEquals(FailureKind.SERVER_BUSY, kind(ServerException("""{"error":{"code": 500,"message":"The model is overloaded due to high demand"}}""", null)))
        assertEquals(FailureKind.SERVER_BUSY, kind(ServerException("""{"error":{"code": 503,"status":"UNAVAILABLE"}}""", null)))
    }

    @Test fun status413IsTooBig() {
        assertEquals(FailureKind.TOO_BIG, kind(ServerException("""{"error":{"code": 413}}""", null)))
    }

    @Test fun noNetworkIsOffline() {
        assertEquals(FailureKind.OFFLINE, kind(RuntimeException("wrapped", UnknownHostException("firebasevertexai.googleapis.com"))))
        assertEquals(FailureKind.OFFLINE, kind(IOException("connection reset")))
    }

    @Test fun deviceErrorCodesMap() {
        assertEquals(FailureKind.DEVICE_BUSY, kind(RuntimeException("x", GenAiException(9))))
        assertEquals(FailureKind.DEVICE_QUOTA, kind(RuntimeException("x", GenAiException(27))))
        assertEquals(FailureKind.BACKGROUND, kind(RuntimeException("x", GenAiException(30))))
        assertEquals(FailureKind.DEVICE_MISSING, kind(RuntimeException("x", GenAiException(8))))
        assertEquals(FailureKind.BAD_OUTPUT, kind(RuntimeException("x", GenAiException(-105))))
        assertEquals(FailureKind.TOO_BIG, kind(RuntimeException("x", GenAiException(12))))
    }

    @Test fun unknownIsOther() {
        assertEquals(FailureKind.OTHER, kind(IllegalArgumentException("odd")))
    }

    @Test fun kitFailurePassesThrough() {
        val f = KitFailure(FailureKind.CLOUD_OFF)
        assertEquals(f, Failures.classify(f))
    }

    // Spec A 9a, T22: the wait a 429 asks for, read from the message when there is no RetryInfo.
    @Test fun theWaitIsReadFromTheMessage() {
        val body = """Unexpected Response: {"error":{"code": 429,"message":"Quota exceeded. Please retry in 11h24m11.89s.","status":"RESOURCE_EXHAUSTED"}}"""
        assertEquals(41_051_890L, Failures.classify(ServerException(body, null)).retryAfterMs)
    }

    @Test fun theWaitIsReadFromRetryInfo() {
        val body = """Unexpected Response: {"error":{"code": 429,"status":"RESOURCE_EXHAUSTED","details":[{"@type":"type.googleapis.com/google.rpc.RetryInfo","retryDelay":"41s"}]}}"""
        assertEquals(41_000L, Failures.classify(ServerException(body, null)).retryAfterMs)
    }

    /** Spec C 3815 (A and B the same): a safety refusal opens manual work, no repeat. Its own kind, not BAD_OUTPUT. */
    @Test fun aSafetyStopIsAGuardrailNotABadAnswer() {
        for (reason in listOf("SAFETY", "PROHIBITED_CONTENT", "BLOCKLIST", "SPII", "RECITATION", "LANGUAGE", "IMAGE_SAFETY")) {
            assertEquals(FailureKind.GUARDRAIL, kind(ResponseStoppedException(reason)), reason)
            assertEquals(FailureKind.GUARDRAIL, kind(RuntimeException("wrapped", ResponseStoppedException(reason))), "$reason as a cause")
        }
        assertEquals(FailureKind.GUARDRAIL, kind(PromptBlockedException("Prompt was blocked: SAFETY")))
    }

    @Test fun aMaxTokensStopIsStillABadAnswer() {
        assertEquals(FailureKind.BAD_OUTPUT, kind(ResponseStoppedException("MAX_TOKENS")))
        assertEquals(FailureKind.BAD_OUTPUT, kind(ResponseStoppedException("MALFORMED_RESPONSE")))
    }

    @Test fun noWaitWhenTheErrorNamesNone() {
        assertEquals(null, Failures.classify(QuotaExceededException("quota exceeded", null)).retryAfterMs)
    }
}
