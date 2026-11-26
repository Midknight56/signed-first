package com.midknightltd.hybridkit.ai

import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.InferenceMode
import com.google.firebase.ai.InferenceSource
import com.google.firebase.ai.OnDeviceConfig
import com.google.firebase.ai.OnDeviceModelOption
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.GenerateContentResponse
import com.google.firebase.ai.type.GenerationConfig
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.midknightltd.hybridkit.core.DeviceOption
import com.midknightltd.hybridkit.core.FailureKind
import com.midknightltd.hybridkit.core.KitFailure
import com.midknightltd.hybridkit.core.Mode
import com.midknightltd.hybridkit.core.Side
import com.midknightltd.hybridkit.guard.AnswerJson
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * The real engine: Firebase AI Logic with the Gemini Developer API backend. One GenerativeModel per [InstanceSpec]
 * (the contest FAQ: "you create a separate model instance for each configuration"). The side of each answer is read
 * from `response.inferenceSource` and nothing else.
 */
class FirebaseEngine(
    /** Where a model is built. Building one makes an HTTP client, which took over 5 s on a busy phone. */
    private val buildOn: CoroutineDispatcher = Dispatchers.Default,
) : ModelEngine {
    private val instances = ConcurrentHashMap<InstanceSpec, GenerativeModel>()

    fun model(spec: InstanceSpec): GenerativeModel = instances.getOrPut(spec) { build(spec) }

    /** The model for [spec], built off the main thread the first time (an "app not responding" otherwise). */
    internal suspend fun modelOffMain(spec: InstanceSpec): GenerativeModel = instances[spec] ?: withContext(buildOn) { model(spec) }

    override suspend fun generateText(spec: InstanceSpec, prompt: KitPrompt): EngineReply<String> {
        val model = modelOffMain(spec)
        val response = model.generateContent(prompt.toContent())
        val side = response.side()
        val text = response.text ?: throw KitFailure(FailureKind.BAD_OUTPUT, "empty answer")
        return EngineReply(text, text, side, deviceName(model, side))
    }

    override suspend fun <T : Any> generateObject(spec: InstanceSpec, prompt: KitPrompt, schema: KitSchema<T>): EngineReply<T> {
        val reply = readObject(spec, prompt, schema, keepDeviceJson = false)
        return EngineReply(checkNotNull(reply.value), reply.text, reply.side, reply.deviceModelName)
    }

    override suspend fun <T : Any> generateObjectForRepair(spec: InstanceSpec, prompt: KitPrompt, schema: KitSchema<T>): EngineReply<T?> =
        readObject(spec, prompt, schema, keepDeviceJson = true)

    private suspend fun <T : Any> readObject(
        spec: InstanceSpec, prompt: KitPrompt, schema: KitSchema<T>, keepDeviceJson: Boolean,
    ): EngineReply<T?> {
        val model = modelOffMain(spec)
        val response = model.generateObject(schema.firebase().withoutBounds(), prompt.toContent())
        val raw = response.response.text.orEmpty()
        val value = runCatching { response.getObject() }.getOrNull()
            ?: AnswerJson.decode(raw, schema.serializer)
        val side = response.response.side()
        if (value == null) {
            val keepRaw = keepDeviceJson && side == Side.DEVICE &&
                ((spec.acceptDeviceLines && raw.isNotBlank()) || AnswerJson.parse(raw) != null)
            if (!keepRaw) throw KitFailure(FailureKind.BAD_OUTPUT, "the answer does not fit the type")
        }
        return EngineReply(value, raw, side, deviceName(model, side))
    }

    override fun streamText(spec: InstanceSpec, prompt: KitPrompt): Flow<EngineChunk> =
        flow { emitAll(modelOffMain(spec).generateContentStream(prompt.toContent())) }.map { EngineChunk(it.text.orEmpty(), it.side()) }

    private fun build(spec: InstanceSpec): GenerativeModel {
        val cloudConfig = cloudConfig(spec)
        val deviceConfig = OnDeviceConfig(
            mode = spec.mode.toSdk(),
            maxOutputTokens = deviceTokens(spec),
            temperature = spec.temperature,
            modelOption = spec.deviceOption.toSdk(),
        )
        return Firebase.ai(backend = GenerativeBackend.googleAI())
            .generativeModel(modelName = spec.cloudModel, generationConfig = cloudConfig, onDeviceConfig = deviceConfig)
    }

    private suspend fun deviceName(model: GenerativeModel, side: Side): String? {
        if (side != Side.DEVICE) return null
        return try {
            model.onDeviceExtension?.getModelName()
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    private fun KitPrompt.toContent(): Content {
        val img = image
        val doc = pdf
        return content {
            if (img != null) image(img)
            if (doc != null) inlineData(doc, "application/pdf")
            text(this@toContent.text)
        }
    }

    private fun GenerateContentResponse.side(): Side =
        if (inferenceSource == InferenceSource.ON_DEVICE) Side.DEVICE else Side.CLOUD

    companion object {
        /**
         * The cloud model's generation config for [spec]. A spec with an answer schema asks for JSON in that shape, as
         * the web kit does (firebaseBackend.ts: responseMimeType and responseJsonSchema). OnDeviceConfig has no schema
         * setting, so this reaches the cloud side only. A typed call overrides it with its own schema (the SDK's
         * generateObject sets both fields on a copy of this config).
         */
        fun cloudConfig(spec: InstanceSpec): GenerationConfig = generationConfig {
            spec.maxOutputTokens?.let { maxOutputTokens = it }
            spec.temperature?.let { temperature = it }
            spec.answerSchema?.let {
                responseMimeType = "application/json"
                // This config is built for every call, on-device ones too: a schema the cloud form cannot hold must
                // not stop the call. The cloud then gets JSON with no schema; the schema guard still checks the answer.
                runCatching { answerSchemaFromText(it).withoutBounds() }.getOrNull()?.let { schema -> responseJsonSchema = schema }
            }
        }

        /** OnDeviceConfig.maxOutputTokens (firebase-ai 18.2.0): the device cap first, else the feature's own limit. */
        fun deviceTokens(spec: InstanceSpec): Int? = spec.deviceAnswerTokens ?: spec.maxOutputTokens

        fun Mode.toSdk(): InferenceMode = when (this) {
            Mode.PREFER_ON_DEVICE -> InferenceMode.PREFER_ON_DEVICE
            Mode.ONLY_ON_DEVICE -> InferenceMode.ONLY_ON_DEVICE
            Mode.PREFER_IN_CLOUD -> InferenceMode.PREFER_IN_CLOUD
            Mode.ONLY_IN_CLOUD -> InferenceMode.ONLY_IN_CLOUD
        }

        fun DeviceOption.toSdk(): OnDeviceModelOption = when (this) {
            DeviceOption.PREVIEW -> OnDeviceModelOption.PREVIEW
            DeviceOption.PREVIEW_FAST -> OnDeviceModelOption.PREVIEW_FAST
            DeviceOption.STABLE -> OnDeviceModelOption.STABLE
        }
    }
}
