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

private val BOOK_TRADES = listOf("electrical", "plumbing", "carpentry", "hvac", "drywall", "painting", "general")

// 3.13 Price book
@Composable
fun PriceBookScreen(
    core: Core,
    onNavigate: (ScreenDest) -> Unit,
    onTab: (Tab) -> Unit,
) {
    val workspace by core.workspace.collectAsState()
    var search by remember { mutableStateOf("") }

    val items = workspace.book.values.toList()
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
        SFField(
            label = S("book.search"),
            value = search,
            onValueChange = { search = it },
            tag = "bookSearch",
        )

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
        } else {
            if (tasks.isNotEmpty()) {
                SectionTitle(S("book.usualJobs"))
                tasks.forEach { item ->
                    PaperCard(onClick = { onNavigate(ScreenDest.PriceItemEdit(item.id)) }) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(item.name, style = Type.bodyStrong, modifier = Modifier.weight(1f))
                            if (!item.confirmed) {
                                Chip(text = S("book.needsConfirm"), style = ChipStyle.Copy)
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            val mins = item.minutesPerUnit?.let { "${it}m" } ?: ""
                            Text("${item.trade ?: "general"} • $mins", style = Type.small)
                            if (item.unitPriceCents > 0L) {
                                Text(Fmt.money(item.unitPriceCents, item.currency), style = Type.label)
                            }
                        }
                    }
                }
            }

            if (materials.isNotEmpty()) {
                SectionTitle(S("book.materials"))
                materials.forEach { item ->
                    PaperCard(onClick = { onNavigate(ScreenDest.PriceItemEdit(item.id)) }) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(item.name, style = Type.bodyStrong, modifier = Modifier.weight(1f))
                            if (item.clientCanSupply == true) {
                                Chip(text = S("book.clientCanSupply"), style = ChipStyle.Pencil)
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(item.unit, style = Type.small)
                            Text(Fmt.money(item.unitPriceCents, item.currency), style = Type.label)
                        }
                    }
                }
            }
        }
    }
}

// 3.14 Price book item edit
@Composable
fun PriceItemEditScreen(
    core: Core,
    itemId: String?,
    onDone: () -> Unit,
    onBack: () -> Unit,
) {
    val workspace by core.workspace.collectAsState()
    val existing = itemId?.let { workspace.book[it] }

    var kind by remember { mutableStateOf(existing?.kind ?: "task") }
    var name by remember { mutableStateOf(existing?.name ?: "") }
    var aliasesText by remember { mutableStateOf(existing?.aliases?.joinToString(", ") ?: "") }
    var trade by remember { mutableStateOf(existing?.trade ?: "carpentry") }
    var unit by remember { mutableStateOf(existing?.unit ?: "each") }
    var minutesText by remember { mutableStateOf(existing?.minutesPerUnit?.toString() ?: "60") }
    var priceText by remember { mutableStateOf(existing?.unitPriceCents?.let { Fmt.centsText(it) } ?: "") }
    var clientCanSupply by remember { mutableStateOf(existing?.clientCanSupply ?: false) }
    var confirmed by remember { mutableStateOf(existing?.confirmed ?: true) }
    var error by remember { mutableStateOf<String?>(null) }

    ScreenScaffold(
        title = if (existing == null) S("item.newTitle") else S("item.editTitle"),
        onBack = onBack,
        syncWords = core.syncWords(),
        online = core.online,
        waitingCount = core.waitingCount,
    ) {
        // Kind selector
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf("task" to S("item.kindTask"), "material" to S("item.kindMaterial")).forEach { (k, label) ->
                val selected = k == kind
                Box(
                    Modifier
                        .weight(1f)
                        .heightIn(min = Tokens.touch)
                        .background(if (selected) Tokens.copyWash else Tokens.sheet, RoundedCornerShape(Tokens.corner))
                        .border(Tokens.outline, if (selected) Tokens.copy else Tokens.rule, RoundedCornerShape(Tokens.corner))
                        .clickable(role = Role.RadioButton) { kind = k }
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(label, style = Type.label.copy(fontSize = 13.sp))
                }
            }
        }

        SFField(
            label = S("item.name"),
            value = name,
            onValueChange = { name = it },
            limit = 80,
            tag = "itemName",
        )
        SFField(
            label = S("item.aliases"),
            value = aliasesText,
            onValueChange = { aliasesText = it },
            placeholder = "e.g. dimmer, light switch",
            tag = "itemAliases",
        )

        if (kind == "task") {
            SectionTitle(S("item.trade"))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                BOOK_TRADES.take(4).forEach { t ->
                    val selected = t == trade
                    Box(
                        Modifier
                            .weight(1f)
                            .heightIn(min = Tokens.touch)
                            .background(if (selected) Tokens.copyWash else Tokens.sheet, RoundedCornerShape(Tokens.corner))
                            .border(Tokens.outline, if (selected) Tokens.copy else Tokens.rule, RoundedCornerShape(Tokens.corner))
                            .clickable(role = Role.RadioButton) { trade = t }
                            .padding(horizontal = 4.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(t.replaceFirstChar { it.uppercase() }, style = Type.label.copy(fontSize = 11.sp))
                    }
                }
            }

            SFField(
                label = S("item.minutes"),
                value = minutesText,
                onValueChange = { minutesText = it },
                placeholder = "60",
                limit = 4,
                tag = "itemMinutes",
            )
        } else {
            SFField(
                label = S("item.unit"),
                value = unit,
                onValueChange = { unit = it },
                limit = 12,
                tag = "itemUnit",
            )
            Row(
                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(S("item.clientCanSupply"), style = Type.body)
                Switch(
                    checked = clientCanSupply,
                    onCheckedChange = { clientCanSupply = it },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Tokens.pencil,
                        checkedTrackColor = Tokens.pencilWash,
                    ),
                )
            }
        }

        SFField(
            label = S("item.price"),
            value = priceText,
            onValueChange = { priceText = it },
            placeholder = "0.00",
            limit = 10,
            tag = "itemPrice",
        )

        Row(
            Modifier.fillMaxWidth().padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(S("item.confirmed"), style = Type.body)
            Checkbox(
                checked = confirmed,
                onCheckedChange = { confirmed = it },
                colors = CheckboxDefaults.colors(
                    checkedColor = Tokens.pencil,
                    checkmarkColor = Tokens.paper,
                ),
            )
        }

        if (error != null) {
            ErrorLine(error!!)
        }

        PaperButton(
            text = S("common.save"),
            onClick = {
                if (name.trim().isEmpty()) {
                    error = S("item.err.name")
                    return@PaperButton
                }
                val cur = existing?.currency ?: core.business?.currency ?: "CAD"
                val cents = Fmt.parseCents(priceText) ?: 0L
                val aliases = aliasesText.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                val rec = PriceBookRecord(
                    id = existing?.id ?: "",
                    kind = kind,
                    currency = cur,
                    name = name.trim(),
                    aliases = aliases,
                    trade = if (kind == "task") trade else null,
                    unit = if (kind == "material") unit.trim().ifEmpty { "each" } else "each",
                    minutesPerUnit = if (kind == "task") minutesText.toLongOrNull() else null,
                    unitPriceCents = cents,
                    clientCanSupply = if (kind == "material") clientCanSupply else null,
                    confirmed = confirmed,
                )
                core.savePriceItem(rec)
                onDone()
            },
            fullWidth = true,
            tag = "item-save",
        )

        if (existing != null) {
            PaperButton(
                text = S("common.delete"),
                onClick = {
                    core.deletePriceItem(existing.id)
                    onBack()
                },
                kind = PaperButtonKind.Danger,
                fullWidth = true,
                tag = "item-delete",
            )
        }
    }
}

// 3.15 Rate card
@Composable
fun RateCardScreen(
    core: Core,
    onBack: () -> Unit,
) {
    val workspace by core.workspace.collectAsState()
    val b = workspace.business

    val rates = remember(b) {
        mutableStateMapOf<String, Long>().apply {
            b?.tradeRates?.forEach { (k, v) -> put(k, v) }
        }
    }
    var markupText by remember(b) { mutableStateOf(if ((b?.markupBp ?: 0L) > 0L) (b!!.markupBp / 100L).toString() else "15") }
    var taxLabel by remember(b) { mutableStateOf(b?.taxLabel ?: "Tax") }
    var taxText by remember(b) { mutableStateOf(if ((b?.taxBp ?: 0L) > 0L) (b!!.taxBp / 100L).toString() else "13") }

    ScreenScaffold(
        title = S("rates.title"),
        onBack = onBack,
        syncWords = core.syncWords(),
        online = core.online,
        waitingCount = core.waitingCount,
    ) {
        if (b == null) {
            ErrorLine(S("job.error"))
            return@ScreenScaffold
        }

        SectionTitle(S("rates.trades"))
        BOOK_TRADES.forEach { tradeId ->
            SFMoneyField(
                label = tradeId.replaceFirstChar { it.uppercase() },
                cents = rates[tradeId],
                onCentsChange = { c -> if (c != null) rates[tradeId] = c else rates.remove(tradeId) },
                currency = b.currency,
                tag = "rate:$tradeId",
            )
        }

        SFField(
            label = S("rates.markup"),
            value = markupText,
            onValueChange = { markupText = it },
            limit = 6,
            tag = "markup",
        )

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Tokens.gap),
        ) {
            SFField(
                label = S("rates.taxName"),
                value = taxLabel,
                onValueChange = { taxLabel = it },
                limit = 12,
                modifier = Modifier.weight(1f),
                tag = "taxName",
            )
            SFField(
                label = S("rates.taxRate"),
                value = taxText,
                onValueChange = { taxText = it },
                limit = 6,
                modifier = Modifier.weight(1f),
                tag = "taxRate",
            )
        }

        PaperButton(
            text = S("common.save"),
            onClick = {
                val markupBp = (markupText.toLongOrNull() ?: 0L) * 100L
                val taxBp = (taxText.toLongOrNull() ?: 0L) * 100L
                val updated = b.copy(
                    taxLabel = taxLabel.trim().ifEmpty { "Tax" },
                    taxBp = taxBp.coerceIn(0L, 10_000L),
                    markupBp = markupBp.coerceIn(0L, 10_000L),
                    tradeRates = rates.toMap(),
                )
                core.saveBusiness(updated)
                onBack()
            },
            fullWidth = true,
            tag = "rates-save",
        )
    }
}

// 3.16 Contract clause
@Composable
fun ContractClauseScreen(
    core: Core,
    onBack: () -> Unit,
) {
    val workspace by core.workspace.collectAsState()
    val clause = workspace.clause
    var text by remember(clause) { mutableStateOf(clause?.text ?: "") }
    var busy by remember { mutableStateOf(false) }

    ScreenScaffold(
        title = S("clause.title"),
        onBack = onBack,
        syncWords = core.syncWords(),
        online = core.online,
        waitingCount = core.waitingCount,
    ) {
        Hint(S("clause.hint"))

        SFField(
            label = S("clause.placeholder"),
            value = text,
            onValueChange = { text = it },
            limit = 1200,
            singleLine = false,
            tag = "clauseText",
        )

        PaperButton(
            text = S("clause.read"),
            onClick = {
                if (text.trim().isNotEmpty()) {
                    busy = true
                    core.env.scope.launch {
                        core.readClause(text.trim())
                        busy = false
                    }
                }
            },
            enabled = !busy && text.trim().isNotEmpty(),
            fullWidth = true,
            tag = "clause-read",
        )

        if (clause != null && clause.cards.isNotEmpty()) {
            SectionTitle(S("clause.cardsTitle"))
            clause.cards.forEach { card ->
                PaperCard(wash = true) {
                    Text(card.kind, style = Type.bodyStrong)
                    if (card.quote.isNotEmpty()) {
                        Text("\"${card.quote}\"", style = Type.small)
                    }
                    if (card.days != null) {
                        Text("${card.days} days", style = Type.label)
                    }
                }
            }
        }
    }
}
