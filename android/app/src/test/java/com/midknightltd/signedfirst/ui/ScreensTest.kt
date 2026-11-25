package com.midknightltd.signedfirst.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.midknightltd.hybridkit.gate.DeviceStatus
import com.midknightltd.signedfirst.data.approveDetails
import com.midknightltd.signedfirst.data.beginSigning
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.debug.FakeDeviceControl
import com.midknightltd.signedfirst.logic.TestShared
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import kotlin.test.fail

/** Every screen and state, on every phone size: a picture, and the layout rules measured on the live tree. */
/** The narrow phone at a true 200% text size (every size doubles, as on Android 13 and older): checked for broken words. */
private val NARROW_TRUE_200 = Phone("narrow-320-true200", 320, 2400, fontScale = 2f)

/** The short phone at a true 200% text size: every area that scrolls keeps at least a quarter of the screen's height. */
private val SHORT_TRUE_200 = Phone("short-320x568-true200", 320, 568, 2f)

@RunWith(ParameterizedRobolectricTestRunner::class)
class ScreensTest(private val phone: Phone) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun phones(): List<Array<Any>> =
            (PHONES + Phone("small-360x640-font200", 360, 640, fontScale = 2f) + Phone("narrow-320x568-font200", 320, 568, fontScale = 2f) + NARROW_TRUE_200 + SHORT_TRUE_200 +
                // Every screen in the dark set too: the same rules, the contrast one measured on the dark pixels.
                Phone("pixel4a-393x851-dark", 393, 851)).map { arrayOf<Any>(it) }
    }

    @get:Rule val rule = createComposeRule()

    @Before fun setUp() {
        TestShared.install()
        val dark = phone.name.endsWith("-dark")
        RuntimeEnvironment.setQualifiers("w${phone.w}dp-h${phone.h}dp-${if (dark) "night" else "notnight"}-xxhdpi")
        // The app takes the phone's setting in MainActivity, which these screens do not start.
        Tokens.dark = dark
        RuntimeEnvironment.setFontScale(phone.fontScale)
        if (phone == NARROW_TRUE_200 || phone == SHORT_TRUE_200) LinearFont.on(phone.fontScale)
    }

    @org.junit.After fun tearDown() {
        LinearFont.off()
        Tokens.dark = false
    }

    private fun scope() = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private fun shoot(name: String, world: DebugWorld, start: ScreenDest, act: () -> Unit = {}) {
        var view: android.view.View? = null
        rule.setContent {
            view = androidx.compose.ui.platform.LocalView.current
            SignedApp(world.core, start)
        }
        rule.waitForIdle()
        // The short phone has the phone's own bars too: they take the same room from the page.
        if (phone == SHORT_TRUE_200) SystemBars.show(rule, view!!)
        act()
        rule.waitForIdle()
        CaptureKit.save(rule, "${phone.name}/$name")
        if (phone == SHORT_TRUE_200) {
            // A scroll area squeezed by the bars around it leaves its rows out of reach, though every button keeps its size.
            val areas = rule.onAllNodes(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange), useUnmergedTree = true)
                .fetchSemanticsNodes().filter { !it.config.contains(androidx.compose.ui.semantics.SemanticsProperties.EditableText) }
            val low = areas.map { it.size.height / rule.density.density }.filter { it < phone.h / 4f }
            if (low.isNotEmpty()) fail("$name at 320 x 568 dp, 200% text: scroll areas of $low dp, under a quarter of the screen (${areas.size} areas)")
            return
        }
        if (phone == NARROW_TRUE_200) {
            val broken = CaptureKit.brokenWords(rule)
            if (broken.isNotEmpty()) fail("$name at 320 dp, 200% text: words break inside themselves: ${broken.joinToString(", ")}")
            return
        }
        val problems = CaptureKit.layoutProblems(rule, phone.w, rule.density.density) +
            CaptureKit.a11yProblems(rule, rule.density.density) +
            CaptureKit.slotProblems(rule, name)
        if (problems.isNotEmpty()) fail("$name on ${phone.name}:\n" + problems.joinToString("\n"))
    }

    private fun freshWorld(
        device: DeviceStatus = DeviceStatus.UNAVAILABLE,
        online: Boolean = true,
        cloud: Boolean = true,
    ) = DebugWorld(
        scope(),
        FakeDeviceControl(device),
        online = online,
        config = mutableMapOf("cloud_enabled" to "$cloud"),
    )

    private fun readyWorld(
        device: DeviceStatus = DeviceStatus.UNAVAILABLE,
        online: Boolean = true,
        cloud: Boolean = true,
    ) = freshWorld(device, online, cloud).also { Seed.ready(it.core) }

    private fun tap(text: String) {
        rule.onNodeWithText(text).performClick()
    }

    // 3.1 Tour
    @Test fun s1Tour() = shoot("S1-tour", freshWorld(), ScreenDest.Tour)
    @Test fun s1TourLast() = shoot("S1-tour-last", freshWorld(), ScreenDest.Tour) {
        tap(S("tour.next")); tap(S("tour.next"))
    }

    // 3.2 Setup
    @Test fun s2SetupEmpty() = shoot("S2-setup-empty", freshWorld(), ScreenDest.Setup(false))
    @Test fun s2SetupFilled() = shoot("S2-setup-filled", readyWorld(), ScreenDest.Setup(true))

    // 3.3 Model Gate
    @Test fun s0GateNoModel() = shoot("S0-gate-nomodel", freshWorld(DeviceStatus.UNAVAILABLE), ScreenDest.ModelGate(ScreenDest.Home))
    @Test fun s0GateReady() = shoot("S0-gate-ready", freshWorld(DeviceStatus.AVAILABLE).also { kotlinx.coroutines.runBlocking { it.core.gate.refresh() } }, ScreenDest.ModelGate(ScreenDest.Home))

    // 3.4 Home
    @Test fun s4HomeEmpty() = shoot("S4-home-empty", freshWorld().also { Seed.business(it.core) }, ScreenDest.Home)
    @Test fun s4HomeJobs() = shoot("S4-home-jobs", readyWorld(), ScreenDest.Home)

    // 3.5 Job Edit
    @Test fun s5JobNew() = shoot("S5-job-new", readyWorld(), ScreenDest.JobEdit(null))
    @Test fun s5JobEdit() = readyWorld().let { w ->
        val job = Seed.job(w.core)
        shoot("S5-job-edit", w, ScreenDest.JobEdit(job.id))
    }

    // 3.6 Job Ledger
    @Test fun s6JobLedger() = readyWorld().let { w ->
        val job = Seed.job(w.core)
        Seed.draft(w.core, job)
        shoot("S6-job-ledger", w, ScreenDest.JobLedger(job.id))
    }

    // 3.7 Ask
    @Test fun s7AskEmpty() = readyWorld().let { w ->
        val job = Seed.job(w.core)
        shoot("S7-ask-empty", w, ScreenDest.Ask(job.id))
    }
    @Test fun s7AskFilled() = readyWorld().let { w ->
        val job = Seed.job(w.core)
        shoot("S7-ask-filled", w, ScreenDest.Ask(job.id))
    }

    // 3.8 Price card
    @Test fun s8CardLines() = readyWorld().let { w ->
        val d = Seed.draft(w.core)
        shoot("S8-card-lines", w, ScreenDest.PriceCard(d.id))
    }
    @Test fun s8CardBlocker() = readyWorld().let { w ->
        val b = Seed.blockerDraft(w.core)
        shoot("S8-card-blocker", w, ScreenDest.PriceCard(b.id))
    }

    // 3.9 Line edit
    @Test fun s9LineTask() = readyWorld().let { w ->
        val d = Seed.draft(w.core)
        shoot("S9-line-task", w, ScreenDest.LineEdit(d.id, "l1"))
    }
    @Test fun s9LineMaterial() = readyWorld().let { w ->
        val d = Seed.draft(w.core)
        shoot("S9-line-material", w, ScreenDest.LineEdit(d.id, null))
    }

    // 3.10 Sign
    @Test fun s10SignEmpty() = readyWorld().let { w ->
        val d = Seed.draft(w.core)
        w.core.approveDetails(d)
        val fresh = w.core.workspace.value.orders[d.id]!!
        val session = w.core.beginSigning(fresh)!!
        shoot("S10-sign-empty", w, ScreenDest.Sign(session))
    }
    @Test fun s10SignReady() = readyWorld().let { w ->
        val d = Seed.draft(w.core)
        w.core.approveDetails(d)
        val fresh = w.core.workspace.value.orders[d.id]!!
        val session = w.core.beginSigning(fresh)!!
        shoot("S10-sign-ready", w, ScreenDest.Sign(session))
    }

    // 3.11 Signed
    @Test fun s11Signed() = readyWorld().let { w ->
        val s = Seed.signed(w.core)
        shoot("S11-signed", w, ScreenDest.Signed(s.id))
    }

    // 3.12 Signed extra
    @Test fun s12ExtraSigned() = readyWorld().let { w ->
        val s = Seed.signed(w.core)
        shoot("S12-extra-signed", w, ScreenDest.SignedExtra(s.id))
    }
    @Test fun s12ExtraRefused() = readyWorld().let { w ->
        val r = Seed.refused(w.core)
        shoot("S12-extra-refused", w, ScreenDest.SignedExtra(r.id))
    }
    @Test fun s12ExtraVoid() = readyWorld().let { w ->
        val v = Seed.voided(w.core)
        shoot("S12-extra-void", w, ScreenDest.SignedExtra(v.id))
    }

    // 3.13 Price book
    @Test fun s13BookEmpty() = shoot("S13-book-empty", freshWorld().also { Seed.business(it.core) }, ScreenDest.PriceBook)
    @Test fun s13BookItems() = shoot("S13-book-items", readyWorld(), ScreenDest.PriceBook)

    // 3.14 Price item edit
    @Test fun s14ItemTask() = shoot("S14-item-task", readyWorld(), ScreenDest.PriceItemEdit("t-potlight"))
    @Test fun s14ItemMaterial() = shoot("S14-item-material", readyWorld(), ScreenDest.PriceItemEdit("m-potlight-fixture"))

    // 3.15 Rate card
    @Test fun s15Rates() = shoot("S15-rates", readyWorld(), ScreenDest.RateCard)

    // 3.16 Contract clause
    @Test fun s16ClauseEmpty() = shoot("S16-clause-empty", readyWorld(), ScreenDest.ContractClause)
    @Test fun s16ClauseCards() = readyWorld().let { w ->
        Seed.clause(w.core)
        shoot("S16-clause-cards", w, ScreenDest.ContractClause)
    }

    // 3.17 Settings
    @Test fun s17Settings() = shoot("S17-settings", readyWorld(), ScreenDest.Settings)

    // 3.18 Models
    @Test fun s18Models() = shoot("S18-models", readyWorld(), ScreenDest.Models)

    // 3.19 Account
    @Test fun s19Account() = shoot("S19-account", readyWorld(), ScreenDest.AccountScreen)

    // 3.20 What goes up
    @Test fun s20WhatGoesUp() = shoot("S20-what-goes-up", readyWorld(), ScreenDest.WhatGoesUp)

    // 3.21 Ledger
    @Test fun s21Ledger() = shoot("S21-ledger", readyWorld(), ScreenDest.LedgerScreen)

    // 3.22 Delete my data
    @Test fun s22Delete() = shoot("S22-delete", readyWorld(), ScreenDest.DeleteMyDataScreen)

    // 3.23 About
    @Test fun s23About() = shoot("S23-about", readyWorld(), ScreenDest.About)
}
