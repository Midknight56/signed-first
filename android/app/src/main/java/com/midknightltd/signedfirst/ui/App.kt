package com.midknightltd.signedfirst.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import com.midknightltd.signedfirst.data.Core

@Composable
fun SignedApp(
    core: Core,
    initialDest: ScreenDest? = null,
    // Saved across a configuration change (a font size change recreates the activity): the person stays on the screen.
    nav: Navigator = rememberSaveable(core, initialDest, saver = Navigator.Saver) {
        val tourDone = core.workspace.value.preferences?.tourDone ?: core.workspace.value.tourDone
        val start = initialDest ?: when {
            // Not read yet: this is not a first run. Home shows the error with "Try again" (spec 3.4).
            core.loadError.value -> ScreenDest.Home
            !tourDone -> ScreenDest.Tour
            core.business == null -> ScreenDest.Setup(false)
            else -> ScreenDest.Home
        }
        Navigator(start)
    },
) {
    val workspace by core.workspace.collectAsState()
    val online by core.env.signal.online.collectAsState()
    LaunchedEffect(Unit) {
        val tourDone = core.workspace.value.preferences?.tourDone ?: core.workspace.value.tourDone
        core.telemetry.log("app_open", mapOf("platform" to "android", "first_run" to (!tourDone).toString()))
        core.launchStart()
    }
    LaunchedEffect(online) { if (online) core.launchOnSignal() }

    val sheet by core.sheet.collectAsState()
    Box(Modifier.fillMaxSize().background(Tokens.paper)) {
        sheet?.let { PreviewSheet(core, it) }
        val ageAsk by core.ageAsk.collectAsState()
        ageAsk?.let { AgeSheet(it) }
        Column(
            Modifier
                .fillMaxSize()
                .safeDrawingPadding(),
        ) {
            // The system Back goes back one screen; a tab other than Home goes Home; only Home closes the app.
            if (nav.systemBackTarget != null) {
                BackHandler { nav.systemBack() }
            }

    when (val dest = nav.current) {
        // 3.1 Tour
        is ScreenDest.Tour -> TourScreen(
            core = core,
            onComplete = {
                if (core.business == null) nav.replace(ScreenDest.Setup(false))
                else nav.replace(ScreenDest.Home)
            },
        )
        // 3.2 Setup
        is ScreenDest.Setup -> SetupScreen(
            core = core,
            fromSettings = dest.fromSettings,
            onDone = {
                // Spec 3.3 "Once after Setup", in every state: a ready model says "On device model: ready." (9.5 H3).
                if (dest.fromSettings) nav.goBack()
                else nav.replace(ScreenDest.ModelGate(ScreenDest.Home))
            },
        )
        // 3.3 Model Gate
        is ScreenDest.ModelGate -> ModelGateScreen(
            core = core,
            onType = { nav.replace(ScreenDest.Home) },
            onContinue = {
                if (dest.returnTo != null) nav.replace(dest.returnTo)
                else nav.replace(ScreenDest.Home)
            },
        )
        // 3.4 Home
        is ScreenDest.Home -> HomeScreen(
            core = core,
            onNavigate = { nav.navigate(it) },
            onTab = { nav.switchTab(it) },
        )
        // 3.5 Job Edit
        is ScreenDest.JobEdit -> JobEditScreen(
            core = core,
            jobId = dest.jobId,
            thenAsk = dest.thenAsk,
            onDone = { jobId ->
                if (dest.thenAsk) nav.replace(ScreenDest.Ask(jobId))
                else nav.replace(ScreenDest.JobLedger(jobId))
            },
            onBack = { nav.goBack() },
        )
        // 3.6 Job Ledger
        is ScreenDest.JobLedger -> JobLedgerScreen(
            core = core,
            jobId = dest.jobId,
            onNavigate = { nav.navigate(it) },
            onBack = { nav.goBack() },
            onTab = { nav.switchTab(it) },
        )
        // 3.7 Ask
        is ScreenDest.Ask -> AskScreen(
            core = core,
            jobId = dest.jobId,
            prefill = dest.prefill,
            onDraftDone = { orderId ->
                nav.replace(ScreenDest.PriceCard(orderId))
            },
            onBack = { nav.goBack() },
        )
        // 3.8 Price Card
        is ScreenDest.PriceCard -> PriceCardScreen(
            core = core,
            orderId = dest.orderId,
            onNavigate = { nav.navigate(it) },
            onBack = { nav.goBack() },
        )
        // 3.9 Line Edit
        is ScreenDest.LineEdit -> LineEditScreen(
            core = core,
            orderId = dest.orderId,
            lineId = dest.lineId,
            onDone = { nav.goBack() },
            onBack = { nav.goBack() },
        )
        // 3.10 Sign
        is ScreenDest.Sign -> SignScreen(
            core = core,
            session = dest.session,
            onSigned = { orderId ->
                nav.replace(ScreenDest.Signed(orderId))
            },
            onBack = { nav.goBack() },
        )
        // 3.11 Signed
        is ScreenDest.Signed -> SignedScreen(
            core = core,
            orderId = dest.orderId,
            onDone = {
                val order = workspace.orders[dest.orderId]
                if (order != null) nav.resetTo(ScreenDest.JobLedger(order.jobId))
                else nav.resetTo(ScreenDest.Home)
            },
            onNewExtra = { jobId -> nav.replace(ScreenDest.Ask(jobId)) },
            onTab = { nav.switchTab(it) },
        )
        // 3.12 Signed Extra
        is ScreenDest.SignedExtra -> SignedExtraScreen(
            core = core,
            orderId = dest.orderId,
            onNavigate = { nav.navigate(it) },
            onBack = { nav.goBack() },
        )
        // 3.13 Price Book
        is ScreenDest.PriceBook -> PriceBookScreen(
            core = core,
            onNavigate = { nav.navigate(it) },
            onTab = { nav.switchTab(it) },
        )
        // 3.14 Price Item Edit
        is ScreenDest.PriceItemEdit -> PriceItemEditScreen(
            core = core,
            itemId = dest.itemId,
            onDone = { nav.goBack() },
            onBack = { nav.goBack() },
        )
        // 3.15 Rate Card
        is ScreenDest.RateCard -> RateCardScreen(
            core = core,
            onBack = { nav.goBack() },
        )
        // 3.16 Contract Clause
        is ScreenDest.ContractClause -> ContractClauseScreen(
            core = core,
            onBack = { nav.goBack() },
        )
        // 3.17 Settings
        is ScreenDest.Settings -> SettingsScreen(
            core = core,
            onNavigate = { nav.navigate(it) },
            onTab = { nav.switchTab(it) },
        )
        // 3.18 Models
        is ScreenDest.Models -> ModelsScreen(
            core = core,
            onBack = { nav.goBack() },
            onNavigate = { nav.navigate(it) },
        )
        // 3.19 Account
        is ScreenDest.AccountScreen -> AccountScreen(
            core = core,
            onBack = { nav.goBack() },
            onSignedOut = { wiped -> nav.resetTo(if (wiped) ScreenDest.Tour else ScreenDest.Home) },
        )
        // 3.20 What Goes Up
        is ScreenDest.WhatGoesUp -> WhatGoesUpScreen(
            core = core,
            onBack = { nav.goBack() },
        )
        // 3.21 Ledger
        is ScreenDest.LedgerScreen -> LedgerScreen(
            core = core,
            onTab = { nav.switchTab(it) },
            onBack = if (nav.canGoBack) { { nav.goBack() } } else null,
        )
        // 3.22 Delete My Data
        is ScreenDest.DeleteMyDataScreen -> DeleteMyDataScreen(
            core = core,
            onDeleted = {
                nav.resetTo(ScreenDest.Tour)
            },
            onBack = { nav.goBack() },
        )
        // 3.23 About
        is ScreenDest.About -> AboutScreen(
            core = core,
            onBack = { nav.goBack() },
        )
    }
        }
    }
}
