package com.midknightltd.signedfirst.data

import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.logic.Shared
import com.midknightltd.signedfirst.logic.TestShared
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.runTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import com.google.firebase.ai.type.GenerationConfig
import com.midknightltd.hybridkit.ai.FirebaseEngine
import com.midknightltd.hybridkit.ai.InstanceSpec
import com.midknightltd.hybridkit.core.DeviceOption
import com.midknightltd.hybridkit.core.Mode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.serializer
import java.io.File

/**
 * The three features that answer in JSON read through text() carry their shared schema, so the kit sends it with the
 * cloud call (responseMimeType JSON plus the schema, kit 3ef45c0). Without it the cloud made up its own keys on his
 * Pixel 6 (fixtures/model/scope_draft/cloud-own-shape.json). The text features carry none.
 */
class AnswerSchemaTest {
    @BeforeTest fun setUp() = TestShared.install()

    private val json = mapOf(
        Features.SCOPE_DRAFT to "schemas/scope-draft.schema.json",
        Features.SECOND_READER to "schemas/second-reader.schema.json",
        Features.CLAUSE_CARDS to "schemas/clause-cards.schema.json",
    )

    private fun assertSchemas(w: DebugWorld, why: String) {
        for ((f, file) in json) assertEquals(Shared.text(file), w.core.router.feature(f).answerSchema, "$f $why")
        for (f in listOf(Features.CLIENT_LINE, Features.CLIENT_SUMMARY, Features.JOB_SUMMARY)) {
            assertNull(w.core.router.feature(f).answerSchema, "$f answers in plain text $why")
        }
    }

    @Test fun theJsonFeaturesCarryTheirSchemaBeforeAndAfterAYes() = runTest {
        val w = DebugWorld(CoroutineScope(coroutineContext + SupervisorJob()))
        assertSchemas(w, "before any yes")
        // A yes registers the feature again with its cloud mode; the schema must stay on it.
        listOf(Features.SCOPE_DRAFT, Features.CLAUSE_CARDS, Features.JOB_SUMMARY).forEach { w.core.giveConsent(it) }
        assertSchemas(w, "after the yes")
    }

    /** The generationConfig as the SDK puts it in the request body (its own encoder; as the kit's CloudSchemaTest reads it). */
    private fun wire(config: GenerationConfig): JsonObject {
        val internal = GenerationConfig::class.java.getMethod("toInternal\$com_google_firebase_ai_logic_firebase_ai").invoke(config)!!
        val sdkJson = Class.forName("com.google.firebase.ai.common.APIControllerKt").getMethod("getJSON").invoke(null) as Json
        return Json.parseToJsonElement(sdkJson.encodeToString(serializer(internal.javaClass), internal)).jsonObject
    }

    @Test fun theCloudCallOfEachJsonFeatureAsksForJsonInItsSchemasKeys() = runTest {
        val w = DebugWorld(CoroutineScope(coroutineContext + SupervisorJob()))
        for ((f, file) in json) {
            val spec = InstanceSpec(f, Mode.ONLY_IN_CLOUD, "gemini-3.5-flash-lite", DeviceOption.STABLE, answerSchema = w.core.router.feature(f).answerSchema)
            val body = wire(FirebaseEngine.cloudConfig(spec))
            assertEquals("application/json", body["responseMimeType"]?.jsonPrimitive?.content, f)
            val sent = body.getValue("responseJsonSchema").jsonObject
            val schema = Shared.json(file)
            assertEquals(schema.getValue("required").jsonArray, sent.getValue("required").jsonArray, f)
            assertEquals(schema.getValue("properties").jsonObject.keys, sent.getValue("properties").jsonObject.keys, f)
            // Kept for a live check of this exact config (build/ is not in git).
            File("build/proofs").mkdirs()
            File("build/proofs/$f-config.json").writeText(body.toString())
        }
    }
}
