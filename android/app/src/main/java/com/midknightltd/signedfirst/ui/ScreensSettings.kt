package com.midknightltd.signedfirst.ui

import androidx.compose.ui.semantics.clearAndSetSemantics
import com.midknightltd.signedfirst.data.linkGoogle
import com.midknightltd.signedfirst.data.googleIdToken
import com.midknightltd.signedfirst.data.LinkOutcome
import com.midknightltd.hybridkit.base.SignInState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.material3.AlertDialog
import android.content.ContextWrapper
import android.content.Context
import android.app.Activity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.midknightltd.signedfirst.data.begin
import com.midknightltd.signedfirst.data.Core
import com.midknightltd.signedfirst.data.deleteMyData
import com.midknightltd.signedfirst.data.exportLedgerCsv
import com.midknightltd.signedfirst.data.savePrefs
import com.midknightltd.signedfirst.data.waitingCount
import kotlinx.coroutines.launch

// 3.17 Settings
@Composable
fun SettingsScreen(
    core: Core,
    onNavigate: (ScreenDest) -> Unit,
    onTab: (Tab) -> Unit,
) {
    ScreenScaffold(
        title = S("settings.title"),
        currentTab = Tab.SETTINGS,
        onTab = onTab,
        syncWords = core.syncWords(),
        online = core.online,
        waitingCount = core.waitingCount,
    ) {
        val links = listOf(
            Triple(ScreenDest.RateCard, "settings.rates", "rates"),
            Triple(ScreenDest.PriceBook, "settings.book", "book"),
            Triple(ScreenDest.ContractClause, "settings.clause", "clause"),
            Triple(ScreenDest.Models, "settings.models", "models"),
            Triple(ScreenDest.AccountScreen, "settings.account", "account"),
            Triple(ScreenDest.WhatGoesUp, "settings.whatGoesUp", "wgu"),
            Triple(ScreenDest.LedgerScreen, "settings.ledger", "ledger"),
            Triple(ScreenDest.DeleteMyDataScreen, "settings.delete", "delete"),
            Triple(ScreenDest.About, "settings.about", "about"),
        )

        links.forEach { (dest, labelKey, tag) ->
            PaperCard(onClick = { onNavigate(dest) }) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(S(labelKey), style = Type.bodyStrong, modifier = Modifier.weight(1f))
                    Text("›", style = Type.title.copy(color = Tokens.inkSoft), modifier = Modifier.clearAndSetSemantics {})
                }
            }
        }

        // The policy page the web build makes from PRIVACY.md, opened in the browser.
        val uri = LocalUriHandler.current
        PaperCard(onClick = { uri.openUri(PRIVACY_URL) }, modifier = Modifier.testTag("settings-privacy")) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(S("settings.privacy"), style = Type.bodyStrong, modifier = Modifier.weight(1f))
                Text("›", style = Type.title.copy(color = Tokens.inkSoft), modifier = Modifier.clearAndSetSemantics {})
            }
        }
    }
}

/** The hosted policy page (firebase.json /privacy). */
const val PRIVACY_URL = "https://signed-first-mk.web.app/privacy"

// 3.18 Models
@Composable
fun ModelsScreen(
    core: Core,
    onBack: () -> Unit,
) {
    val workspace by core.workspace.collectAsState()
    val prefs = workspace.preferences ?: com.midknightltd.signedfirst.data.Preferences(deviceId = core.env.deviceId)
    var useCloud by remember(prefs) { mutableStateOf(prefs.useCloud) }
    val gateReady = core.gate.isReady

    ScreenScaffold(
        title = S("settings.models"),
        onBack = onBack,
        syncWords = core.syncWords(),
        online = core.online,
        waitingCount = core.waitingCount,
    ) {
        SectionTitle(S("gate.title"))
        PaperCard {
            Text(if (gateReady) S("gate.ready") else S("gate.missing.android"), style = Type.body)
            if (!gateReady) {
                PaperButton(
                    text = S("common.tryAgain"),
                    onClick = { core.env.scope.launch { core.gate.refresh() } },
                    kind = PaperButtonKind.Secondary,
                    tag = "models-gateRefresh",
                )
            }
        }

        PaperCard {
            SwitchRow(
                label = S("models.switch"),
                checked = useCloud,
                onCheckedChange = { chk ->
                    core.env.scope.launch {
                        // Turning it on asks 18 or older first when there is no Yes yet (spec 3.18, web more.tsx).
                        if (chk && core.workspace.value.preferences?.adultConfirmed != true && !core.askAdult()) return@launch
                        useCloud = chk
                        val now = core.workspace.value.preferences ?: prefs
                        core.savePrefs(now.copy(useCloud = chk, adultConfirmed = if (chk) true else now.adultConfirmed))
                        core.telemetry.log("cloud_switch", mapOf("on" to chk.toString()))
                    }
                },
                tag = "useCloud",
            )
        }
    }
}

// 3.19 Account
@Composable
fun AccountScreen(
    core: Core,
    onBack: () -> Unit,
) {
    ScreenScaffold(
        title = S("account.title"),
        onBack = onBack,
        syncWords = core.syncWords(),
        online = core.online,
        waitingCount = core.waitingCount,
    ) {
        val signIn by core.env.account.state.collectAsState()
        val linkedEmail = (signIn as? SignInState.SignedIn)?.linkedEmail
        val context = LocalContext.current
        val token = LocalGoogleToken.current
        val scope = rememberCoroutineScope()
        var linking by remember { mutableStateOf(false) }
        var linkError by remember { mutableStateOf(false) }
        var inUse by remember { mutableStateOf(false) }
        PaperCard {
            if (linkedEmail != null) {
                Text(S("account.linkedTo"), style = Type.body)
                Text(linkedEmail, style = Type.bodyStrong, modifier = Modifier.testTag("account-linkedEmail"))
            } else {
                Text(S("account.anon"), style = Type.body)
            }
            Text(core.syncWords(), style = Type.label.copy(color = Tokens.inkSoft))
        }

        if (linkedEmail == null) {
            // In every build: judges get the release APK, and its key's sign in client is registered.
            PaperButton(
                text = if (linking) S("account.linking") else S("account.link"),
                onClick = {
                    val activity = activityOf(context) ?: return@PaperButton
                    linking = true
                    linkError = false
                    scope.launch {
                        when (core.linkGoogle(activity, token)) {
                            LinkOutcome.IN_USE -> inUse = true
                            LinkOutcome.OTHER -> linkError = true
                            else -> Unit
                        }
                        linking = false
                    }
                },
                enabled = core.online && !linking,
                fullWidth = true,
                tag = "account-link",
            )
            if (!core.online) Hint(S("account.noSignal"))
            if (linkError) ErrorLine(S("account.error"))
        }
        if (inUse) {
            AlertDialog(
                onDismissRequest = { inUse = false },
                text = { Text(S("account.used"), style = Type.body, modifier = Modifier.testTag("account-used")) },
                confirmButton = { PaperButton(text = S("common.ok"), onClick = { inUse = false }, tag = "account-usedOk") },
            )
        }

        PaperButton(
            text = S("account.exportSaved"),
            onClick = { /* export json */ },
            kind = PaperButtonKind.Secondary,
            fullWidth = true,
            tag = "account-exportSaved",
        )
    }
}

// 3.20 What goes up
@Composable
fun WhatGoesUpScreen(
    core: Core,
    onBack: () -> Unit,
) {
    val entries = core.whatGoesUp.log.entries()
    LogView(core, "what_goes_up_view")

    ScreenScaffold(
        title = S("wgu.title"),
        onBack = onBack,
        syncWords = core.syncWords(),
        online = core.online,
        waitingCount = core.waitingCount,
    ) {
        Hint(S("wgu.header"))

        if (entries.isEmpty()) {
            PaperCard {
                Text(S("wgu.empty"), style = Type.body)
            }
        } else {
            entries.forEach { entry ->
                PaperCard(wash = true) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(entry.feature, style = Type.label)
                        val iso = java.time.Instant.ofEpochMilli(entry.at).toString()
                        Text(Fmt.timeText(iso), style = Type.small)
                    }
                    Text(entry.text, style = Type.body)
                    Text(S("preview.bytes", "n" to entry.bytes), style = Type.monoSmall)
                }
            }
        }
    }
}

// 3.21 Ledger
@Composable
fun LedgerScreen(
    core: Core,
    onTab: ((Tab) -> Unit)? = null,
    onBack: (() -> Unit)? = null,
) {
    LogView(core, "ledger_view")
    val workspace by core.workspace.collectAsState()
    val allSigned = workspace.orders.values.filter { it.status == "signed" }
    val totalCents = allSigned.sumOf { it.totals.totalCents }
    val totalDays = allSigned.sumOf { it.daysAdded }
    val cur = workspace.business?.currency ?: "CAD"

    ScreenScaffold(
        title = S("ledger.title"),
        currentTab = if (onTab != null) Tab.LEDGER else null,
        onTab = onTab,
        onBack = onBack,
        syncWords = core.syncWords(),
        online = core.online,
        waitingCount = core.waitingCount,
    ) {
        PaperCard(wash = true) {
            Text(S("job.signedExtras"), style = Type.heading)
            Text(
                if (allSigned.size == 1) S("job.summaryLineOne", "delta" to Fmt.delta(totalCents, cur), "days" to Fmt.daysDelta(totalDays.toInt()))
                else S("job.summaryLine", "delta" to Fmt.delta(totalCents, cur), "days" to Fmt.daysDelta(totalDays.toInt()), "n" to allSigned.size),
                style = Type.title,
            )
        }

        if (allSigned.isEmpty()) {
            Text(S("ledger.empty"), style = Type.small)
        } else {
            allSigned.forEach { o ->
                val job = workspace.jobs[o.jobId]
                PaperCard {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(o.displayLabel, style = Type.bodyStrong)
                        Text(Fmt.delta(o.totals.totalCents, o.rates.currency), style = Type.label)
                    }
                    if (job != null) {
                        Text(job.name, style = Type.small)
                    }
                }
            }
        }

        PaperButton(
            text = S("job.exportCsv"),
            onClick = {
                val span = core.telemetry.begin("export")
                runCatching { core.exportLedgerCsv() }
                    .onSuccess { span.end("success", mapOf("format" to "csv")) }
                    .onFailure { span.end("failed", mapOf("format" to "csv")) }
            },
            kind = PaperButtonKind.Secondary,
            fullWidth = true,
            tag = "ledger-exportCsv",
        )
    }
}

// 3.22 Delete my data
@Composable
fun DeleteMyDataScreen(
    core: Core,
    onDeleted: () -> Unit,
    onBack: () -> Unit,
) {
    var busy by remember { mutableStateOf(false) }
    // A step failed (web more.tsx "paused"): the marker stays, nothing on the device is cleared, the button retries.
    var paused by remember { mutableStateOf(false) }

    ScreenScaffold(
        title = S("delete.title"),
        onBack = onBack,
        syncWords = core.syncWords(),
        online = core.online,
        waitingCount = core.waitingCount,
    ) {
        PaperCard(wash = true) {
            SectionTitle(S("delete.title"))
            Text(S("delete.body"), style = Type.body)
            if (paused) Text(S("delete.paused"), style = Type.bodyStrong, modifier = Modifier.testTag("delete-paused"))
        }

        PaperButton(
            text = if (paused) S("delete.retry") else S("delete.confirm"),
            onClick = {
                busy = true
                core.telemetry.log("delete_data_start")
                core.env.scope.launch {
                    val done = core.deleteMyData()
                    busy = false
                    paused = !done
                    if (done) onDeleted()
                }
            },
            kind = PaperButtonKind.Danger,
            enabled = !busy,
            fullWidth = true,
            tag = "delete-confirm",
        )
    }
}

// 3.23 About
@Composable
fun AboutScreen(
    core: Core,
    onBack: () -> Unit,
) {
    ScreenScaffold(
        title = S("about.title"),
        onBack = onBack,
        syncWords = core.syncWords(),
        online = core.online,
        waitingCount = core.waitingCount,
    ) {
        Text(S("app.name"), style = Type.titleLarge)
        Text(S("about.version", "v" to com.midknightltd.signedfirst.BuildConfig.VERSION_NAME), style = Type.small)

        SectionTitle(S("about.notes"))
        for (i in 1..9) {
            val key = "about.note$i"
            if (S.has(key)) {
                PaperCard(wash = true) {
                    Text(S(key), style = Type.body)
                }
            }
        }

        SectionTitle(S("about.licences"))
        PaperCard {
            Text(S("about.licence.app"), style = Type.small)
            Text(S("about.licence.font"), style = Type.small)
        }
    }
}

/** The Activity under a Compose context, unwrapping ContextWrappers (Credential Manager's picker needs an Activity). */
fun activityOf(context: Context): Activity? {
    var c: Context? = context
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

/** Gets the Google ID token for Link Google. Tests provide a stand in; the app uses Credential Manager. */
val LocalGoogleToken = staticCompositionLocalOf<suspend (Activity) -> String?> { ::googleIdToken }
