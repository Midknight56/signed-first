package com.midknightltd.hybridkit.preview

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.midknightltd.hybridkit.core.Clock
import com.midknightltd.hybridkit.core.KeyValueStore
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** A photo or a PDF page that would go up with the text. */
data class Attachment(val kind: String, val bytes: Int, val label: String)

/** The exact thing that would leave the phone. */
data class Payload(val feature: String, val text: String, val attachments: List<Attachment> = emptyList()) {
    /** UTF-8 bytes of the text. */
    val textBytes: Int get() = text.toByteArray(Charsets.UTF_8).size
    val totalBytes: Int get() = textBytes + attachments.sumOf { it.bytes }
}

/** A pattern that must never reach the cloud (a policy number, a booking code, a phone number). */
data class DenyRule(val name: String, val regex: Regex)

class PersonalDataLeak(val findings: List<String>) : IllegalStateException("personal data in payload: $findings")

/**
 * The deny list. [forbiddenKeys] are field names that must never appear as "key": in a JSON payload
 * (for example "policy_number"); [rules] are patterns in the text.
 */
class DenyList(val rules: List<DenyRule>, val forbiddenKeys: Set<String> = emptySet()) {
    fun findings(payload: Payload): List<String> {
        val out = mutableListOf<String>()
        forbiddenKeys.forEach { key -> if (payload.text.contains("\"$key\"")) out += "key:$key" }
        rules.forEach { rule -> if (rule.regex.containsMatchIn(payload.text)) out += rule.name }
        return out
    }

    fun assertClean(payload: Payload) {
        val found = findings(payload)
        if (found.isNotEmpty()) throw PersonalDataLeak(found)
    }
}

enum class Decision { SEND, NOT_NOW, PRIVATE, EDIT }

/** The app's own sheet. The kit owns the logic, the app owns the look. */
fun interface PreviewPresenter {
    suspend fun present(payload: Payload): Decision
}

@Serializable
data class LoggedPayload(val feature: String, val text: String, val bytes: Int, val at: Long)

/** The last [max] payloads that went up, kept only on this device. */
class PayloadLog(private val store: KeyValueStore, private val max: Int = 50) {
    private val serializer = ListSerializer(LoggedPayload.serializer())

    @Synchronized fun add(entry: LoggedPayload) {
        val list = (entries() + entry).takeLast(max)
        store.putString(KEY, Json.encodeToString(serializer, list))
        store.putString(KEY_SENT, (sentBytes() + entry.bytes).toString())
    }

    fun entries(): List<LoggedPayload> {
        val raw = store.getString(KEY) ?: return emptyList()
        return runCatching { Json.decodeFromString(serializer, raw) }.getOrElse { keepDamaged(KEY, raw); emptyList() }
    }

    fun last(feature: String? = null): LoggedPayload? = entries().lastOrNull { feature == null || it.feature == feature }

    /** All bytes ever sent from this install, not only the last [max] entries. */
    fun sentBytes(): Long {
        val raw = store.getString(KEY_SENT) ?: return 0L
        return raw.toLongOrNull() ?: run { keepDamaged(KEY_SENT, raw); 0L }
    }

    /** A damaged value (not readable) is kept as "<key>.damaged" before the next add writes a new one over it. */
    private fun keepDamaged(key: String, raw: String) {
        if (store.getString("$key.damaged") == null) store.putString("$key.damaged", raw)
    }

    fun clear() {
        store.putString(KEY, null)
        store.putString(KEY_SENT, null)
    }

    private companion object {
        const val KEY = "kit.payload_log"
        const val KEY_SENT = "kit.payload_sent_bytes"
    }
}

/**
 * "What goes up": the deny list runs first and throws on a leak (the build's test proves it); then, unless the user
 * ticked "do not show again" for this feature, the app's sheet is shown. A SEND is written to the log.
 */
class WhatGoesUp(
    private val prefs: KeyValueStore,
    val deny: DenyList,
    val log: PayloadLog,
    private val clock: Clock = Clock.SYSTEM,
    var presenter: PreviewPresenter? = null,
) {
    /** One sheet at a time: a second ask at the same moment waits for the first answer (an app sheet holds one ask). */
    private val sheetLock = Mutex()

    fun skipFor(feature: String): Boolean = prefs.getBoolean(skipKey(feature))
    fun setSkip(feature: String, skip: Boolean) = prefs.putBoolean(skipKey(feature), skip)

    /** [alwaysAsk] is for photos and PDF pages, which are asked about every time. */
    suspend fun ask(payload: Payload, alwaysAsk: Boolean = false): Decision {
        deny.assertClean(payload)
        val decision = if (!alwaysAsk && skipFor(payload.feature)) {
            Decision.SEND
        } else {
            sheetLock.withLock { presenter?.present(payload) ?: Decision.NOT_NOW }
        }
        if (decision == Decision.SEND) recordSent(payload)
        return decision
    }

    /** Writes a payload that went up without a sheet (a queued job that runs later). */
    fun recordSent(payload: Payload) {
        deny.assertClean(payload)
        log.add(LoggedPayload(payload.feature, payload.text, payload.totalBytes, clock.nowMs()))
    }

    private fun skipKey(feature: String) = "kit.skip_preview.$feature"
}
