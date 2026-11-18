package com.midknightltd.signedfirst.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.core.app.ApplicationProvider
import com.midknightltd.hybridkit.fake.FakeAnswer
import com.midknightltd.hybridkit.fake.FakeWorld
import com.midknightltd.signedfirst.data.Features
import com.midknightltd.signedfirst.data.pdfRenderer
import com.midknightltd.signedfirst.data.pdfTexts
import com.midknightltd.signedfirst.data.pdfUri
import com.midknightltd.signedfirst.data.waitingCount
import com.midknightltd.signedfirst.data.rollup
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.logic.Shared
import kotlinx.serialization.json.jsonPrimitive
import com.midknightltd.signedfirst.logic.TestShared
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.test.assertTrue

/**
 * Spec 9.5 on Android with the fake model: the happy path (H, 17 steps) and the bad path (B, 16 steps), each from a
 * fresh install through the real screens by taps and typing, the same steps as web tests/e2e/flow.spec.ts.
 */
@RunWith(RobolectricTestRunner::class)
class JourneyTest {
    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private val realRenderer = pdfRenderer
    private val realUri = pdfUri

    @Before fun setUp() {
        TestShared.install()
        // Robolectric's PdfDocument says "document is closed!" on its first page (PdfShareTest): a stand in writes the
        // PDF header and the PDF's text items.
        pdfRenderer = { _, items, _, _ -> ("%PDF-1.4\n" + pdfTexts(items).joinToString("\n")).toByteArray() }
        pdfUri = { c, f -> android.net.Uri.parse("content://${c.packageName}.files/orders/${f.name}") }
    }

    @After fun tearDown() { pdfRenderer = realRenderer; pdfUri = realUri }

    private fun count(text: String) = rule.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().size

    /** Waits up to 5 s for [text] on screen. */
    private fun see(text: String, step: String) {
        runCatching { rule.waitUntil(5_000) { count(text) > 0 } }
        assertTrue(count(text) > 0, "$step: \"$text\" is on screen. Seen: ${texts().distinct().take(40)}")
    }

    private fun texts(): List<String> = rule.onAllNodes(androidx.compose.ui.test.SemanticsMatcher("any") { true }, useUnmergedTree = true)
        .fetchSemanticsNodes().flatMap { n -> n.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Text) { emptyList() }.map { it.text } }

    /** How many clause rows say "Check" for change order 3 in [status], from the app's own clause check (spec 6.5). */
    private fun checks(w: DebugWorld, status: String): Int {
        val o = w.core.workspace.value.orders.values.single { it.number == 3L }
        val cl = w.core.workspace.value.clause!!
        val facts = com.midknightltd.signedfirst.logic.ClauseOrderFacts(status = status, askedOn = o.askedOn,
            signedOn = if (status == "signed") (o.signature?.signedAtDevice?.take(10) ?: w.core.env.today()) else null)
        return com.midknightltd.signedfirst.logic.checkClause(cl.cards, facts, w.core.env.today()).results.count { it.shownAs.startsWith("Check") }
    }

    /** "Get it signed" is greyed (a tap opens the fix, never the sign screen) and the reason under it is [reason]. */
    private fun signOff(reason: String, step: String) {
        see(reason, step)
        val greyed = rule.onAllNodes(androidx.compose.ui.test.hasTestTag("sign-reason") or androidx.compose.ui.test.hasTestTag("sign-fix"), useUnmergedTree = true)
            .fetchSemanticsNodes().size
        assertTrue(greyed > 0, "$step: Get it signed is off with its reason")
    }

    /** Back to the bottom tabs, then the Home tab. */
    private fun home() {
        toTabs()
        tap("Home", "home")
    }

    /** The phone's Back key until the bottom tabs show (a detail screen has none). */
    private fun toTabs() {
        repeat(4) {
            if (count("Ledger") > 0 && count("Price book") > 0) return
            rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
            rule.waitForIdle()
        }
    }

    /** The number under [col] on the Ledger card whose name is [feature]. */
    private fun ledger(feature: String, col: String): Int? {
        val t = texts()
        val start = t.indexOf(feature).takeIf { it >= 0 } ?: return null
        val i = (start until t.size).firstOrNull { t[it] == col } ?: return null
        return t.getOrNull(i + 1)?.toIntOrNull()
    }

    private fun button(text: String): SemanticsNodeInteraction =
        rule.onAllNodes(hasText(text) and hasClickAction()).onFirst()

    private fun tap(text: String, step: String) {
        see(text, step)
        // Not every screen scrolls (the tour); scroll only where a scroll parent exists.
        runCatching { button(text).performScrollTo() }
        button(text).performClick()
        rule.waitForIdle()
    }

    private fun draw() {
        repeat(3) { i ->
            rule.onNodeWithTag("signature-pad").performScrollTo().performTouchInput {
                swipe(Offset(width * (0.1f + 0.25f * i), height * 0.6f), Offset(width * (0.3f + 0.25f * i), height * 0.4f), 300)
            }
        }
        rule.waitForIdle()
    }

    private fun pdfs(): List<File> {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        return listOf(ctx.cacheDir, ctx.filesDir, ctx.getExternalFilesDir(null)).filterNotNull()
            .flatMap { d -> d.walkTopDown().filter { it.isFile && it.name.endsWith(".pdf") }.toList() }
    }

    private fun raw(path: String) = Shared.json(path).getValue("raw").jsonPrimitive.content

    /** The recorded answers, as web's fake mode gives them (web/src/app/fakeWorld.ts). */
    private fun answers(deviceSide: Boolean = true) = listOf(
        FakeAnswer(feature = Features.SCOPE_DRAFT, match = "pot lights", side = if (deviceSide) "ON_DEVICE" else "IN_CLOUD", text = raw("fixtures/model/scope_draft/e1.json")),
        FakeAnswer(feature = Features.SCOPE_DRAFT, text = "{\"lines\":[]}"),
        FakeAnswer(feature = Features.CLIENT_SUMMARY, text = raw("fixtures/model/client_summary/ok.json")),
        FakeAnswer(feature = Features.SECOND_READER, text = "{\"missed\":[]}"),
        FakeAnswer(feature = Features.CLAUSE_CARDS, side = "IN_CLOUD", text = raw("fixtures/model/clause_cards/c1.json")),
        FakeAnswer(feature = Features.JOB_SUMMARY, text = raw("fixtures/model/job_summary/ok.json")),
    )

    /** The bad path's own answers, matched by each step's ask words, before the common ones. */
    private fun badAnswers() = listOf(
        // B10: the device answers E3 with a line whose words are not in the ask.
        FakeAnswer(feature = Features.SCOPE_DRAFT, match = "fix it up nice", side = "ON_DEVICE",
            text = "{\"lines\":[{\"work\":\"Rewire the kitchen\",\"source\":\"rewire the kitchen\",\"trade\":\"electrical\",\"qty\":1,\"unit\":\"each\",\"credit\":false,\"materials\":[]}]}"),
        // B11 and B12: the cloud answers 429 to every model name for the vent fan ask and its second reader.
        FakeAnswer(feature = Features.SCOPE_DRAFT, match = "vent fan", error = "rate_limited", http = 429),
        FakeAnswer(feature = Features.SECOND_READER, match = "Vent fan", error = "rate_limited", http = 429),
        // B13: the E2 ask drafts only its pot lights (the e1 answer), and its second reader finds the outlet (g13).
        FakeAnswer(feature = Features.SCOPE_DRAFT, match = "also move the outlet by the door", side = "IN_CLOUD", text = raw("fixtures/model/scope_draft/e1.json")),
        FakeAnswer(feature = Features.SECOND_READER, match = "also move the outlet by the door", text = raw("fixtures/model/second_reader/g13.json")),
    )

    private fun ask(words: String, step: String) {
        tap("New extra", step)
        rule.onAllNodes(hasSetTextAction()).onFirst().performTextInput(words)
        tap("Draft the extra", step)
        runCatching { rule.waitUntil(2_000) { count("Send these words") > 0 } }
        if (count("Send these words") > 0) tap("Send these words", step)
    }

    @Test fun happyPath() {
        // H1. Fresh install: the tour.
        // Fake model ready on the device (spec 9.5: the fake model; web ?device=available).
        val w = DebugWorld(CoroutineScope(SupervisorJob() + Dispatchers.Main), signedIn = true,
            device = com.midknightltd.signedfirst.debug.FakeDeviceControl(status = com.midknightltd.hybridkit.gate.DeviceStatus.AVAILABLE),
            world = FakeWorld(deviceAvailable = true), answers = answers())
        runBlocking { w.core.start() }
        rule.setContent { SignedApp(w.core) }
        tap("Next", "H1"); tap("Next", "H1"); tap("Set up", "H1")
        // H2. Setup: the ready workspace. H3. Model gate: Continue.
        tap("Use a ready workspace", "H2")
        see("On device model: ready.", "H3")
        tap("Continue", "H3")
        // H4. Home.
        see("Whitfield basement", "H4"); see("+\$126.96", "H4")
        // H5. New extra, E1, Draft the extra.
        tap("New extra", "H5")
        rule.onAllNodes(hasSetTextAction()).onFirst().performTextInput("add two pot lights in the hall, client supplies fixtures, adds one day")
        tap("Draft the extra", "H5")
        // H6. The price card.
        see("Total", "H6"); see("+\$372.60", "H6"); see("Days added", "H6")
        see("This change adds \$372.60 to the price.", "H6"); see("Days added: 1 day.", "H6"); see("On this device", "H6")
        // H13. The second reader works on a draft (the chip runs only while the order is a draft), so it runs here:
        // its preview sheet shows the words, the standing yes is ticked, Send; the chip reads "No missing work found".
        tap("Second reader is off", "H13")
        see("Words for the cloud", "H13"); see("Send this kind of request without asking", "H13")
        tap("Send this kind of request without asking", "H13")
        tap("Send these words", "H13")
        see("No missing work found", "H13")
        // H15. Contract clause in Settings, then the draft shows the chip (it shows on a draft only, web and Android).
        toTabs()
        tap("Settings", "H15"); tap("Contract clause", "H15")
        rule.onAllNodes(hasSetTextAction()).onFirst().performTextInput(Shared.json("fixtures/clause.c1.json").getValue("text").jsonPrimitive.content)
        tap("Read my clause", "H15")
        tap("Send these words", "H15")
        see("These cards match my clause", "H15")
        tap("These cards match my clause", "H15")
        toTabs()
        tap("Home", "H15"); tap("Whitfield basement", "H15"); tap("Change order 3", "H15")
        tap("Requirements found: 5", "H15")
        // The chip shows on a draft only (web draft.tsx, Android ScreensOrder OrderChips): a draft has 4 rows to check.
        val shown = texts().count { it.startsWith("Check ") && it != "Check the details first." && it != "Check the details" }
        assertTrue(shown == checks(w, "draft"), "H15: the sheet matches the app's clause check. Seen: ${texts().distinct().takeLast(25)}")
        tap("OK", "H15")
        // H7. Check the details. H8. Get it signed.
        tap("Check the details", "H7"); tap("These details are right", "H7")
        tap("Get it signed", "H8")
        // H9. Sign.
        see("Dana Whitfield", "H9")
        tap("The work has not started.", "H9")
        draw()
        tap("Sign", "H9")
        // H10. Signed.
        see("+\$372.60, +1 day", "H10"); see("Job now \$48,999.56", "H10"); see("Saved and synced.", "H10")
        val code = Regex("[0-9A-F]{4} [0-9A-F]{4}")
        assertTrue(texts().any { code.containsMatchIn(it) }, "H10: a record code")
        // H11. Share the PDF: change-order-3-<orderKey>.pdf over 5 KB.
        see("Share the PDF", "H11")
        rule.onNodeWithTag("btn:signed-sharePdf").performScrollTo().performClick()
        rule.waitForIdle()
        val order = w.core.workspace.value.orders.values.single { it.number == 3L }
        val pdf = pdfs().firstOrNull { it.name == "change-order-3-${order.orderKey}.pdf" }
        assertTrue(pdf != null, "H11: ${pdfs().map { it.name }} Seen: ${texts().distinct().takeLast(12)}")
        // The stand in holds the PDF's own text items, so the file carries this order. The real file's size (over 5 KB)
        // is proved on the emulator (androidTest PdfRenderTest).
        val body = pdf!!.readText()
        assertTrue(body.startsWith("%PDF") && "Dana Whitfield" in body && "\$372.60" in body, "H11: $body")
        // H12. Back to the job: Change order 3 says Signed.
        tap("Back to the job", "H12")
        see("Change order 3", "H12"); see("Signed", "H12")
        // H15, after signing: the spec's "two Check rows" for change order 3, from the same clause check.
        assertTrue(checks(w, "signed") == 2, "H15: a signed change order 3 has two rows to check, got ${checks(w, "signed")}")
        // H16. Job summary: a text that holds the job total.
        tap("Job summary", "H16")
        runCatching { rule.waitUntil(2_000) { count("Send these words") > 0 } }
        if (count("Send these words") > 0) tap("Send these words", "H16")
        see("\$499.56", "H16")
        // H14. Ledger: Draft 1 on this device, Second reader 1 in the cloud.
        toTabs()
        tap("Ledger", "H14")
        assertTrue(ledger("Draft", "On this device") == 1, "H14: Draft on this device. Seen: ${texts()}")
        assertTrue(ledger("Second reader", "In the cloud") == 1, "H14: Second reader in the cloud. Seen: ${texts()}")
        // H17. Settings, Models.
        toTabs()
        tap("Settings", "H17"); tap("Models", "H17")
        see("gemini-4-hydrogen", "H17")
    }

    @Test fun badPath() {
        // B1. Fresh install, the ready workspace, no signal, and no on device model.
        val w = DebugWorld(CoroutineScope(SupervisorJob() + Dispatchers.Main), online = false, signedIn = true,
            device = com.midknightltd.signedfirst.debug.FakeDeviceControl(status = com.midknightltd.hybridkit.gate.DeviceStatus.UNAVAILABLE),
            world = FakeWorld(deviceAvailable = false, online = false), answers = badAnswers() + answers(deviceSide = false))
        runBlocking { w.core.start() }
        rule.setContent { SignedApp(w.core) }
        tap("Next", "B1"); tap("Next", "B1"); tap("Set up", "B1")
        tap("Use a ready workspace", "B1")
        see("This phone has no on device model.", "B1")
        tap("Continue", "B1")
        see("Whitfield basement", "B1")
        // B2. New extra, E1, Draft the extra: no signal and no model.
        tap("New extra", "B2")
        rule.onAllNodes(hasSetTextAction()).onFirst().performTextInput("add two pot lights in the hall, client supplies fixtures, adds one day")
        tap("Draft the extra", "B2")
        see("No signal and no on device model.", "B2")
        // B3. Add lines by hand.
        tap("Add lines by hand", "B3")
        see("No lines yet.", "B3")
        // B4. Add a line: Heated towel rail, Plumbing, no usual job, no hours; Done.
        tap("Add a line", "B4")
        rule.onNodeWithTag("field:work").performTextInput("Heated towel rail")
        rule.onNodeWithTag("trade:plumbing").performScrollTo().performClick()
        rule.onNodeWithTag("task:none").performScrollTo().performClick()
        rule.onNodeWithTag("btn:line-done").performScrollTo().performClick()
        rule.waitForIdle()
        // B5. Get it signed is off and says why.
        signOff("Add hours on line 1.", "B5")
        // B6. Line edit: 2 hours. Total +$239.20 (2 h at $104.00 is $208.00, tax $31.20); the note is by the app.
        tap("Heated towel rail", "B6")
        repeat(2) { rule.onNodeWithTag("btn:line-hours-plus").performScrollTo().performClick() }
        rule.onNodeWithTag("btn:line-done").performScrollTo().performClick()
        rule.waitForIdle()
        see("+\$239.20", "B6"); see("By the app", "B6")
        // B7. Still off until the details are checked.
        signOff("Check the details first.", "B7")
        tap("Check the details", "B7"); tap("These details are right", "B7")
        tap("Get it signed", "B8")
        // B8. A 3 point stroke leaves Sign off; a full stroke with the box unticked leaves it off; tick it; Sign.
        rule.onNodeWithTag("signature-pad").performScrollTo().performTouchInput { swipe(Offset(width * 0.1f, height * 0.5f), Offset(width * 0.12f, height * 0.5f), 30) }
        rule.waitForIdle()
        rule.onNodeWithTag("btn:sign-accept").assertIsNotEnabled()
        rule.onNodeWithTag("btn:sign-clear").performScrollTo().performClick()
        draw()
        rule.onNodeWithTag("btn:sign-accept").assertIsNotEnabled()
        tap("The work has not started.", "B8")
        tap("Sign", "B8")
        // B9. Signed with no signal; the sync chip counts what waits.
        see("No signal. Saved on this phone.", "B9")
        tap("Back to the job", "B9")
        val waiting = w.core.waitingCount
        assertTrue(waiting > 0, "B9: records wait for signal")
        see("$waiting waiting for signal", "B9")

        // B10. A device model now, still no signal: E3 gets a line whose words are not in the ask.
        w.device.status = com.midknightltd.hybridkit.gate.DeviceStatus.AVAILABLE
        w.world.deviceAvailable = true
        runBlocking { w.core.gate.refresh() }
        ask("fix it up nice", "B10")
        see("I could not find work in that.", "B10")
        home(); tap("Whitfield basement", "B10")

        // B11. No device model, signal on, the cloud answers 429 to every name.
        w.device.status = com.midknightltd.hybridkit.gate.DeviceStatus.UNAVAILABLE
        w.world.deviceAvailable = false
        runBlocking { w.core.gate.refresh() }
        w.world.online = true; w.signal.set(true)
        ask("add a vent fan in the bathroom", "B11")
        see("Waiting for the cloud. Today's free limit is used up.", "B11")
        tap("Add lines by hand", "B11")
        tap("Add a line", "B11")
        rule.onNodeWithTag("field:work").performTextInput("Vent fan")
        rule.onNodeWithTag("trade:electrical").performScrollTo().performClick()
        rule.onNodeWithTag("btn:line-hours-plus").performScrollTo().performClick()
        rule.onNodeWithTag("btn:line-done").performScrollTo().performClick()
        rule.waitForIdle()

        // B12. Its second reader waits; What goes up lists it under Waiting; Remove; the chip is off.
        tap("Second reader is off", "B12")
        if (count("Send these words") > 0) tap("Send these words", "B12")
        runCatching { rule.waitUntil(5_000) { count("Second reader is off") == 0 } }
        val vent = w.core.workspace.value.orders.values.single { it.lines.any { l -> l.work == "Vent fan" } }
        toTabs(); tap("Settings", "B12"); tap("What goes up", "B12")
        see("Waiting", "B12")
        see("Second reader", "B12")
        tap("Remove", "B12")
        rule.waitForIdle()
        home(); tap("Whitfield basement", "B12"); tap(vent.displayLabel, "B12")
        see("Second reader is off", "B12")

        // B13. E2: its second reader finds the outlet; the signed extra says so; Start a new extra for it.
        home(); tap("Whitfield basement", "B13")
        ask("add two pot lights in the hall, client supplies fixtures. also move the outlet by the door", "B13")
        tap("Second reader is off", "B13")
        if (count("Send these words") > 0) tap("Send these words", "B13")
        see("Also asked: Move the outlet", "B13")
        tap("Check the details", "B13"); tap("These details are right", "B13")
        tap("Get it signed", "B13")
        tap("The work has not started.", "B13"); draw(); tap("Sign", "B13")
        val e2 = w.core.workspace.value.orders.values.single { it.status == "signed" && it.secondReader?.missed?.isNotEmpty() == true }
        tap("Back to the job", "B13"); tap(e2.displayLabel, "B13")
        tap("Also asked: Move the outlet", "B13")
        tap("Start a new extra for it", "B13")
        see("also move the outlet by the door", "B13")
        home()

        // B14. Void the signed E2: no reason leaves Void it off; with one it is Void and the job total drops.
        tap("Whitfield basement", "B14")
        val before = w.core.rollup(w.core.workspace.value.jobs[e2.jobId]!!).signedTotalCents
        tap(e2.displayLabel, "B14")
        rule.onNodeWithTag("btn:extra-more").performScrollTo().performClick()
        tap("Void this extra", "B14")
        rule.onNodeWithTag("btn:extra-confirmVoid").assertIsNotEnabled()
        rule.onNodeWithTag("field:voidWhy").performTextInput("Client changed their mind")
        rule.onNodeWithTag("btn:extra-confirmVoid").performClick()
        rule.waitForIdle()
        see("Void: Client changed their mind", "B14")
        val after = w.core.rollup(w.core.workspace.value.jobs[e2.jobId]!!).signedTotalCents
        assertTrue(after < before, "B14: the job total drops ($before to $after)")
        home()

        // B15. The server refuses the signed batch (V30): the record says the cloud copy needs review.
        w.account.refuseSigned = true
        tap("Whitfield basement", "B15"); tap(vent.displayLabel, "B15")
        tap("Check the details", "B15"); tap("These details are right", "B15")
        tap("Get it signed", "B15")
        tap("The work has not started.", "B15"); draw(); tap("Sign", "B15")
        runBlocking { w.core.syncNow() }
        see("Saved on this device. The cloud copy needs review.", "B15")
        tap("Back to the job", "B15")
        toTabs()

        // B16. Delete my data with no signal: the button is off and says why.
        w.world.online = false; w.signal.set(false)
        tap("Settings", "B16"); tap("Delete my data", "B16")
        see("Connect to delete your cloud copy.", "B16")
        rule.onNodeWithTag("btn:delete-go").assertIsNotEnabled()
    }
}
