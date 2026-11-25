package com.midknightltd.hybridkit.ai

import com.google.firebase.ai.type.GenerationConfig
import com.google.firebase.ai.type.generationConfig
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
        val externalRef = assertFailsWith<IllegalArgumentException> {
            answerSchemaFromText("""{"type":"object","properties":{"a":{"${'$'}ref":"other.json"}}}""")
        }
        assertTrue(externalRef.message.orEmpty().contains("#/properties/a"), externalRef.message)
        assertFailsWith<IllegalArgumentException> { answerSchemaFromText("""{"type":"string"}""") }
        assertFailsWith<IllegalArgumentException> { answerSchemaFromText("""{"type":"object","properties":{"n":{"enum":[1,2]}}}""") }
    }

    @Test fun aLocalRefMatchesTheFlatCloudSchema() {
        val card = """{"type":"object","required":["name"],"properties":{"name":{"type":"string"},"kind":{"enum":["debit","credit"]}}}"""
        val referenced = """{"type":"object","${'$'}defs":{"card":$card},"properties":{"card":{"${'$'}ref":"#/${'$'}defs/card"}}}"""
        val flat = """{"type":"object","properties":{"card":$card}}"""

        val expected = answerSchemaFromText(flat)
        val actual = answerSchemaFromText(referenced)
        assertEquals(
            wire(generationConfig { responseJsonSchema = expected }),
            wire(generationConfig { responseJsonSchema = actual }),
        )
    }

    @Test fun refsResolveInItemsAndAnyOfWithEscapedPointerNames() {
        val schema = """
            {"type":"object","definitions":{"a/b~c":{"type":"string"}},
             "${'$'}defs":{"choice":{"${'$'}ref":"#/definitions/a~1b~0c"},
               "row":{"anyOf":[{"${'$'}ref":"#/${'$'}defs/choice"},{"${'$'}ref":"#/definitions/a~1b~0c"}]}},
             "properties":{"rows":{"type":"array","items":{"${'$'}ref":"#/${'$'}defs/row"}}}}
        """.trimIndent()
        val alternatives = answerSchemaFromText(schema).properties!!.getValue("rows").items!!.anyOf!!

        assertEquals(listOf("STRING", "STRING"), alternatives.map { it.type.uppercase() })
    }

    @Test fun refSiblingsOverrideTargetWordsAndKeepTheRest() {
        val schema = """
            {"type":"object","${'$'}defs":{"label":{"type":"string","description":"default label","maxLength":12}},
             "properties":{"label":{"${'$'}ref":"#/${'$'}defs/label","description":"row label"}}}
        """.trimIndent()
        val label = answerSchemaFromText(schema).properties!!.getValue("label")

        assertEquals("STRING", label.type.uppercase())
        assertEquals("row label; at most 12 characters", label.description)
    }

    @Test fun missingAndCyclicRefsAreRejectedWithTheirPaths() {
        val self = "#/${'$'}defs/self"
        val next = "#/${'$'}defs/next"
        assertRefRejected(self, """{}""")
        assertRefRejected(self, """{"self":{"${'$'}ref":"$self"}}""")
        assertRefRejected(self, """{"self":{"${'$'}ref":"$next"},"next":{"${'$'}ref":"$self"}}""")
        assertRefRejected(
            self,
            """{"self":{"type":"array","items":{"${'$'}ref":"$self"}}}""",
            "#/properties/a/items",
        )
    }

    @Test fun parentFileRefResolvesIntoDefs() {
        val files = mapOf(
            "ai/picture.json" to """{"type":"object","properties":{"kind":{"${'$'}ref":"../domain_enums.json#/${'$'}defs/mark_kind"}}}""",
            "domain_enums.json" to """{"${'$'}defs":{"mark_kind":{"enum":["dot","line"]}}}""",
        )

        assertEquals(
            Json.parseToJsonElement("""{"type":"object","properties":{"kind":{"enum":["dot","line"]}}}"""),
            Json.parseToJsonElement(flatSchemaText("ai/picture.json") { files[it] ?: error("missing $it") }),
        )
    }

    @Test fun siblingFileRefResolvesIntoProperties() {
        val files = mapOf(
            "ai/compare.json" to """{"type":"object","properties":{"changes":{"${'$'}ref":"part.json#/properties/changes"}}}""",
            "ai/part.json" to """{"type":"object","properties":{"changes":{"type":"array","items":{"${'$'}ref":"./parts/change.json#"}}}}""",
            "ai/parts/change.json" to """{"type":"string"}""",
        )

        assertEquals(
            Json.parseToJsonElement("""{"type":"object","properties":{"changes":{"type":"array","items":{"type":"string"}}}}"""),
            Json.parseToJsonElement(flatSchemaText("ai/compare.json") { files[it] ?: error("missing $it") }),
        )
    }

    @Test fun targetAndRefSiblingsUseTheirOwnLocalRefs() {
        val files = mapOf(
            "ai/answer.json" to """
                {"${'$'}defs":{"value":{"const":"caller"}},
                 "${'$'}ref":"parts/target.json","description":"caller description",
                 "properties":{"value":{"${'$'}ref":"#/${'$'}defs/value"}}}
            """.trimIndent(),
            "ai/parts/target.json" to """
                {"definitions":{"base":{"type":"object","required":["value"],
                   "properties":{"unused":{"${'$'}ref":"unused.json"}}}},
                 "${'$'}ref":"#/definitions/base","description":"target description"}
            """.trimIndent(),
        )

        assertEquals(
            Json.parseToJsonElement("""
                {"type":"object","required":["value"],"description":"caller description",
                 "properties":{"value":{"const":"caller"}}}
            """.trimIndent()),
            Json.parseToJsonElement(flatSchemaText("ai/answer.json") { files[it] ?: error("missing $it") }),
        )
    }

    @Test fun fileRefsMatchTheHandFlattenedCloudSchema() {
        val files = mapOf(
            "ai/answer.json" to """{"type":"object","required":["label"],"properties":{"label":{"${'$'}ref":"../label.json","description":"row label"}}}""",
            "label.json" to """{"${'$'}ref":"#/${'$'}defs/label","${'$'}defs":{"label":{"type":"string","description":"default label","maxLength":12}}}""",
        )
        val flat = """{"type":"object","required":["label"],"properties":{"label":{"type":"string","description":"row label","maxLength":12}}}"""
        val expected = answerSchemaFromText(flat)
        val actual = answerSchemaFromText(flatSchemaText("ai/answer.json") { files[it] ?: error("missing $it") })

        assertEquals(
            wire(generationConfig { responseJsonSchema = expected }),
            wire(generationConfig { responseJsonSchema = actual }),
        )
    }

    @Test fun fileRefCycleIsRejectedWithItsPath() {
        val files = mapOf(
            "ai/answer.json" to """{"type":"object","properties":{"part":{"${'$'}ref":"../part.json#/properties/part"}}}""",
            "part.json" to """{"type":"object","properties":{"part":{"${'$'}ref":"ai/./answer.json#/properties/part"}}}""",
        )

        val error = assertFailsWith<IllegalArgumentException> {
            flatSchemaText("ai/answer.json") { files[it] ?: error("missing $it") }
        }
        assertTrue(error.message.orEmpty().contains("cyclic"), error.message)
        assertTrue(error.message.orEmpty().contains("part.json#/properties/part"), error.message)
        assertTrue(error.message.orEmpty().contains("ai/answer.json#/properties/part"), error.message)
    }

    @Test fun missingRefFileIsRejectedWithItsNameAndPath() {
        val files = mapOf(
            "ai/answer.json" to """{"type":"object","properties":{"part":{"${'$'}ref":"../missing.json#/properties/part"}}}""",
        )

        val error = assertFailsWith<IllegalArgumentException> {
            flatSchemaText("ai/answer.json") { files[it] ?: error("missing $it") }
        }
        assertTrue(error.message.orEmpty().contains("ai/answer.json#/properties/part"), error.message)
        assertTrue(error.message.orEmpty().contains("missing.json#/properties/part"), error.message)
    }

    @Test fun missingRefTargetIsRejectedWithItsFileAndPointer() {
        val files = mapOf(
            "ai/answer.json" to """{"type":"object","properties":{"part":{"${'$'}ref":"../part.json#/properties/missing"}}}""",
            "part.json" to """{"type":"object"}""",
        )

        val error = assertFailsWith<IllegalArgumentException> {
            flatSchemaText("ai/answer.json") { files[it] ?: error("missing $it") }
        }
        assertTrue(error.message.orEmpty().contains("ai/answer.json#/properties/part"), error.message)
        assertTrue(error.message.orEmpty().contains("part.json#/properties/missing"), error.message)
    }

    private fun assertRefRejected(ref: String, definitions: String, path: String = "#/properties/a") {
        val error = assertFailsWith<IllegalArgumentException> {
            answerSchemaFromText(
                """{"type":"object","${'$'}defs":$definitions,"properties":{"a":{"${'$'}ref":"$ref"}}}""",
            )
        }
        assertTrue(error.message.orEmpty().contains(path), error.message)
        assertTrue(error.message.orEmpty().contains(ref), error.message)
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

    // A field that may be empty is written anyOf [{its shape}, {"type":"null"}] in the apps' files (an energy label's
    // watts, 25 Nov 2026). The cloud schema takes that as the shape marked nullable.
    @Test fun anAnyOfWithANullBranchBecomesTheNullableShape() {
        val root = answerSchemaFromText("""{"type":"object","properties":{
            "watts":{"anyOf":[{"type":"object","required":["value"],"properties":{"value":{"type":"number"}}},{"type":"null"}]},
            "kind":{"oneOf":[{"${'$'}ref":"#/${'$'}defs/kind"},{"type":"null"}]},
            "two":{"anyOf":[{"type":"string"},{"type":"integer"},{"type":"null"}]}},
            "${'$'}defs":{"kind":{"enum":["fridge","oven"]}}}""")
        val watts = root.properties!!.getValue("watts")
        assertEquals(true, watts.nullable)
        assertEquals(listOf("value"), watts.properties!!.keys.toList())
        assertNull(watts.anyOf)
        val kind = root.properties!!.getValue("kind")
        assertEquals(true, kind.nullable)
        assertEquals(listOf("fridge", "oven"), kind.enum)
        assertEquals(2, root.properties!!.getValue("two").anyOf!!.size)
    }

    // A schema the cloud form cannot hold must never stop a call: the engine builds the cloud config for every call,
    // on-device ones too. The cloud then gets JSON with no schema, and the schema guard still checks the answer.
    @Test fun aSchemaTheCloudCannotTakeLeavesTheCallWithoutASchema() {
        val b = FirebaseEngine.cloudConfig(spec("""{"type":"object","properties":{"n":{"enum":[1,2]}}}""")).toBuilder()
        assertEquals("application/json", b.responseMimeType)
        assertNull(b.responseJsonSchema)
        assertEquals(900, b.maxOutputTokens)
    }
}
