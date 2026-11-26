package com.midknightltd.signedfirst.data

import com.midknightltd.hybridkit.core.Mode
import com.midknightltd.hybridkit.fake.FakeAnswer
import com.midknightltd.hybridkit.fake.FakeWorld
import com.midknightltd.hybridkit.gate.DeviceStatus
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.debug.FakeDeviceControl
import com.midknightltd.signedfirst.logic.ClientFields
import com.midknightltd.signedfirst.logic.Line
import com.midknightltd.signedfirst.logic.Shared
import com.midknightltd.signedfirst.logic.TRADES
import com.midknightltd.signedfirst.logic.TestShared
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(Parameterized::class)
class PhoneReplayBankTest(private val id: String, private val row: JsonObject) {
    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun rows(): List<Array<Any>> {
            TestShared.install()
            return Json.parseToJsonElement(Shared.text("fixtures/phone-replay-bank.json")).jsonArray
                .map { arrayOf<Any>(it.jsonObject.text("id"), it.jsonObject) }
        }

        private fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content
    }

    @Test fun replaysSavedAnswerThroughDeviceRead() = runTest {
        TestShared.install()
        val read = row.text("read")
        val raw = row.getValue("raw").jsonArray.map { it.jsonPrimitive.content }
        val answers = raw.mapIndexed { index, text ->
            FakeAnswer(feature = read, text = text, times = if (index == raw.lastIndex) 0 else 1)
        }
        val job = JobRecord(id = "practice", jobKey = "practice", currency = "CAD", name = "Practice renovation")
        val business = BusinessRecord(businessName = "Mallow Beam Works", currency = "CAD",
            tradeRates = TRADES.associateWith { 10000L })
        val world = DebugWorld(
            backgroundScope,
            device = FakeDeviceControl(status = DeviceStatus.AVAILABLE),
            world = FakeWorld(deviceAvailable = true, online = false),
            answers = answers,
            online = false,
            store = MemoryStore(Workspace(business = business, jobs = mapOf(job.id to job),
                preferences = Preferences(deviceId = "replay", useCloud = false))),
        )
        val core = world.core
        core.gate.refresh()
        val input = row.text("input")
        val actual = when (read) {
            Features.CLIENT_LINE -> {
                val result = core.splitClientLine(input.take(200).trim())
                buildJsonObject {
                    put("fields", StoreJson.encodeToJsonElement(ClientFields.serializer(), result?.fields ?: ClientFields()))
                    put("leftOut", strings(result?.leftOut.orEmpty()))
                    put("nothingFilled", result?.nothingFilled ?: true)
                }
            }
            Features.CLAUSE_CARDS -> {
                core.readClause(input.take(6000))
                val clause = core.workspace.value.clause
                buildJsonObject {
                    put("result", clause?.status ?: "failed")
                    put("cards", JsonArray(clause?.cards.orEmpty().map {
                        buildJsonObject {
                            put("kind", it.kind)
                            put("quote", it.quote)
                            it.days?.let { days -> put("days", days) }
                        }
                    }))
                    put("dropped", clause?.dropped ?: 0)
                }
            }
            Features.SCOPE_DRAFT -> {
                val append = row["appendTo"]?.jsonObject
                val order = checkNotNull(core.makeDraft(job, append?.text("ask") ?: input))
                if (append != null) check(core.saveOrder(order.copy(lines = listOf(
                    Line(id = "l1", work = append.text("work"), trade = "drywall", qtyMilli = 1000),
                ))))
                core.draftExtra(order.id, quote = append?.let { input.take(600) })
                runCurrent()
                val saved = core.workspace.value.orders.getValue(order.id)
                val result = when (core.draftRuns.value[order.id]?.phase) {
                    null -> "applied"
                    is DraftRun.Phase.NothingFound -> "nothing"
                    is DraftRun.Phase.Failed -> "failed"
                    else -> error("Draft read did not finish: ${core.draftRuns.value[order.id]?.phase}")
                }
                buildJsonObject {
                    put("result", result)
                    put("lines", JsonArray(saved.lines.map { StoreJson.encodeToJsonElement(Line.serializer(), it) }))
                    put("daysAdded", saved.daysAdded)
                    put("droppedLines", strings(saved.droppedLines.orEmpty()))
                    put("leftOut", JsonArray(saved.leftOut.orEmpty().map {
                        StoreJson.encodeToJsonElement(com.midknightltd.signedfirst.logic.LeftOut.serializer(), it)
                    }))
                }
            }
            Features.CLIENT_SUMMARY, Features.JOB_SUMMARY -> {
                val groups = row["orders"]?.jsonArray ?: JsonArray(listOf(buildJsonObject {
                    put("works", strings(listOf(input)))
                }))
                val ids = groups.map { element ->
                    val group = element.jsonObject
                    val order = checkNotNull(core.makeDraft(core.workspace.value.jobs.getValue(job.id), ""))
                    val lines = group.getValue("works").jsonArray.mapIndexed { index, work ->
                        Line(id = "l${index + 1}", work = work.jsonPrimitive.content.take(120).trim(),
                            trade = "carpentry", qtyMilli = 1000)
                    }
                    val status = if (read == Features.JOB_SUMMARY) group["status"]?.jsonPrimitive?.content ?: "signed" else "draft"
                    val seeded = core.recalc(order.copy(lines = lines, status = status,
                        daysAdded = group["days"]?.jsonPrimitive?.longOrNull ?: 0))
                    check(core.save({ state -> state.copy(orders = state.orders + (seeded.id to seeded)) }))
                    seeded.id
                }
                if (read == Features.JOB_SUMMARY) {
                    core.runJobSummary(job.id)
                    val summary = core.workspace.value.jobs.getValue(job.id).summary
                    if (summary == null) JsonNull else buildJsonObject {
                        put("text", summary.text)
                        put("source", summary.source)
                    }
                } else {
                    core.draftNoteIntro(ids.first())
                    runCurrent()
                    val note = checkNotNull(core.workspace.value.orders.getValue(ids.first()).note)
                    buildJsonObject {
                        put("intro", note.intro)
                        put("introSource", note.introSource)
                        put("text", note.text)
                    }
                }
            }
            else -> error("Unknown read: $read")
        }
        val calls = world.engine.calls.filter { it.spec.feature == read }
        if (raw.isNotEmpty()) assertTrue(calls.isNotEmpty(), id)
        assertTrue(calls.all { it.spec.mode == Mode.ONLY_ON_DEVICE }, id)
        val shown = row.getValue("shown").jsonObject
        assertEquals(shown["android"] ?: shown.getValue("web"), actual, id)
    }

    private fun strings(values: List<String>) = JsonArray(values.map(::JsonPrimitive))
}
