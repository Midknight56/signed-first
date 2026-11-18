package com.midknightltd.hybridkit.core

import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlinx.coroutines.TimeoutCancellationException

/**
 * Sorts any error from a model call into one [FailureKind].
 *
 * Cloud errors: the SDK raises QuotaExceededException for a 429 whose text says "quota". Every other HTTP error is a
 * ServerException whose message holds the raw response body, so the status code and text are read from the message.
 * Device errors: the on device SDK wraps ML Kit's GenAiException, whose error codes are (genai-common 1.0.0-beta5):
 * NOT_AVAILABLE 8, BUSY 9, REQUEST_TOO_LARGE 12, PER_APP_BATTERY_USE_QUOTA_EXCEEDED 27, BACKGROUND_USE_BLOCKED 30,
 * STRUCTURED_OUTPUT_REQUEST_ERROR -104, STRUCTURED_OUTPUT_RESPONSE_ERROR -105, STRUCTURED_OUTPUT_MAX_TOKENS_ERROR -106.
 */
object Failures {
    const val GENAI_NOT_AVAILABLE = 8
    const val GENAI_BUSY = 9
    const val GENAI_REQUEST_TOO_LARGE = 12
    const val GENAI_BATTERY_QUOTA = 27
    const val GENAI_BACKGROUND_BLOCKED = 30
    const val GENAI_NEEDS_SYSTEM_UPDATE = 604
    const val GENAI_AICORE_INCOMPATIBLE = -101
    val GENAI_STRUCTURED = setOf(-104, -105, -106)

    /**
     * Finish reasons that mean the content was refused (firebase-ai 18.2.0 FinishReason): spec C 3815, and A and B,
     * open manual work with no repeat. MAX_TOKENS, MALFORMED_RESPONSE and the rest stay BAD_OUTPUT.
     */
    val REFUSAL_REASONS = setOf(
        "SAFETY", "PROHIBITED_CONTENT", "BLOCKLIST", "SPII", "RECITATION", "LANGUAGE",
        "IMAGE_SAFETY", "IMAGE_PROHIBITED_CONTENT", "IMAGE_RECITATION",
    )

    /** ResponseStoppedException's words: "Content generation stopped. Reason: SAFETY". */
    private val stoppedIn = Regex("""Content generation stopped\. Reason: ([A-Z_]+)""")

    fun stoppedReason(text: String): String? = stoppedIn.find(text)?.groupValues?.get(1)

    private val statusInText = Regex("""(?:"code"\s*:\s*|HTTP\s*|status\s*[:=]?\s*)(\d{3})""", RegexOption.IGNORE_CASE)

    fun classify(error: Throwable): KitFailure {
        if (error is KitFailure) return error
        val chain = generateSequence(error) { it.cause }.take(12).toList()

        // Device first: an ML Kit error code is the most exact signal there is.
        chain.firstNotNullOfOrNull { genAiCode(it) }?.let { code ->
            val kind = when (code) {
                GENAI_BUSY -> FailureKind.DEVICE_BUSY
                GENAI_BATTERY_QUOTA -> FailureKind.DEVICE_QUOTA
                GENAI_BACKGROUND_BLOCKED -> FailureKind.BACKGROUND
                GENAI_NOT_AVAILABLE, GENAI_NEEDS_SYSTEM_UPDATE, GENAI_AICORE_INCOMPATIBLE -> FailureKind.DEVICE_MISSING
                GENAI_REQUEST_TOO_LARGE -> FailureKind.TOO_BIG
                in GENAI_STRUCTURED -> FailureKind.BAD_OUTPUT
                else -> null
            }
            if (kind != null) return KitFailure(kind, "device error $code", error)
        }

        val names = chain.map { it.javaClass.simpleName }
        val text = chain.joinToString("\n") { it.message.orEmpty() }
        val status = statusInText.find(text)?.groupValues?.get(1)?.toIntOrNull()

        val kind = when {
            names.any { it == "QuotaExceededException" } || status == 429 ||
                text.contains("RESOURCE_EXHAUSTED") -> FailureKind.RATE_LIMITED
            text.contains("App Check", ignoreCase = true) -> FailureKind.APP_CHECK
            status == 401 || text.contains("UNAUTHENTICATED") -> FailureKind.UNAUTHENTICATED
            status == 403 || text.contains("PERMISSION_DENIED") ||
                names.any { it == "PermissionMissingException" || it == "ServiceDisabledException" ||
                    it == "APINotConfiguredException" || it == "InvalidAPIKeyException" } -> FailureKind.FORBIDDEN
            status == 413 -> FailureKind.TOO_BIG
            status == 503 || status == 500 || text.contains("UNAVAILABLE") ||
                text.contains("high demand", ignoreCase = true) -> FailureKind.SERVER_BUSY
            names.any { it == "RequestTimeoutException" } ||
                chain.any { it is TimeoutCancellationException || it is SocketTimeoutException } -> FailureKind.TIMEOUT
            chain.any { it is UnknownHostException || it is ConnectException } -> FailureKind.OFFLINE
            names.any { it == "FirebaseAIOnDeviceNotAvailableException" } -> FailureKind.DEVICE_MISSING
            names.any { it == "PromptBlockedException" || it == "ContentBlockedException" } ||
                stoppedReason(text) in REFUSAL_REASONS -> FailureKind.GUARDRAIL
            names.any { it == "SerializationException" || it == "ResponseStoppedException" } -> FailureKind.BAD_OUTPUT
            chain.any { it is IOException } -> FailureKind.OFFLINE
            else -> FailureKind.OTHER
        }
        val wait = if (kind == FailureKind.RATE_LIMITED) retryAfterMs(text) else null
        val tokenLimit = if (kind == FailureKind.RATE_LIMITED) inputTokenLimit(text) else null
        return KitFailure(kind, error.message ?: kind.word, error, status, wait, tokenLimit)
    }

    private val tokenQuotaInBody = Regex("\"quotaId\"\\s*:\\s*\"[^\"]*InputTokensPer[^\"]*\"[^\\]]*?\"quotaValue\"\\s*:\\s*\"(\\d+)\"")
    private val tokenQuotaInMessage = Regex("metric:\\s*\\S*input_token_count,\\s*limit:\\s*(\\d+)")

    /** The input tokens per minute quota a 429 names (the raw body's quotaId and quotaValue, or the message's metric). */
    fun inputTokenLimit(text: String): Long? =
        (tokenQuotaInBody.find(text) ?: tokenQuotaInMessage.find(text))?.groupValues?.get(1)?.toLongOrNull()?.takeIf { it > 0 }

    /**
     * Spec C R15. On the free tier a single prompt over the input tokens per minute quota (250,000) gets a 429, never
     * the context window 400 (receipt in INTERFACE.md). Retrying cannot help when this payload alone could pass the
     * limit, so it is TOO_BIG (fail at once, manual path). bytes / 3 >= limit is generous: real text runs about 6
     * bytes a token. A smaller payload on the same quota stays RATE_LIMITED: several calls added up inside the minute.
     */
    fun tooBigForQuota(f: KitFailure, bytes: Long): KitFailure {
        val limit = f.inputTokenLimit
        if (f.kind != FailureKind.RATE_LIMITED || limit == null || bytes / 3.0 < limit) return f
        return KitFailure(FailureKind.TOO_BIG, f.message ?: FailureKind.TOO_BIG.word, f, f.httpStatus, null, limit)
    }

    private val retryDelay = Regex(""""retryDelay"\s*:\s*"([\d.]+)s"""")
    private val retryIn = Regex("""retry in (?:(\d+)h)?(?:(\d+)m(?!s))?(?:([\d.]+)s)?""", RegexOption.IGNORE_CASE)

    /** The wait a 429 asks for: RetryInfo's retryDelay first, else "Please retry in 11h24m11.89s." in the message. */
    fun retryAfterMs(text: String): Long? {
        retryDelay.find(text)?.let { return Math.round(it.groupValues[1].toDouble() * 1000) }
        val m = retryIn.find(text) ?: return null
        val (h, min, sec) = m.destructured
        if (h.isEmpty() && min.isEmpty() && sec.isEmpty()) return null
        val seconds = ((h.toLongOrNull() ?: 0L) * 60 + (min.toLongOrNull() ?: 0L)) * 60 + (sec.toDoubleOrNull() ?: 0.0)
        return Math.round(seconds * 1000)
    }

    private fun genAiCode(t: Throwable): Int? {
        if (t.javaClass.simpleName != "GenAiException") return null
        return runCatching { t.javaClass.getMethod("getErrorCode").invoke(t) as Int }.getOrNull()
    }
}
