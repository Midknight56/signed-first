package com.midknightltd.hybridkit.ai

import com.midknightltd.hybridkit.core.FixedSignal
import com.midknightltd.hybridkit.core.Mode
import com.midknightltd.hybridkit.core.Side
import com.midknightltd.hybridkit.core.TestClock
import com.midknightltd.hybridkit.fake.FakeAnswer
import com.midknightltd.hybridkit.fake.FakeEngine
import com.midknightltd.hybridkit.fake.FakeWorld
import com.midknightltd.hybridkit.guard.DirSchemaSource
import com.midknightltd.hybridkit.guard.SchemaGuard
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

@Serializable
data class Note(val name: String, val amount: Double? = null)

/**
 * A phone model's typed answer is an object with no text (Pixel, 25 Nov 2026: a good object and an empty text, which
 * the full schema check then refused). objChecked checks the object written out when the text is not JSON, and still
 * refuses an object that breaks the schema.
 */
class PhoneObjectAnswerTest {
    private val fake = FakeEngine(FakeWorld(deviceAvailable = true))

    /** As the phone: the typed answer, with [text] in place of the answer's words. */
    private fun phone(text: String) = object : ModelEngine by fake {
        override suspend fun <T : Any> generateObject(spec: InstanceSpec, prompt: KitPrompt, schema: KitSchema<T>): EngineReply<T> =
            fake.generateObject(spec, prompt, schema).let { EngineReply(it.value, text, it.side, it.deviceModelName) }
    }

    private fun router(text: String) = HybridRouter(
        engine = phone(text),
        gate = TestGate(ready = true),
        signal = FixedSignal(true),
        cloud = CloudSwitch { true },
        clock = TestClock(),
        sleeper = {},
        listener = RunListener { },
    ).apply { register(Feature("f", Mode.PREFER_ON_DEVICE, { listOf("gemini-a") })) }

    private val guard = SchemaGuard(DirSchemaSource(java.io.File(javaClass.classLoader!!.getResource("schemas/enums.json")!!.toURI()).parentFile))
    private val rowsSchema = KitSchema(Rows.serializer(), "ai/ten.schema.json") { error("the fake never reads it") }
    private fun noteSchema(file: String) = KitSchema(Note.serializer(), file) { error("the fake never reads it") }
    private fun json(text: String): JsonElement = Json.parseToJsonElement(text)
    private fun rows(n: Int) = json("""{"items":[${List(n) { """{"name":"sofa","qty":1}""" }.joinToString(",")}]}""")

    @Test fun aGoodObjectWithNoTextPasses() = runTest {
        fake.script(FakeAnswer("f", obj = rows(2)))
        val result = router("").objChecked("f", KitPrompt("Line: sofa"), rowsSchema, guard)
        assertEquals(2, result.value?.items?.size, "rejects: ${result.rejects}")
        assertEquals(Side.DEVICE, result.side)
        assertEquals(1, fake.calls.size)
    }

    @Test fun aGoodObjectWithWordsThatAreNotJsonPasses() = runTest {
        fake.script(FakeAnswer("f", obj = rows(2)))
        val result = router("Here are the lines").objChecked("f", KitPrompt("Line: sofa"), rowsSchema, guard)
        assertEquals(2, result.value?.items?.size, "rejects: ${result.rejects}")
    }

    @Test fun anObjectThatBreaksTheSchemaIsStillRefused() = runTest {
        fake.script(FakeAnswer("f", obj = rows(11)))
        val result = router("").objChecked("f", KitPrompt("Line: sofa"), rowsSchema, guard)
        assertNull(result.value)
        assertEquals(Side.APP, result.side)
        assertTrue(fake.calls[1].prompt.contains("Your last answer broke this rule: /items"), fake.calls[1].prompt)
    }

    @Test fun anAbsentFieldPassesWhereTheSchemaLeavesItOut() = runTest {
        fake.script(FakeAnswer("f", obj = json("""{"name":"tv"}""")))
        val result = router("").objChecked("f", KitPrompt("Line: tv"), noteSchema("ai/note.schema.json"), guard)
        assertEquals(Note("tv"), result.value, "rejects: ${result.rejects}")
    }

    @Test fun anAbsentFieldPassesWhereTheSchemaWantsNull() = runTest {
        fake.script(FakeAnswer("f", obj = json("""{"name":"tv","amount":null}""")))
        val result = router("").objChecked("f", KitPrompt("Line: tv"), noteSchema("ai/note-null.schema.json"), guard)
        assertEquals(Note("tv"), result.value, "rejects: ${result.rejects}")
    }

    @Test fun answersWithJsonTextAreStillCheckedAsSent() = runTest {
        fake.script(FakeAnswer("f", obj = rows(2)))
        val result = router("""{"items":[{"name":"sofa","qty":1}],"extra":true}""").objChecked("f", KitPrompt("Line: sofa"), rowsSchema, guard)
        assertNull(result.value, "the sent text holds a field the schema refuses")
    }
}
