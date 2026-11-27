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
import com.midknightltd.signedfirst.data.queuedWords
import com.midknightltd.signedfirst.data.removeWaiting
import com.midknightltd.hybridkit.queue.JobStatus
import com.midknightltd.signedfirst.data.editQueuedWords
import com.midknightltd.signedfirst.data.exportSaved
import com.midknightltd.signedfirst.data.signOut
import com.midknightltd.signedfirst.data.unsyncedSigned
import com.midknightltd.signedfirst.data.Features
import com.midknightltd.signedfirst.data.savePrefs
import com.midknightltd.signedfirst.data.waitingCount
import com.midknightltd.signedfirst.logic.NOT_READY_SENTENCE
import com.midknightltd.signedfirst.logic.hasBlankQuantity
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
        waitingCount = core.waitingNow(),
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

// 3.18 Models (web: more.tsx Models)
@Composable
fun ModelsScreen(
    core: Core,
    onBack: () -> Unit,
    onNavigate: (ScreenDest) -> Unit = {},
) {
    val workspace by core.workspace.collectAsState()
    val prefs = workspace.preferences ?: com.midknightltd.signedfirst.data.Preferences(deviceId = core.env.deviceId)
    var useCloud by remember(prefs) { mutableStateOf(prefs.useCloud) }
    val gate by core.gate.state.collectAsState()
    val fetched by core.configFetchedAt.collectAsState()
    val quota by core.cloudQuotaSpent.collectAsState()
    var checkMsg by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }

    ScreenScaffold(
        title = S("settings.models"),
        onBack = onBack,
        syncWords = core.syncWords(),
        online = core.online,
        waitingCount = core.waitingNow(),
    ) {
        PaperCard {
            val state = when (gate) {
                is com.midknightltd.hybridkit.gate.GateState.Ready -> S("models.state.ready")
                is com.midknightltd.hybridkit.gate.GateState.Downloading -> S("models.state.downloading")
                is com.midknightltd.hybridkit.gate.GateState.CanDownload -> S("gate.download")
                is com.midknightltd.hybridkit.gate.GateState.CheckFailed -> S("gate.check_failed")
                else -> S("models.state.missing")
            }
            // The state and Open share a row; at a large text size Open goes under the state, which keeps the card's width.
            TitleAside(
                title = { m -> Text("${S("models.device")}: $state", style = Type.bodyStrong, modifier = m) },
                aside = {
                    PaperButton(text = S("models.open"), onClick = { onNavigate(ScreenDest.ModelGate(returnTo = ScreenDest.Models)) }, kind = PaperButtonKind.Secondary, tag = "models-open")
                },
            )
            if (gate is com.midknightltd.hybridkit.gate.GateState.CheckFailed) {
                PaperButton(S("common.tryAgain"), { core.env.scope.launch { core.gate.refresh() } })
                PaperButton(S("gate.type_it"), { onNavigate(ScreenDest.Home) })
            }
            Text(S("models.androidType"), style = Type.small)
        }
        PaperCard {
            val list = core.config.models("cloud_model_list")
            // A model name is one long word: at a large text size it takes its own line, drawn smaller if it must be.
            @Composable fun named(key: String, slot: String, names: List<String>) {
                if (bigText()) {
                    Text(S(key, slot to "").trim(), style = Type.body)
                    names.forEach { FitText(it, Type.body, Modifier.fillMaxWidth()) }
                } else Text(S(key, slot to names.joinToString(", ")), style = Type.body)
            }
            named("models.cloud", "model", listOfNotNull(list.firstOrNull()))
            named("models.reader", "model", core.config.models("second_reader_model").take(1))
            named("models.busy", "models", list.drop(1))
            val regionOn = fetched != null && core.config.cloudState(userSwitch = true) == com.midknightltd.hybridkit.base.CloudState.ON
            Text(S("models.region", "state" to if (regionOn) S("models.on") else S("models.off")), style = Type.body)
            if (quota) Text(S("models.today"), style = Type.body)
            when (val block = core.cloudBlock()) {
                "offByUser" -> Hint(S("cloud.offByUser"))
                "region" -> if (fetched != null) Hint(S("cloud.region"))
                "access" -> Hint(S("cloud.access"))
                "noSignal" -> Hint(S("sync.noSignal"))
                else -> if (block != "none") Unit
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
            Hint(fetched?.let { S("models.fetched", "time" to Fmt.timeText(java.time.Instant.ofEpochMilli(it).toString())) } ?: S("models.builtIn"))
            PaperButton(
                text = S(if (checking) "models.checking" else "models.checkNow"),
                enabled = !checking,
                onClick = {
                    checkMsg = null
                    checking = true
                    core.env.scope.launch {
                        try {
                            checkMsg = S(when {
                                core.checkConfigNow() -> "models.checked"
                                core.online -> "models.checkFailed"
                                else -> "models.checkNoSignal"
                            })
                        } finally {
                            checking = false
                        }
                    }
                },
                kind = PaperButtonKind.Secondary,
                tag = "models-check",
            )
            checkMsg?.let { Text(it, style = Type.bodyStrong) }
        }
        // Spec line 3803: each standing yes shows here with an off switch. A yes is only given on the sheet.
        val yeses = remember(workspace) { core.standingYeses() }
        if (yeses.isNotEmpty()) PaperCard {
            Text(S("models.standing"), style = Type.bodyStrong)
            for (f in yeses) {
                SwitchRow(label = S(FEATURE_TITLE[f] ?: "feature.request"), checked = true, onCheckedChange = { core.takeBackConsent(f) }, tag = "consent-$f")
            }
        }
    }
}

// 3.19 Account (web: more.tsx Account)
@Composable
fun AccountScreen(
    core: Core,
    onBack: () -> Unit,
    onSignedOut: (wiped: Boolean) -> Unit = { onBack() },
) {
    ScreenScaffold(
        title = S("account.title"),
        onBack = onBack,
        syncWords = core.syncWords(),
        online = core.online,
        waitingCount = core.waitingNow(),
    ) {
        val signIn by core.env.account.state.collectAsState()
        val linkedEmail = (signIn as? SignInState.SignedIn)?.linkedEmail
        val context = LocalContext.current
        val token = LocalGoogleToken.current
        val scope = rememberCoroutineScope()
        var linking by remember { mutableStateOf(false) }
        var linkError by remember { mutableStateOf(false) }
        var linkCancelled by remember { mutableStateOf(false) }
        var inUse by remember { mutableStateOf(false) }
        // Sign out asks: "signed" (signed records not synced), "changes" (drafts or cloud jobs only), "remove" (second confirm).
        var ask by remember { mutableStateOf<String?>(null) }
        var askN by remember { mutableStateOf(0) }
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
                    linkCancelled = false
                    scope.launch {
                        when (core.linkGoogle(activity, token)) {
                            LinkOutcome.IN_USE -> inUse = true
                            LinkOutcome.OTHER -> linkError = true
                            LinkOutcome.CANCELLED -> linkCancelled = true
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
            // A picker that closed with no token says so (it showed nothing before, 20 Nov).
            if (linkCancelled) Hint(S("account.cancelled"), Modifier.testTag("account-cancelled"))
        } else {
            PaperButton(
                text = S("account.signOut"),
                onClick = {
                    val signed = core.unsyncedSigned
                    val changes = core.waitingCount
                    when {
                        signed > 0 -> { askN = signed; ask = "signed" }
                        changes > 0 -> { askN = changes; ask = "changes" }
                        else -> scope.launch { core.signOut(removeLocal = false); onSignedOut(false) }
                    }
                },
                kind = PaperButtonKind.Secondary,
                fullWidth = true,
                tag = "account-signOut",
            )
        }
        if (inUse) {
            ThemedDialog(
                onDismissRequest = { inUse = false },
                text = { Text(S("account.used"), style = Type.body, modifier = Modifier.testTag("account-used")) },
                confirmButton = { PaperButton(text = S("common.ok"), onClick = { inUse = false }, tag = "account-usedOk") },
            )
        }
        when (ask) {
            "changes" -> ConfirmDialog(
                text = S("account.unsynced", "n" to askN), yes = S("account.signOut"), no = S("common.stay"),
                onYes = { ask = null; scope.launch { core.signOut(removeLocal = false); onSignedOut(false) } },
                onNo = { ask = null },
            )
            "signed" -> ThemedDialog(
                onDismissRequest = { ask = null },
                title = { Text(S("account.unsyncedSigned", "n" to askN), style = Type.title) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(Tokens.gap)) {
                        PaperButton(text = S("account.exportSaved"), onClick = { ask = null; core.exportSaved(context) }, fullWidth = true, tag = "signout-export")
                        PaperButton(text = S("common.stay"), onClick = { ask = null }, kind = PaperButtonKind.Secondary, fullWidth = true, tag = "signout-stay")
                        PaperButton(text = S("account.removeLocal"), onClick = { ask = "remove" }, kind = PaperButtonKind.Danger, fullWidth = true, tag = "signout-remove")
                    }
                },
                confirmButton = {},
                containerColor = Tokens.paper,
            )
            "remove" -> ConfirmDialog(
                text = S("account.removeConfirm"), yes = S("account.removeLocal"), no = S("common.stay"), danger = true,
                onYes = { ask = null; scope.launch { core.signOut(removeLocal = true); onSignedOut(true) } },
                onNo = { ask = null },
            )
        }
    }
}

private val FEATURE_NAME = mapOf(
    Features.CLIENT_LINE to "feature.client_line", Features.SCOPE_DRAFT to "feature.draft", Features.CLIENT_SUMMARY to "feature.client_note",
    Features.SECOND_READER to "feature.second_reader", Features.CLAUSE_CARDS to "feature.clause", Features.JOB_SUMMARY to "feature.job_summary",
)
private val MODE_LINE = mapOf(
    Features.CLIENT_LINE to "ledger.mode.client_line", Features.SCOPE_DRAFT to "ledger.mode.draft", Features.CLIENT_SUMMARY to "ledger.mode.client_note",
    Features.SECOND_READER to "ledger.mode.second_reader", Features.CLAUSE_CARDS to "ledger.mode.clause", Features.JOB_SUMMARY to "ledger.mode.job_summary",
)

/** A queued job's state in words (spec 3.20; web more.tsx jobState). */
private fun jobState(j: com.midknightltd.hybridkit.queue.CloudJob, online: Boolean, now: Long): String = when (j.status) {
    com.midknightltd.hybridkit.queue.JobStatus.FAILED -> S("wgu.state.failed")
    com.midknightltd.hybridkit.queue.JobStatus.BLOCKED -> S("wgu.state.blocked")
    com.midknightltd.hybridkit.queue.JobStatus.RUNNING -> S("wgu.state.running")
    com.midknightltd.hybridkit.queue.JobStatus.WAITING_QUOTA -> S("wgu.state.cloud")
    com.midknightltd.hybridkit.queue.JobStatus.DONE -> S("wgu.state.done")
    else -> when {
        !online -> S("wgu.state.signal")
        j.nextTryAt > now -> S("wgu.state.retry", "time" to Fmt.timeText(java.time.Instant.ofEpochMilli(j.nextTryAt).toString()))
        else -> S("wgu.state.signal")
    }
}

// 3.20 What goes up (web: more.tsx WhatGoesUp)
@Composable
fun WhatGoesUpScreen(
    core: Core,
    onBack: () -> Unit,
) {
    LogView(core, "what_goes_up_view")
    val workspace by core.workspace.collectAsState()
    val jobs by core.env.jobStore.observe().collectAsState(initial = emptyList())
    val fails by androidx.compose.runtime.produceState(initialValue = emptyList<com.midknightltd.hybridkit.ledger.LedgerEntry>(), jobs) {
        value = core.env.ledgerStore.all().filter { !it.ok && it.side == com.midknightltd.hybridkit.core.Side.CLOUD }.takeLast(50).reversed()
    }
    var tab by remember { mutableStateOf("req") }
    var showText by remember { mutableStateOf<Pair<String, String>?>(null) }
    var editError by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Pair<String, String>?>(null) }
    val scope = rememberCoroutineScope()

    ScreenScaffold(
        title = S("wgu.title"),
        onBack = onBack,
        syncWords = core.syncWords(),
        online = core.online,
        waitingCount = core.waitingNow(),
    ) {
        Text(S("wgu.header"), style = Type.body)
        SideBySide(
            { m -> PaperButton(text = S("wgu.tab.requests"), onClick = { tab = "req" }, kind = if (tab == "req") PaperButtonKind.Primary else PaperButtonKind.Secondary, modifier = m, tag = "wgu-tab-req") },
            { m -> PaperButton(text = S("wgu.tab.sync"), onClick = { tab = "sync" }, kind = if (tab == "sync") PaperButtonKind.Primary else PaperButtonKind.Secondary, modifier = m, tag = "wgu-tab-sync") },
        )
        if (tab == "req") {
            val waiting = jobs.filter { it.status != com.midknightltd.hybridkit.queue.JobStatus.DONE }
            val sent = core.whatGoesUp.log.entries().takeLast(50).reversed()
            SectionTitle(S("wgu.waiting"))
            if (editError) Text(S("wgu.editFailed"), style = Type.body)
            if (waiting.isEmpty() && sent.isEmpty() && fails.isEmpty()) Text(S("wgu.empty"), style = Type.body)
            if (!core.online && waiting.isNotEmpty()) Hint(S("wgu.openApp"))
            waiting.forEach { j ->
                PaperCard(wash = true) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Tokens.gap), verticalAlignment = Alignment.CenterVertically) {
                        Text(S(FEATURE_NAME[j.kind] ?: "feature.request"), style = Type.bodyStrong, modifier = Modifier.weight(1f))
                        Chip(text = jobState(j, core.online, core.env.clock.nowMs()), style = ChipStyle.Copy, tag = "wgu-state-${j.id}")
                    }
                    val words = queuedWords(j.payload)
                    Text(words, style = Type.monoSmall)
                    val order = j.target?.let { workspace.orders[it] }
                    if (j.kind == Features.SECOND_READER && order?.lines?.hasBlankQuantity() == true) {
                        Text(NOT_READY_SENTENCE, style = Type.small)
                    }
                    Text(S("preview.bytes", "n" to words.toByteArray(Charsets.UTF_8).size), style = Type.monoSmall)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Tokens.gap)) {
                        if (j.kind == Features.SCOPE_DRAFT && (j.status == JobStatus.WAITING || j.status == JobStatus.WAITING_QUOTA)) PaperButton(text = S("preview.edit"), onClick = { editError = false; editing = j.id to words }, kind = PaperButtonKind.Secondary, tag = "wgu-edit-${j.id}")
                        PaperButton(text = S("common.remove"), onClick = { scope.launch { core.removeWaiting(j) } }, kind = PaperButtonKind.Danger, tag = "wgu-remove-${j.id}")
                    }
                }
            }
            SectionTitle(S("wgu.sent"))
            sent.forEachIndexed { i, d ->
                PaperCard(onClick = { showText = S(FEATURE_NAME[d.feature] ?: "feature.request") to d.text }) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Tokens.gap)) {
                        Text(S(FEATURE_NAME[d.feature] ?: "feature.request"), style = Type.bodyStrong, modifier = Modifier.weight(1f))
                        Text(S("preview.bytes", "n" to d.bytes), style = Type.small)
                    }
                    Text(Fmt.timeText(java.time.Instant.ofEpochMilli(d.at).toString()), style = Type.small, modifier = Modifier.testTag("wgu-sent-$i"))
                }
            }
            fails.forEach { f ->
                PaperCard {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Tokens.gap)) {
                        Text(S(FEATURE_NAME[f.feature] ?: "feature.request"), style = Type.bodyStrong, modifier = Modifier.weight(1f))
                        Chip(text = S("wgu.state.failed"), style = ChipStyle.Stamp)
                    }
                    Text(listOfNotNull(Fmt.timeText(java.time.Instant.ofEpochMilli(f.at).toString()), f.cloudModel, callFailureWords(f.failure, f.rejectReason)).joinToString(" "), style = Type.small)
                }
            }
        } else {
            PaperCard {
                listOf("wgu.sync.jobs", "wgu.sync.client", "wgu.sync.signed", "wgu.sync.book").forEach { Text("\u2022 " + S(it), style = Type.body) }
                Text(S("wgu.sync.contactNote"), style = Type.body)
                Text(if (core.unsyncedSigned > 0) S("wgu.sync.pending") else S("wgu.sync.local"), style = Type.bodyStrong)
            }
        }
        showText?.let { (title, text) ->
            ThemedDialog(
                onDismissRequest = { showText = null },
                title = { Text(title, style = Type.title) },
                text = { Text(text, style = Type.monoSmall) },
                confirmButton = { PaperButton(text = S("common.ok"), onClick = { showText = null }, tag = "wgu-textOk") },
                containerColor = Tokens.paper,
            )
        }
        editing?.let { (id, start) ->
            var words by remember(id) { mutableStateOf(start) }
            ThemedDialog(
                onDismissRequest = { editing = null },
                title = { Text(S("preview.edit"), style = Type.title) },
                text = { SFField(label = S("preview.edit"), value = words, onValueChange = { words = it.take(600) }, limit = 600, singleLine = false, tag = "wguWords") },
                confirmButton = { PaperButton(text = S("common.save"), onClick = { editing = null; scope.launch { editError = !core.editQueuedWords(id, words) } }, tag = "wgu-editSave") },
                dismissButton = { PaperButton(text = S("common.cancel"), onClick = { editing = null }, kind = PaperButtonKind.Secondary, tag = "wgu-editCancel") },
                containerColor = Tokens.paper,
            )
        }
    }
}

// 3.21 Ledger (web: more.tsx LedgerScreen)
@Composable
fun LedgerScreen(
    core: Core,
    onTab: ((Tab) -> Unit)? = null,
    onBack: (() -> Unit)? = null,
) {
    LogView(core, "ledger_view")
    val workspace by core.workspace.collectAsState()
    val rows by androidx.compose.runtime.produceState<List<com.midknightltd.hybridkit.ledger.LedgerEntry>?>(initialValue = null) {
        value = core.env.ledgerStore.all()
    }
    var runsOf by remember { mutableStateOf<String?>(null) }
    val features = listOf(Features.CLIENT_LINE, Features.SCOPE_DRAFT, Features.CLIENT_SUMMARY, Features.SECOND_READER, Features.CLAUSE_CARDS, Features.JOB_SUMMARY)
    val orders = workspace.orders.values
    fun waitingOf(f: String) = when (f) {
        Features.SCOPE_DRAFT -> orders.count { it.draftSource == "WAITING" }
        Features.SECOND_READER -> orders.count { it.secondReader?.status == "waiting" }
        Features.CLAUSE_CARDS -> if (workspace.clause?.status == "waiting") 1 else 0
        else -> 0
    }

    ScreenScaffold(
        title = S("ledger.title"),
        currentTab = if (onTab != null) Tab.LEDGER else null,
        onTab = onTab,
        onBack = onBack,
        syncWords = core.syncWords(),
        online = core.online,
        waitingCount = core.waitingNow(),
    ) {
        val all = rows
        if (all == null) {
            Text(S("ledger.counting"), style = Type.body)
        } else if (all.isEmpty()) {
            Text(S("ledger.empty"), style = Type.body)
        }
        features.forEach { f ->
            val mine = all.orEmpty().filter { it.feature == f && it.ok }
            PaperCard(onClick = { runsOf = f }) {
                Text(S(FEATURE_NAME.getValue(f)), style = Type.bodyStrong, modifier = Modifier.testTag("ledger-row-$f"))
                Text(S(MODE_LINE.getValue(f)), style = Type.small)
                listOf(
                    S("ledger.col.device") to mine.count { it.side == com.midknightltd.hybridkit.core.Side.DEVICE },
                    S("ledger.col.cloud") to mine.count { it.side == com.midknightltd.hybridkit.core.Side.CLOUD },
                    S("ledger.col.app") to mine.count { it.side == com.midknightltd.hybridkit.core.Side.APP },
                    S("ledger.col.waiting") to waitingOf(f),
                // Two counts on a row; at a large text size one, so no label breaks inside a word.
                ).chunked(if (bigText()) 1 else 2).forEach { pair ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Tokens.gap)) {
                        pair.forEach { (label, n) ->
                            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(Tokens.pad)) {
                                Text(label, style = Type.label, modifier = Modifier.weight(1f))
                                Text("$n", style = Type.bodyStrong)
                            }
                        }
                    }
                }
            }
        }
        val leftOut = all.orEmpty().count { !it.ok && it.rejectReason != null }
        val failed = all.orEmpty().count { !it.ok && it.rejectReason == null }
        Text(S("ledger.leftOut", "n" to leftOut), style = Type.body)
        Text(S("ledger.failed", "n" to failed), style = Type.body)

        runsOf?.let { f ->
            ThemedDialog(
                onDismissRequest = { runsOf = null },
                title = { Text(S(FEATURE_NAME.getValue(f)), style = Type.title) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(Tokens.pad)) {
                        val calls = all.orEmpty().filter { it.feature == f }.takeLast(20).reversed()
                        if (calls.isEmpty()) Text(S("ledger.emptyFeature"), style = Type.body)
                        calls.forEach { r ->
                            val src = when (r.side) {
                                com.midknightltd.hybridkit.core.Side.DEVICE -> S("chip.onDevice")
                                com.midknightltd.hybridkit.core.Side.CLOUD -> S("chip.inCloud")
                                else -> S("chip.byApp")
                            }
                            Text(
                                listOfNotNull(
                                    Fmt.timeText(java.time.Instant.ofEpochMilli(r.at).toString()), src, r.cloudModel,
                                    String.format(java.util.Locale.ROOT, "%.1f s", r.ms / 1000.0),
                                    if (r.ok) "\u2713" else callFailureWords(r.failure, r.rejectReason),
                                ).joinToString(", "),
                                style = Type.small,
                            )
                        }
                    }
                },
                confirmButton = { PaperButton(text = S("common.ok"), onClick = { runsOf = null }, tag = "ledger-runsOk") },
                containerColor = Tokens.paper,
            )
        }
    }
}

// 3.22 Delete my data (web: more.tsx DeleteData)
@Composable
fun DeleteMyDataScreen(
    core: Core,
    onDeleted: () -> Unit,
    onBack: () -> Unit,
) {
    var busy by remember { mutableStateOf(false) }
    // A step failed (web more.tsx "paused"): the marker stays, nothing on the device is cleared, the button retries.
    var paused by remember { mutableStateOf(false) }
    var askAgain by remember { mutableStateOf(false) }
    val online = core.online
    fun run() {
        busy = true
        core.env.scope.launch {
            val done = core.deleteMyData()
            busy = false
            paused = !done
            if (done) onDeleted()
        }
    }

    ScreenScaffold(
        title = S("delete.title"),
        onBack = onBack,
        syncWords = core.syncWords(),
        online = core.online,
        waitingCount = core.waitingNow(),
    ) {
        PaperCard(wash = true) {
            Text(S("delete.body"), style = Type.body)
            if (busy) Text(S("delete.deleting", "n" to "").trim(), style = Type.bodyStrong, modifier = Modifier.testTag("delete-busy"))
            if (paused) Text(S("delete.paused"), style = Type.bodyStrong, modifier = Modifier.testTag("delete-paused"))
        }
        if (paused) {
            PaperButton(text = S("delete.retry"), onClick = { run() }, kind = PaperButtonKind.Danger, enabled = online && !busy, fullWidth = true, tag = "delete-retry")
        }
        PaperButton(
            text = S("delete.go"),
            onClick = { core.telemetry.log("delete_data_start"); askAgain = true },
            kind = PaperButtonKind.Danger,
            enabled = online && !busy,
            fullWidth = true,
            tag = "delete-go",
        )
        if (!online) Hint(S("delete.noSignal"))
        PaperButton(text = S("delete.keep"), onClick = onBack, kind = PaperButtonKind.Secondary, fullWidth = true, tag = "delete-keep")
        if (askAgain) {
            ConfirmDialog(
                text = S("delete.confirm"), yes = S("delete.go"), no = S("delete.keep"), danger = true,
                onYes = { askAgain = false; run() },
                onNo = { askAgain = false },
            )
        }
    }
}

// 3.23 About (web: more.tsx About)
@Composable
fun AboutScreen(
    core: Core,
    onBack: () -> Unit,
) {
    val events by core.telemetry.events.collectAsState()
    ScreenScaffold(
        title = S("about.title"),
        onBack = onBack,
        syncWords = core.syncWords(),
        online = core.online,
        waitingCount = core.waitingNow(),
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

        SectionTitle(S("about.counts"))
        PaperCard {
            Hint(S("about.eventCount", "n" to events.size))
            Text(S("about.eventKinds"), style = Type.small)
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
