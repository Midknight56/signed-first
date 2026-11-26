package com.midknightltd.signedfirst.ui

import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.selection.selectable
import com.midknightltd.signedfirst.data.begin
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import com.midknightltd.hybridkit.gate.GateState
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.midknightltd.signedfirst.data.BusinessRecord
import com.midknightltd.signedfirst.data.Core
import com.midknightltd.signedfirst.data.completeTour
import com.midknightltd.signedfirst.data.loadReadyWorkspace
import com.midknightltd.signedfirst.data.loadStarterBook
import com.midknightltd.signedfirst.data.saveBusiness
import com.midknightltd.signedfirst.data.savePrefs
import com.midknightltd.signedfirst.logic.Currency
import kotlinx.coroutines.launch


// 3.1 Tour
@Composable
fun TourScreen(core: Core, onComplete: () -> Unit) {
    var page by remember { mutableIntStateOf(0) }
    val cards = listOf(
        Pair("tour.c1.title", "tour.c1.body"),
        Pair("tour.c2.title", "tour.c2.body"),
        Pair("tour.c3.title", "tour.c3.body"),
    )

    Column(
        Modifier
            .fillMaxSize()
            .background(Tokens.paper)
            .padding(Tokens.edge),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            PaperButton(
                text = S("tour.skip"),
                onClick = {
                    core.completeTour()
                    onComplete()
                },
                kind = PaperButtonKind.Text,
                tag = "tour-skip",
            )
        }

        Column(
            Modifier
                .fillMaxWidth()
                .weight(1f),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            BookDrawing(Modifier.padding(bottom = Tokens.hero))

            Text(
                text = S(cards[page].first),
                style = Type.titleLarge,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(bottom = Tokens.gap),
            )
            Text(
                text = S(cards[page].second),
                style = Type.body.copy(color = Tokens.inkSoft),
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = Tokens.edge),
            )
        }

        Column(
            Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Tokens.edge),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(Tokens.pad)) {
                for (i in cards.indices) {
                    val active = i == page
                    Box(
                        Modifier
                            .size(Tokens.dot)
                            .background(if (active) Tokens.ink else Tokens.rule, CircleShape),
                    )
                }
            }

            PaperButton(
                text = if (page == cards.size - 1) S("tour.setUp") else S("tour.next"),
                onClick = {
                    if (page == cards.size - 1) {
                        core.completeTour()
                        onComplete()
                    } else {
                        page++
                    }
                },
                fullWidth = true,
                tag = "tour-next",
            )
        }
    }
}

// 3.2 Setup
@Composable
fun SetupScreen(
    core: Core,
    fromSettings: Boolean = false,
    onDone: () -> Unit,
) {
    val workspace by core.workspace.collectAsState()
    val b = workspace.business
    val span = rememberSpan(core, "setup")
    var businessName by remember { mutableStateOf(b?.businessName ?: "") }
    // Spec 3.2: currency from the device region, no rate filled in for the user, markup and tax start at 0.
    var currency by remember { mutableStateOf(b?.currency ?: defaultCurrency(java.util.Locale.getDefault().country)) }
    val rates = remember {
        mutableStateMapOf<String, Long>().apply { b?.tradeRates?.forEach { (k, v) -> put(k, v) } }
    }
    var markupText by remember { mutableStateOf(bpText(b?.markupBp ?: 0L)) }
    var taxLabel by remember { mutableStateOf(b?.taxLabel ?: "Tax") }
    var taxText by remember { mutableStateOf(bpText(b?.taxBp ?: 0L)) }
    var starter by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }

    ScreenScaffold(
        title = S("setup.title"),
        onBack = if (fromSettings) onDone else null,
        syncWords = core.syncWords(),
        online = core.online,
        waitingCount = core.waitingNow(),
    ) {
        if (!core.online) {
            PaperCard(wash = true) {
                ErrorLine(S("setup.noSignal"))
            }
        }

        SFField(
            label = S("setup.businessName"),
            value = businessName,
            onValueChange = { businessName = it },
            limit = 80,
            tag = "businessName",
        )

        SectionTitle(S("setup.currency"))
        // Six currencies: two rows of three keep each box 48 dp or more at 320 dp wide; at large font sizes, two a row.
        val perRow = if (LocalDensity.current.fontScale > 1.3f) 2 else 3
        SETUP_CURRENCIES.chunked(perRow).forEach { row -> Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Tokens.gap),
        ) {
            row.forEach { cur ->
                val selected = cur == currency
                Box(
                    Modifier
                        .weight(1f)
                        .heightIn(min = Tokens.touch)
                        .background(if (selected) Tokens.copyWash else Tokens.sheet, RoundedCornerShape(Tokens.corner))
                        .border(Tokens.outline, if (selected) Tokens.copy else Tokens.rule, RoundedCornerShape(Tokens.corner))
                        .selectable(selected = selected, role = Role.RadioButton) { currency = cur }
                        .padding(horizontal = Tokens.pad, vertical = Tokens.pad),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(cur, style = Type.chip)
                }
            }
            repeat(perRow - row.size) { Spacer(Modifier.weight(1f)) }
        } }

        SectionTitle(S("setup.rates"))
        TRADE_IDS.forEach { tradeId ->
            SFMoneyField(
                label = tradeWord(tradeId),
                cents = rates[tradeId],
                onCentsChange = { c -> if (c != null) rates[tradeId] = c else rates.remove(tradeId) },
                currency = currency,
                tag = "rate:$tradeId",
            )
        }

        SFField(
            label = S("setup.markup"),
            value = markupText,
            onValueChange = { markupText = it },
            placeholder = "0",
            limit = 6,
            tag = "markup",
        )

        // Side by side at a normal text size; one under the other at a large one, so a label and its counter never run into
        // the next label.
        SideBySide(
            { m ->
                SFField(
                    label = S("setup.taxName"),
                    value = taxLabel,
                    onValueChange = { taxLabel = it },
                    limit = 12,
                    modifier = m,
                    tag = "taxName",
                )
            },
            { m ->
                SFField(
                    label = S("setup.tax"),
                    value = taxText,
                    onValueChange = { taxText = it },
                    placeholder = "0",
                    limit = 6,
                    modifier = m,
                    tag = "taxRate",
                )
            },
        )

        if (!fromSettings) {
            SwitchRow(
                label = S("setup.starter"),
                subtext = S("setup.starterHint"),
                checked = starter,
                onCheckedChange = { starter = it },
                tag = "setupStarter",
            )
        }

        if (error != null) {
            ErrorLine(error!!)
        }

        PaperButton(
            text = S("setup.save"),
            onClick = {
                if (businessName.trim().isEmpty()) {
                    error = S("setup.error")
                    return@PaperButton
                }
                val markupBp = parsePercentBp(markupText) ?: 0L
                val taxBp = parsePercentBp(taxText) ?: 0L
                val rec = BusinessRecord(
                    businessName = businessName.trim(),
                    currency = currency,
                    taxLabel = taxLabel.trim().ifEmpty { "Tax" },
                    taxBp = taxBp.coerceIn(0L, 10_000L),
                    markupBp = markupBp.coerceIn(0L, 10_000L),
                    tradeRates = rates.toMap(),
                )
                core.saveBusiness(rec)
                if (starter && !fromSettings) {
                    core.loadStarterBook()
                }
                span?.end("success", mapOf("ready_workspace" to "false"))
                onDone()
            },
            fullWidth = true,
            // Spec 3.2: on when the name is not empty and one rate is above 0.
            enabled = businessName.isNotBlank() && rates.values.any { it > 0L },
            tag = "setup-save",
        )

        if (!fromSettings) {
            PaperButton(
                text = S("setup.ready"),
                onClick = {
                    core.loadReadyWorkspace()
                    span?.end("success", mapOf("ready_workspace" to "true"))
                    onDone()
                },
                kind = PaperButtonKind.Text,
                fullWidth = true,
                tag = "setup-ready",
            )
            Hint(S("setup.readyHint"))
        }
    }
}

// 3.3 Model Gate
@Composable
fun ModelGateScreen(
    core: Core,
    onType: (() -> Unit)? = null,
    onContinue: () -> Unit,
) {
    val state by core.gate.state.collectAsState()
    val online by core.env.signal.online.collectAsState()
    var failed by remember { mutableStateOf(false) }
    // After a press of Try again that still finds no model, say so under the button; TalkBack reads it out.
    var stillNone by remember { mutableStateOf(false) }
    // Logged once, with the state the screen opened in (web useView).
    val viewState = remember {
        when (core.gate.state.value) {
            is GateState.Ready -> "ready"
            is GateState.CanDownload -> "can_download"
            is GateState.Downloading -> "downloading"
            is GateState.DownloadFailed, is GateState.CheckFailed -> "failed"
            else -> "missing"
        }
    }
    LogView(core, "model_gate_view", mapOf("state" to viewState))
    // Only a tap starts the download (the SDK never starts it by itself).
    val download: () -> Unit = {
        failed = false
        val span = core.telemetry.begin("model_download")
        core.env.scope.launch {
            val end = runCatching { core.gate.download() }.getOrNull()
            val ok = end is GateState.Ready
            span.end(if (ok) "success" else "failed")
            if (!ok) failed = true
        }
    }
    ScreenScaffold(
        title = S("gate.title"),
        onBack = onContinue,
    ) {
        PaperCard {
            Text(S("gate.title"), style = Type.title)
            val s = state
            when {
                s is GateState.CheckFailed -> {
                    Text(S("gate.check_failed"), style = Type.body)
                    PaperButton(S("common.tryAgain"), {
                        failed = false
                        core.env.scope.launch { core.gate.refresh() }
                    }, tag = "gate-tryAgain")
                }
                failed || s is GateState.DownloadFailed -> {
                    Text(S("gate.failed"), style = Type.body)
                    PaperButton(text = S("common.tryAgain"), onClick = download, enabled = online, tag = "gate-retryDownload")
                }
                s is GateState.Ready -> Text(S("gate.ready"), style = Type.body, modifier = Modifier.testTag("gate-ready"))
                s is GateState.CanDownload -> {
                    Text(S("gate.canDownload.android"), style = Type.body)
                    PaperButton(text = S("gate.download"), onClick = download, enabled = online, fullWidth = true, tag = "gate-download")
                    if (!online) Hint(S("gate.noSignal"))
                }
                s is GateState.Downloading -> {
                    val pct = s.percent ?: 0
                    Box(
                        Modifier.fillMaxWidth().height(Tokens.dot).background(Tokens.ruleWash, RoundedCornerShape(Tokens.corner))
                            .testTag("gate-progress").semantics { progressBarRangeInfo = ProgressBarRangeInfo(pct / 100f, 0f..1f) },
                    ) {
                        Box(Modifier.fillMaxWidth(pct / 100f).height(Tokens.dot).background(Tokens.ink, RoundedCornerShape(Tokens.corner)))
                    }
                    Text("$pct%", style = Type.bodyStrong)
                    Text(S("gate.downloading"), style = Type.body)
                }
                else -> {
                    Text(S("gate.missing.android"), style = Type.body)
                    PaperButton(
                        text = S("common.tryAgain"),
                        onClick = {
                            stillNone = false
                            core.env.scope.launch {
                                core.gate.refresh()
                                val now = core.gate.state.value
                                stillNone = now is GateState.Missing || now is GateState.DownloadFailed
                            }
                        },
                        kind = PaperButtonKind.Secondary,
                        tag = "gate-tryAgain",
                    )
                    if (stillNone) Text(S("gate.stillNone"), style = Type.small, modifier = Modifier.testTag("gate-still-none").semantics { liveRegion = LiveRegionMode.Polite })
                }
            }
        }

        PaperButton(
            text = S(if (state is GateState.CheckFailed) "gate.type_it" else "common.continue"),
            onClick = if (state is GateState.CheckFailed) onType ?: onContinue else onContinue,
            fullWidth = true,
            tag = "gate-continue",
        )
    }
}

/** Spec 3.2: the currencies Setup offers, in the spec's order. */
val SETUP_CURRENCIES = listOf("CAD", "USD", "GBP", "AUD", "NZD", "EUR")

private val EURO_REGIONS = setOf("AT", "BE", "CY", "DE", "EE", "ES", "FI", "FR", "GR", "HR", "IE", "IT", "LT", "LU", "LV", "MT", "NL", "PT", "SI", "SK")

/** Spec 3.2: CA to CAD, US to USD, GB to GBP, AU to AUD, NZ to NZD, a euro country to EUR, anything else USD (web's list). */
fun defaultCurrency(region: String): String = when (region.uppercase()) {
    "CA" -> "CAD"
    "US" -> "USD"
    "GB" -> "GBP"
    "AU" -> "AUD"
    "NZ" -> "NZD"
    in EURO_REGIONS -> "EUR"
    else -> "USD"
}

/** A percent box to basis points, as web's parsePercent: blank is 0, up to 3 digits and 2 decimals, else null. */
fun parsePercentBp(s: String): Long? {
    val v = s.replace("%", "").trim()
    if (v.isEmpty()) return 0L
    if (!Regex("""^\d{1,3}(\.\d{1,2})?$""").matches(v)) return null
    return Math.round(v.toDouble() * 100.0)
}

/** Basis points back to the percent box: 1450 is "14.5", 0 is "0". */
fun bpText(bp: Long): String = if (bp % 100L == 0L) (bp / 100L).toString() else java.math.BigDecimal(bp).movePointLeft(2).stripTrailingZeros().toPlainString()

@Composable
internal fun ReadModelNotice(core: com.midknightltd.signedfirst.data.Core) {
    val gate by core.gate.state.collectAsState()
    val key = when (gate) {
        is GateState.Ready -> return
        is GateState.CanDownload -> "gate.canDownload.android"
        is GateState.Downloading, GateState.Checking -> "gate.readDownloading"
        is GateState.DownloadFailed -> "gate.failed"
        is GateState.CheckFailed -> "gate.check_failed"
        GateState.Missing -> "gate.readMissing"
    }
    Hint(S(key))
    if (gate is GateState.CheckFailed) {
        PaperButton(S("common.tryAgain"), { core.env.scope.launch { core.gate.refresh() } })
    }
    if (gate is GateState.CanDownload || gate is GateState.DownloadFailed) {
        PaperButton(
            text = S(if (gate is GateState.DownloadFailed) "common.tryAgain" else "gate.download"),
            enabled = core.online,
            onClick = { core.env.scope.launch { core.gate.download() } },
        )
        if (!core.online) Hint(S("gate.noSignal"))
    }
}
