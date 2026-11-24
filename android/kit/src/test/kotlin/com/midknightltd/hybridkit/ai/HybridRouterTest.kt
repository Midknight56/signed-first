package com.midknightltd.hybridkit.ai

import com.midknightltd.hybridkit.core.DeviceOption
import com.midknightltd.hybridkit.core.FailureKind
import com.midknightltd.hybridkit.core.FixedSignal
import com.midknightltd.hybridkit.core.Mode
import com.midknightltd.hybridkit.core.Side
import com.midknightltd.hybridkit.core.TestClock
import com.midknightltd.hybridkit.fake.FakeAnswer
import com.midknightltd.hybridkit.fake.FakeEngine
import com.midknightltd.hybridkit.fake.FakeWorld
import com.midknightltd.hybridkit.gate.DeviceStatusSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

class TestGate(var ready: Boolean, override var option: DeviceOption = DeviceOption.PREVIEW) : DeviceStatusSource {
    val failed = mutableListOf<DeviceOption>()
    override val isReady: Boolean get() = ready
    override fun onOptionFailed(option: DeviceOption) {
        failed += option
        this.option = DeviceOption.STABLE
    }
}

@Serializable
data class Row(val name: String, val qty: Int)

@Serializable
data class Rows(val items: List<Row>)

class HybridRouterTest {
    private val models = listOf("gemini-a", "gemini-b")
    private val world = FakeWorld(deviceAvailable = true)
    private val fake = FakeEngine(world)
    private val gate = TestGate(ready = true)
    private val signal = FixedSignal(true)
    private var cloudOn = true
    private val sleeps = mutableListOf<Long>()
    private val records = mutableListOf<RunRecord>()

    private fun router() = HybridRouter(
        engine = fake,
        gate = gate,
        signal = signal,
        cloud = CloudSwitch { cloudOn },
        clock = TestClock(),
        sleeper = { sleeps += it },
        listener = RunListener { records += it },
    )

    private fun feature(id: String, mode: Mode, list: List<String> = models, stepDown: Boolean = true) =
        Feature(id, mode, { list }, stepDownOnQuota = stepDown)

    private fun ok(r: RunResult<*>) = assertIs<RunResult.Ok<*>>(r).reply
    private fun failed(r: RunResult<*>) = assertIs<RunResult.Failed>(r).failure

    @Test fun preferOnDeviceWithModelReportsDevice() = runTest {
        val router = router().apply { register(feature("f", Mode.PREFER_ON_DEVICE)) }
        fake.script(FakeAnswer("f", text = "rows"))
        val reply = ok(router.text("f", KitPrompt("Line: tv")))
        assertEquals(Side.DEVICE, reply.side)
        assertNull(reply.cloudModel)
        assertEquals(Side.DEVICE, records.single().side)
    }

    @Test fun preferOnDeviceWithoutModelFallsToTheCloud() = runTest {
        world.deviceAvailable = false
        gate.ready = false
        val router = router().apply { register(feature("f", Mode.PREFER_ON_DEVICE)) }
        fake.script(FakeAnswer("f", text = "rows"))
        val reply = ok(router.text("f", KitPrompt("Line: tv")))
        assertEquals(Side.CLOUD, reply.side)
        assertEquals("gemini-a", reply.cloudModel)
    }

    @Test fun theChipTellsTheTruth() = runTest {
        // The SDK says IN_CLOUD although the device model is ready: the reply must say cloud.
        val router = router().apply { register(feature("f", Mode.PREFER_ON_DEVICE)) }
        fake.script(FakeAnswer("f", side = "IN_CLOUD", text = "rows"))
        assertEquals(Side.CLOUD, ok(router.text("f", KitPrompt("Line: tv"))).side)
        assertEquals(Side.CLOUD, records.single().side)
    }

    @Test fun onlyOnDeviceWithNoModelFailsAtOnceWithoutACall() = runTest {
        gate.ready = false
        val router = router().apply { register(feature("f", Mode.ONLY_ON_DEVICE)) }
        assertEquals(FailureKind.DEVICE_MISSING, failed(router.text("f", KitPrompt("x"))).kind)
        assertTrue(fake.calls.isEmpty())
    }

    @Test fun onlyInCloudOfflineFailsWithoutACall() = runTest {
        signal.set(false)
        world.online = false
        val router = router().apply { register(feature("f", Mode.ONLY_IN_CLOUD)) }
        assertEquals(FailureKind.OFFLINE, failed(router.text("f", KitPrompt("x"))).kind)
        assertTrue(fake.calls.isEmpty())
    }

    @Test fun cloudOffBlocksCloudAndPinsPreferOnDeviceToTheDevice() = runTest {
        cloudOn = false
        val router = router().apply {
            register(feature("c", Mode.ONLY_IN_CLOUD))
            register(feature("d", Mode.PREFER_ON_DEVICE))
        }
        assertEquals(FailureKind.CLOUD_OFF, failed(router.text("c", KitPrompt("x"))).kind)
        fake.script(FakeAnswer("d", text = "ok"))
        val reply = ok(router.text("d", KitPrompt("x")))
        assertEquals(Side.DEVICE, reply.side)
        assertEquals(Mode.ONLY_ON_DEVICE, fake.calls.single().spec.mode)
    }

    @Test fun a429StepsDownTheModelList() = runTest {
        val router = router().apply { register(feature("f", Mode.ONLY_IN_CLOUD)) }
        fake.script(
            FakeAnswer("f", model = "gemini-a", error = "rate_limited", http = 429),
            FakeAnswer("f", model = "gemini-b", text = "fine"),
        )
        val reply = ok(router.text("f", KitPrompt("x")))
        assertEquals("gemini-b", reply.cloudModel)
        assertEquals(2, reply.attempts)
        assertEquals(listOf("gemini-a", "gemini-b"), fake.calls.map { it.spec.cloudModel })
        assertEquals(1, records.size)
    }

    /** Spec C 3815: a refusal is not repeated to get past it. A device guardrail makes no cloud call. */
    @Test fun aDeviceGuardrailNeverGoesToTheCloud() = runTest {
        val router = router().apply { register(feature("f", Mode.PREFER_ON_DEVICE)) }
        fake.script(
            FakeAnswer("f", onSide = "ON_DEVICE", error = "guardrail"),
            FakeAnswer("f", onSide = "IN_CLOUD", text = "from the cloud"),
        )
        val result = router.text("f", KitPrompt("x"))
        assertEquals(FailureKind.GUARDRAIL, (result as RunResult.Failed).failure.kind)
        assertEquals(1, fake.calls.size)
        val checked = router.checked("f", KitPrompt("x"), call = { p, side -> router.text("f", p, side) }, check = { null }, cloudOnSecondFail = true)
        assertEquals(Side.APP, checked.side)
        assertEquals(2, fake.calls.size)
    }

    @Test fun whenEveryModelIsOutPreferInCloudAsksTheDevice() = runTest {
        val router = router().apply { register(feature("f", Mode.PREFER_IN_CLOUD)) }
        fake.script(
            FakeAnswer("f", onSide = "IN_CLOUD", error = "rate_limited"),
            FakeAnswer("f", onSide = "ON_DEVICE", text = "from the phone"),
        )
        val reply = ok(router.text("f", KitPrompt("x")))
        assertEquals(Side.DEVICE, reply.side)
        assertEquals(Mode.ONLY_ON_DEVICE, fake.calls.last().spec.mode)
    }

    @Test fun withoutStepDownA429FailsAtOnce() = runTest {
        val router = router().apply { register(feature("f", Mode.ONLY_IN_CLOUD, stepDown = false)) }
        fake.script(FakeAnswer("f", error = "rate_limited"))
        assertEquals(FailureKind.RATE_LIMITED, failed(router.text("f", KitPrompt("x"))).kind)
        assertEquals(1, fake.calls.size)
    }

    @Test fun serverBusyRetriesAt2And4And8SecondsThenStepsDown() = runTest {
        val router = router().apply { register(feature("f", Mode.ONLY_IN_CLOUD)) }
        fake.script(
            FakeAnswer("f", model = "gemini-a", error = "server_busy", http = 503),
            FakeAnswer("f", model = "gemini-b", text = "fine"),
        )
        val reply = ok(router.text("f", KitPrompt("x")))
        assertEquals("gemini-b", reply.cloudModel)
        assertEquals(listOf(2_000L, 4_000L, 8_000L), sleeps)
        assertEquals(5, fake.calls.size)
    }

    @Test fun deviceBusyRetriesAt1And2And4SecondsThenFails() = runTest {
        val router = router().apply { register(feature("f", Mode.ONLY_ON_DEVICE)) }
        fake.script(FakeAnswer("f", error = "device_busy"))
        assertEquals(FailureKind.DEVICE_BUSY, failed(router.text("f", KitPrompt("x"))).kind)
        assertEquals(listOf(1_000L, 2_000L, 4_000L), sleeps)
        assertEquals(4, fake.calls.size)
    }

    // A slow cloud model is skipped like a busy one: the next model in the config's order answers in the same call.
    // Before, the call failed at the first model, and every new call began there again. A slow device stays a timeout.
    @Test fun aSlowCloudModelStepsDownTheModelList() = runTest {
        val router = router().apply { register(Feature("f", Mode.ONLY_IN_CLOUD, { models }, cloudTimeoutMs = 45_000)) }
        fake.script(
            FakeAnswer("f", model = "gemini-a", text = "late", delayMs = 60_000),
            FakeAnswer("f", model = "gemini-b", text = "fine"),
        )
        val reply = ok(router.text("f", KitPrompt("x")))
        assertEquals("gemini-b", reply.cloudModel)
        assertEquals(listOf("gemini-a", "gemini-b"), fake.calls.map { it.spec.cloudModel })
    }

    @Test fun aSlowCloudModelAtTheEndOfTheListOrWithStepDownOffTimesOut() = runTest {
        val router = router().apply {
            register(Feature("f", Mode.ONLY_IN_CLOUD, { models }, cloudTimeoutMs = 45_000))
            register(Feature("g", Mode.ONLY_IN_CLOUD, { models }, stepDownOnQuota = false, cloudTimeoutMs = 45_000))
        }
        fake.script(
            FakeAnswer("f", model = "gemini-a", text = "late", delayMs = 60_000),
            FakeAnswer("f", model = "gemini-b", text = "late", delayMs = 60_000),
            FakeAnswer("g", model = "gemini-a", text = "late", delayMs = 60_000),
        )
        assertEquals(FailureKind.TIMEOUT, failed(router.text("f", KitPrompt("x"))).kind)
        assertEquals(FailureKind.TIMEOUT, failed(router.text("g", KitPrompt("y"))).kind)
        assertEquals(listOf("gemini-a", "gemini-b", "gemini-a"), fake.calls.map { it.spec.cloudModel })
    }

    @Test fun aSlowDeviceCallTimesOut() = runTest {
        val router = router().apply { register(Feature("f", Mode.ONLY_ON_DEVICE, { models }, deviceTimeoutMs = 90_000)) }
        fake.script(FakeAnswer("f", text = "late", delayMs = 100_000))
        assertEquals(FailureKind.TIMEOUT, failed(router.text("f", KitPrompt("x"))).kind)
    }

    @Test fun oneInstancePerFeatureModeAndModel() = runTest {
        var list = models
        val router = router().apply { register(Feature("f", Mode.ONLY_IN_CLOUD, { list })) }
        fake.script(FakeAnswer("f", text = "ok"))
        router.text("f", KitPrompt("1"))
        router.text("f", KitPrompt("2"))
        assertEquals(1, router.builtSpecs().size)
        list = listOf("gemini-b")
        router.text("f", KitPrompt("3"))
        assertEquals(2, router.builtSpecs().size)
    }

    @Test fun previewMissingStepsToStable() = runTest {
        world.deviceOptions = setOf(DeviceOption.STABLE)
        val router = router().apply { register(feature("f", Mode.ONLY_ON_DEVICE)) }
        fake.script(FakeAnswer("f", text = "ok"))
        val reply = ok(router.text("f", KitPrompt("x")))
        assertEquals(Side.DEVICE, reply.side)
        assertEquals(listOf(DeviceOption.PREVIEW), gate.failed)
        assertEquals(DeviceOption.STABLE, fake.calls.last().spec.deviceOption)
    }

    @Test fun willUseCloudAnswersBeforeTheCall() {
        val router = router().apply {
            register(feature("dev", Mode.PREFER_ON_DEVICE))
            register(feature("only", Mode.ONLY_ON_DEVICE))
            register(feature("cloud", Mode.ONLY_IN_CLOUD))
            register(feature("pc", Mode.PREFER_IN_CLOUD))
        }
        assertFalse(router.willUseCloud("dev"))
        assertTrue(router.willUseCloud("dev", KitPrompt("w ".repeat(9_000))), "a prompt over 4,000 tokens goes up")
        assertFalse(router.willUseCloud("only"))
        assertTrue(router.willUseCloud("cloud"))
        assertTrue(router.willUseCloud("pc"))
        gate.ready = false
        assertTrue(router.willUseCloud("dev"))
        signal.set(false)
        assertFalse(router.willUseCloud("pc"))
        cloudOn = false
        signal.set(true)
        assertFalse(router.willUseCloud("dev"))
    }

    @Test fun checkedAsksTheSameSideAgainWithTheRule() = runTest {
        val router = router().apply { register(feature("f", Mode.PREFER_ON_DEVICE)) }
        fake.script(
            FakeAnswer("f", match = "broke this rule", text = "good"),
            FakeAnswer("f", text = "bad"),
        )
        val result = router.checked(
            "f", KitPrompt("Line: tv"),
            call = { p, side -> router.text("f", p, side) },
            check = { if (it == "good") null else "every row needs a name" },
        )
        assertEquals("good", result.value)
        assertEquals(Side.DEVICE, result.side)
        assertEquals(listOf("every row needs a name"), result.rejects)
        val second = fake.calls[1]
        assertTrue(second.prompt.endsWith("Your last answer broke this rule: every row needs a name. Follow every rule."))
        assertEquals(Mode.ONLY_ON_DEVICE, second.spec.mode)
    }

    /** A safety refusal is never asked again: one call, then the app's own path with the guardrail kind. */
    @Test fun checkedNeverRetriesAGuardrail() = runTest {
        val router = router().apply { register(feature("f", Mode.PREFER_IN_CLOUD)) }
        fake.script(FakeAnswer("f", error = "guardrail", times = 1), FakeAnswer("f", text = "good"))
        val result = router.checked("f", KitPrompt("Line: tv"), call = { p, side -> router.text("f", p, side) }, check = { null })
        assertEquals(null, result.value)
        assertEquals(Side.APP, result.side)
        assertEquals(FailureKind.GUARDRAIL, result.failure?.kind)
        assertEquals(1, fake.calls.size)
    }

    @Test fun aRejectStoresItsReasonCodeAndTheRetryQuotesItsRule() = runTest {
        val router = router().apply { register(feature("f", Mode.ONLY_ON_DEVICE)) }
        fake.script(FakeAnswer("f", text = "bad"))
        val result = router.checkedWithReason(
            "f", KitPrompt("Line: tv"),
            call = { p, side -> router.text("f", p, side) },
            check = { Reject("schema", "every row needs a name") },
        )
        assertNull(result.value)
        assertEquals(listOf("schema", "schema"), records.map { it.rejectReason }, "the ledger stores the code")
        assertTrue(fake.calls[1].prompt.endsWith("Your last answer broke this rule: every row needs a name. Follow every rule."))
        assertEquals(listOf("every row needs a name", "every row needs a name"), result.rejects)
    }

    @Test fun aPlainCheckStillStoresItsRuleAsTheReason() = runTest {
        val router = router().apply { register(feature("f", Mode.ONLY_ON_DEVICE)) }
        fake.script(FakeAnswer("f", text = "bad"))
        router.checked("f", KitPrompt("Line: tv"), call = { p, side -> router.text("f", p, side) }, check = { "no empty name" })
        assertEquals(listOf("no empty name", "no empty name"), records.map { it.rejectReason })
    }

    @Test fun checkedAsksTheCloudOnceThenHandsToTheApp() = runTest {
        val router = router().apply { register(feature("f", Mode.PREFER_ON_DEVICE)) }
        fake.script(FakeAnswer("f", text = "bad"))
        val result = router.checked(
            "f", KitPrompt("Line: tv"),
            call = { p, side -> router.text("f", p, side) },
            check = { "no empty name" },
            cloudOnSecondFail = true,
        )
        assertNull(result.value)
        assertEquals(Side.APP, result.side)
        assertEquals(3, result.rejects.size)
        assertEquals(Mode.ONLY_IN_CLOUD, fake.calls[2].spec.mode)
    }

    @Test fun typedAnswersComeBackDecoded() = runTest {
        val router = router().apply { register(feature("f", Mode.PREFER_ON_DEVICE)) }
        val obj: JsonElement = Json.parseToJsonElement("""{"items":[{"name":"tv","qty":1}]}""")
        fake.script(FakeAnswer("f", obj = obj))
        val schema = KitSchema(Rows.serializer(), "ai/rows.schema.json") { error("the fake never reads it") }
        val reply = ok(router.obj("f", KitPrompt("Line: tv"), schema))
        assertEquals(Rows(listOf(Row("tv", 1))), reply.value)
    }

    @Test fun theRecordCarriesTheBytesThatWentUp() = runTest {
        world.deviceAvailable = false
        gate.ready = false
        val router = router().apply { register(feature("f", Mode.PREFER_ON_DEVICE)) }
        fake.script(FakeAnswer("f", text = "ok"))
        router.text("f", KitPrompt("héllo"))
        assertEquals(6, records.single().payloadBytes)
        assertEquals("gemini-a", records.single().cloudModel)
    }

    @Test fun aPdfGoesUpWithThePromptAndItsBytesAreCounted() = runTest {
        world.deviceAvailable = false
        gate.ready = false
        val router = router().apply { register(feature("f", Mode.ONLY_IN_CLOUD)) }
        fake.script(FakeAnswer("f", text = "ok"))
        router.text("f", KitPrompt("abc", pdf = ByteArray(1000)))
        assertEquals(1003, records.single().payloadBytes)
        assertEquals(1000, fake.calls.single().pdfBytes)
    }

    // An answer that breaks the full schema is refused as a whole: one retry with the rule, then the app's plain path.
    private val guard = com.midknightltd.hybridkit.guard.SchemaGuard(
        com.midknightltd.hybridkit.guard.DirSchemaSource(java.io.File(javaClass.classLoader!!.getResource("schemas/enums.json")!!.toURI()).parentFile),
    )
    private val tenSchema = KitSchema(Rows.serializer(), "ai/ten.schema.json") { error("the fake never reads it") }
    private fun rows(n: Int): JsonElement = Json.parseToJsonElement("""{"items":[${List(n) { """{"name":"sofa","qty":1}""" }.joinToString(",")}]}""")

    @Test fun anAnswerThatBreaksABoundTheModelNeverSawIsRefusedWhole() = runTest {
        val router = router().apply { register(feature("f", Mode.PREFER_ON_DEVICE)) }
        fake.script(FakeAnswer("f", obj = rows(11)))
        val result = router.objChecked("f", KitPrompt("Line: sofa"), tenSchema, guard)
        assertNull(result.value)
        assertEquals(Side.APP, result.side)
        assertEquals(2, fake.calls.size)
        assertTrue(fake.calls[1].prompt.contains("Your last answer broke this rule: /items"), fake.calls[1].prompt)
    }

    @Test fun anAnswerInsideTheBoundsPassesTheFullCheck() = runTest {
        val router = router().apply { register(feature("f", Mode.PREFER_ON_DEVICE)) }
        fake.script(FakeAnswer("f", obj = rows(10)))
        val result = router.objChecked("f", KitPrompt("Line: sofa"), tenSchema, guard)
        assertEquals(10, result.value!!.items.size)
        assertEquals(1, fake.calls.size)
    }

    @Test fun theRetryCanPass() = runTest {
        val router = router().apply { register(feature("f", Mode.PREFER_ON_DEVICE)) }
        fake.script(FakeAnswer("f", match = "broke this rule", obj = rows(2)), FakeAnswer("f", obj = rows(11)))
        val result = router.objChecked("f", KitPrompt("Line: sofa"), tenSchema, guard)
        assertEquals(2, result.value!!.items.size)
        assertEquals(1, result.rejects.size)
    }

    // The device window is 4096 tokens for prompt, instructions, schema and answer together. A feature can cap the
    // device answer so a runaway answer fails fast; the cloud never gets that cap (same as the iPhone kit, 97c5e28).
    @Test fun theDeviceCapGoesOnlyWithATryThatCanStartOnTheDevice() = runTest {
        val router = router().apply {
            register(Feature("d", Mode.PREFER_ON_DEVICE, { models }, deviceAnswerTokens = 700))
            register(Feature("c", Mode.ONLY_IN_CLOUD, { models }, deviceAnswerTokens = 700))
            register(feature("n", Mode.ONLY_ON_DEVICE))
        }
        fake.script(FakeAnswer("d", text = "x"), FakeAnswer("c", text = "x"), FakeAnswer("n", text = "x"))
        ok(router.text("d", KitPrompt("a")))
        ok(router.text("c", KitPrompt("b")))
        ok(router.text("n", KitPrompt("c")))
        val by = router.builtSpecs().associateBy { it.feature }
        assertEquals(700, by.getValue("d").deviceAnswerTokens)
        assertNull(by.getValue("c").deviceAnswerTokens)
        assertNull(by.getValue("n").deviceAnswerTokens)
    }

    @Test fun theEngineGivesTheDeviceItsCapAndTheCloudItsOwn() {
        val spec = InstanceSpec("d", Mode.PREFER_ON_DEVICE, "gemini-a", DeviceOption.PREVIEW, maxOutputTokens = 2000, deviceAnswerTokens = 700)
        assertEquals(700, FirebaseEngine.deviceTokens(spec))
        assertEquals(2000, FirebaseEngine.deviceTokens(spec.copy(deviceAnswerTokens = null)))
        assertNull(FirebaseEngine.deviceTokens(spec.copy(maxOutputTokens = null, deviceAnswerTokens = null)))
    }

    // Spec B 3.8: the card says "Trying another cloud model." while the router steps down after a 429, so the app
    // must hear of each step before the next model runs. Not when no other cloud model is left.
    @Test fun eachStepDownToAnotherCloudModelIsToldBeforeItRuns() = runTest {
        val steps = mutableListOf<String>()
        val listener = object : RunListener {
            override suspend fun onRun(record: RunRecord) { records += record }
            override suspend fun onStepDown(feature: String, fromModel: String, toModel: String) {
                steps += "$feature:$fromModel>$toModel after ${fake.calls.size} calls"
            }
        }
        val router = HybridRouter(
            engine = fake, gate = gate, signal = signal, cloud = CloudSwitch { cloudOn }, clock = TestClock(),
            sleeper = { sleeps += it }, listener = listener,
        ).apply {
            register(feature("f", Mode.ONLY_IN_CLOUD))
            register(feature("g", Mode.ONLY_IN_CLOUD))
            register(feature("h", Mode.ONLY_IN_CLOUD, list = listOf("gemini-a")))
        }
        fake.script(
            FakeAnswer("f", model = "gemini-a", error = "rate_limited", http = 429),
            FakeAnswer("f", model = "gemini-b", text = "fine"),
            FakeAnswer("g", model = "gemini-a", error = "server_busy", http = 503),
            FakeAnswer("g", model = "gemini-b", text = "fine"),
            FakeAnswer("h", error = "rate_limited", http = 429),
        )
        ok(router.text("f", KitPrompt("x")))
        ok(router.text("g", KitPrompt("x")))
        failed(router.text("h", KitPrompt("x")))
        assertEquals(listOf("f:gemini-a>gemini-b after 1 calls", "g:gemini-a>gemini-b after 6 calls"), steps)
    }
}
