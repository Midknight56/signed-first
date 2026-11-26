package com.midknightltd.signedfirst.data

import kotlinx.serialization.json.JsonPrimitive
import com.midknightltd.hybridkit.ai.CloudSwitch
import com.midknightltd.hybridkit.ai.Feature
import com.midknightltd.hybridkit.ai.HybridRouter
import com.midknightltd.hybridkit.ai.ModelEngine
import com.midknightltd.hybridkit.base.CloudState
import com.midknightltd.hybridkit.base.ModelConfig
import com.midknightltd.hybridkit.base.SignInState
import com.midknightltd.hybridkit.core.Clock
import com.midknightltd.hybridkit.core.FailureKind
import com.midknightltd.hybridkit.core.KeyValueStore
import com.midknightltd.hybridkit.core.Mode
import com.midknightltd.hybridkit.core.SignalSource
import com.midknightltd.hybridkit.gate.DeviceModelControl
import com.midknightltd.hybridkit.gate.ModelGate
import com.midknightltd.hybridkit.ledger.HybridLedger
import com.midknightltd.hybridkit.ledger.LedgerStore
import com.midknightltd.hybridkit.preview.DenyList
import com.midknightltd.hybridkit.preview.DenyRule
import com.midknightltd.hybridkit.preview.Payload
import com.midknightltd.hybridkit.preview.PayloadLog
import com.midknightltd.hybridkit.preview.WhatGoesUp
import com.midknightltd.hybridkit.queue.CloudQueue
import com.midknightltd.hybridkit.queue.ExponentialBackoff
import com.midknightltd.hybridkit.queue.HandlerResult
import com.midknightltd.hybridkit.queue.JobStore
import com.midknightltd.signedfirst.logic.Shared
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

class Env(
    val store: DeviceStore,
    val account: Account,
    val engine: ModelEngine,
    val deviceControl: DeviceModelControl,
    val prefs: KeyValueStore,
    val signal: SignalSource,
    val configValue: (String) -> String?,
    val refreshConfig: suspend () -> Boolean,
    val ledgerStore: LedgerStore,
    val jobStore: JobStore,
    val clock: Clock,
    val deviceId: String,
    val scope: CoroutineScope,
    val today: () -> String = { Dates.today() },
    /** Delete my data, last step: removes what the platform keeps for the app (settings file, exported files). */
    val wipeDevice: () -> Unit = {},
    /** Firestore's offline cache on this device (KitFirebase); Delete my data clears it through the kit. */
    val localCache: com.midknightltd.hybridkit.core.LocalCache? = null,
    /** After an App Check or sign in refusal: refresh the App Check token and the sign in once (kit CloudQueue, V48). */
    val refreshAuth: (suspend () -> Unit)? = null,
    /** The embedded Barlow Regular (assets/fonts), for the V57 glyph check before signing; null skips the font part. */
    val fontBytes: () -> ByteArray? = { null },
)

/**
 * The preview sheet's question (spec 3.11, web ui/app.tsx PreviewBody): the exact words a cloud call would send. A cloud
 * call with no standing yes for its feature waits here; nothing goes up until the answer is "send".
 */
data class PreviewAsk(
    val feature: String,
    val instructions: String,
    val input: String,
    val schemaId: String,
    /** The user's own words, which "Edit words" may change ("" when the feature sends none). */
    val words: String,
    val deviceReady: Boolean,
)

/** [decision] is "send", "device", "hand" or "cancel". [words] is set only when the user changed them. */
data class PreviewAnswer(val decision: String, val words: String? = null, val always: Boolean = false)

data class SheetRequest(val ask: PreviewAsk, val answer: CompletableDeferred<PreviewAnswer>)

data class ChipFacts(
    val source: String,
    val model: String? = null,
    val ms: Long = 0L,
    val checksPassed: Boolean = true,
    val dropped: Int = 0,
)

data class DraftRun(
    val phase: Phase,
    val revision: Int = 0,
    val startedAt: Long = 0L,
) {
    sealed interface Phase {
        data class Running(val onDevice: Boolean, val steppedDown: Boolean = false, val retrying: Boolean = false) : Phase
        data class NothingFound(val canAskCloud: Boolean) : Phase
        object Failed : Phase
        object Quota : Phase
        object NoSignalNoModel : Phase
        object NeedsPreview : Phase
        /** "Draft when signal is back": the draft waits in the cloud queue. */
        object Waiting : Phase
    }
}

object Features {
    const val CLIENT_LINE = "client_line"
    const val SCOPE_DRAFT = "scope_draft"
    const val CLIENT_SUMMARY = "client_summary"
    const val SECOND_READER = "second_reader"
    const val CLAUSE_CARDS = "clause_cards"
    const val JOB_SUMMARY = "job_summary"
    val all = listOf(CLIENT_LINE, SCOPE_DRAFT, CLIENT_SUMMARY, SECOND_READER, CLAUSE_CARDS, JOB_SUMMARY)
}

class Core(val env: Env) {
    // Spec 3.4 and 3.13 Error: a saved workspace that cannot be read is an error, never an empty start. Until it is
    // read, nothing is written, so the saved file (every job and signed record) is never replaced by an empty one.
    private val loadFailed = MutableStateFlow(false)
    val loadError: StateFlow<Boolean> = loadFailed.asStateFlow()
    private val ws = MutableStateFlow(runCatching { env.store.loadWorkspace() }.getOrElse { loadFailed.value = true; Workspace() })
    val workspace: StateFlow<Workspace> = ws.asStateFlow()

    /** "Try again" on Home and Price book: read the saved workspace again. True when it was read. */
    fun reload(): Boolean {
        val read = runCatching { env.store.loadWorkspace() }.getOrNull() ?: return false
        ws.value = read
        loadFailed.value = false
        registerUntilYes()
        return true
    }

    private val writeError = MutableStateFlow<String?>(null)
    val saveError: StateFlow<String?> = writeError.asStateFlow()

    private val sheetFlow = MutableStateFlow<SheetRequest?>(null)
    val sheet: StateFlow<SheetRequest?> = sheetFlow.asStateFlow()
    private val ageFlow = MutableStateFlow<CompletableDeferred<Boolean>?>(null)
    /** The 18 or older question while it waits for Yes or No. */
    val ageAsk: StateFlow<CompletableDeferred<Boolean>?> = ageFlow.asStateFlow()

    private val runsFlow = MutableStateFlow<Map<String, DraftRun>>(emptyMap())
    val draftRuns: StateFlow<Map<String, DraftRun>> = runsFlow.asStateFlow()

    private val introTimeoutsFlow = MutableStateFlow<Set<String>>(emptySet())
    val introTimeouts: StateFlow<Set<String>> = introTimeoutsFlow.asStateFlow()

    internal fun setIntroTimeout(orderId: String, timedOut: Boolean) {
        introTimeoutsFlow.update { if (timedOut) it + orderId else it - orderId }
    }

    private val chipFactsFlow = MutableStateFlow<Map<String, ChipFacts>>(emptyMap())
    val chipFacts: StateFlow<Map<String, ChipFacts>> = chipFactsFlow.asStateFlow()

    private val problemsFlow = MutableStateFlow<Map<String, List<String>>>(emptyMap())
    val syncProblems: StateFlow<Map<String, List<String>>> = problemsFlow.asStateFlow()

    /** V57: the embedded font's character map, read once; null when the font could not be read. */
    internal val fontMap: com.midknightltd.signedfirst.logic.FontMap? by lazy {
        runCatching { env.fontBytes()?.let { com.midknightltd.signedfirst.logic.FontMap(it) } }.getOrNull()
    }
    private val quotaSpentFlow = MutableStateFlow(false)
    val cloudQuotaSpent: StateFlow<Boolean> = quotaSpentFlow.asStateFlow()

    /** The second reader's model used up its free daily limit; only the reader waits. Drafts are not blocked by it. */
    private val readerQuotaFlow = MutableStateFlow(false)
    val readerQuotaSpent: StateFlow<Boolean> = readerQuotaFlow.asStateFlow()
    fun setReaderQuotaSpent(spent: Boolean) { readerQuotaFlow.value = spent }

    private val lock = Mutex()

    /** The app's analytics (spec 4.9): the shared events table, on this device only; strict in debug builds. */
    val telemetry = com.midknightltd.hybridkit.telemetry.Telemetry(
        com.midknightltd.hybridkit.telemetry.parseEventsTable(com.midknightltd.signedfirst.logic.Shared.text("tables/events.json")),
        strict = com.midknightltd.signedfirst.BuildConfig.DEBUG,
    )

    // Fallback values when Remote Config has none: read from shared/rules/model-defaults.json, never typed here.
    val defaults: Map<String, String> = remoteDefaults()
    val allowList: Set<String> = setOf("gemini-3.5-flash-lite", "gemini-3.8-flash", "gemini-4-hydrogen")

    val config = ModelConfig(env.configValue, defaults, allowList)

    val gate = ModelGate(env.deviceControl, env.prefs) { config.deviceOption() }

    val ledger = HybridLedger(env.ledgerStore, env.clock)

    val router = HybridRouter(
        engine = env.engine,
        gate = gate,
        signal = env.signal,
        cloud = CloudSwitch { cloudState() == CloudState.ON },
        clock = env.clock,
        // The ledger keeps every run; a step down to the next cloud model after a 429 also shows on the running
        // draft as "Trying another cloud model." (spec 3.8).
        listener = object : com.midknightltd.hybridkit.ai.RunListener {
            override suspend fun onRun(record: com.midknightltd.hybridkit.ai.RunRecord) = ledger.onRun(record)
            override suspend fun onStepDown(feature: String, fromModel: String, toModel: String) {
                if (feature != Features.SCOPE_DRAFT) return
                runsFlow.value = runsFlow.value.mapValues { (_, r) ->
                    val p = r.phase
                    if (p is DraftRun.Phase.Running && !p.onDevice) r.copy(phase = p.copy(steppedDown = true)) else r
                }
            }
        },
    )

    val whatGoesUp = WhatGoesUp(
        prefs = env.prefs,
        deny = DenyList(
            listOf(
                DenyRule("email", Regex("[\\w.+-]+@[\\w-]+\\.[\\w.]+")),
                DenyRule("phone", Regex("\\+?\\d[\\d ()-]{7,}\\d")),
            ),
        ),
        log = PayloadLog(env.prefs),
        clock = env.clock,
    ).also { w ->
        // The four cloud features may be remembered (spec 16 C2, lines 1683-1686, 3803, 3981); the on device ones never.
        w.canRememberFor = { it in setOf(Features.SCOPE_DRAFT, Features.SECOND_READER, Features.CLAUSE_CARDS, Features.JOB_SUMMARY) }
    }

    /** A standing yes for this cloud feature ("Send this kind of request without asking"). */
    fun consent(feature: String): Boolean =
        ws.value.preferences?.let { it.adultConfirmed == true && feature in it.standingConsent } == true

    /** "For adults using this for work. Are you 18 or older?" and waits for Yes or No. Closing it is No. */
    /** Asks the app makes by itself (the age question, What goes up) show one at a time; a second waits its turn. */
    private val asks = kotlinx.coroutines.sync.Mutex()

    suspend fun askAdult(): Boolean = asks.withLock {
        val req = CompletableDeferred<Boolean>()
        ageFlow.value = req
        try { req.await() } finally { if (ageFlow.value === req) ageFlow.value = null }
    }

    /**
     * The 18 or older answer, asked once before the first cloud send on every path (spec 3.18, 4.7 "Cloud off", R G13;
     * web app/ai.ts adult). With no one there to ask ([ask] false) there is no cloud. "No" turns the cloud off.
     */
    suspend fun adult(ask: Boolean = true): Boolean {
        ws.value.preferences?.adultConfirmed?.let { return it }
        if (!ask) return false
        val yes = askAdult()
        save({ w ->
            val p = w.preferences ?: Preferences(deviceId = env.deviceId)
            w.copy(preferences = if (yes) p.copy(adultConfirmed = true) else p.copy(adultConfirmed = false, useCloud = false))
        })
        return yes
    }

    /** The standing yeses, in the spec's order, for the off switches in Settings, Models (spec line 3803). */
    fun standingYeses(): List<String> = listOf("scope_draft", "second_reader", "clause_cards", "job_summary").filter { consent(it) }

    /** Settings, Models: the off switch. Queued jobs that relied on this yes wait (the kit reads it at each run). */
    fun takeBackConsent(feature: String) {
        save({ w ->
            val p = w.preferences ?: return@save w
            w.copy(preferences = p.copy(standingConsent = p.standingConsent - feature))
        })
    }

    fun giveConsent(feature: String) {
        if (consent(feature)) return
        save({ w ->
            val p = w.preferences ?: Preferences(deviceId = env.deviceId)
            w.copy(preferences = p.copy(standingConsent = (p.standingConsent + feature).distinct()))
        })
    }

    /** Shows the preview sheet and waits for the answer. Closing the sheet any other way is "cancel". */
    suspend fun preview(ask: PreviewAsk): PreviewAnswer = asks.withLock {
        val req = SheetRequest(ask, CompletableDeferred())
        sheetFlow.value = req
        try { req.answer.await() } finally { if (sheetFlow.value === req) sheetFlow.value = null }
    }

    val queue = CloudQueue(
        store = env.jobStore,
        policy = ExponentialBackoff(),
        models = { stepDown() },
        deviceId = env.deviceId,
        clock = env.clock,
        // A job sends with its own Send (approved at enqueue) or the standing yes ticked on the sheet, read at each
        // run (spec 16 C2: standingConsent per feature; any of the four may have one).
        hasStandingYes = { consent(it) },
        refreshAuth = env.refreshAuth,
        // Read at each run (spec C R-15): Device model only, the region rule or the age answer keep every job waiting.
        isCloudOn = { cloudState() == CloudState.ON },
    )

    init {
        router.register(Feature(Features.CLIENT_LINE, Mode.ONLY_ON_DEVICE, { emptyList() }))
        registerUntilYes()
        router.register(Feature(Features.CLIENT_SUMMARY, Mode.ONLY_ON_DEVICE, { emptyList() }))
        // The reader uses only its own model list, never the draft list: it must never be the model that drafted (V16).
        router.register(Feature(Features.SECOND_READER, Mode.ONLY_IN_CLOUD, { readerModels() }, answerSchema = answerSchema(Features.SECOND_READER)))

        queue.register("scope_draft") { job, _ ->
            runQueuedDraft(job.target ?: return@register HandlerResult.Fail("no target"), job.payload.orEmpty())
        }
        queue.register("second_reader") { job, _ ->
            runQueuedReader(job.target ?: return@register HandlerResult.Fail("no target"), job.payload)
        }
        queue.register("clause_cards") { job, _ ->
            runQueuedClause(job.payload.orEmpty())
        }

        if (ws.value.preferences == null) {
            val p = Preferences(deviceId = env.deviceId)
            save({ it.copy(preferences = p) })
        }
    }

    fun cloudModels(): List<String> = stepDown()

    fun readerModels(): List<String> = config.models("second_reader_model").filter { it in allowList }.distinct()

    private fun stepDown(first: List<String> = emptyList()): List<String> =
        (first + config.models("cloud_model_list")).filter { it in allowList }.distinct()

    val online: Boolean get() = env.signal.online.value
    val business: BusinessRecord? get() = ws.value.business
    fun now(): String = Instant.ofEpochMilli(env.clock.nowMs()).toString()

    fun cloudState(): CloudState =
        config.cloudState(userSwitch = ws.value.preferences.let { it?.useCloud != false && it?.adultConfirmed != false })
    val cloudNotOffered: Boolean get() = config.cloudState(userSwitch = true) != CloudState.ON

    /** Spec 3.0: a cloud call failed its access check (App Check or sign in); the next cloud answer clears it. */
    val cloudAccessFailed = MutableStateFlow(false)

    /** Why the cloud cannot be used now (web ai.ts cloudBlock): "noSignal", "offByUser", "region", "access" or "none". */
    fun cloudBlock(): String = when {
        !online -> "noSignal"
        cloudState() == CloudState.OFF_BY_USER -> "offByUser"
        cloudState() != CloudState.ON -> "region"
        cloudAccessFailed.value -> "access"
        else -> "none"
    }

    /** When Remote Config last answered this session (spec 3.18 "Settings last fetched"); null: built in settings. */
    val configFetchedAt = MutableStateFlow<Long?>(null)
    // The wall clock, not env.clock: a display time must not move the clock the records are stamped with.
    private fun markConfigFresh() { config.markFresh(); configFetchedAt.value = System.currentTimeMillis() }

    /** Spec 3.18 "Check now": false with no signal ("No signal. Using the last settings."). */
    suspend fun checkConfigNow(): Boolean {
        if (!online) return false
        if (env.refreshConfig()) markConfigFresh()
        return true
    }

    /** How the last "Read my clause" ended: "declined", "queued", "read", "failed" or "quota" (spec 3.16 states). */
    @Volatile var clauseOutcome: String = "none"

    private val runMetaFlow = MutableStateFlow<Map<String, RunMeta>>(emptyMap())
    /** The facts behind a source chip ("draft/<order id>"), kept on this device only (web: Order._runs). */
    val runMeta: StateFlow<Map<String, RunMeta>> = runMetaFlow.asStateFlow()
    fun setRunMeta(key: String, m: RunMeta) { runMetaFlow.value = runMetaFlow.value + (key to m) }

    private val startJob = java.util.concurrent.atomic.AtomicReference<kotlinx.coroutines.Job?>(null)

    /**
     * The launch start, once per core, in the core's own scope: an activity made again while it runs does not stop it
     * (20 Nov emulator: "settings fetch failed: ForgottenCoroutineScopeException"). The screen calls this, not [start].
     */
    fun launchStart(): kotlinx.coroutines.Job {
        startJob.get()?.let { return it }
        val job = env.scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) { start() }
        return if (startJob.compareAndSet(null, job)) job.also { it.start() } else { job.cancel(); startJob.get()!! }
    }

    /**
     * Signal seen by the screen: [onSignal] in the core's scope, after the launch start, so a launch with signal fetches
     * the settings once (it fetched twice, 27 ms apart, in 5 of 5 release starts on 20 Nov).
     */
    fun launchOnSignal(): kotlinx.coroutines.Job = env.scope.launch { launchStart().join(); onSignal() }

    suspend fun start() {
        gate.refresh()
        // Jobs left waiting by the last run count in the chip at the top, with or with no signal.
        queue.refreshCounts()
        if (online) {
            if (env.refreshConfig()) markConfigFresh()
            val s = env.account.ensure(true)
            if (s is SignInState.SignedIn) syncNow()
        }
    }

    suspend fun onSignal() {
        if (!online) return
        if (!config.freshThisSession && env.refreshConfig()) markConfigFresh()
        if (env.account.ensure(true) is SignInState.SignedIn) syncNow()
        queue.runDue(true)
    }

    /** After Delete my data: the empty workspace in memory only; the device keeps no file until the next save. */
    fun forget(empty: Workspace) {
        ws.value = empty
        introTimeoutsFlow.value = emptySet()
        registerUntilYes()
    }

    /**
     * Spec B 5.0 (lines 1685 to 1686), A1 line 1764, A4 line 2019, A5 line 2059: until the person's standing yes, the
     * draft, the clause read and the job summary are ONLY_ON_DEVICE, so the SDK can never fall back to the cloud with no
     * ask. A one time yes on the preview sheet pins the cloud side on the call itself. Run again on every workspace
     * change, since the yes lives in the preferences.
     */
    /**
     * Would this feature reach the cloud in its spec mode? The router holds ONLY_ON_DEVICE until the yes, so its own
     * willUseCloud says no; the app still needs the spec answer to know when to show the preview sheet.
     */
    fun specWillUseCloud(feature: String): Boolean {
        val mode = SPEC_MODE[feature] ?: return router.willUseCloud(feature)
        val cloudOk = cloudState() == CloudState.ON && online
        return when (mode) {
            Mode.PREFER_ON_DEVICE -> cloudOk && !gate.isReady
            else -> cloudOk
        }
    }

    private fun registerUntilYes() {
        for ((f, mode) in SPEC_MODE) router.register(Feature(f, if (consent(f)) mode else Mode.ONLY_ON_DEVICE, { stepDown() }, answerSchema = answerSchema(f)))
    }

    fun save(change: (Workspace) -> Workspace, vararg dirty: String): Boolean {
        if (loadFailed.value) {
            writeError.value = "the saved workspace has not been read"
            return false
        }
        val curr = ws.value
        val next = change(curr).let { it.copy(unsynced = it.unsynced + dirty) }
        return try {
            env.store.saveWorkspace(next)
            ws.value = next
            registerUntilYes()
            writeError.value = null
            if (dirty.isNotEmpty() && online) {
                env.scope.launch { syncNow() }
            }
            true
        } catch (e: Exception) {
            writeError.value = e.message ?: "write failed"
            false
        }
    }

    sealed interface CloudRecord {
        data class Ok(val path: String, val data: JsonObject) : CloudRecord
        data class Bad(val problems: List<String>) : CloudRecord
    }

    fun cloudRecord(uid: String, key: String, w: Workspace = ws.value): CloudRecord? {
        val base = "users/$uid"
        val p = key.split('/')
        fun <T> enc(s: kotlinx.serialization.KSerializer<T>, v: T) = StoreJson.encodeToJsonElement(s, v).jsonObject
        val (path, raw) = when (p[0]) {
            "business" -> w.business?.let { "$base/config/business" to enc(BusinessRecord.serializer(), it) }
            "price-item" -> w.book[p[1]]?.let { "$base/priceBook/${it.id}" to enc(PriceBookRecord.serializer(), it) }
            "job" -> w.jobs[p[1]]?.let { "$base/jobs/${it.id}" to enc(JobRecord.serializer(), it) }
            "order" -> {
                val orderId = if (p.size >= 3) p[2] else p[1]
                w.orders[orderId]?.let { "$base/jobs/${it.jobId}/orders/${it.id}" to enc(OrderRecord.serializer(), it) }
            }
            "clause" -> w.clause?.let { "$base/config/clause" to enc(ClauseRecord.serializer(), it) }
            "erase" -> "$base/config/erase" to buildJsonObject {
                put("schemaVersion", 1)
                put("startedAt", now())
            }
            else -> null
        } ?: return null

        return when (val r = CloudShape.shape(p[0], raw)) {
            is CloudShape.Result.Ok -> CloudRecord.Ok(path, r.data)
            is CloudShape.Result.Bad -> CloudRecord.Bad(r.problems)
        }
    }

    private val READER_KEYS = setOf("secondReader", "clauseCheck", "updatedAt")
    private val VOID_KEYS = setOf("status", "voidReason", "voidedAtDevice", "replacedBy", "updatedAt")

    /**
     * The waits before a refused write is tried again while online (the emulator run of 18 Nov: 20 first writes refused,
     * nothing sent until a restart). A fixed list, so it ends; a new edit or the signal coming back starts it again.
     */
    var syncRetryDelaysMs: List<Long> = listOf(5_000L, 15_000L, 60_000L, 300_000L)
    private var retryRound = 0
    private var retryJob: kotlinx.coroutines.Job? = null

    private fun retryLater(left: Boolean) {
        if (!left || !online) { retryRound = 0; return }
        if (retryJob?.isActive == true) return
        val wait = syncRetryDelaysMs.getOrNull(retryRound) ?: return
        retryRound++
        retryJob = env.scope.launch {
            kotlinx.coroutines.delay(wait)
            retryJob = null
            syncNow()
        }
    }

    suspend fun syncNow() = lock.withLock {
        if (!online) return@withLock
        val signed = env.account.ensure(true) as? SignInState.SignedIn ?: return@withLock
        val w = ws.value
        if (w.unsynced.isEmpty()) return@withLock

        val done = mutableSetOf<String>()
        val problems = mutableMapOf<String, List<String>>()
        val order = listOf("business", "price-item", "job", "order", "clause", "erase")

        for (key in w.unsynced.sortedBy { order.indexOf(it.substringBefore('/')) }) {
            // A copy in conflict stays on this device only (spec 6.8 step 9, web sync.ts flushJournal).
            if (key.startsWith("order/") && w.inConflict(key.substringAfterLast('/'))) { done += key; continue }
            when (val r = cloudRecord(signed.uid, key, w)) {
                null -> done += key
                is CloudRecord.Bad -> problems[key] = r.problems
                is CloudRecord.Ok -> {
                    if (writeRecord(key, r, w)) {
                        done += key
                        if (key.startsWith("order/")) {
                            val orderId = key.substringAfterLast('/')
                            // Every journal entry of this order is now up (a void order went up signed, then void).
                            val entries = w.journal.values.filter { it.target.endsWith("/$orderId") && it.state != "synced" }
                            if (entries.isNotEmpty()) {
                                save({ ws -> ws.copy(journal = ws.journal + entries.associate { it.id to it.copy(state = "synced") }) })
                            }
                        }
                    }
                }
            }
        }

        problemsFlow.value = problems
        if (done.isNotEmpty() && !loadFailed.value) {
            val next = ws.value.copy(unsynced = ws.value.unsynced - done)
            runCatching { env.store.saveWorkspace(next) }
            ws.value = next
        }
        // A write the account refused (not one that failed its schema check, which a retry cannot mend) goes again later.
        retryLater((ws.value.unsynced - problems.keys).isNotEmpty())
    }

    /**
     * One record to the account. Orders go the way the rules allow (web sync.ts): a signed order's first write lets
     * the server stamp signedAtServer; once it is up, a void sends only the void fields and a reader only its result.
     * A void order whose signed form never went up goes in two steps: signed first, then the void.
     */
    private suspend fun writeRecord(key: String, r: CloudRecord.Ok, w: Workspace): Boolean {
        if (key == "erase") return env.account.markErase(r.path)
        if (!key.startsWith("order/")) return env.account.write(r.path, r.data)
        val orderId = key.split('/').let { if (it.size >= 3) it[2] else it[1] }
        val status = w.orders[orderId]?.status
        if (status != "signed" && status != "void") return env.account.write(r.path, r.data)
        val up = w.journal.values.any { it.kind == "sign" && it.target.endsWith("/$orderId") && it.state == "synced" }
        if (status == "signed") {
            return if (up) env.account.writeOrder(r.path, r.data, firstSigned = false, onlyKeys = READER_KEYS)
            else firstSignedWrite(orderId, r.path, r.data)
        }
        if (!up) {
            val asSigned = JsonObject(r.data.filterKeys { it !in VOID_KEYS } + ("status" to JsonPrimitive("signed")))
            if (!firstSignedWrite(orderId, r.path, asSigned)) return false
        }
        return env.account.writeOrder(r.path, r.data, firstSigned = false, onlyKeys = VOID_KEYS)
    }

    /**
     * A signed order's first write. A refusal by the rules makes every unsynced journal entry of the order a conflict
     * (spec 6.8 step 9, V30): nothing is overwritten, the record says the cloud copy needs review, and it is not sent
     * again. Answers true only when the server took it.
     */
    private suspend fun firstSignedWrite(orderId: String, path: String, data: kotlinx.serialization.json.JsonObject): Boolean =
        when (env.account.writeSigned(path, data)) {
            SignedWrite.OK -> true
            SignedWrite.FAILED -> false
            SignedWrite.REFUSED -> {
                save({ ws ->
                    val mine = ws.journal.values.filter { it.target.endsWith("/$orderId") && it.state != "synced" }
                    ws.copy(journal = ws.journal + mine.associate { it.id to it.copy(state = "conflict") })
                })
                false
            }
        }

    fun setDraftRun(orderId: String, run: DraftRun?) {
        runsFlow.value = if (run == null) runsFlow.value - orderId else runsFlow.value + (orderId to run)
    }

    fun setChipFacts(key: String, facts: ChipFacts) {
        chipFactsFlow.value = chipFactsFlow.value + (key to facts)
    }

    fun setQuotaSpent(spent: Boolean) {
        quotaSpentFlow.value = spent
    }

    // A queued job sends with no one there: only after a Yes to the 18 or older question (an old queue may hold one).
    private fun noAdult(): HandlerResult.Fail? =
        if (ws.value.preferences?.adultConfirmed == true) null else HandlerResult.Fail("no 18 or older answer")

    private suspend fun runQueuedDraft(orderId: String, payload: String): HandlerResult = noAdult() ?: sendQueuedDraft(orderId, payload)

    private suspend fun runQueuedReader(orderId: String, payload: String?): HandlerResult = noAdult() ?: sendQueuedReader(orderId, payload)

    private suspend fun runQueuedClause(payload: String): HandlerResult = noAdult() ?: sendQueuedClause(payload)
}

/** A model run's facts for the source chip's sheet (spec 3.0; web db.ts RunMeta). */
data class RunMeta(val model: String?, val ms: Long, val kept: Int, val dropped: Int)

/**
 * The shared schema of a feature that answers in JSON (Prompts.OUTPUT_SCHEMA), null for a plain text one. The kit sends
 * it with the cloud call, so the cloud answers in exactly these keys; the device has no schema setting and reads the
 * shape line in the prompt instead.
 */
private fun answerSchema(feature: String): String? =
    com.midknightltd.signedfirst.logic.OUTPUT_SCHEMA[feature]?.takeIf { it.endsWith(".schema.json") }
        ?.let { com.midknightltd.signedfirst.logic.Shared.text("schemas/$it") }

/** Spec 5: the modes of the three features that wait for the person's yes before they may reach the cloud. */
private val SPEC_MODE = mapOf(
    Features.SCOPE_DRAFT to Mode.PREFER_ON_DEVICE,
    Features.CLAUSE_CARDS to Mode.PREFER_IN_CLOUD,
    Features.JOB_SUMMARY to Mode.PREFER_IN_CLOUD,
)
