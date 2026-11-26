package com.midknightltd.hybridkit.ai

import com.midknightltd.hybridkit.core.FixedSignal
import com.midknightltd.hybridkit.core.Mode
import com.midknightltd.hybridkit.core.Side
import com.midknightltd.hybridkit.core.TestClock
import com.midknightltd.hybridkit.fake.FakeEngine
import com.midknightltd.hybridkit.fake.FakeWorld
import com.midknightltd.hybridkit.guard.LeftOut
import com.midknightltd.hybridkit.guard.SchemaGuard
import com.midknightltd.hybridkit.guard.ValueReaders
import com.midknightltd.hybridkit.guard.salvageFixture
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

@Serializable
private data class MeterFact(val value: Double, val quote: String)

@Serializable
private data class MeterLabel(
    val watts: MeterFact?, val volts: MeterFact?, val amps: MeterFact?, val kwh_per_year: MeterFact?,
)

@Serializable
private data class ItemCount(val count: Int)

@Serializable
private data class BookingFlight(val flight_no: String)

@Serializable
private data class NoteMark(val part_label: String, val text: String, val kind: String)

@Serializable
private data class NoteMarks(val marks: List<NoteMark>)

class DeviceSalvageRouterTest {
    private val config = Json.parseToJsonElement(salvageFixture("phone-answers.json")).jsonArray[1].jsonObject
    private val file = config.getValue("schema").jsonPrimitive.content
    private val raw = config.getValue("raw").toString()
    private val fitted = config.getValue("value").toString()
    private val guard = SchemaGuard(::salvageFixture)
    private val schema = KitSchema(MeterLabel.serializer(), file) { error("the test engine never reads this") }
    private val prompt = KitPrompt("Find these values: 10W and 0.35A")
    private val prompts = mutableListOf<String>()
    private val modes = mutableListOf<Mode>()
    private val lineRepair = mutableListOf<Boolean>()
    private val readers = mutableListOf<Pair<String, KitPrompt>>()
    private val records = mutableListOf<RunRecord>()

    private data class Step(val raw: String, val typedJson: String? = null, val side: Side = Side.DEVICE)

    private fun router(steps: List<Step>, enabled: Boolean = true, labels: Map<String, List<String>>? = null): HybridRouter {
        val replies = ArrayDeque(steps)
        val engine = object : ModelEngine by FakeEngine(FakeWorld(deviceAvailable = true)) {
            private fun <T : Any> next(spec: InstanceSpec, prompt: KitPrompt, schema: KitSchema<T>): EngineReply<T?> {
                prompts += prompt.text
                modes += spec.mode
                lineRepair += spec.acceptDeviceLines
                val step = replies.removeFirst()
                val typed = step.typedJson?.let { Json.decodeFromString(schema.serializer, it) }
                return EngineReply(typed, step.raw, step.side)
            }
            override suspend fun <T : Any> generateObject(spec: InstanceSpec, prompt: KitPrompt, schema: KitSchema<T>): EngineReply<T> {
                val reply = next(spec, prompt, schema)
                return EngineReply(checkNotNull(reply.value), reply.text, reply.side)
            }
            override suspend fun <T : Any> generateObjectForRepair(spec: InstanceSpec, prompt: KitPrompt, schema: KitSchema<T>): EngineReply<T?> =
                next(spec, prompt, schema)
        }
        return HybridRouter(engine, TestGate(ready = true), FixedSignal(true), CloudSwitch { true }, TestClock(),
            sleeper = {}, listener = RunListener { records += it }).apply {
            register(Feature("f", Mode.PREFER_ON_DEVICE, { listOf("gemini-a") }, deviceSalvage = enabled,
                deviceLineLabels = labels,
                deviceRetype = { path, text, source ->
                    readers += path to source
                    val units = when (path) {
                        "/watts/value" -> listOf("W")
                        "/volts/value" -> listOf("V")
                        "/amps/value" -> listOf("A")
                        else -> emptyList()
                    }
                    ValueReaders.number(text, units)?.let(::JsonPrimitive)
                }))
        }
    }

    @Test fun retypesRawPhoneJsonBeforeDecodingAndCallsTheAppCheckOnce() = runTest {
        val router = router(listOf(Step("Read:\n```json\n$raw\n```")))
        var checked = 0
        val answer = router.objChecked("f", prompt, schema, guard) { value ->
            checked++
            assertEquals(MeterFact(10.0, "10W"), value.watts)
            assertEquals(MeterFact(0.35, "0.35A"), value.amps)
            assertNull(value.volts)
            null
        }
        assertEquals(Side.DEVICE, answer.side)
        assertEquals(1, prompts.size)
        assertEquals(1, checked)
        assertEquals(listOf(LeftOut("/volts", Json.parseToJsonElement(raw).jsonObject.getValue("volts"))), answer.leftOut)
        assertTrue(records.single().ok)
        readers.forEach { (path, source) ->
            assertTrue(!path.endsWith("/quote"))
            assertSame(prompt, source)
        }
    }

    @Test fun retriesAfterTheAppRejectsAQuoteAndChecksTheRepairOnTheRetry() = runTest {
        val first = raw.replace("10W", "made up quote")
        val router = router(listOf(Step(first), Step(raw)))
        val answer = router.objChecked("f", prompt, schema, guard) { value ->
            if (prompt.text.contains(value.watts!!.quote)) null else "quote must be in the source"
        }
        assertEquals(Side.DEVICE, answer.side)
        assertEquals("10W", answer.value?.watts?.quote)
        assertEquals(listOf(false, true), records.map { it.ok })
        assertEquals(listOf(Mode.PREFER_ON_DEVICE, Mode.ONLY_ON_DEVICE), modes)
        assertTrue(prompts[1].contains("Your last answer broke this rule: quote must be in the source."))
        assertTrue(readers.all { (_, source) -> source === prompt })
    }

    @Test fun repairsTheDeviceRetryAfterAnInvalidRoot() = runTest {
        val answer = router(listOf(Step("{}"), Step(raw))).objChecked("f", prompt, schema, guard)
        assertEquals(Side.DEVICE, answer.side)
        assertEquals(2, prompts.size)
        assertEquals("/volts", answer.leftOut.single().path)
        assertEquals(listOf(false, true), records.map { it.ok })
    }

    @Test fun stillAcceptsATypedPhoneObjectWithoutText() = runTest {
        val answer = router(listOf(Step("", fitted))).objChecked("f", prompt, schema, guard)
        assertEquals(Side.DEVICE, answer.side)
        assertEquals(MeterFact(10.0, "10W"), answer.value?.watts)
        assertTrue(answer.leftOut.isEmpty())
        assertEquals(1, prompts.size)
    }

    @Test fun aRetypedWholeNumberDecodesIntoAnIntegerField() = runTest {
        val countGuard = SchemaGuard { """{"type":"object","required":["count"],"properties":{"count":{"type":"integer"}}}""" }
        val countSchema = KitSchema(ItemCount.serializer(), "count.json") { error("the test engine never reads this") }
        val step = Step("""{"count":"3"}""")
        val answer = router(listOf(step, step)).objChecked("f", prompt, countSchema, countGuard)
        assertEquals(ItemCount(3), answer.value)
        assertEquals(1, prompts.size)
    }

    @Test fun repairsAnInvalidTypedPhoneObjectEvenWithoutText() = runTest {
        val fixture = Json.parseToJsonElement(salvageFixture("phone-answers.json")).jsonArray[5].jsonObject
        val marksSchema = KitSchema(NoteMarks.serializer(), fixture.getValue("schema").jsonPrimitive.content) {
            error("the test engine never reads this")
        }
        val original = fixture.getValue("raw")
        val answer = router(listOf(Step("", original.toString()))).objChecked("f", prompt, marksSchema, guard)
        assertEquals(listOf(NoteMark("Lens", "lens cap missing", "missing_piece")), answer.value?.marks)
        assertEquals(listOf(LeftOut("/marks/0", original.jsonObject.getValue("marks").jsonArray[0])), answer.leftOut)
        assertEquals(1, prompts.size)
    }

    @Test fun keepsCloudAnswersStrictWhenTheSdkSwitchesSides() = runTest {
        val step = Step(raw, fitted, Side.CLOUD)
        val answer = router(listOf(step, step)).objChecked("f", prompt, schema, guard)
        assertEquals(Side.APP, answer.side)
        assertEquals(listOf(Mode.PREFER_ON_DEVICE, Mode.ONLY_IN_CLOUD), modes)
        assertTrue(readers.isEmpty())
        assertNull(answer.value)
    }

    @Test fun staysStrictWithTheFeatureSwitchOff() = runTest {
        val step = Step(raw, fitted)
        val answer = router(listOf(step, step), enabled = false).objChecked("f", prompt, schema, guard)
        assertEquals(Side.APP, answer.side)
        assertEquals(2, prompts.size)
        assertTrue(readers.isEmpty())
        assertNull(answer.value)
    }

    @Test fun lineRepairStillRunsTheFlightCheckOnBothTries() = runTest {
        val booking = Json.parseToJsonElement(salvageFixture("line-reads/replies.json")).jsonArray
            .map { it.jsonObject }.first { it.getValue("id").jsonPrimitive.content == "booking_paste-02" }
        val step = Step(booking.getValue("raw").jsonPrimitive.content)
        val bookingGuard = SchemaGuard { salvageFixture("line-reads/$it") }
        val bookingSchema = KitSchema(BookingFlight.serializer(), booking.getValue("schema").jsonPrimitive.content) {
            error("the test engine never reads this")
        }
        val flight = Regex("""(?:[A-Z][A-Z0-9]|[0-9][A-Z])\d{1,4}[A-Z]?""", RegexOption.IGNORE_CASE)
        val checked = mutableListOf<String>()
        val answer = router(listOf(step, step), labels = emptyMap()).objChecked("f", prompt, bookingSchema, bookingGuard) {
            checked += it.flight_no
            if (flight.matches(it.flight_no)) null else "use a flight number"
        }
        assertEquals(Side.APP, answer.side)
        assertEquals(listOf("K7P3ZQ", "K7P3ZQ"), checked)
        assertEquals(listOf(true, true), lineRepair)
    }
}
