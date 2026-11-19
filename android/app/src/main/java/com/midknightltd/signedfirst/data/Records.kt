package com.midknightltd.signedfirst.data

import com.midknightltd.signedfirst.logic.ClauseCard
import com.midknightltd.signedfirst.logic.Currency
import com.midknightltd.signedfirst.logic.LeftOut
import com.midknightltd.signedfirst.logic.Line
import com.midknightltd.signedfirst.logic.PriceItem
import com.midknightltd.signedfirst.logic.Rates
import com.midknightltd.signedfirst.logic.Stroke
import com.midknightltd.signedfirst.logic.Totals
import com.midknightltd.signedfirst.logic.Trade
import com.midknightltd.signedfirst.logic.Unit
import kotlinx.serialization.Serializable

@Serializable
data class BusinessRecord(
    val schemaVersion: Int = 1,
    val businessName: String,
    val currency: Currency,
    val taxLabel: String = "Tax",
    val taxBp: Long = 0L,
    val markupBp: Long = 0L,
    val tradeRates: Map<String, Long> = emptyMap(),
    val usedReadyWorkspace: Boolean? = null,
    val createdAt: String = "",
    val updatedAt: String = "",
) {
    val rates: Rates get() = Rates(currency, taxLabel, taxBp, markupBp, tradeRates)
}

@Serializable
data class PriceBookRecord(
    val id: String = "",
    val schemaVersion: Int = 1,
    val kind: String, // "task" or "material"
    val currency: Currency,
    val name: String,
    val aliases: List<String> = emptyList(),
    val trade: Trade? = null,
    val unit: Unit = "each",
    val minutesPerUnit: Long? = null,
    val unitPriceCents: Long = 0L,
    val clientCanSupply: Boolean? = null,
    val confirmed: Boolean = false,
    val order: Int = 0,
    val createdAt: String = "",
    val updatedAt: String = "",
) {
    val item: PriceItem get() = PriceItem(
        id = id,
        kind = kind,
        name = name,
        aliases = aliases,
        trade = trade,
        unit = unit,
        minutesPerUnit = minutesPerUnit,
        unitPriceCents = unitPriceCents,
        currency = currency,
        clientCanSupply = clientCanSupply,
        confirmed = confirmed,
    )
}

@Serializable
data class Rollup(
    val signedCount: Int = 0,
    val signedTotalCents: Long = 0L,
    val signedDays: Long = 0L,
    val draftCount: Int = 0,
)

@Serializable
data class JobSummaryRecord(
    val text: String,
    val source: String, // "ON_DEVICE", "IN_CLOUD", "UNKNOWN", "APP"
    val model: String? = null,
    val at: String,
)

@Serializable
data class JobRecord(
    val id: String = "",
    val schemaVersion: Int = 1,
    val jobKey: String,
    val currency: Currency,
    val name: String,
    val clientName: String? = null,
    val siteAddress: String? = null,
    val clientContact: String? = null,
    val contractCents: Long? = null,
    val status: String = "open", // "open", "closed", "deleted"
    val draftRevision: Int = 0,
    val nextNumber: Long = 1L,
    val rollup: Rollup? = null,
    val summary: JobSummaryRecord? = null,
    val createdAt: String = "",
    val updatedAt: String = "",
)

@Serializable
data class NoteRecord(
    val intro: String,
    val introSource: String, // "ON_DEVICE", "APP", "TYPED"
    val model: String? = null,
    val text: String,
)

@Serializable
data class MissedRecord(
    val item: String,
    val quote: String,
)

@Serializable
data class SecondReaderRecord(
    val status: String, // "off", "waiting", "agrees", "missed", "seen", "failed", "unavailable"
    val forRevision: Int? = null,
    val missed: List<MissedRecord>? = null,
    val dropped: Int? = null,
    val model: String? = null,
    val at: String? = null,
)

@Serializable
data class ClauseCheckItem(
    val kind: String,
    val quote: String,
    val days: Long? = null,
    val met: String, // "yes", "no", "check"
)

@Serializable
data class SignatureRecord(
    val signerName: String,
    val method: String = "drawn",
    val strokes: List<Stroke>,
    val aspectMilli: Long = 3000L,
    val signedAtDevice: String,
    val signedZoneOffsetMinutes: Int,
    val signal: String, // "online" or "offline"
    val platform: String = "android",
    val strokesDigest: String,
    val recordHash: String,
)

@Serializable
data class OrderRecord(
    val id: String = "",
    val jobId: String = "",
    val schemaVersion: Int = 1,
    val orderKey: String,
    val number: Long,
    val displayLabel: String,
    val status: String = "draft", // "draft", "signed", "declined", "void"
    val ask: String = "",
    val askScrubbed: String? = null,
    val askedOn: String = "",
    val draftSource: String? = null, // "ON_DEVICE", "IN_CLOUD", "UNKNOWN" (no side reported, R40), "HAND", "WAITING"
    val draftModel: String? = null,
    val droppedLines: List<String>? = null,
    val leftOut: List<LeftOut>? = null,
    val draftRevision: Int = 0,
    val detailsApprovedRevision: Int = -1,
    val lines: List<Line> = emptyList(),
    val rates: Rates,
    val totals: Totals,
    val daysAdded: Long = 0L,
    val note: NoteRecord? = null,
    val secondReader: SecondReaderRecord? = null,
    val clauseCheck: List<ClauseCheckItem>? = null,
    val signature: SignatureRecord? = null,
    val evidenceVersion: Int? = null,
    val signedCoreJson: String? = null,
    val signedAtServer: String? = null,
    val declinedAtDevice: String? = null,
    val voidReason: String? = null,
    val voidedAtDevice: String? = null,
    val replacedBy: String? = null,
    val revisionOf: String? = null,
    val createdAt: String,
    val updatedAt: String,
)

@Serializable
data class ClauseRecord(
    val schemaVersion: Int = 1,
    val text: String,
    val cards: List<ClauseCard>,
    val dropped: Int? = null,
    val removed: Int? = null,
    val draftRevision: Int = 0,
    val reviewedRevision: Int = -1,
    val status: String = "none", // "none", "waiting", "read", "failed"
    val source: String? = null, // "ON_DEVICE", "IN_CLOUD", "UNKNOWN" (no side reported, R40)
    val model: String? = null,
    val readAt: String? = null,
    val updatedAt: String = "",
)

@Serializable
data class Preferences(
    val version: Int = 1,
    val tourDone: Boolean = false,
    val coachCount: Int = 0,
    val exampleCount: Int = 0,
    val useCloud: Boolean = true,
    val deviceId: String,
    val theme: String = "A",
    val cloudPolicyVersion: Int = 1,
    val standingConsent: List<String> = emptyList(),
    val adultConfirmed: Boolean? = null,
    val lastRemoteConfigFetch: String? = null,
)

@Serializable
data class JournalEntry(
    val id: String = "",
    val version: Int = 1,
    val uid: String = "local",
    val operationId: String,
    val kind: String, // "sign", "replace", "void"
    val target: String,
    val documentJson: String,
    val digest: String,
    val state: String, // "local", "pending", "synced", "conflict", "failed"
    val createdAt: String,
)

@Serializable
data class SignedCore(
    val version: Int = 2,
    val jobKey: String,
    val orderKey: String,
    val revisionKey: String,
    val displayLabel: String,
    val businessName: String,
    val jobName: String,
    val clientName: String = "",
    val siteAddress: String = "",
    val currency: Currency,
    val askedOn: String,
    val approvalText: String = "I approve the work, supplies, price change and days shown here.",
    val workNotStartedDeclared: Boolean = true,
    val lines: List<Line>,
    val rates: Rates,
    val totals: Totals,
    val daysAdded: Long,
    val noteText: String,
    var signerName: String,
    var signedAtDevice: String,
    var signedZoneOffsetMinutes: Int,
    var strokesDigest: String,
) {
    fun canonical(): String {
        val element = StoreJson.encodeToJsonElement(serializer(), this)
        return com.midknightltd.signedfirst.logic.canonicalJson(element)
    }

    fun hash(): String = com.midknightltd.signedfirst.logic.sha256Hex(canonical())

    companion object {
        fun ratesUsed(rates: Rates, lines: List<Line>): Rates {
            val used = lines.map { it.trade }.toSet()
            return rates.copy(tradeRates = rates.tradeRates.filterKeys { it in used })
        }

        fun strokesDigest(strokes: List<Stroke>): String {
            val element = StoreJson.encodeToJsonElement(kotlinx.serialization.builtins.ListSerializer(Stroke.serializer()), strokes)
            return com.midknightltd.signedfirst.logic.sha256Hex(com.midknightltd.signedfirst.logic.canonicalJson(element))
        }

        fun verify(claim: Claim): Boolean {
            val core = runCatching { StoreJson.decodeFromString(serializer(), claim.signedCoreJson) }.getOrNull() ?: return false
            val rebuilt = runCatching { core.canonical() }.getOrNull() ?: return false
            if (rebuilt != claim.signedCoreJson) return false
            val digest = strokesDigest(claim.strokes)
            if (digest != core.strokesDigest) return false
            if (com.midknightltd.signedfirst.logic.sha256Hex(claim.signedCoreJson) != claim.recordHash) return false
            return core.displayLabel == claim.displayLabel &&
                core.signerName == claim.signerName &&
                core.lines == claim.lines &&
                core.totals == claim.totals
        }
    }
}

data class Claim(
    val signedCoreJson: String,
    val recordHash: String,
    val strokes: List<Stroke>,
    val displayLabel: String,
    val signerName: String,
    val lines: List<Line>,
    val totals: Totals,
)

object Dates {
    fun stamp(instant: java.time.Instant = java.time.Instant.now()): String =
        java.time.format.DateTimeFormatter.ISO_INSTANT.format(instant)

    fun deviceStamp(
        instant: java.time.Instant = java.time.Instant.now(),
        zone: java.time.ZoneId = java.time.ZoneId.systemDefault(),
    ): Pair<String, Int> {
        val zdt = instant.atZone(zone)
        val offset = zone.rules.getOffset(instant)
        val offsetMinutes = offset.totalSeconds / 60
        val iso = zdt.format(java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME)
        return Pair(iso, offsetMinutes)
    }

    fun today(
        instant: java.time.Instant = java.time.Instant.now(),
        zone: java.time.ZoneId = java.time.ZoneId.systemDefault(),
    ): String {
        val zdt = instant.atZone(zone)
        return zdt.format(java.time.format.DateTimeFormatter.ISO_LOCAL_DATE)
    }
}

object Ids {
    private val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789".toCharArray()
    private val random = java.security.SecureRandom()

    /** Tests only: a fixed key maker, so a saved sync payload file is the same on every run. Always null in the app. */
    @Volatile internal var fixed: (() -> String)? = null

    fun make(): String {
        fixed?.let { return it() }
        val chars = CharArray(20)
        for (i in 0 until 20) {
            chars[i] = ALPHABET[random.nextInt(ALPHABET.size)]
        }
        return String(chars)
    }
}

fun clean(s: String): String = s.trim()
