package com.midknightltd.hybridkit.preview

import java.security.MessageDigest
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
data class DenyRule(val name: String, val regex: Regex, val allow: List<Regex> = emptyList()) {
    @Serializable
    private data class CodeEntry(val name: String, val pattern: String, val allow: List<String> = emptyList())

    companion object {
        private val escapedBoundary = Regex("""\\(\\|b)""")
        private const val word = "(?-i:[A-Za-z0-9_])"
        private const val boundary = "(?:(?<!$word)(?=$word)|(?<=$word)(?!$word))"
        private val recordToken = Regex("""[\p{L}\p{Nd}-]+""")
        private val recordId = Regex(
            """[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}|[0-9A-HJKMNP-TV-Z]{26}""",
        )

        /** The shared phone rule. Its space characters match the web pattern's \s. */
        val phone = DenyRule("phone", Regex("""\+?[0-9](?:[\u0009-\u000D\p{Z}\uFEFF.()-]*[0-9]){9,}+"""))

        /** Compile the app's shared code table, including its whole-match exceptions. */
        fun fromCodeTable(json: String): List<DenyRule> =
            Json.decodeFromString<List<CodeEntry>>(json).map { entry ->
                DenyRule(entry.name, codeRegex(entry.pattern), entry.allow.map(::codeRegex))
            }

        // Use ASCII word boundaries on every Android version, as on the web.
        private fun codeRegex(pattern: String): Regex = Regex(
            escapedBoundary.replace(pattern) { if (it.value == "\\b") boundary else it.value },
            RegexOption.IGNORE_CASE,
        )
    }

    internal fun finds(text: String): Boolean {
        val scanned = if (regex === phone.regex) {
            // Leave a separator the phone pattern cannot cross.
            recordToken.replace(text) { if (recordId.matches(it.value)) "\u0000" else it.value }
        } else text
        return regex.findAll(scanned).any { match -> allow.none { it.matches(match.value) } }
    }
}

class PersonalDataLeak(val findings: List<String>) : IllegalStateException("personal data in payload: $findings")

/**
 * The deny list. [forbiddenKeys] are field names that must never appear as "key": in a JSON payload
 * (for example "policy_number"); [rules] are patterns in the text.
 */
class DenyList(val rules: List<DenyRule>, val forbiddenKeys: Set<String> = emptySet()) {
    @Volatile private var values: List<String> = emptyList()

    /** Replace the current personal values. Each scan reads the latest list. */
    fun setValues(values: List<String>) {
        this.values = values.toList()
    }

    fun findings(payload: Payload): List<String> {
        val text = payload.text
        val out = mutableListOf<String>()
        forbiddenKeys.forEach { key -> if (text.contains("\"$key\"")) out += "key:$key" }
        if (containsValue(text, values)) out += "value"
        for (rule in rules) {
            if (rule.finds(text)) {
                out += rule.name
            }
        }
        return out
    }

    fun assertClean(payload: Payload) {
        val found = findings(payload)
        if (found.isNotEmpty()) throw PersonalDataLeak(found)
    }

    private fun containsValue(text: String, values: List<String>): Boolean {
        if (values.isEmpty()) return false
        val lower = text.lowercase()
        val textWords = words(lower)
        val squashed = lower.replace(nonWord, "")
        val runs = digitRun.findAll(text).map { it.value.replace(nonDigit, "") }.toList()
        return values.any { value ->
            val lowerValue = value.lowercase()
            val valueWords = words(lowerValue)
            val compact = lowerValue.replace(nonWord, "")
            val digits = value.replace(nonDigit, "")
            compact.isNotEmpty() && (
                valueWords in textWords ||
                    (compact.length >= 5 && compact in squashed) ||
                    (digits.length >= 4 && runs.any { it == digits || (digits.length >= 7 && digits in it) })
                )
        }
    }

    private companion object {
        val nonWord = Regex("""[^\p{L}\p{N}]+""")
        val digitRun = Regex("""[0-9](?:[ ./-]?[0-9])*""")
        val nonDigit = Regex("""[^0-9]""")

        fun words(lower: String) = " " + lower.replace(nonWord, " ").trim() + " "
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
    /**
     * Per feature: may the person tick "do not ask again"? False (spec C 16.A7) means the yes is a receipt bound to
     * the exact payload, and no standing yes is ever stored. The default is false for every feature: no app gets a
     * standing yes it did not ask for (with the old default true, a saved yes let a queued job send without the sheet).
     */
    var canRememberFor: (feature: String) -> Boolean = { false }

    /** The signed in account, part of each receipt: another account is asked again. */
    var account: () -> String? = { null }

    /** False when the app declared that this feature's yes is given for each payload: the sheet shows no box. */
    fun canRemember(feature: String): Boolean = canRememberFor(feature)

    /**
     * The receipt of a payload: SHA-256 hex of the account, the feature, the exact text and the files. A saved job
     * carries it; the same payload sends again with its receipt, one changed character asks again.
     */
    fun receipt(payload: Payload): String {
        val parts = listOf(account() ?: "", payload.feature, payload.text) +
            payload.attachments.map { "${it.kind}\u0000${it.bytes}\u0000${it.label}" }
        val digest = MessageDigest.getInstance("SHA-256").digest(parts.joinToString("\u0001").toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun hasReceipt(receipt: String) = prefs.getBoolean("kit.preview_receipt.$receipt")

    /** One sheet at a time: a second ask at the same moment waits for the first answer (an app sheet holds one ask). */
    private val sheetLock = Mutex()

    fun skipFor(feature: String): Boolean = canRemember(feature) && prefs.getBoolean(skipKey(feature))

    /** A feature whose yes is given for each payload never stores a standing yes. */
    fun setSkip(feature: String, skip: Boolean) = prefs.putBoolean(skipKey(feature), skip && canRemember(feature))

    /** [alwaysAsk] is for photos and PDF pages, which are asked about every time. */
    suspend fun ask(payload: Payload, alwaysAsk: Boolean = false): Decision {
        deny.assertClean(payload)
        val receipt = if (canRemember(payload.feature)) null else receipt(payload)
        val decision = if (!alwaysAsk && skipFor(payload.feature)) {
            Decision.SEND
        } else if (!alwaysAsk && receipt != null && hasReceipt(receipt)) {
            Decision.SEND
        } else {
            sheetLock.withLock { presenter?.present(payload) ?: Decision.NOT_NOW }
        }
        if (decision == Decision.SEND && receipt != null) prefs.putBoolean("kit.preview_receipt.$receipt", true)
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
