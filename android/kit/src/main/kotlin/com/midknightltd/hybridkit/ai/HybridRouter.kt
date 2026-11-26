package com.midknightltd.hybridkit.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import com.midknightltd.hybridkit.guard.DeviceValueReader
import com.midknightltd.hybridkit.guard.GuardError
import com.midknightltd.hybridkit.guard.LeftOut
import com.midknightltd.hybridkit.guard.SalvageResult
import com.midknightltd.hybridkit.guard.SchemaGuard
import com.midknightltd.hybridkit.core.Clock
import com.midknightltd.hybridkit.core.DeviceOption
import com.midknightltd.hybridkit.core.FailureKind
import com.midknightltd.hybridkit.core.Failures
import com.midknightltd.hybridkit.core.KitFailure
import com.midknightltd.hybridkit.core.Mode
import com.midknightltd.hybridkit.core.Side
import com.midknightltd.hybridkit.core.SignalSource
import com.midknightltd.hybridkit.gate.DeviceStatusSource
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

typealias DeviceRetype = (path: String, text: String, prompt: KitPrompt) -> JsonPrimitive?

/**
 * One AI feature of an app. [cloudModels] is read on every call, so a Remote Config change takes effect at once;
 * it must already be filtered by the allow list (see ModelConfig).
 */
data class Feature(
    val id: String,
    val mode: Mode,
    val cloudModels: () -> List<String>,
    val deviceTimeoutMs: Long = 90_000,
    val cloudTimeoutMs: Long = 30_000,
    /** Step down the cloud model list on a 429. False means a 429 fails at once (the app shows "The cloud is busy."). */
    val stepDownOnQuota: Boolean = true,
    /** PREFER_IN_CLOUD only: when every cloud model is out of quota, ask the device model (the SDK does not). */
    val deviceAfterQuota: Boolean = true,
    val maxOutputTokens: Int? = null,
    val temperature: Float? = null,
    /**
     * The most tokens a device answer may use. The device window is 4096 tokens for the prompt, instructions,
     * schema and answer together, so a runaway answer fails fast instead of filling it. Null means no cap beyond
     * [maxOutputTokens]. The cloud never gets this cap (the iPhone kit's FeatureSpec.deviceAnswerTokens).
     */
    val deviceAnswerTokens: Int? = null,
    /**
     * The answer's JSON Schema text, for a feature whose answer is JSON read through [HybridRouter.text] (the web
     * kit's output 'json' with its schemaId). The cloud model then answers in this shape: responseMimeType
     * "application/json" and the schema as responseJsonSchema. The device model has no schema setting (OnDeviceConfig
     * in firebase-ai 18.2.0), so the prompt must still show the answer shape. A typed call ([HybridRouter.obj]) needs
     * none: the SDK's generateObject sends the @Generable schema itself. The schema guard still checks every answer.
     */
    val answerSchema: String? = null,
    /** Enable repair of on-device answers in [HybridRouter.objChecked]. */
    val deviceSalvage: Boolean = false,
    /** Optional reader for individual strings before repair. Quote fields are kept as written. */
    val deviceRetype: DeviceRetype? = null,
    /** With deviceSalvage, accept lines with these extra labels. An empty map uses the field names. */
    val deviceLineLabels: Map<String, List<String>>? = null,
)

/** A model answer the app can show. [side] comes only from the SDK's response. */
data class ModelReply<T>(
    val value: T,
    val text: String,
    val side: Side,
    val cloudModel: String?,
    val ms: Long,
    val deviceModelName: String?,
    val attempts: Int,
    val leftOut: List<LeftOut> = emptyList(),
)

sealed interface RunResult<out T> {
    data class Ok<T>(val reply: ModelReply<T>) : RunResult<T>
    data class Failed(val failure: KitFailure, val triedModels: List<String>) : RunResult<Nothing>
}

/** One record per call the app makes (not per retry inside it). The ledger and telemetry listen to these. */
data class RunRecord(
    val feature: String,
    val side: Side?,
    val ok: Boolean,
    val failure: FailureKind?,
    val rejectReason: String?,
    val cloudModel: String?,
    val ms: Long,
    val payloadBytes: Int,
    val attempts: Int,
)

fun interface RunListener {
    suspend fun onRun(record: RunRecord)

    /**
     * Called before the router tries the next cloud model after a 429 (or a 503 that is still busy after its retries,
     * which counts as a 429). Only when another cloud model is left. The app may say "Trying another cloud model."
     */
    suspend fun onStepDown(feature: String, fromModel: String, toModel: String) {}
}

/** Whether cloud steps are allowed now: the user's switch, Remote Config's switch and the region rule together. */
fun interface CloudSwitch {
    fun cloudOn(): Boolean
}

/** The result of a call whose answer must pass a plain code check before it is shown. */
/** A failed check: [reason] is the ledger's code (spec: schema, empty, quote, digits, ...); [rule] goes in the retry line. */
data class Reject(val reason: String, val rule: String)

data class Checked<T>(
    /** The accepted model value, or null when the app must use its plain code path. */
    val value: T?,
    /** DEVICE or CLOUD when a model answer passed; APP when the plain code path must answer. */
    val side: Side,
    val reply: ModelReply<T>?,
    /** Each failed check's rule text, in order. */
    val rejects: List<String>,
    val failure: KitFailure?,
) {
    /** Each omitted field or item in the accepted device answer. */
    val leftOut: List<LeftOut> get() = reply?.leftOut.orEmpty()
}

/** Inside [HybridRouter.checked], records are held here so the check's verdict can be added before they are written. */
private class RecordSink : AbstractCoroutineContextElement(Key) {
    var last: RunRecord? = null
    companion object Key : CoroutineContext.Key<RecordSink>
}

/**
 * The hybrid router. It builds one model instance per feature, mode and cloud model, runs each call with the right
 * time limit, steps down the cloud model list on a 429, retries busy errors, and reports the side the SDK says
 * answered.
 */
class HybridRouter(
    private val engine: ModelEngine,
    private val gate: DeviceStatusSource,
    private val signal: SignalSource,
    private val cloud: CloudSwitch,
    private val clock: Clock = Clock.SYSTEM,
    private val sleeper: suspend (Long) -> Unit = { delay(it) },
    private val listener: RunListener? = null,
    /** The waits before each retry after a busy device (Android ErrorCode.BUSY); one more busy answer fails. Each app
     *  sets the waits its spec names; the default is 1, 2, 4 s. */
    private val deviceBusyWaitsMs: List<Long> = listOf(1_000L, 2_000L, 4_000L),
    private val deviceClock: Clock = Clock { System.nanoTime() / 1_000_000 },
) {
    /** The line added to a prompt when a model answer broke a rule. */
    var retryLine: String = "Your last answer broke this rule: {rule}. Follow every rule."

    private val features = ConcurrentHashMap<String, Feature>()
    private val specs: MutableSet<InstanceSpec> = ConcurrentHashMap.newKeySet()

    fun register(feature: Feature) {
        features[feature.id] = feature
    }

    fun feature(id: String): Feature = features[id] ?: error("feature not registered: $id")

    /** The IDs currently registered on this router. */
    fun featureIds(): Set<String> = features.keys.toSet()

    /** Answers before the call: will this feature's next call (with this prompt) go to the cloud? */
    fun willUseCloud(featureId: String, prompt: KitPrompt? = null): Boolean {
        val f = feature(featureId)
        val cloudOk = cloud.cloudOn() && signal.online.value
        return when (f.mode) {
            Mode.ONLY_ON_DEVICE -> false
            Mode.ONLY_IN_CLOUD, Mode.PREFER_IN_CLOUD -> cloudOk
            Mode.PREFER_ON_DEVICE -> cloudOk && (!gate.isReady || (prompt != null && tooBigForDevice(prompt)))
        }
    }

    /** Text answer. [force] pins the side (used to ask the same side again). */
    suspend fun text(featureId: String, prompt: KitPrompt, force: Side? = null): RunResult<String> =
        run(featureId, prompt, force) { spec -> engine.generateText(spec, prompt) }

    /** Typed answer through the @Generable schema. */
    suspend fun <T : Any> obj(featureId: String, prompt: KitPrompt, schema: KitSchema<T>, force: Side? = null): RunResult<T> =
        run(featureId, prompt, force) { spec -> engine.generateObject(spec, prompt, schema) }

    /**
     * Streams a text answer (no retries inside a stream). The side of the first chunk is the side for the whole
     * answer. One record is written when the stream ends.
     */
    fun stream(featureId: String, prompt: KitPrompt): Flow<EngineChunk> = flow {
        val f = feature(featureId)
        val deviceDeadline = deviceClock.nowMs() + f.deviceTimeoutMs
        val plan = plan(f, null, deviceDeadline)
        if (plan is Plan.Refuse) throw plan.failure
        plan as Plan.Go
        val model = plan.models.firstOrNull() ?: DEVICE_ONLY_MODEL
        val spec = spec(f, plan.mode, model, gate.option)
        val started = clock.nowMs()
        var side: Side? = null
        try {
            val collectAnswer: suspend () -> Unit = {
                engine.streamText(spec, prompt).collect { chunk ->
                    if (side == null) side = chunk.side
                    emit(chunk)
                }
            }
            if (startsOnDevice(plan.mode, plan.deviceReady)) {
                withTimeoutOrNull(deviceTimeLeft(deviceDeadline)) { collectAnswer() } ?: throw timedOut()
            } else {
                collectAnswer()
            }
            emitRecord(RunRecord(f.id, side, true, null, null, model.takeIf { side == Side.CLOUD }, clock.nowMs() - started,
                if (side == Side.CLOUD) prompt.textBytes + prompt.fileBytes else 0, 1))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            val failure = Failures.classify(e)
            emitRecord(RunRecord(f.id, null, false, failure.kind, null, null, clock.nowMs() - started, 0, 1))
            throw failure
        }
    }

    /**
     * Runs a call whose answer must pass [check] (null means it passed, else the rule it broke).
     * Order: ask; on a failed check ask the same side once more with [retryLine]; if that fails too and
     * [cloudOnSecondFail] is set, the first answer came from the device and the cloud is allowed, ask the cloud once;
     * then hand back Side.APP so the app uses its plain code path. An answer that failed a check is never returned.
     */
    suspend fun <T> checked(
        featureId: String,
        prompt: KitPrompt,
        call: suspend (KitPrompt, Side?) -> RunResult<T>,
        check: (T) -> String?,
        cloudOnSecondFail: Boolean = false,
    ): Checked<T> = checkedWithReason(featureId, prompt, call, { v -> check(v)?.let { Reject(it, it) } }, cloudOnSecondFail)

    /**
     * As [checked], but [check] names the ledger's reason code apart from the rule the retry line quotes (as web's
     * check returns { reason, rule }). The ledger stores [Reject.reason]; the retry line says [Reject.rule].
     */
    suspend fun <T> checkedWithReason(
        featureId: String,
        prompt: KitPrompt,
        call: suspend (KitPrompt, Side?) -> RunResult<T>,
        check: (T) -> Reject?,
        cloudOnSecondFail: Boolean = false,
    ): Checked<T> = checkedReplies(featureId, prompt, call, { reply -> reply to check(reply.value) }, cloudOnSecondFail)

    private suspend fun <A, T> checkedReplies(
        featureId: String,
        prompt: KitPrompt,
        call: suspend (KitPrompt, Side?) -> RunResult<A>,
        check: (ModelReply<A>) -> Pair<ModelReply<T>?, Reject?>,
        cloudOnSecondFail: Boolean,
    ): Checked<T> {
        val f = feature(featureId)
        val rejects = mutableListOf<String>()
        var lastFailure: KitFailure? = null

        suspend fun attempt(p: KitPrompt, side: Side?): Pair<ModelReply<T>?, Side?> {
            val sink = RecordSink()
            val result = withContext(sink) { call(p, side) }
            val record = sink.last
            return when (result) {
                is RunResult.Failed -> {
                    lastFailure = result.failure
                    record?.let { emitRecord(it) }
                    null to null
                }
                is RunResult.Ok -> {
                    val (reply, reject) = check(result.reply)
                    if (reject != null) {
                        rejects += reject.rule
                        record?.let { emitRecord(it.copy(ok = false, rejectReason = reject.reason)) }
                    } else {
                        record?.let { emitRecord(it) }
                    }
                    (if (reject == null) reply else null) to result.reply.side
                }
            }
        }

        val (first, firstSide) = attempt(prompt, null)
        if (first != null) return Checked(first.value, first.side, first, rejects, null)
        if (firstSide == null) return Checked(null, Side.APP, null, rejects, lastFailure)

        val (second) = attempt(prompt.plus(retryLine.replace("{rule}", rejects.last())), firstSide)
        if (second != null) return Checked(second.value, second.side, second, rejects, null)

        if (cloudOnSecondFail && firstSide == Side.DEVICE && f.mode.canUseCloud &&
            cloud.cloudOn() && signal.online.value
        ) {
            val (third) = attempt(prompt, Side.CLOUD)
            if (third != null) return Checked(third.value, third.side, third, rejects, null)
        }
        return Checked(null, Side.APP, null, rejects, lastFailure)
    }

    /**
     * A typed call whose answer must pass the FULL shared schema file [KitSchema.guardFile], bounds included (the model
     * itself sees no bounds, see withoutBounds), then [check]. Opted-in device answers may be repaired first, with
     * omissions in [Checked.leftOut]. Answers that still fail the schema, typed decoding or [check] are refused whole.
     * A failed check gets one retry with [retryLine], then Side.APP if no allowed cloud try passes.
     */
    suspend fun <T : Any> objChecked(
        featureId: String,
        prompt: KitPrompt,
        schema: KitSchema<T>,
        guard: SchemaGuard,
        cloudOnSecondFail: Boolean = false,
        check: (T) -> String? = { null },
    ): Checked<T> {
        val file = requireNotNull(schema.guardFile) { "objChecked needs the schema's shared file" }
        val f = feature(featureId)
        val retype: DeviceValueReader? = f.deviceRetype?.let { read -> { path, text -> read(path, text, prompt) } }
        fun reject(rule: String): Pair<ModelReply<T>?, Reject> = null to Reject(rule, rule)
        return checkedReplies<T?, T>(
            featureId, prompt,
            call = { p, side -> run(featureId, p, side) { spec ->
                if (f.deviceSalvage && spec.mode != Mode.ONLY_IN_CLOUD) engine.generateObjectForRepair(spec, p, schema)
                else engine.generateObject(spec, p, schema)
            } },
            check = verify@{ reply ->
                val value: T
                var leftOut = emptyList<LeftOut>()
                if (f.deviceSalvage && reply.side == Side.DEVICE) {
                    when (val repaired = repairTyped(guard, file, schema, reply, f.deviceLineLabels, retype)) {
                        is SalvageResult.Refused -> return@verify reject(ruleText(repaired.errors.first()))
                        is SalvageResult.Ok -> {
                            value = try {
                                repairedJson.decodeFromJsonElement(schema.serializer, repaired.value)
                            } catch (_: IllegalArgumentException) {
                                return@verify reject("the answer does not fit the type")
                            }
                            leftOut = repaired.leftOut
                        }
                    }
                } else {
                    value = reply.value ?: return@verify reject("the answer does not fit the type")
                    typedRule(guard, schema, reply.text, value)?.let { return@verify reject(it) }
                }
                check(value)?.let { return@verify reject(it) }
                ModelReply(value, reply.text, reply.side, reply.cloudModel, reply.ms, reply.deviceModelName, reply.attempts, leftOut) to null
            },
            cloudOnSecondFail = cloudOnSecondFail,
        )
    }

    private fun <T : Any> repairTyped(
        guard: SchemaGuard, file: String, schema: KitSchema<T>, reply: ModelReply<T?>,
        lineLabels: Map<String, List<String>>?, retype: DeviceValueReader?,
    ): SalvageResult {
        guard.salvageDeviceText(file, reply.text, lineLabels, retype)?.let { return it }
        val value = reply.value ?: return SalvageResult.Refused(listOf(GuardError("", "json", "not JSON")))
        val absent = guard.salvageDeviceAnswer(file, absentJson.encodeToJsonElement(schema.serializer, value), retype)
        if (absent is SalvageResult.Ok) return absent
        val explicit = guard.salvageDeviceAnswer(file, nullJson.encodeToJsonElement(schema.serializer, value), retype)
        return if (explicit is SalvageResult.Ok) explicit else absent
    }

    /**
     * The full schema check of a typed answer. Text that is JSON is checked as sent. The phone model's typed answer is
     * an object with no text (Pixel, 25 Nov 2026: the empty text was refused and every typed read failed), so then the
     * object itself is written out and checked. A field the object leaves empty may be absent or null there: the schema
     * takes one of the two.
     */
    private fun <T : Any> typedRule(guard: SchemaGuard, schema: KitSchema<T>, text: String, value: T): String? {
        val file = requireNotNull(schema.guardFile)
        // A fence anywhere and a bare list for a one list schema are read (SchemaGuard.shape); the check still runs.
        guard.shape(file, text)?.let { return schemaRule(guard, file, it) }
        val absent = schemaRule(guard, file, absentJson.encodeToJsonElement(schema.serializer, value)) ?: return null
        return if (schemaRule(guard, file, nullJson.encodeToJsonElement(schema.serializer, value)) == null) null else absent
    }

    private fun schemaRule(guard: SchemaGuard, file: String, element: JsonElement): String? {
        return guard.check(file, element).errors.firstOrNull()?.let(::ruleText)
    }

    private fun ruleText(error: GuardError): String = "${error.path.ifEmpty { "/" }} ${error.message}"

    /** For tests: the instance specs built so far. */
    fun builtSpecs(): Set<InstanceSpec> = specs.toSet()

    // ---- the call itself ----

    private sealed interface Plan {
        data class Go(val mode: Mode, val models: List<String>, val deviceReady: Boolean) : Plan
        data class Refuse(val failure: KitFailure) : Plan
    }

    /** Picks the mode for this call from the feature, the forced side, the cloud switch, the signal and the gate. */
    private suspend fun plan(f: Feature, force: Side?, deviceDeadline: Long): Plan {
        val cloudOk = cloud.cloudOn()
        val online = signal.online.value
        var mode = when (force) {
            Side.DEVICE -> Mode.ONLY_ON_DEVICE
            Side.CLOUD -> Mode.ONLY_IN_CLOUD
            else -> f.mode
        }
        if (!cloudOk) {
            if (mode == Mode.ONLY_IN_CLOUD) return Plan.Refuse(KitFailure(FailureKind.CLOUD_OFF))
            mode = Mode.ONLY_ON_DEVICE
        }
        if (mode == Mode.ONLY_IN_CLOUD && !online) return Plan.Refuse(KitFailure(FailureKind.OFFLINE))
        val models = f.cloudModels()
        if (mode.canUseCloud && models.isEmpty()) {
            if (mode == Mode.ONLY_IN_CLOUD) return Plan.Refuse(KitFailure(FailureKind.CLOUD_OFF, "no cloud model"))
            mode = Mode.ONLY_ON_DEVICE
        }
        if (mode == Mode.ONLY_IN_CLOUD) return Plan.Go(mode, models, deviceReady = false)
        val ready = withTimeoutOrNull(deviceTimeLeft(deviceDeadline)) { gate.checkReady() }
        if (ready == null) {
            if (mode == Mode.ONLY_ON_DEVICE || !online || deviceTimeLeft(deviceDeadline) <= 0) {
                return Plan.Refuse(timedOut())
            }
            return Plan.Go(Mode.ONLY_IN_CLOUD, models, deviceReady = false)
        }
        if (!ready) {
            if (mode == Mode.ONLY_ON_DEVICE) return Plan.Refuse(KitFailure(FailureKind.DEVICE_MISSING))
            if (!online) return Plan.Refuse(KitFailure(FailureKind.OFFLINE))
        }
        return Plan.Go(mode, models, ready)
    }

    private fun spec(f: Feature, mode: Mode, model: String, option: DeviceOption) =
        InstanceSpec(f.id, mode, model, option, f.maxOutputTokens, f.temperature,
            deviceAnswerTokens = if (mode == Mode.ONLY_IN_CLOUD) null else f.deviceAnswerTokens, answerSchema = f.answerSchema,
            acceptDeviceLines = mode != Mode.ONLY_IN_CLOUD && f.deviceSalvage && f.deviceLineLabels != null).also { specs += it }

    private fun startsOnDevice(mode: Mode, ready: Boolean): Boolean = when (mode) {
        Mode.ONLY_ON_DEVICE -> true
        Mode.ONLY_IN_CLOUD -> false
        Mode.PREFER_ON_DEVICE -> ready
        Mode.PREFER_IN_CLOUD -> !signal.online.value
    }

    private fun deviceTimeLeft(deadline: Long): Long = deadline - deviceClock.nowMs()

    private fun timedOut() = KitFailure(FailureKind.TIMEOUT, "no answer in time")

    /** A cloud call past its time limit; not a CancellationException, so the step down above sees it. */
    private class CloudTimedOut : Exception("no answer in time")

    private suspend fun <T> run(
        featureId: String,
        prompt: KitPrompt,
        force: Side?,
        call: suspend (InstanceSpec) -> EngineReply<T>,
    ): RunResult<T> {
        val f = feature(featureId)
        val deviceDeadline = deviceClock.nowMs() + f.deviceTimeoutMs
        val started = clock.nowMs()
        val tried = mutableListOf<String>()
        var attempts = 0

        suspend fun failed(failure: KitFailure): RunResult<T> {
            emitRecord(RunRecord(f.id, null, false, failure.kind, null, null, clock.nowMs() - started, 0, attempts))
            return RunResult.Failed(failure, tried.toList())
        }

        val plan = plan(f, force, deviceDeadline)
        if (plan is Plan.Refuse) return failed(plan.failure)
        var models: List<String> = emptyList()
        var index = 0
        suspend fun tellStepDown(from: String) {
            val next = models.getOrNull(index + 1) ?: return
            listener?.onStepDown(f.id, from, next)
        }
        plan as Plan.Go

        var mode = plan.mode
        models = if (mode == Mode.ONLY_ON_DEVICE) listOf(plan.models.firstOrNull() ?: DEVICE_ONLY_MODEL) else plan.models
        var option = gate.option
        var optionStepped = false
        var deviceAfterQuotaUsed = false
        var rebuild = false
        var lastFailure = KitFailure(FailureKind.OTHER)

        while (true) {
            if (index >= models.size) {
                // Every cloud model is out. PREFER_IN_CLOUD may still ask the device (the SDK only does so offline).
                if (f.mode == Mode.PREFER_IN_CLOUD && force == null && f.deviceAfterQuota && !deviceAfterQuotaUsed &&
                    plan.deviceReady && lastFailure.kind == FailureKind.RATE_LIMITED
                ) {
                    deviceAfterQuotaUsed = true
                    mode = Mode.ONLY_ON_DEVICE
                    models = listOf(models.firstOrNull() ?: DEVICE_ONLY_MODEL)
                    index = 0
                    continue
                }
                return failed(lastFailure)
            }
            val model = models[index]
            val spec = spec(f, mode, model, option)
            if (mode.canUseCloud && model !in tried) tried += model
            var serverRetries = 0
            var deviceRetries = 0
            var stepModel = false
            val onDevice = startsOnDevice(mode, plan.deviceReady)
            suspend fun waitBeforeRetry(ms: Long): Boolean {
                if (!onDevice) {
                    sleeper(ms)
                    return true
                }
                return withTimeoutOrNull(deviceTimeLeft(deviceDeadline)) { sleeper(ms) } != null
            }
            while (!stepModel) {
                attempts++
                val failure: KitFailure = try {
                    val limit = if (onDevice) deviceTimeLeft(deviceDeadline) else f.cloudTimeoutMs
                    val reply = withTimeoutOrNull(limit) { call(spec) }
                        ?: if (onDevice) return failed(timedOut()) else throw CloudTimedOut()
                    val cloudModel = model.takeIf { reply.side == Side.CLOUD }
                    val ms = clock.nowMs() - started
                    val bytes = if (reply.side == Side.CLOUD) prompt.textBytes + prompt.fileBytes else 0
                    emitRecord(RunRecord(f.id, reply.side, true, null, null, cloudModel, ms, bytes, attempts))
                    return RunResult.Ok(
                        ModelReply(reply.value, reply.text, reply.side, cloudModel, ms, reply.deviceModelName, attempts),
                    )
                } catch (e: CloudTimedOut) {
                    timedOut()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    Failures.tooBigForQuota(Failures.classify(e), if (mode == Mode.ONLY_ON_DEVICE) 0L else (prompt.textBytes + prompt.fileBytes).toLong())
                }
                lastFailure = failure
                when (failure.kind) {
                    FailureKind.SERVER_BUSY -> {
                        // Contest FAQ: "retry temporary errors (503) with exponential backoff". 2, 4, 8 s, then as a 429.
                        if (serverRetries < 3) {
                            if (!waitBeforeRetry(2_000L shl serverRetries)) return failed(timedOut())
                            serverRetries++
                        } else {
                            lastFailure = KitFailure(FailureKind.RATE_LIMITED, "still busy after retries", failure)
                            if (mode.canUseCloud && f.stepDownOnQuota) { stepModel = true; tellStepDown(model) } else return failed(lastFailure)
                        }
                    }
                    FailureKind.DEVICE_BUSY -> {
                        // AICore's per app quota: "consider using exponential backoff". The app's waits, then fail.
                        if (deviceRetries < deviceBusyWaitsMs.size) {
                            if (!waitBeforeRetry(deviceBusyWaitsMs[deviceRetries])) return failed(timedOut())
                            deviceRetries++
                        } else {
                            return failed(failure)
                        }
                    }
                    FailureKind.RATE_LIMITED -> {
                        if (mode.canUseCloud && f.stepDownOnQuota) { stepModel = true; tellStepDown(model) } else return failed(failure)
                    }
                    // A slow cloud model is skipped like a busy one: the next model in the config's order answers in
                    // the same call. Before, the call failed here, and every new call began at this model again.
                    FailureKind.TIMEOUT -> {
                        if (!onDevice && mode.canUseCloud && f.stepDownOnQuota) { stepModel = true; tellStepDown(model) } else return failed(failure)
                    }
                    FailureKind.DEVICE_MISSING -> {
                        if (mode == Mode.ONLY_ON_DEVICE && !optionStepped &&
                            option != DeviceOption.STABLE && gate.isReady
                        ) {
                            gate.onOptionFailed(option)
                            option = DeviceOption.STABLE
                            optionStepped = true
                            rebuild = true
                            stepModel = true
                        } else {
                            return failed(failure)
                        }
                    }
                    else -> return failed(failure)
                }
            }
            if (rebuild) rebuild = false else index++
        }
    }

    private suspend fun emitRecord(record: RunRecord) {
        val sink = currentCoroutineContext()[RecordSink]
        if (sink != null) sink.last = record else listener?.onRun(record)
    }

    private fun tooBigForDevice(prompt: KitPrompt): Boolean = prompt.text.length / CHARS_PER_TOKEN > DEVICE_TOKEN_LIMIT

    companion object {
        private val absentJson = Json { encodeDefaults = true; explicitNulls = false }
        private val nullJson = Json { encodeDefaults = true; explicitNulls = true }
        private val repairedJson = Json { ignoreUnknownKeys = true }
        /** "The maximum token limit for the entire on-device inference request is 4000 tokens" (Android get started). */
        const val DEVICE_TOKEN_LIMIT = 4_000
        /** A plain estimate: about four characters of English per token. */
        const val CHARS_PER_TOKEN = 4
        /** An ONLY_ON_DEVICE instance still needs a cloud model name in the SDK's call; it is never used. */
        const val DEVICE_ONLY_MODEL = "gemini-3.5-flash-lite"
    }
}
