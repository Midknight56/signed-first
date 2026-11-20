package com.midknightltd.hybridkit.ai

import com.google.firebase.ai.type.GenerationConfig
import com.midknightltd.hybridkit.core.DeviceOption
import com.midknightltd.hybridkit.core.FixedSignal
import com.midknightltd.hybridkit.core.Mode
import com.midknightltd.hybridkit.fake.FakeAnswer
import com.midknightltd.hybridkit.fake.FakeEngine
import com.midknightltd.hybridkit.fake.FakeWorld
import java.io.File
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.serializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A JSON feature called through the text path sends its answer schema to the cloud: responseMimeType
 * "application/json" and responseJsonSchema, the same as the web kit (firebaseBackend.ts). Without it the cloud model
 * answers in a JSON shape of its own (a scope draft on a real phone, 19 Nov 2026: changeOrderLines, not lines).
 */
class CloudSchemaTest {
    /** A real app's flat answer schema file (a scope draft, 19 Nov 2026). */
    private val draftSchema = """
        {"${'$'}schema":"https://json-schema.org/draft/2020-12/schema","${'$'}id":"scope-draft.schema.json","type":"object",
         "additionalProperties":false,"required":["lines"],
         "properties":{"lines":{"type":"array","maxItems":6,"items":{"type":"object","additionalProperties":false,
           "required":["work","source","trade","qty","unit","credit","materials"],
           "properties":{
             "work":{"type":"string","minLength":1,"maxLength":120,"description":"the work in a few plain words"},
             "source":{"type":"string","minLength":1,"maxLength":200,"description":"copied word for word from the note"},
             "trade":{"enum":["carpentry","electrical","plumbing","drywall","flooring","demolition","hvac","exterior"]},
             "qty":{"type":"number","exclusiveMinimum":0,"maximum":9999},
             "unit":{"enum":["each","m","m2","hour","lot"]},
             "hours":{"type":"number","exclusiveMinimum":0,"maximum":100,"description":"only when the note states hours"},
             "days":{"type":"integer","minimum":0,"maximum":60,"description":"only when the note states added days"},
             "credit":{"type":"boolean","description":"true only when the note removes or cancels work"},
             "materials":{"type":"array","maxItems":6,"items":{"type":"object","additionalProperties":false,
               "required":["name","qty","unit","clientSupplies"],
               "properties":{"name":{"type":"string","minLength":1,"maxLength":80},
                 "qty":{"type":"number","exclusiveMinimum":0,"maximum":9999},
                 "unit":{"enum":["each","m","m2","hour","lot"]},"clientSupplies":{"type":"boolean"}}}}}}}}}
    """.trimIndent()

    private fun spec(schema: String?) =
        InstanceSpec("scope_draft", Mode.PREFER_ON_DEVICE, "gemini-3.5-flash-lite", DeviceOption.STABLE, 900, 0.2f, answerSchema = schema)

    /** The generationConfig part of the request body the SDK builds from a config (GenerationConfig.Internal, as it goes on the wire). */
    private fun wire(config: GenerationConfig): JsonObject {
        val internal = GenerationConfig::class.java.getMethod("toInternal\$com_google_firebase_ai_logic_firebase_ai").invoke(config)!!
        // The SDK's own encoder (APIControllerKt.JSON), so this is the text it puts in the request body.
        val sdkJson = Class.forName("com.google.firebase.ai.common.APIControllerKt").getMethod("getJSON").invoke(null) as Json
        val text = sdkJson.encodeToString(serializer(internal.javaClass), internal)
        return Json.parseToJsonElement(text).jsonObject
    }

    @Test fun aJsonFeatureSendsItsSchemaToTheCloud() {
        val config = FirebaseEngine.cloudConfig(spec(draftSchema))
        val b = config.toBuilder()
        assertEquals("application/json", b.responseMimeType)
        val root = b.responseJsonSchema!!
        assertEquals(listOf("lines"), root.properties!!.keys.toList())
        val line = root.properties!!.getValue("lines").items!!
        assertEquals(listOf("work", "source", "trade", "qty", "unit", "hours", "days", "credit", "materials"), line.properties!!.keys.toList())
        assertEquals(listOf("work", "source", "trade", "qty", "unit", "credit", "materials"), line.required)
        assertEquals(listOf("carpentry", "electrical", "plumbing", "drywall", "flooring", "demolition", "hvac", "exterior"), line.properties!!.getValue("trade").enum)
        assertEquals(listOf("name", "qty", "unit", "clientSupplies"), line.properties!!.getValue("materials").items!!.required)
        // The limits stay as before: max tokens and temperature.
        assertEquals(900, b.maxOutputTokens)
        assertEquals(0.2f, b.temperature)

        val body = wire(config)
        assertEquals("application/json", body["responseMimeType"]!!.jsonPrimitive.content)
        val sent = body["responseJsonSchema"]!!.jsonObject
        val sentLine = sent["properties"]!!.jsonObject["lines"]!!.jsonObject["items"]!!.jsonObject
        assertEquals(listOf("work", "source", "trade", "qty", "unit", "credit", "materials"), sentLine["required"]!!.jsonArray.map { it.jsonPrimitive.content })
        // Kept for a live check of the same config (build/ is not in git).
        File("build/proofs").mkdirs()
        File("build/proofs/cloud-schema-config.json").writeText(body.toString())
    }

    @Test fun theCloudSchemaCarriesNoBoundsTheyGoIntoTheDescription() {
        val root = FirebaseEngine.cloudConfig(spec(draftSchema)).toBuilder().responseJsonSchema!!
        val lines = root.properties!!.getValue("lines")
        assertNull(lines.maxItems)
        assertEquals("at most 6 items", lines.description)
        val line = lines.items!!.properties!!
        assertNull(line.getValue("qty").maximum)
        assertEquals("more than 0; at most 9999", line.getValue("qty").description)
        assertEquals("the work in a few plain words; at most 120 characters", line.getValue("work").description)
        assertEquals("only when the note states added days; at least 0, at most 60", line.getValue("days").description)
    }

    @Test fun aTextFeatureSendsNoSchema() {
        val b = FirebaseEngine.cloudConfig(spec(null)).toBuilder()
        assertNull(b.responseMimeType)
        assertNull(b.responseJsonSchema)
        assertEquals(900, b.maxOutputTokens)
        assertNull(wire(FirebaseEngine.cloudConfig(spec(null)))["responseMimeType"])
    }

    @Test fun aSchemaTheConverterCannotReadStopsAtOnce() {
        assertFailsWith<IllegalArgumentException> { answerSchemaFromText("""{"type":"object","properties":{"a":{"${'$'}ref":"other.json"}}}""") }
        assertFailsWith<IllegalArgumentException> { answerSchemaFromText("""{"type":"string"}""") }
        assertFailsWith<IllegalArgumentException> { answerSchemaFromText("""{"type":"object","properties":{"n":{"enum":[1,2]}}}""") }
    }

    @Test fun nullableTypesAndAnyOfConvert() {
        val root = answerSchemaFromText(
            """{"type":"object","required":["a"],"properties":{"a":{"type":["string","null"]},"b":{"anyOf":[{"type":"string"},{"type":"integer"}]},"c":{"const":"yes"}}}""",
        )
        assertEquals(true, root.properties!!.getValue("a").nullable)
        assertEquals(2, root.properties!!.getValue("b").anyOf!!.size)
        assertEquals(listOf("yes"), root.properties!!.getValue("c").enum)
        assertEquals(listOf("a"), root.required)
    }

    @Test fun theRouterPutsTheFeaturesSchemaOnTheInstance() = runTest {
        val engine = FakeEngine(FakeWorld(deviceAvailable = false), listOf(FakeAnswer("scope_draft", side = "IN_CLOUD", text = "{\"lines\":[]}")))
        val router = HybridRouter(engine, TestGate(ready = false), FixedSignal(true), CloudSwitch { true })
        router.register(Feature("scope_draft", Mode.PREFER_ON_DEVICE, { listOf("gemini-3.5-flash-lite") }, answerSchema = draftSchema))
        router.register(Feature("plain", Mode.PREFER_ON_DEVICE, { listOf("gemini-3.5-flash-lite") }))
        router.text("scope_draft", KitPrompt("Draft the lines for this note."))
        assertEquals(draftSchema, engine.calls.single().spec.answerSchema)
        assertTrue(router.builtSpecs().any { it.feature == "scope_draft" && it.answerSchema == draftSchema })
    }
}
