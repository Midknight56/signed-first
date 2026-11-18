package com.midknightltd.signedfirst.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import com.midknightltd.hybridkit.fake.FakeAnswer
import com.midknightltd.signedfirst.debug.FakeDeviceControl
import com.midknightltd.hybridkit.gate.DeviceStatus
import com.midknightltd.signedfirst.data.Features
import com.midknightltd.signedfirst.data.deleteMyData
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.logic.Shared
import com.midknightltd.signedfirst.logic.TestShared
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Analytics events (spec 4.9), as web logs them: the main actions really fire their events with the table's values,
 * every start has one end, and Delete my data leaves no event behind. The logger is strict in tests, so any name or
 * value outside shared/tables/events.json throws.
 */
@RunWith(RobolectricTestRunner::class)
class EventsTest {
    @get:Rule val rule = createComposeRule()

    @Before fun setUp() {
        TestShared.install()
        RuntimeEnvironment.setQualifiers("w360dp-h640dp-xxhdpi")
    }

    private fun raw(path: String) = Shared.json(path).getValue("raw").jsonPrimitive.content

    private fun world() = DebugWorld(
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main),
        device = FakeDeviceControl(status = DeviceStatus.AVAILABLE),
        world = com.midknightltd.hybridkit.fake.FakeWorld(deviceAvailable = true, online = true),
        answers = listOf(
            FakeAnswer(feature = Features.SCOPE_DRAFT, side = "ON_DEVICE", text = raw("fixtures/model/scope_draft/g1.json")),
            FakeAnswer(feature = Features.CLIENT_SUMMARY, text = raw("fixtures/model/client_summary/ok.json")),
            FakeAnswer(feature = Features.SECOND_READER, text = raw("fixtures/model/second_reader/g12.json")),
        ),
    ).also {
        Seed.ready(it.core)
        runBlocking { it.core.start(); it.core.gate.refresh() }
        it.core.giveConsent(Features.SECOND_READER)
    }

    private fun names(w: DebugWorld) = w.core.telemetry.events.value.map { it.name }

    @Test fun theAppOpenAndADraftFromTheAskScreenLogTheirEvents() {
        val w = world()
        val job = Seed.job(w.core)
        rule.setContent { SignedApp(w.core, ScreenDest.Ask(job.id)) }
        rule.waitForIdle()
        assertEquals(mapOf("platform" to "android", "first_run" to "false"), w.core.telemetry.events.value.first { it.name == "app_open" }.params)
        assertTrue("extra_start" in names(w))

        rule.onNodeWithTag("field:askInput").performTextInput("add two pot lights in the hall")
        rule.onNodeWithTag("btn:ask-draft").performScrollTo().performClick()
        var i = 0
        while (i++ < 40 && "second_reader_done" !in names(w)) { Thread.sleep(25); rule.waitForIdle() }

        val ev = w.core.telemetry.events.value
        assertEquals(mapOf("outcome" to "success"), ev.single { it.name == "extra_done" }.params)
        val draft = ev.single { it.name == "draft_done" }.params
        assertEquals("success", draft["outcome"])
        assertEquals("ON_DEVICE", draft["source"])
        assertEquals("none", draft["reason"])
        assertTrue((draft["lines"] as Int) > 0)
        for (n in listOf("draft", "note", "second_reader")) {
            assertEquals(1, ev.count { it.name == "${n}_start" }, "$n starts once")
            assertEquals(1, ev.count { it.name == "${n}_done" }, "$n ends once")
        }
        assertEquals(1, ev.count { it.name == "second_reader_queued" })
        assertEquals(0, w.core.telemetry.refused)
    }

    @Test fun editingTheWordsOnThePreviewSheetLogsPayloadEditAndSendsTheNewWords() {
        val w = world()
        val req = com.midknightltd.signedfirst.data.SheetRequest(
            com.midknightltd.signedfirst.data.PreviewAsk("scope_draft", "Rules.", "Ask: add two pot lights", "scope-draft.schema.json", "add two pot lights", deviceReady = false),
            kotlinx.coroutines.CompletableDeferred(),
        )
        rule.setContent { PreviewBody(w.core, req) }
        rule.onNodeWithTag("btn:preview-edit").performClick()
        rule.onNodeWithTag("field:previewWords").performTextReplacement("add two pot lights in the hall")
        rule.onNodeWithTag("btn:preview-edit").performClick()
        rule.onNodeWithTag("btn:preview-send").performScrollTo().performClick()
        rule.waitForIdle()
        val answer = req.answer.getCompleted()
        assertEquals("send", answer.decision)
        assertEquals("add two pot lights in the hall", answer.words)
        val ev = w.core.telemetry.events.value
        assertEquals(1, ev.count { it.name == "payload_edit_start" })
        assertEquals(mapOf("feature" to "draft", "outcome" to "success"), ev.single { it.name == "payload_edit_done" }.params)
    }

    @Test fun deleteMyDataLeavesNoEvents() {
        val w = world()
        w.core.telemetry.log("app_open", mapOf("platform" to "android", "first_run" to "false"))
        w.core.telemetry.log("delete_data_start")
        assertTrue(w.core.telemetry.events.value.isNotEmpty())
        runBlocking { w.core.deleteMyData() }
        assertEquals(emptyList(), w.core.telemetry.events.value)
    }
}
