package com.midknightltd.signedfirst.ui

import androidx.compose.foundation.selection.selectable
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
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.midknightltd.signedfirst.data.BusinessRecord
import com.midknightltd.signedfirst.data.Core
import com.midknightltd.signedfirst.data.PriceBookRecord
import com.midknightltd.signedfirst.data.confirmPrice
import com.midknightltd.signedfirst.data.deletePriceItem
import com.midknightltd.signedfirst.data.loadStarterBook
import com.midknightltd.signedfirst.data.readClause
import com.midknightltd.signedfirst.data.saveBusiness
import com.midknightltd.signedfirst.data.saveClause
import com.midknightltd.signedfirst.data.savePriceItem
import com.midknightltd.signedfirst.data.waitingCount
import com.midknightltd.signedfirst.logic.ClauseCard
import kotlinx.coroutines.launch


// 3.13 Price book (web: book.tsx PriceBook)
@Composable
fun PriceBookScreen(
    core: Core,
    onNavigate: (ScreenDest) -> Unit,
    onTab: (Tab) -> Unit,
) {
    val workspace by core.workspace.collectAsState()
    var search by remember { mutableStateOf("") }

    val items = workspace.book.values.sortedBy { it.order }
    val filtered = remember(items, search) {
        val q = search.trim().lowercase()
        if (q.isEmpty()) items
        else items.filter { it.name.lowercase().contains(q) || it.aliases.any { a -> a.lowercase().contains(q) } }
    }

    val tasks = filtered.filter { it.kind == "task" }
    val materials = filtered.filter { it.kind == "material" }

    ScreenScaffold(
        title = S("book.title"),
        currentTab = Tab.BOOK,
        onTab = onTab,
        syncWords = core.syncWords(),
        online = core.online,
        waitingCount = core.waitingCount,
        actions = {
            PaperButton(
                text = S("book.add"),
                onClick = { onNavigate(ScreenDest.PriceItemEdit(itemId = null)) },
                kind = PaperButtonKind.Text,
                tag = "book-add",
            )
        },
    ) {
        if (core.loadError.collectAsState().value) {
            // Spec 3.13 Error: the saved price book could not be read.
            PaperCard(wash = true) {
                ErrorLine(S("err.load"))
                PaperButton(text = S("common.tryAgain"), onClick = { core.reload() }, kind = PaperButtonKind.Secondary, tag = "book-retry")
            }
            return@ScreenScaffold
        }
        if (items.isEmpty()) {
            PaperCard {
                Text(S("book.empty"), style = Type.body)
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Tokens.gap),
                ) {
                    PaperButton(
                        text = S("book.add"),
                        onClick = { onNavigate(ScreenDest.PriceItemEdit(itemId = null)) },
                        modifier = Modifier.weight(1f),
                        tag = "book-emptyAdd",
                    )
                    PaperButton(
                        text = S("book.loadStarter"),
                        onClick = { core.loadStarterBook() },
                        kind = PaperButtonKind.Secondary,
                        modifier = Modifier.weight(1f),
                        tag = "book-loadStarter",
                    )
                }
            }
            return@ScreenScaffold
        }
        SFField(
            label = S("book.search"),
            value = search,
            onValueChange = { search = it },
            tag = "bookSearch",
        )
        listOf("task" to (S("book.usualJobs") to tasks), "material" to (S("book.materials") to materials)).forEach { (_, group) ->
            val (title, list) = group
            SectionTitle(title)
            list.forEach { item ->
                PaperCard(onClick = { onNavigate(ScreenDest.PriceItemEdit(item.id)) }) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(Tokens.gap),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(item.name, style = Type.bodyStrong, modifier = Modifier.weight(1f))
                        if (!item.confirmed) Chip(text = "\u25CF " + S("book.checkPrice"), style = ChipStyle.Copy, tag = "check-${item.id}")
                    }
                    Text(bookRowText(item) + (item.trade?.let { ", " + tradeWord(it) } ?: ""), style = Type.small)
                    if (item.clientCanSupply == true) Text(S("book.clientCan"), style = Type.small)
                }
            }
        }
    }
}

/** "1 h 30 min each, $15.00 materials" or "$34.00 each" (spec 3.13; web book.tsx rowText). */
fun bookRowText(i: PriceBookRecord): String =
    if (i.kind == "task") S("book.taskRow", "hours" to com.midknightltd.signedfirst.logic.fmtHours(i.minutesPerUnit ?: 0L), "money" to Fmt.money(i.unitPriceCents, i.currency))
    else S("book.materialRow", "money" to Fmt.money(i.unitPriceCents, i.currency))

// 3.14 Price book item edit (web: book.tsx ItemEdit)
@Composable
fun PriceItemEditScreen(
    core: Core,
    itemId: String?,
    onDone: () -> Unit,
    onBack: () -> Unit,
) {
    val itemSpan = rememberSpan(core, "price_item_save")
    val workspace by core.workspace.collectAsState()
    val existing = itemId?.let { workspace.book[it] }

    var kind by remember { mutableStateOf(existing?.kind ?: "task") }
    var name by remember { mutableStateOf(existing?.name ?: "") }
    var aliasesText by remember { mutableStateOf(existing?.aliases?.joinToString(", ") ?: "") }
    var trade by remember { mutableStateOf(existing?.trade ?: "carpentry") }
    var unit by remember { mutableStateOf(existing?.unit ?: "each") }
    var hours by remember { mutableStateOf((existing?.minutesPerUnit ?: 60L) / 60L) }
    var minutes by remember { mutableStateOf((existing?.minutesPerUnit ?: 60L) % 60L) }
    var priceText by remember { mutableStateOf(Fmt.centsText(existing?.unitPriceCents ?: 0L)) }
    var clientCanSupply by remember { mutableStateOf(existing?.clientCanSupply ?: false) }
    var confirmed by remember { mutableStateOf(existing?.confirmed ?: true) }
    var nameErr by remember { mutableStateOf<String?>(null) }
    var priceErr by remember { mutableStateOf<String?>(null) }
    var timeErr by remember { mutableStateOf<String?>(null) }
    var askDelete by remember { mutableStateOf(false) }

    ScreenScaffold(
        title = existing?.name ?: S("book.add"),
        onBack = onBack,
        syncWords = core.syncWords(),
        online = core.online,
        waitingCount = core.waitingCount,
    ) {
        Text(S("item.kind"), style = Type.label)
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Tokens.gap),
        ) {
            listOf("task" to S("item.task"), "material" to S("item.material")).forEach { (k, label) ->
                val selected = k == kind
                Box(
                    Modifier
                        .weight(1f)
                        .heightIn(min = Tokens.touch)
                        .background(if (selected) Tokens.copyWash else Tokens.sheet, RoundedCornerShape(Tokens.corner))
                        .border(Tokens.outline, if (selected) Tokens.copy else Tokens.rule, RoundedCornerShape(Tokens.corner))
                        .selectable(selected = selected, role = Role.RadioButton) { kind = k }
                        .testTag("kind:$k")
                        .padding(horizontal = Tokens.pad, vertical = Tokens.pad),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(label, style = Type.chip)
                }
            }
        }

        SFField(
            label = S("item.name"),
            value = name,
            onValueChange = { name = it; nameErr = null },
            limit = 80,
            error = nameErr,
            tag = "itemName",
        )
        SFField(
            label = S("item.aliases"),
            value = aliasesText,
            onValueChange = { aliasesText = it },
            placeholder = S("item.aliasesHint"),
            tag = "itemAliases",
        )

        if (kind == "task") {
            SectionTitle(S("item.trade"))
            TradePicker(trade, { trade = it })
        }
        SectionTitle(S("item.unit"))
        ChoicePicker(options = LINE_UNITS.map { it to S("unit.$it") }, selected = unit, onPick = { unit = it ?: "each" }, tagPrefix = "itemUnit")
        if (kind == "task") {
            SectionTitle(S("item.timeOne"))
            SFCounter(label = S("line.hours"), value = hours, onValueChange = { hours = it; timeErr = null }, min = 0L, max = 100L, tag = "itemHours")
            SFCounter(label = S("line.minutes"), value = minutes, onValueChange = { minutes = it; timeErr = null }, min = 0L, max = 59L, tag = "itemMinutes")
            timeErr?.let { ErrorLine(it) }
        }

        SFField(
            label = if (kind == "task") S("item.materialsOne") else S("item.priceOne"),
            value = priceText,
            onValueChange = { priceText = it; priceErr = null },
            placeholder = "0.00",
            limit = 10,
            error = priceErr,
            tag = "itemPrice",
        )
        if (kind == "material") {
            SwitchRow(
                label = S("item.clientCan"),
                checked = clientCanSupply,
                onCheckedChange = { clientCanSupply = it },
                tag = "clientCanSupply",
            )
        }
        SwitchRow(
            label = S("item.confirmed"),
            checked = confirmed,
            onCheckedChange = { confirmed = it },
            tag = "itemConfirmed",
        )

        PaperButton(
            text = S("common.save"),
            onClick = {
                val cents = Fmt.parseCents(priceText.replace("$", "").replace("£", "").replace("€", ""))
                nameErr = if (name.trim().isEmpty()) S("item.err.name") else null
                priceErr = if (cents == null) S("item.err.price") else null
                timeErr = if (kind == "task" && hours * 60L + minutes <= 0L) S("item.err.time") else null
                if (nameErr != null || priceErr != null || timeErr != null) return@PaperButton
                val cur = existing?.currency ?: core.business?.currency ?: "CAD"
                val aliases = aliasesText.split(",").map { it.trim().take(40) }.filter { it.isNotEmpty() }.take(6)
                val rec = (existing ?: PriceBookRecord(kind = kind, currency = cur, name = "")).copy(
                    kind = kind,
                    currency = cur,
                    name = name.trim().take(80),
                    aliases = aliases,
                    trade = if (kind == "task") trade else null,
                    unit = unit,
                    minutesPerUnit = if (kind == "task") hours * 60L + minutes else null,
                    unitPriceCents = cents!!,
                    clientCanSupply = if (kind == "material") clientCanSupply else null,
                    confirmed = confirmed,
                )
                core.savePriceItem(rec)
                itemSpan?.end("success", mapOf("kind" to kind))
                onDone()
            },
            fullWidth = true,
            tag = "item-save",
        )

        if (existing != null) {
            PaperButton(
                text = S("common.delete"),
                onClick = { askDelete = true },
                kind = PaperButtonKind.Danger,
                fullWidth = true,
                tag = "item-delete",
            )
            if (askDelete) {
                ConfirmDialog(
                    text = S("item.deleteConfirm"), yes = S("common.delete"), no = S("common.keep"), danger = true,
                    onYes = { askDelete = false; core.deletePriceItem(existing.id); onBack() },
                    onNo = { askDelete = false },
                )
            }
        }
    }
}

// 3.15 Rate card (web: book.tsx Rates)
@Composable
fun RateCardScreen(
    core: Core,
    onBack: () -> Unit,
) {
    val rateSpan = rememberSpan(core, "rate_card_save")
    val workspace by core.workspace.collectAsState()
    val b = workspace.business

    val rates = remember(b) {
        mutableStateMapOf<String, Long>().apply {
            b?.tradeRates?.forEach { (k, v) -> put(k, v) }
        }
    }
    var markupText by remember(b) { mutableStateOf(bpText(b?.markupBp ?: 0L)) }
    var taxLabel by remember(b) { mutableStateOf(b?.taxLabel ?: "Tax") }
    var taxText by remember(b) { mutableStateOf(bpText(b?.taxBp ?: 0L)) }
    var currency by remember(b) { mutableStateOf(b?.currency ?: "CAD") }
    var err by remember { mutableStateOf<String?>(null) }

    ScreenScaffold(
        title = S("rates.title"),
        onBack = onBack,
        syncWords = core.syncWords(),
        online = core.online,
        waitingCount = core.waitingCount,
    ) {
        if (b == null) {
            Text(S("rates.loading"), style = Type.body)
            return@ScreenScaffold
        }

        SectionTitle(S("item.trade"))
        TRADE_IDS.forEach { tradeId ->
            SFMoneyField(
                label = tradeWord(tradeId),
                cents = rates[tradeId],
                onCentsChange = { c -> err = null; if (c != null) rates[tradeId] = c else rates.remove(tradeId) },
                currency = currency,
                tag = "rate:$tradeId",
            )
        }

        SFField(
            label = S("setup.markup"),
            value = markupText,
            onValueChange = { markupText = it; err = null },
            limit = 6,
            tag = "markup",
        )
        SFField(
            label = S("setup.taxName"),
            value = taxLabel,
            onValueChange = { taxLabel = it },
            limit = 12,
            tag = "taxName",
        )
        SFField(
            label = S("setup.tax"),
            value = taxText,
            onValueChange = { taxText = it; err = null },
            limit = 6,
            tag = "taxRate",
        )
        SectionTitle(S("setup.currency"))
        ChoicePicker(options = com.midknightltd.signedfirst.logic.CURRENCIES.map { it to it }, selected = currency, onPick = { currency = it ?: currency }, tagPrefix = "currency")
        Hint(S("rates.note"))
        err?.let { ErrorLine(it) }

        PaperButton(
            text = S("common.save"),
            onClick = {
                val tr = rates.filterValues { it > 0L }
                val markupBp = parsePercentBp(markupText)
                val taxBp = parsePercentBp(taxText)
                if (tr.isEmpty() || markupBp == null || taxBp == null || taxBp > 3000L) {
                    err = S("rates.err")
                    return@PaperButton
                }
                val updated = b.copy(
                    taxLabel = taxLabel.trim().ifEmpty { "Tax" },
                    taxBp = taxBp,
                    markupBp = markupBp.coerceIn(0L, 10_000L),
                    tradeRates = tr,
                    currency = currency,
                )
                if (!core.saveBusiness(updated)) {
                    err = S("rates.saveFailed")
                    return@PaperButton
                }
                rateSpan?.end("success")
                onBack()
            },
            fullWidth = true,
            tag = "rates-save",
        )
    }
}

// 3.16 Contract clause (web: more.tsx Clause)
@Composable
fun ContractClauseScreen(
    core: Core,
    onBack: () -> Unit,
) {
    val workspace by core.workspace.collectAsState()
    val clause = workspace.clause
    var text by remember { mutableStateOf(clause?.text ?: "") }
    var busy by remember { mutableStateOf<String?>(null) }
    var msg by remember { mutableStateOf<String?>(null) }
    var askClear by remember { mutableStateOf(false) }

    ScreenScaffold(
        title = S("clause.title"),
        onBack = onBack,
        syncWords = core.syncWords(),
        online = core.online,
        waitingCount = core.waitingCount,
    ) {
        Hint(S("clause.hint"))

        SFField(
            label = S("clause.title"),
            value = text,
            onValueChange = { text = it.take(6000) },
            limit = 6000,
            singleLine = false,
            tag = "clauseText",
        )

        PaperButton(
            text = when (busy) { "cloud" -> S("clause.readingCloud"); "device" -> S("clause.readingDevice"); else -> S("clause.read") },
            onClick = {
                if (text.trim().isNotEmpty()) {
                    msg = null
                    busy = if (core.cloudBlock() == "none") "cloud" else "device"
                    core.env.scope.launch {
                        core.readClause(text.trim())
                        busy = null
                        msg = when (core.clauseOutcome) {
                            "failed" -> S("clause.error")
                            "queued" -> S("clause.queued")
                            "quota" -> S("cloud.quota")
                            else -> null
                        }
                    }
                }
            },
            enabled = busy == null && text.trim().isNotEmpty(),
            fullWidth = true,
            tag = "clause-read",
        )
        (msg ?: if (clause?.status == "waiting") S("clause.queued") else null)?.let { Text(it, style = Type.bodyStrong) }
        if (!clause?.text.isNullOrEmpty()) {
            PaperButton(text = S("clause.clear"), onClick = { askClear = true }, kind = PaperButtonKind.Text, tag = "clause-clear")
        }

        if (clause != null && (clause.cards.isNotEmpty() || (clause.dropped ?: 0) > 0 || (clause.removed ?: 0) > 0)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Tokens.gap), verticalAlignment = Alignment.CenterVertically) {
                Text(S("clause.heading"), style = Type.heading, modifier = Modifier.weight(1f))
                clause.source?.let { SourceChip(source = it) }
            }
            val dropped = clause.dropped ?: 0
            if (dropped > 0) Hint(if (dropped == 1) S("clause.droppedOne") else S("clause.dropped", "n" to dropped))
            if ((clause.removed ?: 0) > 0) Hint(S("clause.removed"))
            clause.cards.forEachIndexed { i, card ->
                PaperCard(wash = true) {
                    Text(S("clause.kind.${card.kind}", "days" to (card.days ?: 0)), style = Type.bodyStrong)
                    if (card.quote.isNotEmpty()) Text("\"${card.quote}\"", style = Type.small)
                    PaperButton(
                        text = S("common.remove"),
                        onClick = {
                            core.saveClause(clause.copy(cards = clause.cards.filterIndexed { j, _ -> j != i }, removed = (clause.removed ?: 0) + 1, draftRevision = clause.draftRevision + 1))
                        },
                        kind = PaperButtonKind.Danger,
                        tag = "clause-remove-$i",
                    )
                }
            }
            if (clause.cards.isNotEmpty()) {
                SFCheckbox(
                    checked = clause.reviewedRevision == clause.draftRevision,
                    onCheckedChange = { yes -> core.saveClause(clause.copy(reviewedRevision = if (yes) clause.draftRevision else -1)) },
                    label = S("clause.match"),
                    tag = "check:clause-match",
                )
            }
        }

        if (askClear) {
            ConfirmDialog(
                text = S("clause.clearConfirm"), yes = S("common.remove"), no = S("common.keep"), danger = true,
                onYes = {
                    askClear = false
                    text = ""
                    msg = null
                    core.saveClause(com.midknightltd.signedfirst.data.ClauseRecord(text = "", cards = emptyList(), status = "none"))
                },
                onNo = { askClear = false },
            )
        }
    }
}
