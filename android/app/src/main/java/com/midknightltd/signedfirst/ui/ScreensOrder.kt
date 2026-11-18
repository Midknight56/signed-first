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
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.midknightltd.signedfirst.data.Core
import com.midknightltd.signedfirst.data.begin
import com.midknightltd.signedfirst.data.DraftRun
import com.midknightltd.signedfirst.data.Ids
import com.midknightltd.signedfirst.data.OrderRecord
import com.midknightltd.signedfirst.data.SignFix
import com.midknightltd.signedfirst.data.signFix
import com.midknightltd.signedfirst.data.approveDetails
import com.midknightltd.signedfirst.data.beginSigning
import com.midknightltd.signedfirst.data.decline
import com.midknightltd.signedfirst.data.deleteDraft
import com.midknightltd.signedfirst.data.draftExtra
import com.midknightltd.signedfirst.data.queueDraft
import com.midknightltd.signedfirst.data.runSecondReader
import com.midknightltd.signedfirst.data.saveOrder
import com.midknightltd.signedfirst.data.confirmPrice
import com.midknightltd.signedfirst.data.recalc
import com.midknightltd.signedfirst.data.setAskedOn
import com.midknightltd.signedfirst.data.setIntro
import com.midknightltd.signedfirst.data.draftNoteIntro
import com.midknightltd.signedfirst.data.signBlocker
import com.midknightltd.signedfirst.data.waitingCount
import com.midknightltd.signedfirst.data.title
import com.midknightltd.signedfirst.logic.Line
import com.midknightltd.signedfirst.logic.Material
import com.midknightltd.signedfirst.logic.MAX_LINE_MINUTES

// 3.8 Price card
@Composable
fun PriceCardScreen(
    core: Core,
    orderId: String,
    onNavigate: (ScreenDest) -> Unit,
    onBack: () -> Unit,
) {
    val workspace by core.workspace.collectAsState()
    val order = workspace.orders[orderId]
    val job = order?.let { workspace.jobs[it.jobId] }
    val draftRuns by core.draftRuns.collectAsState()
    val draftRun = draftRuns[orderId]
    var activeLeftGroup by remember { mutableStateOf<LeftOutGroup?>(null) }
    val readerQuota by core.readerQuotaSpent.collectAsState()
    // Spec 3.8 sheets: each one asks before it changes anything.
    var askDecline by remember { mutableStateOf<com.midknightltd.signedfirst.data.Span?>(null) }
    var askDelete by remember { mutableStateOf(false) }
    var askPrice by remember { mutableStateOf<com.midknightltd.signedfirst.data.PriceBookRecord?>(null) }
    var askDropped by remember { mutableStateOf(false) }
    var askDetails by remember { mutableStateOf<com.midknightltd.signedfirst.data.Span?>(null) }
    var askMissed by remember { mutableStateOf<com.midknightltd.signedfirst.data.MissedRecord?>(null) }
    var showClause by remember { mutableStateOf(false) }
    var editIntro by remember { mutableStateOf<String?>(null) }
    var introErr by remember { mutableStateOf(false) }

    ScreenScaffold(
        title = order?.let { core.title(it) } ?: S("feature.draft"),
        onBack = onBack,
        syncWords = core.syncWords(),
        online = core.online,
        waitingCount = core.waitingCount,
    ) {
        if (order == null || job == null) {
            ErrorLine(S("job.error"))
            return@ScreenScaffold
        }

        // Job header
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(job.name, style = Type.heading, modifier = Modifier.weight(1f))
            Chip(text = S("job.status.draft"), style = ChipStyle.Copy)
        }

        if (draftRun != null) {
            when (val phase = draftRun.phase) {
                is DraftRun.Phase.Running -> {
                    PaperCard(wash = true) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Tokens.pad)) {
                            Text(if (phase.onDevice) S("card.draftingDevice") else S("card.draftingCloud"), style = Type.bodyStrong, modifier = Modifier.weight(1f))
                            Seconds(core, draftRun.startedAt)
                        }
                        if (phase.retrying) Text(S("card.tryingAgain"), style = Type.small)
                        if (phase.steppedDown) Text(S("card.tryingAnother"), style = Type.small)
                    }
                }
                DraftRun.Phase.Failed -> {
                    PaperCard(wash = true) {
                        ErrorLine(S("card.failed"))
                        PaperButton(
                            text = S("common.tryAgain"),
                            onClick = { core.draftExtra(order.id) },
                            tag = "card-tryAgain",
                        )
                    }
                }
                DraftRun.Phase.Quota -> {
                    PaperCard(wash = true) {
                        ErrorLine(S("cloud.quota"))
                        PaperButton(text = S("ask.draftCloudBack"), onClick = { core.queueDraft(order.id) }, kind = PaperButtonKind.Secondary, tag = "card-draftLater")
                    }
                }
                DraftRun.Phase.NoSignalNoModel -> {
                    PaperCard(wash = true) {
                        ErrorLine(S("ask.noSignalNoModel"))
                        PaperButton(text = S("ask.draftLater"), onClick = { core.queueDraft(order.id) }, kind = PaperButtonKind.Secondary, tag = "card-draftLater")
                    }
                }
                DraftRun.Phase.Waiting -> {
                    PaperCard(wash = true) {
                        Text(S("card.waitingSignal"), style = Type.bodyStrong)
                    }
                }
                is DraftRun.Phase.NothingFound -> {
                    PaperCard(wash = true) {
                        Text(S("card.nothingFound"), style = Type.body)
                        if (phase.canAskCloud) {
                            PaperButton(
                                text = S("card.askCloud"),
                                onClick = { core.draftExtra(order.id, forceCloud = true) },
                                kind = PaperButtonKind.Secondary,
                                tag = "card-askCloud",
                            )
                        }
                    }
                }
                DraftRun.Phase.NeedsPreview -> {}
            }
        }

        // Lines
        if (order.lines.isEmpty() && draftRun == null) {
            PaperCard {
                Text(S("card.empty"), style = Type.body)
            }
        } else if (order.lines.isNotEmpty()) {
            order.lines.forEach { line ->
                val cur = order.rates.currency
                PaperCard(onClick = {
                    // A "Check price" line asks about its first unconfirmed price book item; else Line edit.
                    val unconfirmed = if ("confirm" in line.needs) {
                        (listOfNotNull(line.taskItemId) + line.materials.mapNotNull { it.itemId })
                            .mapNotNull { workspace.book[it] }.firstOrNull { !it.confirmed }
                    } else null
                    if (unconfirmed != null) askPrice = unconfirmed
                    else onNavigate(ScreenDest.LineEdit(orderId = order.id, lineId = line.id))
                }) {
                    // Spec 3.8 item 2, as web draws it: the work and its sub rows on the left, the line total or one
                    // needs chip on the right.
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(Tokens.gap),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Tokens.tight)) {
                            Text(line.work, style = Type.bodyStrong)
                            Text(lineSubText(line), style = Type.small)
                            line.materials.forEach { m -> Text(materialText(m, cur), style = Type.small) }
                            if (line.bundledUnitCents > 0L) {
                                Text(S("card.bundled", "money" to Fmt.money(line.calc?.materialsCents ?: 0L, cur)), style = Type.small)
                            }
                        }
                        val need = line.needs.firstOrNull()
                        if (need != null) {
                            Chip(text = needWords(need), style = ChipStyle.Stamp)
                        } else {
                            val cents = line.calc?.lineCents ?: 0L
                            Text(if (line.credit) Fmt.delta(-kotlin.math.abs(cents), cur) else Fmt.money(cents, cur), style = Type.label)
                        }
                    }
                }
            }
        }

        PaperButton(
            text = S("card.addLine"),
            onClick = { onNavigate(ScreenDest.LineEdit(orderId = order.id, lineId = null)) },
            kind = PaperButtonKind.Secondary,
            fullWidth = true,
            tag = "card-addLine",
        )

        val dropped = order.droppedLines.orEmpty()
        if (dropped.isNotEmpty()) {
            Chip(
                text = if (dropped.size == 1) S("card.dropped", "n" to 1) else S("card.droppedMany", "n" to dropped.size),
                style = ChipStyle.Stamp,
                onClick = { askDropped = true },
                tag = "card-dropped",
            )
        }

        val left = order.leftOut.orEmpty()
        val leftGroups = mutableListOf<LeftOutGroup>()
        val timeWorks = left.filter { it.why == "time" }.map { it.work }
        val suppliesWorks = left.filter { it.why == "supplies" }.map { it.work }
        if (timeWorks.isNotEmpty()) {
            leftGroups.add(LeftOutGroup(S("card.droppedTime", "n" to timeWorks.size), timeWorks))
        }
        if (suppliesWorks.isNotEmpty()) {
            leftGroups.add(LeftOutGroup(S("card.droppedSupplies", "n" to suppliesWorks.size), suppliesWorks))
        }
        for (x in left) {
            if (x.why == "repeat") {
                leftGroups.add(LeftOutGroup(S("card.droppedRepeat", "line" to (x.line ?: 1)), listOf(x.work)))
            }
        }
        leftGroups.forEach { g ->
            PaperButton(
                text = g.title,
                onClick = { activeLeftGroup = g },
                kind = PaperButtonKind.Secondary,
                fullWidth = true,
            )
        }

        // Totals
        if (order.lines.isNotEmpty()) {
            PaperCard {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(S("card.labour"), style = Type.small)
                    Text(Fmt.money(order.totals.labourCents, order.rates.currency), style = Type.small)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(S("card.materials"), style = Type.small)
                    Text(Fmt.money(order.totals.materialsCents, order.rates.currency), style = Type.small)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(S("card.markup", "pct" to com.midknightltd.signedfirst.logic.fmtPercent(order.rates.markupBp)), style = Type.small)
                    Text(Fmt.money(order.totals.markupCents, order.rates.currency), style = Type.small)
                }
                Perforation()
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(S("card.subtotal"), style = Type.body)
                    Text(Fmt.money(order.totals.subtotalCents, order.rates.currency), style = Type.body)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(S("card.taxLine", "label" to order.rates.taxLabel, "pct" to com.midknightltd.signedfirst.logic.fmtPercent(order.rates.taxBp)), style = Type.small)
                    Text(Fmt.money(order.totals.taxCents, order.rates.currency), style = Type.small)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(S("card.total"), style = Type.heading)
                    Text(if (order.totals.complete) Fmt.delta(order.totals.totalCents, order.rates.currency) else S("card.totalNotReady"), style = Type.heading)
                }
            }

            // Days added stepper
            SFCounter(
                label = S("card.days"),
                value = order.daysAdded,
                onValueChange = { d -> core.saveOrder(order.copy(daysAdded = d)) },
                min = 0L,
                max = 60L,
            )

            // Client Note preview
            if (order.note != null) {
                PaperCard(wash = true) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(S("card.forClient"), style = Type.label)
                        SourceChip(source = order.note.introSource)
                    }
                    val intro = editIntro
                    if (intro == null) {
                        Text(order.note.text, style = Type.body)
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            PaperButton(
                                text = S("job.writeAgain"),
                                onClick = { core.draftNoteIntro(order.id) },
                                enabled = core.gate.isReady && order.lines.isNotEmpty(),
                                kind = PaperButtonKind.Secondary,
                                tag = "card-writeAgain",
                            )
                            PaperButton(
                                text = S("common.change"),
                                onClick = { editIntro = order.note.intro; introErr = false },
                                kind = PaperButtonKind.Secondary,
                                tag = "card-editIntro",
                                spoken = "${S("common.change")} ${S("card.forClient")}",
                            )
                        }
                    } else {
                        SFField(
                            label = S("card.forClient"),
                            value = intro,
                            onValueChange = { editIntro = it.take(240); introErr = false },
                            limit = 240,
                            error = if (introErr) S("card.introFail") else null,
                            singleLine = false,
                            tag = "intro",
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            PaperButton(text = S("common.cancel"), onClick = { editIntro = null }, kind = PaperButtonKind.Secondary, tag = "intro-cancel")
                            PaperButton(text = S("common.save"), onClick = {
                                if (!com.midknightltd.signedfirst.logic.introOk(intro)) introErr = true
                                else { core.setIntro(order.id, intro.trim()); editIntro = null }
                            }, tag = "intro-save")
                        }
                    }
                }
            }

            // Checks strip (spec 3.8 item 8): details, second reader, contract.
            ChecksStrip(
                core = core,
                order = order,
                readerQuota = readerQuota,
                onDetails = { askDetails = core.telemetry.begin("details_check") },
                onMissed = { askMissed = it },
                onClause = { showClause = true },
            )
        }

        // Blocker / Approval / Signing action
        val blocker = core.signBlocker(order)
        if (blocker != null) {
            // Get it signed stays on screen, greyed. The reason names the place, and a tap on the button or on the
            // reason opens that place (a line, a new line). Details are approved on the button above.
            val fix = core.signFix(order)
            val go: (() -> Unit)? = when (fix) {
                SignFix.AddLine -> ({ onNavigate(ScreenDest.LineEdit(orderId = order.id, lineId = null)) })
                is SignFix.OnLine -> ({ onNavigate(ScreenDest.LineEdit(orderId = order.id, lineId = fix.id)) })
                SignFix.Details -> ({ askDetails = core.telemetry.begin("details_check") })
                null -> null
            }
            PaperButton(
                text = S("card.getSigned"),
                onClick = { go?.invoke() },
                enabled = false,
                tapWhenGreyed = go != null,
                fullWidth = true,
                tag = "card-handToClient",
            )
            val reason = S(blocker, "n" to 1)
            if (go != null) {
                Box(Modifier.fillMaxWidth().heightIn(min = Tokens.touch).testTag("sign-fix").clickable(onClick = go), contentAlignment = Alignment.CenterStart) {
                    ErrorLine(reason, Modifier.padding(horizontal = Tokens.pad))
                }
            } else {
                ErrorLine(reason, Modifier.testTag("sign-reason"))
            }
        } else {
            PaperButton(
                text = S("card.getSigned"),
                onClick = {
                    val session = core.beginSigning(order)
                    if (session != null) {
                        onNavigate(ScreenDest.Sign(session))
                    }
                },
                fullWidth = true,
                tag = "card-handToClient",
            )
        }

        // Actions: Decline or delete
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Tokens.gap),
        ) {
            PaperButton(
                text = S("card.clientNo"),
                onClick = { askDecline = core.telemetry.begin("decline") },
                kind = PaperButtonKind.Secondary,
                modifier = Modifier.weight(1f),
                tag = "card-decline",
            )
            PaperButton(
                text = S("card.deleteDraft"),
                onClick = { askDelete = true },
                kind = PaperButtonKind.Danger,
                modifier = Modifier.weight(1f),
                tag = "card-deleteDraft",
            )
        }
        PaperButton(
            text = S("card.startAgain"),
            onClick = { onNavigate(ScreenDest.Ask(jobId = order.jobId, prefill = order.ask)) },
            kind = PaperButtonKind.Text,
            tag = "card-startAgain",
        )

        askDecline?.let { span ->
            ConfirmDialog(
                text = S("card.declineConfirm"), yes = S("card.declineYes"), no = S("card.goBack"),
                onYes = { askDecline = null; core.decline(order); span.end("success"); onNavigate(ScreenDest.SignedExtra(order.id)) },
                onNo = { askDecline = null; span.end("cancelled") },
            )
        }
        if (askDelete) {
            ConfirmDialog(
                text = S("card.deleteConfirm"), yes = S("common.delete"), no = S("common.keep"), danger = true,
                onYes = { askDelete = false; core.deleteDraft(order); onBack() },
                onNo = { askDelete = false },
            )
        }
        askPrice?.let { item ->
            ConfirmDialog(
                text = S("card.confirmPrice", "money" to Fmt.money(item.unitPriceCents, item.currency)), detail = item.name,
                yes = S("common.yes"), no = S("card.changeIt"),
                onYes = { askPrice = null; core.confirmPrice(item.id) },
                onNo = { askPrice = null; onNavigate(ScreenDest.PriceItemEdit(itemId = item.id)) },
                onDismiss = { askPrice = null },
            )
        }
        askDetails?.let { span ->
            DetailsSheet(
                order = order,
                onRight = { askDetails = null; core.approveDetails(order); span.end("success") },
                onBack = { askDetails = null; span.end("cancelled") },
            )
        }
        askMissed?.let { m ->
            ConfirmDialog(
                text = S("reader.missed", "item" to m.item), detail = "\"${m.quote}\"",
                yes = if (order.status == "draft") S("reader.addIt") else S("reader.startNew"), no = S("reader.notNeeded"),
                onYes = {
                    askMissed = null
                    if (order.status == "draft") core.draftExtra(order.id, quote = m.quote)
                    else onNavigate(ScreenDest.Ask(jobId = order.jobId, prefill = m.quote))
                },
                onNo = {
                    askMissed = null
                    order.secondReader?.let { sr -> core.saveOrder(order.copy(secondReader = sr.copy(status = "seen")), bumpRevision = false) }
                },
                onDismiss = { askMissed = null },
            )
        }
        if (showClause) ClauseSheet(core = core, order = order, onClose = { showClause = false })
        if (askDropped) {
            ConfirmDialog(
                text = if (dropped.size == 1) S("card.dropped", "n" to 1) else S("card.droppedMany", "n" to dropped.size),
                detail = dropped.joinToString("\n") { "\"$it\"" },
                yes = S("card.addAnyway"), no = S("card.leaveOut"),
                onYes = {
                    askDropped = false
                    // Each dropped line becomes a hand line on the first trade with a rate (web: draft.tsx droppedSheet).
                    val trade = order.rates.tradeRates.filterValues { it > 0L }.keys.firstOrNull()
                    val added = if (trade == null) emptyList() else dropped.mapIndexed { i, work ->
                        Line(id = "h${System.currentTimeMillis()}_$i", work = work.take(120), trade = trade, qtyMilli = 1000L, unit = "each")
                    }
                    core.saveOrder(core.recalc(order.copy(lines = order.lines + added, droppedLines = emptyList())))
                },
                onNo = { askDropped = false; core.saveOrder(order.copy(droppedLines = emptyList()), bumpRevision = false) },
                onDismiss = { askDropped = false },
            )
        }

        if (activeLeftGroup != null) {
            val g = activeLeftGroup!!
            AlertDialog(
                onDismissRequest = { activeLeftGroup = null },
                title = { Text(g.title, style = Type.title) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(Tokens.gap)) {
                        g.works.forEach { w ->
                            PaperCard { Text("\"$w\"", style = Type.body) }
                        }
                    }
                },
                confirmButton = {
                    PaperButton(
                        text = S("common.ok"),
                        onClick = { activeLeftGroup = null },
                        tag = "left-out-ok",
                    )
                },
                containerColor = Tokens.paper,
                shape = RoundedCornerShape(Tokens.corner),
            )
        }
    }
}

data class LeftOutGroup(val title: String, val works: List<String>)

// 3.9 Line edit
@Composable
fun LineEditScreen(
    core: Core,
    orderId: String,
    lineId: String?,
    onDone: () -> Unit,
    onBack: () -> Unit,
) {
    val lineSpan = rememberSpan(core, "line_edit")
    val workspace by core.workspace.collectAsState()
    val order = workspace.orders[orderId]
    val existing = lineId?.let { lid -> order?.lines?.firstOrNull { it.id == lid } }

    var work by remember { mutableStateOf(existing?.work ?: "") }
    var trade by remember { mutableStateOf(existing?.trade ?: "carpentry") }
    var qtyText by remember { mutableStateOf(existing?.let { "${it.qtyMilli / 1000L}" } ?: "1") }
    var unit by remember { mutableStateOf(existing?.unit ?: "each") }
    var hoursText by remember { mutableStateOf(existing?.minutes?.let { "${it / 60L}" } ?: "") }
    var bundledPriceText by remember { mutableStateOf(existing?.bundledUnitCents?.let { Fmt.centsText(it) } ?: "") }
    var credit by remember { mutableStateOf(existing?.credit ?: false) }
    var error by remember { mutableStateOf<String?>(null) }

    ScreenScaffold(
        title = if (existing == null) S("line.title") else S("line.title"),
        onBack = onBack,
        syncWords = core.syncWords(),
        online = core.online,
        waitingCount = core.waitingCount,
    ) {
        if (order == null) {
            ErrorLine(S("job.error"))
            return@ScreenScaffold
        }

        SFField(
            label = S("line.work"),
            value = work,
            onValueChange = { work = it },
            limit = 120,
            tag = "work",
        )

        SectionTitle(S("line.trade"))
        TradePicker(trade, { trade = it })

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Tokens.gap),
        ) {
            SFField(
                label = S("line.qty"),
                value = qtyText,
                onValueChange = { qtyText = it },
                placeholder = "1",
                limit = 6,
                modifier = Modifier.weight(1f),
                tag = "quantity",
            )
            SFField(
                label = S("line.unit"),
                value = unit,
                onValueChange = { unit = it },
                limit = 12,
                modifier = Modifier.weight(1f),
                tag = "unit",
            )
        }

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Tokens.gap),
        ) {
            SFField(
                label = S("line.hours"),
                value = hoursText,
                onValueChange = { hoursText = it },
                placeholder = "0",
                limit = 4,
                modifier = Modifier.weight(1f),
                tag = "hours",
            )
            SFField(
                label = S("line.priceOne"),
                value = bundledPriceText,
                onValueChange = { bundledPriceText = it },
                placeholder = "0.00",
                limit = 10,
                modifier = Modifier.weight(1f),
                tag = "price",
            )
        }

        SwitchRow(
            label = S("card.details.addTake"),
            checked = credit,
            onCheckedChange = { credit = it },
            tag = "credit",
        )

        if (error != null) {
            ErrorLine(error!!)
        }

        PaperButton(
            text = S("common.save"),
            onClick = {
                if (work.trim().isEmpty()) {
                    error = S("line.err.work")
                    return@PaperButton
                }
                val qty = (qtyText.toLongOrNull() ?: 1L) * 1000L
                val hours = hoursText.toLongOrNull()
                val minutes = hours?.let { (it * 60L).coerceIn(0L, MAX_LINE_MINUTES) }
                val bundledCents = Fmt.parseCents(bundledPriceText) ?: 0L

                val nextLine = Line(
                    id = existing?.id ?: Ids.make(),
                    work = work.trim(),
                    source = work.trim(),
                    trade = trade,
                    qtyMilli = qty.coerceIn(1000L, 9_999_000L),
                    unit = unit.trim().ifEmpty { "each" },
                    minutes = minutes,
                    minutesFrom = if (minutes != null) "typed" else null,
                    bundledUnitCents = bundledCents,
                    credit = credit,
                )

                val updatedLines = if (existing == null) {
                    order.lines + nextLine
                } else {
                    order.lines.map { if (it.id == nextLine.id) nextLine else it }
                }

                core.saveOrder(order.copy(lines = updatedLines))
                lineSpan?.end("success")
                onDone()
            },
            fullWidth = true,
            tag = "line-save",
        )

        if (existing != null) {
            PaperButton(
                text = S("line.delete"),
                onClick = {
                    val updatedLines = order.lines.filter { it.id != existing.id }
                    core.saveOrder(order.copy(lines = updatedLines))
                    onDone()
                },
                kind = PaperButtonKind.Danger,
                fullWidth = true,
                tag = "line-delete",
            )
        }
    }
}

/** Spec 3.8: a line's sub row, "2 x 1 h 30 min, Electrical" (web: card.lineSub). */
fun lineSubText(line: Line): String =
    S("card.lineSub", "qty" to com.midknightltd.signedfirst.logic.fmtQty(line.qtyMilli, line.unit), "hours" to (line.minutes?.let { com.midknightltd.signedfirst.logic.fmtHours(it) } ?: "?"), "trade" to tradeWord(line.trade))

/** Spec 3.8: one material's sub row, "Pot light fixture x 2, client supplies" or "Wire x 3 m, $4.00". */
fun materialText(m: Material, cur: String): String {
    val qty = com.midknightltd.signedfirst.logic.fmtQty(m.qtyMilli, m.unit)
    return if (m.clientSupplies) S("card.materialClient", "name" to m.name, "qty" to qty)
    else S("card.materialPriced", "name" to m.name, "qty" to qty, "money" to (m.unitPriceCents?.let { Fmt.money(it, cur) } ?: "?"))
}

/** Spec 3.8: a needs code in words ("hours" is "Add hours"); web's needLabel. */
fun needWords(need: String): String = when (need) {
    "hours" -> S("card.needs.hours")
    "trade" -> S("card.needs.trade")
    "credit" -> S("card.needs.credit")
    "confirm" -> S("card.needs.confirm")
    else -> S("card.needs.price")
}

/** A sheet that asks one thing: the question, an optional detail, then "no" and "yes" (web: confirmSheet). */
@Composable
fun ConfirmDialog(
    text: String,
    yes: String,
    no: String,
    onYes: () -> Unit,
    onNo: () -> Unit,
    detail: String? = null,
    danger: Boolean = false,
    onDismiss: () -> Unit = onNo,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text, style = Type.title) },
        text = detail?.let { { Text(it, style = Type.body) } },
        confirmButton = {
            PaperButton(text = yes, onClick = onYes, kind = if (danger) PaperButtonKind.Danger else PaperButtonKind.Primary, tag = "confirm-yes")
        },
        dismissButton = {
            PaperButton(text = no, onClick = onNo, kind = PaperButtonKind.Secondary, tag = "confirm-no")
        },
        containerColor = Tokens.paper,
        shape = RoundedCornerShape(Tokens.corner),
    )
}

/** Spec 3.8 item 8: "Check the details" or "Details checked", the second reader chip, and "Requirements found: n". */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun ChecksStrip(
    core: Core,
    order: OrderRecord,
    readerQuota: Boolean,
    onDetails: () -> Unit,
    onMissed: (com.midknightltd.signedfirst.data.MissedRecord) -> Unit,
    onClause: () -> Unit,
) {
    val workspace by core.workspace.collectAsState()
    androidx.compose.foundation.layout.FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Tokens.pad),
        verticalArrangement = Arrangement.spacedBy(Tokens.pad),
    ) {
        if (order.status == "draft") {
            if (order.detailsApprovedRevision == order.draftRevision) {
                Chip(text = S("card.detailsChecked"), style = ChipStyle.Pencil, tag = "details-chip")
            } else {
                Chip(text = S("card.checkDetails"), onClick = if (order.lines.isNotEmpty()) onDetails else null, tag = "details-chip")
            }
        }
        val sr = order.secondReader ?: com.midknightltd.signedfirst.data.SecondReaderRecord(status = "off")
        val stale = sr.forRevision != null && sr.forRevision != order.draftRevision && sr.status != "waiting"
        val missed = sr.missed.orEmpty()
        if (sr.status == "missed" && !stale && missed.isNotEmpty()) {
            for (m in missed) {
                Chip(text = S("reader.missed", "item" to m.item), style = ChipStyle.Stamp, onClick = { onMissed(m) }, tag = "reader-missed")
            }
        } else {
            val (lbl, st) = when {
                sr.status == "waiting" -> (if (readerQuota) S("cloud.quota") else S("reader.waiting")) to ChipStyle.Copy
                sr.status == "agrees" && !stale -> S("reader.agrees") to ChipStyle.Pencil
                sr.status == "seen" -> S("reader.seen") to ChipStyle.Wash
                sr.status == "failed" -> S("reader.failed") to ChipStyle.Wash
                sr.status == "unavailable" -> S("reader.unavailable") to ChipStyle.Wash
                else -> S("reader.off") to ChipStyle.Wash
            }
            val canRun = order.status == "draft" && order.lines.isNotEmpty() && (sr.status == "off" || stale || sr.status == "failed")
            Chip(text = lbl, style = st, onClick = if (canRun) ({ core.runSecondReader(order.id, fromTap = true) }) else null, tag = "reader-chip")
        }
        val cl = workspace.clause
        if (cl != null && cl.status == "read" && cl.cards.isNotEmpty()) {
            Chip(text = S("clauseChip", "n" to cl.cards.size), onClick = onClause, tag = "clause-chip")
        }
    }
}

/** Spec 3.8: each line's how many, add or take off, hours and where they came from, who supplies each material, and the days. */
@Composable
fun DetailsSheet(order: OrderRecord, onRight: () -> Unit, onBack: () -> Unit) {
    AlertDialog(
        onDismissRequest = onBack,
        title = { Text(S("card.checkDetails"), style = Type.title) },
        text = {
            Column(
                Modifier.androidx_verticalScroll(),
                verticalArrangement = Arrangement.spacedBy(Tokens.pad),
            ) {
                order.lines.forEachIndexed { i, l ->
                    Column {
                        Text("${i + 1}. ${l.work}", style = Type.bodyStrong)
                        DetailRow(S("card.details.qty"), com.midknightltd.signedfirst.logic.fmtQty(l.qtyMilli, l.unit))
                        DetailRow(S("card.details.addTake"), if (l.credit) S("card.details.take") else S("card.details.add"))
                        DetailRow(
                            S("card.details.hoursFrom"),
                            l.minutes?.let { "${com.midknightltd.signedfirst.logic.fmtHours(it)}, ${S("line.from." + (l.minutesFrom ?: "typed"))}" } ?: S("card.needs.hours"),
                        )
                        for (m in l.materials) {
                            DetailRow(m.name, "${S("card.details.supplies")}: ${if (m.clientSupplies) S("card.details.client") else S("card.details.contractor")}")
                        }
                    }
                }
                Text("${S("card.days")}: ${com.midknightltd.signedfirst.logic.daysPhrase(order.daysAdded)}", style = Type.body)
            }
        },
        confirmButton = { PaperButton(text = S("card.detailsRight"), onClick = onRight, tag = "card-approveDetails") },
        dismissButton = { PaperButton(text = S("common.back"), onClick = onBack, kind = PaperButtonKind.Secondary, tag = "details-back") },
        containerColor = Tokens.paper,
        shape = RoundedCornerShape(Tokens.corner),
    )
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Tokens.pad)) {
        Text(label, style = Type.small, modifier = Modifier.weight(1f))
        Text(value, style = Type.small, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun Modifier.androidx_verticalScroll(): Modifier =
    this.verticalScroll(androidx.compose.foundation.rememberScrollState())

/**
 * Spec 3.8 contract chip: each card with its quote and how it is shown (section 6.5). With a notice card, "Asked on"
 * with "Change" (a date picker, no future dates, sets askedOn) and "Dates entered: n days apart".
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun ClauseSheet(core: Core, order: OrderRecord, onClose: () -> Unit) {
    val workspace by core.workspace.collectAsState()
    val cl = workspace.clause ?: return
    val today = core.env.today()
    val facts = com.midknightltd.signedfirst.logic.ClauseOrderFacts(
        status = order.status,
        askedOn = order.askedOn,
        signedOn = order.signature?.signedAtDevice?.take(10),
    )
    val r = com.midknightltd.signedfirst.logic.checkClause(cl.cards, facts, today)
    var picking by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(S("clauseChip", "n" to cl.cards.size), style = Type.title) },
        text = {
            Column(Modifier.androidx_verticalScroll(), verticalArrangement = Arrangement.spacedBy(Tokens.pad)) {
                for (c in r.results) {
                    PaperCard {
                        Text(c.label, style = Type.bodyStrong)
                        Text("\"${c.quote}\"", style = Type.small)
                        Chip(text = c.shownAs)
                    }
                }
                r.noticeDaysApart?.let { n ->
                    Text(S("card.askedOn", "date" to com.midknightltd.signedfirst.logic.fmtDate(order.askedOn)), style = Type.body)
                    if (order.status == "draft") {
                        PaperButton(text = S("common.change"), onClick = { picking = true }, kind = PaperButtonKind.Secondary, tag = "clause-askedOn")
                    }
                    Text(S("card.daysApart", "n" to n), style = Type.small)
                }
            }
        },
        confirmButton = { PaperButton(text = S("common.ok"), onClick = onClose, tag = "clause-ok") },
        containerColor = Tokens.paper,
        shape = RoundedCornerShape(Tokens.corner),
    )
    if (picking) {
        val zone = java.time.ZoneOffset.UTC
        val todayMs = java.time.LocalDate.parse(today).atStartOfDay(zone).toInstant().toEpochMilli()
        val startMs = runCatching { java.time.LocalDate.parse(order.askedOn).atStartOfDay(zone).toInstant().toEpochMilli() }.getOrDefault(todayMs)
        val state = androidx.compose.material3.rememberDatePickerState(
            initialSelectedDateMillis = startMs,
            selectableDates = object : androidx.compose.material3.SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis <= todayMs
            },
        )
        androidx.compose.material3.DatePickerDialog(
            onDismissRequest = { picking = false },
            confirmButton = {
                PaperButton(text = S("common.ok"), onClick = {
                    picking = false
                    state.selectedDateMillis?.let { ms ->
                        val d = java.time.Instant.ofEpochMilli(ms).atZone(zone).toLocalDate().toString()
                        if (d <= today) core.setAskedOn(order.id, d)
                    }
                }, tag = "askedOn-ok")
            },
            dismissButton = { PaperButton(text = S("common.back"), onClick = { picking = false }, kind = PaperButtonKind.Secondary, tag = "askedOn-back") },
        ) { androidx.compose.material3.DatePicker(state = state) }
    }
}

/** Spec 3.8 loading: the seconds since the draft started, counted each second ("12 s"). */
@Composable
private fun Seconds(core: Core, startedAt: Long) {
    var now by remember { mutableStateOf(core.env.clock.nowMs()) }
    androidx.compose.runtime.LaunchedEffect(startedAt) {
        while (true) {
            kotlinx.coroutines.delay(1_000L)
            now = core.env.clock.nowMs()
        }
    }
    Text(S("card.seconds", "n" to ((now - startedAt).coerceAtLeast(0L) / 1000L)), style = Type.small, modifier = Modifier.testTag("card-seconds"))
}
