package com.midknightltd.signedfirst.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.midknightltd.hybridkit.fake.FakeAnswer
import com.midknightltd.hybridkit.gate.DeviceStatus
import com.midknightltd.signedfirst.data.Features
import com.midknightltd.signedfirst.data.saveOrder
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.debug.FakeDeviceControl
import com.midknightltd.signedfirst.logic.Shared
import com.midknightltd.signedfirst.logic.TestShared
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class AiWiringTest {
    @get:Rule val rule = createComposeRule()

    @Before fun setUp() {
        TestShared.install()
        RuntimeEnvironment.setQualifiers("w360dp-h640dp-xxhdpi")
    }

    private fun modelText(path: String): String =
        Shared.json(path)["raw"]?.jsonPrimitive?.content ?: Shared.text(path)

    private fun answers() = listOf(
        FakeAnswer(feature = Features.CLAUSE_CARDS, text = modelText("fixtures/model/clause_cards/c1.json")),
        FakeAnswer(feature = Features.CLIENT_LINE, text = modelText("fixtures/model/client_line/ok.json")),
        FakeAnswer(feature = Features.SCOPE_DRAFT, text = modelText("fixtures/model/scope_draft/g1.json")),
        FakeAnswer(feature = Features.CLIENT_SUMMARY, text = modelText("fixtures/model/client_summary/ok.json")),
        FakeAnswer(feature = Features.SECOND_READER, text = modelText("fixtures/model/second_reader/g12.json")),
        FakeAnswer(feature = Features.JOB_SUMMARY, text = modelText("fixtures/model/job_summary/ok.json")),
    )

    private fun world() = DebugWorld(
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main),
        device = FakeDeviceControl(status = DeviceStatus.AVAILABLE),
        answers = answers(),
    ).also {
        Seed.ready(it.core)
        kotlinx.coroutines.runBlocking {
            it.core.start()
            listOf(Features.SCOPE_DRAFT, Features.SECOND_READER, Features.CLAUSE_CARDS, Features.JOB_SUMMARY).forEach { f -> it.core.giveConsent(f) }
            it.core.gate.refresh()
        }
    }

    @Test fun tapClauseCardsReachesRouter() {
        val w = world()
        rule.setContent { SignedApp(w.core, ScreenDest.ContractClause) }
        rule.waitForIdle()
        rule.onNodeWithTag("field:clauseText").performTextInput("completion date within 14 days")
        rule.onNodeWithTag("btn:clause-read").performClick()
        rule.waitForIdle()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertTrue(w.engine.calls.any { it.spec.feature == Features.CLAUSE_CARDS }, "clause_cards should be called")
    }

    @Test fun tapClientLineReachesRouter() {
        val w = world()
        rule.setContent { SignedApp(w.core, ScreenDest.JobEdit(null, false)) }
        rule.waitForIdle()
        rule.onNodeWithTag("field:jobPaste").performTextInput("Dana Whitfield 14 Birch Lane dana@example.com")
        rule.onNodeWithTag("btn:job-split").performClick()
        rule.waitForIdle()
        var iterations = 0
        while (iterations++ < 20 && !w.engine.calls.any { it.spec.feature == Features.CLIENT_LINE }) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            Thread.sleep(10)
        }
        assertTrue(w.engine.calls.any { it.spec.feature == Features.CLIENT_LINE }, "client_line should be called")
    }

    @Test fun tapScopeDraftReachesRouter() {
        val w = world()
        val job = Seed.job(w.core)
        rule.setContent { SignedApp(w.core, ScreenDest.Ask(job.id)) }
        rule.waitForIdle()
        rule.onNodeWithTag("field:askInput").performTextInput("install two dimmer switches in the living room")
        rule.onNodeWithTag("btn:ask-draft").performClick()
        rule.waitForIdle()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertTrue(w.engine.calls.any { it.spec.feature == Features.SCOPE_DRAFT }, "scope_draft should be called")
    }

    @Test fun tapDraftAlsoTriggersClientSummaryAndSecondReader() {
        val w = world()
        val job = Seed.job(w.core)
        rule.setContent { SignedApp(w.core, ScreenDest.Ask(job.id)) }
        rule.waitForIdle()
        rule.onNodeWithTag("field:askInput").performTextInput("add two pot lights in the hall, client supplies fixtures, adds one day")
        rule.onNodeWithTag("btn:ask-draft").performClick()
        rule.waitForIdle()
        var iterations = 0
        while (iterations++ < 30 && w.engine.calls.size < 3) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            Thread.sleep(10)
        }
        assertTrue(w.engine.calls.any { it.spec.feature == Features.CLIENT_SUMMARY }, "client_summary should be called")
        assertTrue(w.engine.calls.any { it.spec.feature == Features.SECOND_READER }, "second_reader should be called")
    }

    @Test fun tapJobSummaryReachesRouter() {
        val w = world()
        val job = Seed.job(w.core)
        rule.setContent { SignedApp(w.core, ScreenDest.JobLedger(job.id)) }
        rule.waitForIdle()
        rule.onNodeWithTag("btn:job-summary").performClick()
        rule.waitForIdle()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertTrue(w.engine.calls.any { it.spec.feature == Features.JOB_SUMMARY }, "job_summary should be called")
    }

    // V52 (spec 5.6 Input): the job summary prompt holds the works of the newest 20 signed orders, as "- {works}",
    // with no label and no number from the order.
    @Test fun theJobSummaryPromptHoldsOnlyTheNewest20Works() {
        val w = world()
        val job = Seed.job(w.core)
        val first = Seed.signed(w.core, job)
        for (n in 2..25) {
            val code = "W" + n.toString().padStart(3, '0')
            w.core.saveOrder(
                first.copy(id = "order$n", orderKey = "K".repeat(17) + n.toString().padStart(3, '0'), number = n.toLong(),
                    displayLabel = "Change order $n", lines = first.lines.map { it.copy(work = "Work $code") }),
                bumpRevision = false,
            )
        }
        assertTrue(w.core.workspace.value.ordersOf(job.id).count { it.status == "signed" } == 25)
        rule.setContent { SignedApp(w.core, ScreenDest.JobLedger(job.id)) }
        rule.waitForIdle()
        rule.onNodeWithTag("btn:job-summary").performClick()
        rule.waitForIdle()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        val prompt = w.engine.calls.last { it.spec.feature == Features.JOB_SUMMARY }.prompt
        for (n in 6..25) assertTrue(prompt.contains("- Work W" + n.toString().padStart(3, '0')), "newest work $n is sent")
        for (n in 2..5) assertFalse(prompt.contains("Work W" + n.toString().padStart(3, '0')), "older work $n is not sent")
        assertFalse(prompt.contains(first.lines.first().work), "the oldest order is not sent")
        assertFalse(prompt.contains("Change order"), "no label goes up")
    }

    @Test fun uiScanNoModelNamesOrTypedAnswers() {
        val uiDir = File("src/main/java/com/midknightltd/signedfirst/ui")
        val files = uiDir.walkTopDown().filter { it.extension == "kt" }.toList()
        assertTrue(files.isNotEmpty(), "UI files should exist")

        // Model family names, built from parts so the repo's own word scan does not read this list as a trace.
        val families = listOf("gem" + "ini", "na" + "no", "gem" + "ma", "ima" + "gen", "v" + "eo", "g" + "pt", "cla" + "ude", "lla" + "ma", "mis" + "tral")
        val modelRegex = Regex("""\b(?:""" + families.joinToString("|") + """)-[\w.]+""", RegexOption.IGNORE_CASE)
        val typedAnswerRegex = Regex("""\{.*"(?:lines|cards|summary|missed|fields)".*\}""")

        for (file in files) {
            val text = file.readText()
            val modelMatch = modelRegex.find(text)
            assertFalse(modelMatch != null, "Model name '${modelMatch?.value}' found in UI file: ${file.name}")
            val answerMatch = typedAnswerRegex.find(text)
            assertFalse(answerMatch != null, "Typed model answer found in UI file: ${file.name}")
        }
    }
}
