package com.midknightltd.hybridkit.fake

import com.midknightltd.hybridkit.ai.EngineChunk
import com.midknightltd.hybridkit.ai.EngineReply
import com.midknightltd.hybridkit.ai.InstanceSpec
import com.midknightltd.hybridkit.ai.KitPrompt
import com.midknightltd.hybridkit.ai.KitSchema
import com.midknightltd.hybridkit.ai.ModelEngine
import com.midknightltd.hybridkit.core.DeviceOption
import com.midknightltd.hybridkit.core.FailureKind
import com.midknightltd.hybridkit.core.KitFailure
import com.midknightltd.hybridkit.core.Mode
import com.midknightltd.hybridkit.core.Side
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/**
 * One scripted answer. It matches a call by [feature], and by [match] (a piece of the prompt) when set.
 * [side] is what the fake SDK reports as inferenceSource: "ON_DEVICE" or "IN_CLOUD"; when null the fake picks the
 * side the real SDK would pick from the mode and the world. [error] is a FailureKind word ("rate_limited", ...).
 */
data class FakeAnswer(
    val feature: String,
    val case: String? = null,
    val match: String? = null,
    val side: String? = null,
    val text: String? = null,
    val obj: JsonElement? = null,
    val error: String? = null,
    val http: Int? = null,
    val delayMs: Long = 0,
    /** How many calls this answer serves before it is used up; 0 means it never runs out. */
    val times: Int = 0,
    /** Matches only when the cloud side would run on this model name. */
    val model: String? = null,
    /** Matches only on this side of the call: "ON_DEVICE" or "IN_CLOUD". */
    val onSide: String? = null,
    /** The service's raw response body. With [error] set, the fake throws it as the SDK's ServerException does, and the
     *  kit reads the status, the quota and the retry delay from it the real way. */
    val body: String? = null,
    /** The quota message alone. With [error] set, the fake throws it as the SDK's QuotaExceededException does. */
    val quotaMessage: String? = null,
)

/** The world the fake SDK lives in. Tests and the emulator's debug build set it. */
class FakeWorld(
    var deviceAvailable: Boolean = false,
    var online: Boolean = true,
    var deviceModelName: String? = "fake-nano",
    /** The categories AICore has on this fake phone. */
    var deviceOptions: Set<DeviceOption> = DeviceOption.entries.toSet(),
)

data class FakeCall(val spec: InstanceSpec, val prompt: String, val hadImage: Boolean, val pdfBytes: Int = 0)

/**
 * The fake model. It follows the SDK's mode rules (ONLY_ON_DEVICE throws when there is no device model,
 * PREFER_ON_DEVICE falls back to the cloud, PREFER_IN_CLOUD falls back to the device only when offline,
 * ONLY_IN_CLOUD throws when offline) and answers from the script. Debug builds only; the release gate checks that no
 * release build holds it.
 */
class FakeEngine(
    val world: FakeWorld = FakeWorld(),
    answers: List<FakeAnswer> = emptyList(),
) : ModelEngine {
    private class Slot(val answer: FakeAnswer, var used: Int = 0)

    private val slots = mutableListOf<Slot>()
    private val json = Json { ignoreUnknownKeys = false }
    /** Every call, in order. Copy on write: a test may walk it (`calls.none { }`) while the router adds calls on another
     *  thread; each walk reads a snapshot, so it never throws ConcurrentModificationException. */
    val calls: MutableList<FakeCall> = java.util.concurrent.CopyOnWriteArrayList()

    init {
        script(answers)
    }

    fun script(vararg more: FakeAnswer) = script(more.toList())

    @Synchronized fun script(more: List<FakeAnswer>) {
        more.forEach { slots += Slot(it) }
    }

    override suspend fun generateText(spec: InstanceSpec, prompt: KitPrompt): EngineReply<String> {
        val (answer, side) = answer(spec, prompt)
        val text = answer.text ?: answer.obj?.toString() ?: ""
        return EngineReply(text, text, side, world.deviceModelName.takeIf { side == Side.DEVICE })
    }

    override suspend fun <T : Any> generateObject(spec: InstanceSpec, prompt: KitPrompt, schema: KitSchema<T>): EngineReply<T> {
        val (answer, side) = answer(spec, prompt)
        val element = answer.obj ?: answer.text?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() }
            ?: throw KitFailure(FailureKind.BAD_OUTPUT, "the answer is not JSON")
        val value = runCatching { json.decodeFromJsonElement(schema.serializer, element) }.getOrElse {
            throw KitFailure(FailureKind.BAD_OUTPUT, "the answer does not fit the type", it)
        }
        return EngineReply(value, element.toString(), side, world.deviceModelName.takeIf { side == Side.DEVICE })
    }

    override fun streamText(spec: InstanceSpec, prompt: KitPrompt): Flow<EngineChunk> = flow {
        val (answer, side) = answer(spec, prompt)
        val text = answer.text ?: ""
        for (piece in Regex("""\S+\s*|\s+""").findAll(text)) emit(EngineChunk(piece.value, side))
    }

    private suspend fun answer(spec: InstanceSpec, prompt: KitPrompt): Pair<FakeAnswer, Side> {
        synchronized(this) { calls += FakeCall(spec, prompt.text, prompt.image != null, prompt.pdf?.size ?: 0) }
        val natural = naturalSide(spec)
        val answer = pick(spec, prompt.text, natural)
        if (answer.delayMs > 0) delay(answer.delayMs)
        answer.quotaMessage?.let { if (answer.error != null) throw QuotaExceededException(it) }
        answer.body?.let { if (answer.error != null) throw ServerException(it) }
        answer.error?.let { throw KitFailure(FailureKind.fromWord(it), "fake $it", null, answer.http) }
        val reported = when (answer.side) {
            "ON_DEVICE", "device" -> Side.DEVICE
            "IN_CLOUD", "cloud" -> Side.CLOUD
            else -> natural
        }
        return answer to reported
    }

    private fun deviceOk(spec: InstanceSpec) = world.deviceAvailable && spec.deviceOption in world.deviceOptions

    private fun naturalSide(spec: InstanceSpec): Side = when (spec.mode) {
        Mode.ONLY_ON_DEVICE -> if (deviceOk(spec)) Side.DEVICE else throw KitFailure(FailureKind.DEVICE_MISSING, "fake: no model")
        Mode.PREFER_ON_DEVICE -> when {
            deviceOk(spec) -> Side.DEVICE
            world.online -> Side.CLOUD
            else -> throw KitFailure(FailureKind.OFFLINE, "fake: offline")
        }
        Mode.PREFER_IN_CLOUD -> when {
            world.online -> Side.CLOUD
            deviceOk(spec) -> Side.DEVICE
            else -> throw KitFailure(FailureKind.OFFLINE, "fake: offline")
        }
        Mode.ONLY_IN_CLOUD -> if (world.online) Side.CLOUD else throw KitFailure(FailureKind.OFFLINE, "fake: offline")
    }

    @Synchronized private fun pick(spec: InstanceSpec, prompt: String, natural: Side): FakeAnswer {
        val sideName = if (natural == Side.DEVICE) "ON_DEVICE" else "IN_CLOUD"
        val slot = slots.firstOrNull { s ->
            val a = s.answer
            a.feature == spec.feature &&
                (a.match == null || prompt.contains(a.match)) &&
                (a.model == null || (natural == Side.CLOUD && a.model == spec.cloudModel)) &&
                (a.onSide == null || a.onSide == sideName || a.onSide == natural.name.lowercase()) &&
                (a.times == 0 || s.used < a.times)
        } ?: error("no fake answer for feature ${spec.feature} on $sideName")
        slot.used++
        return slot.answer
    }
}

/** Named as the SDK's exceptions, which the kit's Failures.classify reads by name and text. */
class QuotaExceededException(message: String) : RuntimeException(message)
class ServerException(message: String) : RuntimeException(message)
