package com.midknightltd.hybridkit.ai

import android.graphics.Bitmap
import com.google.firebase.ai.type.JsonSchema
import com.midknightltd.hybridkit.core.DeviceOption
import com.midknightltd.hybridkit.core.Mode
import com.midknightltd.hybridkit.core.Side
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.KSerializer

/** Everything that makes one model instance different from another. One instance per distinct spec. */
data class InstanceSpec(
    val feature: String,
    val mode: Mode,
    val cloudModel: String,
    val deviceOption: DeviceOption,
    val maxOutputTokens: Int? = null,
    val temperature: Float? = null,
    /** The device answer cap, set only when this try can start on the device. */
    val deviceAnswerTokens: Int? = null,
    /** The answer's JSON Schema text (Feature.answerSchema). Set: the cloud gets responseMimeType "application/json"
     *  and this schema as responseJsonSchema, bounds moved into descriptions (FirebaseEngine.cloudConfig). */
    val answerSchema: String? = null,
    /** Keep raw device text for line repair when typed decoding fails. */
    val acceptDeviceLines: Boolean = false,
)

/** One prompt. The same string goes to the device and to the cloud. Android's device model takes at most one Bitmap. */
class KitPrompt(val text: String, val image: Bitmap? = null, val imageBytes: Int = 0, val pdf: ByteArray? = null) {
    val textBytes: Int get() = text.toByteArray(Charsets.UTF_8).size
    /** Bytes of what goes up besides the text: the image as the app counted it, and the PDF as sent. */
    val fileBytes: Int get() = imageBytes + (pdf?.size ?: 0)
    fun plus(line: String): KitPrompt = KitPrompt(text + "\n\n" + line, image, imageBytes, pdf)
}

/**
 * A typed answer shape. [firebase] is the schema KSP makes from a class marked @Generable
 * (`MyType.firebaseAISchema()`); the device model needs that form. [guardFile] is the shared JSON Schema file
 * in `shared/schemas/` that the schema guard checks the answer against after it comes back.
 */
class KitSchema<T : Any>(
    val serializer: KSerializer<T>,
    val guardFile: String?,
    val firebase: () -> JsonSchema<T>,
)

/** What an engine hands back: the value, its raw text, and the side read from the SDK's response. */
data class EngineReply<out T>(
    val value: T,
    val text: String,
    val side: Side,
    val deviceModelName: String? = null,
)

data class EngineChunk(val text: String, val side: Side)

/** The thin layer over Firebase AI Logic. [FirebaseEngine] is the real one; the fake model is the test one. */
interface ModelEngine {
    suspend fun generateText(spec: InstanceSpec, prompt: KitPrompt): EngineReply<String>
    suspend fun <T : Any> generateObject(spec: InstanceSpec, prompt: KitPrompt, schema: KitSchema<T>): EngineReply<T>
    /** A device engine may return raw text without a typed value so objChecked can repair it before decoding. */
    suspend fun <T : Any> generateObjectForRepair(spec: InstanceSpec, prompt: KitPrompt, schema: KitSchema<T>): EngineReply<T?> =
        generateObject(spec, prompt, schema)
    fun streamText(spec: InstanceSpec, prompt: KitPrompt): Flow<EngineChunk>
}
