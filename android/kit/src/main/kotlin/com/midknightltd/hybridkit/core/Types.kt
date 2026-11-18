package com.midknightltd.hybridkit.core

/** The four inference modes of Firebase AI Logic. One model instance per feature and mode. */
enum class Mode { PREFER_ON_DEVICE, ONLY_ON_DEVICE, PREFER_IN_CLOUD, ONLY_IN_CLOUD;

    val canUseDevice: Boolean get() = this != ONLY_IN_CLOUD
    val canUseCloud: Boolean get() = this != ONLY_ON_DEVICE
}

/**
 * Which side answered. DEVICE and CLOUD come only from the SDK's own `inferenceSource`.
 * APP means plain code answered, after a model answer failed its check or no model could run.
 */
enum class Side { DEVICE, CLOUD, APP }

/** The on device model category (OnDeviceModelOption). PREVIEW is Gemini Nano 4 Full on enrolled phones. */
enum class DeviceOption { PREVIEW, PREVIEW_FAST, STABLE;

    companion object {
        fun parse(value: String?, fallback: DeviceOption = PREVIEW): DeviceOption =
            entries.firstOrNull { it.name.equals(value?.trim(), ignoreCase = true) } ?: fallback
    }
}

/** Every way a model call can fail, in the words the three apps share. */
enum class FailureKind(val word: String) {
    RATE_LIMITED("rate_limited"),
    SERVER_BUSY("server_busy"),
    OFFLINE("offline"),
    APP_CHECK("app_check"),
    UNAUTHENTICATED("unauthenticated"),
    FORBIDDEN("forbidden"),
    TOO_BIG("too_big"),
    DEVICE_BUSY("device_busy"),
    DEVICE_QUOTA("device_quota"),
    DEVICE_MISSING("device_missing"),
    BACKGROUND("background"),
    /** The model or its safety filter refused the content (a SAFETY stop, a blocked prompt). Never asked again. */
    GUARDRAIL("guardrail"),
    BAD_OUTPUT("bad_output"),
    TIMEOUT("timeout"),
    CLOUD_OFF("cloud_off"),
    OTHER("other");

    companion object {
        fun fromWord(word: String): FailureKind =
            entries.firstOrNull { it.word == word } ?: OTHER
    }
}

/** A model call that failed, sorted into one [FailureKind]. */
class KitFailure(
    val kind: FailureKind,
    message: String = kind.word,
    cause: Throwable? = null,
    val httpStatus: Int? = null,
    /** The wait a 429 asked for (RetryInfo, or "Please retry in 11h24m11.89s" in the message), or null. */
    val retryAfterMs: Long? = null,
    /** A 429 on an input tokens per minute quota: its value (250000 on the free tier). Null for any other error. */
    val inputTokenLimit: Long? = null,
) : RuntimeException(message, cause)

/** A clock that tests can move. */
fun interface Clock {
    fun nowMs(): Long

    companion object {
        val SYSTEM: Clock = Clock { System.currentTimeMillis() }
    }
}

/** A clock for tests. */
class TestClock(var now: Long = 1_763_400_000_000L) : Clock {
    override fun nowMs(): Long = now
    fun advance(ms: Long) { now += ms }
}
