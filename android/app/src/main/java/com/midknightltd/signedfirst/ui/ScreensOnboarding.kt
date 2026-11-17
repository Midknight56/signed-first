package com.midknightltd.signedfirst.ui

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
import com.midknightltd.signedfirst.data.waitingCount
import com.midknightltd.signedfirst.logic.Currency
import kotlinx.coroutines.launch

private val TRADES = listOf(
    "electrical" to "Electrical",
    "plumbing" to "Plumbing",
    "carpentry" to "Carpentry",
    "hvac" to "HVAC",
    "drywall" to "Drywall",
    "painting" to "Painting",
    "roofing" to "Roofing",
    "masonry" to "Masonry",
    "general" to "General",
)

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
            BookDrawing(Modifier.padding(bottom = 24.dp))

            Text(
                text = S(cards[page].first),
                style = Type.titleLarge,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(bottom = 12.dp),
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
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (i in cards.indices) {
                    val active = i == page
                    Box(
                        Modifier
                            .size(10.dp)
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
    var businessName by remember { mutableStateOf(b?.businessName ?: "") }
    var currency by remember { mutableStateOf(b?.currency ?: "CAD") }
    val rates = remember {
        mutableStateMapOf<String, Long>().apply {
            b?.tradeRates?.forEach { (k, v) -> put(k, v) }
            if (isEmpty()) {
                put("electrical", 9500L)
                put("carpentry", 7500L)
            }
        }
    }
    var markupText by remember { mutableStateOf(if ((b?.markupBp ?: 0L) > 0L) (b!!.markupBp / 100L).toString() else "15") }
    var taxLabel by remember { mutableStateOf(b?.taxLabel ?: "Tax") }
    var taxText by remember { mutableStateOf(if ((b?.taxBp ?: 0L) > 0L) (b!!.taxBp / 100L).toString() else "13") }
    var starter by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }

    ScreenScaffold(
        title = S("setup.title"),
        onBack = if (fromSettings) onDone else null,
        syncWords = core.syncWords(),
        online = core.online,
        waitingCount = core.waitingCount,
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
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf("CAD", "USD", "GBP", "EUR", "AUD").forEach { cur ->
                val selected = cur == currency
                Box(
                    Modifier
                        .weight(1f)
                        .heightIn(min = Tokens.touch)
                        .background(if (selected) Tokens.copyWash else Tokens.sheet, RoundedCornerShape(Tokens.corner))
                        .border(Tokens.outline, if (selected) Tokens.copy else Tokens.rule, RoundedCornerShape(Tokens.corner))
                        .clickable(role = Role.RadioButton) { currency = cur }
                        .padding(horizontal = 4.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(cur, style = Type.label.copy(fontSize = 13.sp))
                }
            }
        }

        SectionTitle(S("setup.rates"))
        TRADES.take(4).forEach { (tradeId, tradeName) ->
            SFMoneyField(
                label = tradeName,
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

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Tokens.gap),
        ) {
            SFField(
                label = S("setup.taxName"),
                value = taxLabel,
                onValueChange = { taxLabel = it },
                limit = 12,
                modifier = Modifier.weight(1f),
                tag = "taxName",
            )
            SFField(
                label = S("setup.tax"),
                value = taxText,
                onValueChange = { taxText = it },
                placeholder = "0",
                limit = 6,
                modifier = Modifier.weight(1f),
                tag = "taxRate",
            )
        }

        if (!fromSettings) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(S("setup.starter"), style = Type.body)
                    Hint(S("setup.starterHint"))
                }
                Switch(
                    checked = starter,
                    onCheckedChange = { starter = it },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Tokens.pencil,
                        checkedTrackColor = Tokens.pencilWash,
                    ),
                )
            }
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
                val markupBp = (markupText.toLongOrNull() ?: 0L) * 100L
                val taxBp = (taxText.toLongOrNull() ?: 0L) * 100L
                val rec = BusinessRecord(
                    businessName = businessName.trim(),
                    currency = currency,
                    taxLabel = taxLabel.trim().ifEmpty { "Tax" },
                    taxBp = markupBp.coerceIn(0L, 10_000L),
                    markupBp = markupBp.coerceIn(0L, 10_000L),
                    tradeRates = rates.toMap(),
                )
                core.saveBusiness(rec)
                if (starter && !fromSettings) {
                    core.loadStarterBook()
                }
                onDone()
            },
            fullWidth = true,
            tag = "setup-save",
        )

        if (!fromSettings) {
            PaperButton(
                text = S("setup.ready"),
                onClick = {
                    core.loadReadyWorkspace()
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
    onContinue: () -> Unit,
) {
    val gateReady = core.gate.isReady
    ScreenScaffold(
        title = S("gate.title"),
        onBack = onContinue,
    ) {
        PaperCard {
            Text(S("gate.title"), style = Type.title)
            val msg = if (gateReady) {
                S("gate.ready")
            } else {
                S("gate.missing.android")
            }
            Text(msg, style = Type.body)
        }

        if (!gateReady) {
            PaperButton(
                text = S("common.tryAgain"),
                onClick = { core.env.scope.launch { core.gate.refresh() } },
                kind = PaperButtonKind.Secondary,
                fullWidth = true,
                tag = "gate-tryAgain",
            )
        }

        PaperButton(
            text = S("common.continue"),
            onClick = onContinue,
            fullWidth = true,
            tag = "gate-continue",
        )
    }
}
