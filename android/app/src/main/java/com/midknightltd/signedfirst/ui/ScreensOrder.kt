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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectable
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
import com.midknightltd.signedfirst.data.savePriceItem
import com.midknightltd.signedfirst.data.draftNoteIntro
import com.midknightltd.signedfirst.data.signBlock
import com.midknightltd.signedfirst.data.signBlocker
import com.midknightltd.signedfirst.data.title
import com.midknightltd.signedfirst.data.withDraftNote
import com.midknightltd.signedfirst.logic.Line
import com.midknightltd.signedfirst.logic.Material
import com.midknightltd.signedfirst.logic.MAX_LINE_MINUTES
import com.midknightltd.signedfirst.logic.hasBlankQuantity
import com.midknightltd.signedfirst.logic.needsQuantity

// 3.8 Price card
@Composable
fun PriceCardScreen(
    core: Core,
    orderId: String,
    onNavigate: (ScreenDest) -> Unit,
    onBack: () -> Unit,
) {
    val workspace by core.workspace.collectAsState()
    val order = remember(workspace.orders[orderId]) { workspace.orders[orderId]?.withDraftNote() }
    val job = order?.let { workspace.jobs[it.jobId] }
    val draftRuns by core.draftRuns.collectAsState()
    val draftRun = draftRuns[orderId]
    val introTimeouts by core.introTimeouts.collectAsState()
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

    ScreenScaffold(
        title = order?.let { core.title(it) } ?: S("feature.draft"),
        onBack = onBack,
        syncWords = core.syncWords(),
        online = core.online,
        waitingCount = core.waitingNow(),
        bottomBarAction = if (order == null || job == null) null else ({
            // Blocker / Approval / Signing action
                val block = core.signBlock(order)
            val blocker = block?.key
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
                val reason = S(blocker, "n" to block.line)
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
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                PaperButton(
                    text = S("card.clientNo"),
                    onClick = { askDecline = core.telemetry.begin("decline") },
                    enabled = !order.lines.hasBlankQuantity(),
                    kind = PaperButtonKind.Text,
                    tag = "card-decline",
                )
            }
        }),
    ) {
        if (order == null || job == null) {
            ErrorLine(S("job.error"))
            return@ScreenScaffold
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
                        // No device model and the cloud is blocked: say why (web draft.tsx cloudWords).
                        val block = core.cloudBlock()
                        val errorKey = if (core.gate.isReady) "card.failed" else when (block) {
                            "offByUser" -> "cloud.offByUser"
                            "region", "notFetched" -> "cloud.region"
                            "access" -> "cloud.access"
                            else -> null
                        }
                        errorKey?.let { ErrorLine(S(it)) }
                        ReadModelNotice(core)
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
                        PaperButton(text = S("ask.byHand"), onClick = { core.setDraftRun(order.id, null) }, fullWidth = true, tag = "card-byHand")
                        PaperButton(text = S("ask.draftCloudBack"), onClick = { core.queueDraft(order.id) }, kind = PaperButtonKind.Secondary, tag = "card-draftLater")
                    }
                }
                DraftRun.Phase.NoSignalNoModel -> {
                    PaperCard(wash = true) {
                        val gate by core.gate.state.collectAsState()
                        if (gate !is com.midknightltd.hybridkit.gate.GateState.CheckFailed) ErrorLine(S("ask.noSignalNoModel"))
                        else ErrorLine(S("sync.noSignal"))
                        ReadModelNotice(core)
                        // Spec 3.7 and web draft.tsx: "Add lines by hand" first; the empty card then says "No lines yet."
                        PaperButton(text = S("ask.byHand"), onClick = { core.setDraftRun(order.id, null) }, fullWidth = true, tag = "card-byHand")
                        PaperButton(text = S("ask.draftLater"), onClick = { core.queueDraft(order.id) }, kind = PaperButtonKind.Secondary, tag = "card-draftLater")
                    }
                }
                // The order card's chip says it waits, here and after a restart (web draft.tsx): no second card.
                DraftRun.Phase.Waiting -> Unit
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

        // One sheet, as the board draws it: the chips and the job, the lines, Add a line, then the prices, the total and
        // the days (the price rows and the days are in the sheet at the end of this block).
        PaperCard(stripe = true) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(Tokens.gap)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Tokens.tight)) {
                    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(Tokens.pad), verticalArrangement = Arrangement.spacedBy(Tokens.pad)) {
                        StatusPill(status = "draft", text = S("job.status.draft"))
                        val runs by core.runMeta.collectAsState()
                        when (val ds = order.draftSource) {
                            "WAITING" -> Chip(text = S("card.waitingSignal"), style = ChipStyle.Copy, tag = "draft-source")
                            null -> Unit
                            else -> SourceChip(source = ds, meta = runs["draft/${order.id}"], tag = "draft-source")
                        }
                    }
                    // The job and the asked date (web draft.tsx .facts).
                    Text(job.name, style = Type.meta, modifier = Modifier.testTag("facts-job"))
                    if (order.askedOn.isNotBlank()) {
                        Text(S("card.askedOn", "date" to com.midknightltd.signedfirst.logic.fmtDate(order.askedOn)), style = Type.meta, modifier = Modifier.testTag("facts-asked"))
                    }
                }
            }
            if (order.lines.isEmpty() && (draftRun == null || draftRun.phase == DraftRun.Phase.Waiting)) {
                Text(S("card.empty"), style = Type.body)
            } else if (order.lines.isNotEmpty()) {
                order.lines.forEach { line ->
                    val cur = order.rates.currency
                    Spacer(Modifier.fillMaxWidth().height(Tokens.hair).background(Tokens.rule))
                    Box(
                        Modifier
                            .bleed(Tokens.pad)
                            .fillMaxWidth()
                            .heightIn(min = Tokens.touch)
                            .clickable(role = Role.Button) {
                                // A "Check price" line asks about its first unconfirmed price book item; else Line edit.
                                val unconfirmed = if (!line.needsQuantity() && "confirm" in line.needs) {
                                    (listOfNotNull(line.taskItemId) + line.materials.mapNotNull { it.itemId })
                                        .mapNotNull { workspace.book[it] }.firstOrNull { !it.confirmed }
                                } else null
                                if (unconfirmed != null) askPrice = unconfirmed
                                else onNavigate(ScreenDest.LineEdit(orderId = order.id, lineId = line.id))
                            }
                            .padding(Tokens.pad),
                    ) {
                        // Spec 3.8 item 2, as web draws it: the work and its sub rows on the left, the line total or one
                        // needs chip on the right.
                        TitleAside(
                            title = { m ->
                                Column(m, verticalArrangement = Arrangement.spacedBy(Tokens.tight)) {
                                    NameText(line.work, style = Type.rowName)
                                    Text(lineSubText(line), style = Type.small)
                                    line.materials.forEach { m2 -> Text(materialText(m2, cur), style = Type.small) }
                                    if (line.bundledUnitCents > 0L && !line.needsQuantity()) {
                                        Text(S("card.bundled", "money" to Fmt.money(com.midknightltd.signedfirst.logic.bundledCents(line), cur)), style = Type.small)
                                    }
                                }
                            },
                            aside = {
                                val need = if (line.needsQuantity()) "qty" else line.needs.firstOrNull()
                                if (need != null) {
                                    Chip(text = needWords(need), style = ChipStyle.Stamp)
                                } else {
                                    val cents = line.calc?.lineCents ?: 0L
                                    Text(if (line.credit) Fmt.delta(-kotlin.math.abs(cents), cur) else Fmt.money(cents, cur), style = Type.money)
                                }
                            },
                        )
                    }
                }
            }
            Spacer(Modifier.fillMaxWidth().height(Tokens.hair).background(Tokens.rule))
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                PaperButton(
                    text = S("card.addLine"),
                    icon = "add",
                    onClick = { onNavigate(ScreenDest.LineEdit(orderId = order.id, lineId = null)) },
                    kind = PaperButtonKind.Text,
                    tag = "card-addLine",
                )
            }
            if (order.lines.isNotEmpty()) {
                Perforation()
                PriceRowsBody(order)
                SFCounter(
                    label = S("card.days"),
                    value = order.daysAdded,
                    onValueChange = { d -> core.saveOrder(order.copy(daysAdded = d)) },
                    min = 0L,
                    max = 60L,
                )
            }
        }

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
            // Client Note preview
            if (order.note != null) {
                PaperCard {
                    TitleAside(
                        title = { m -> Text(S("card.forClient"), style = Type.title, modifier = m) },
                        aside = { SourceChip(source = order.note.introSource) },
                    )
                    if (order.note.introSource != "TYPED") ReadModelNotice(core)
                    if (orderId in introTimeouts) ErrorLine(S("err.deviceReadTimeout"))
                    val intro = editIntro
                    if (intro == null) {
                        Text(order.note.text, style = Type.body)
                        Row(horizontalArrangement = Arrangement.spacedBy(Tokens.gap)) {
                            PaperButton(
                                text = S("job.writeAgain"),
                                onClick = { core.draftNoteIntro(order.id) },
                                enabled = core.gate.isReady && order.note.introSource != "TYPED",
                                kind = PaperButtonKind.Secondary,
                                tag = "card-writeAgain",
                            )
                            IconButton(
                                icon = "edit",
                                spoken = "${S("common.change")} ${S("card.forClient")}",
                                onClick = { editIntro = order.note.intro },
                                tag = "card-editIntro",
                            )
                        }
                    } else {
                        SFField(
                            label = S("card.forClient"),
                            value = intro,
                            onValueChange = { editIntro = it },
                            limit = 240,
                            singleLine = false,
                            tag = "intro",
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(Tokens.gap)) {
                            PaperButton(text = S("common.cancel"), onClick = { editIntro = null }, kind = PaperButtonKind.Secondary, tag = "intro-cancel")
                            PaperButton(
                                text = S("common.save"),
                                enabled = intro.isNotBlank(),
                                onClick = { core.setIntro(order.id, intro); editIntro = null },
                                tag = "intro-save",
                            )
                        }
                        Text(order.note.text.removePrefix(order.note.intro).trimStart(), style = Type.body)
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

        // Delete the draft and Start again stay in the page; Get it signed and Client said no are pinned (the board).
        PaperButton(
            text = S("card.deleteDraft"),
            onClick = { askDelete = true },
            kind = PaperButtonKind.Danger,
            fullWidth = true,
            tag = "card-deleteDraft",
        )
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
            ThemedDialog(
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

// 3.9 Line edit (web: draft.tsx LineEdit)
private data class MatDraft(
    val name: String,
    val qtyText: String,
    val unit: String,
    val clientSupplies: Boolean,
    val itemId: String?,
    val unitPriceCents: Long?,
    val priceFrom: String,
    val priceText: String,
    val save: Boolean = false,
)

internal val LINE_UNITS = listOf("each", "m", "m2", "hour", "lot")

private fun qtyText(milli: Long): String {
    val whole = milli / 1000L
    val frac = (milli % 1000L).toString().padStart(3, '0').trimEnd('0')
    return if (frac.isEmpty()) "$whole" else "$whole.$frac"
}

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
    val rated = order?.rates?.tradeRates?.filterValues { it > 0L }?.keys?.toList().orEmpty()
    val tradeList = TRADE_IDS.filter { it in rated }

    var work by remember { mutableStateOf(existing?.work ?: "") }
    var credit by remember { mutableStateOf(existing?.credit ?: false) }
    var trade by remember { mutableStateOf(existing?.trade ?: tradeList.firstOrNull() ?: "carpentry") }
    var task by remember { mutableStateOf(existing?.taskItemId) }
    var qty by remember { mutableStateOf(existing?.let { if (it.qtyMilli == 0L || it.needsQuantity()) "" else qtyText(it.qtyMilli) } ?: "1") }
    var unit by remember { mutableStateOf(existing?.unit ?: "each") }
    var h by remember { mutableStateOf(existing?.minutes?.let { it / 60L } ?: 0L) }
    var m by remember { mutableStateOf(existing?.minutes?.let { it % 60L } ?: 0L) }
    var from by remember { mutableStateOf(existing?.minutesFrom) }
    var hoursSet by remember { mutableStateOf(existing?.minutes != null) }
    var mats by remember {
        mutableStateOf(existing?.materials.orEmpty().map {
            MatDraft(it.name, if (it.clientSupplies && it.qtyMilli == 0L) "" else qtyText(it.qtyMilli), it.unit, it.clientSupplies, it.itemId, it.unitPriceCents, it.priceFrom ?: "none", it.unitPriceCents?.let { c -> Fmt.centsText(c) } ?: "")
        })
    }
    var errs by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var askDelete by remember { mutableStateOf(false) }

    ScreenScaffold(
        title = S("line.title"),
        onBack = onBack,
        syncWords = core.syncWords(),
        online = core.online,
        waitingCount = core.waitingNow(),
    ) {
        if (order == null) {
            ErrorLine(S("job.error"))
            return@ScreenScaffold
        }
        val cur = order.rates.currency
        val book = workspace.book.values.toList()

        fun typed(hh: Long, mm: Long) {
            h = hh.coerceIn(0L, 100L); m = mm.coerceIn(0L, 59L); from = "typed"; hoursSet = true
        }

        fun pickTask(id: String?) {
            task = id
            val it = id?.let { workspace.book[it] } ?: return
            if (it.minutesPerUnit != null && from != "typed" && from != "stated") {
                unit = it.unit
                val q = com.midknightltd.signedfirst.logic.parseQtyMilli(qty) ?: return
                val mins = (it.minutesPerUnit * q + 500L) / 1000L
                h = mins / 60L; m = mins % 60L; from = "book"; hoursSet = true
            }
        }

        SFField(label = S("line.work"), value = work, onValueChange = { work = it.take(120) }, limit = 120, error = errs["work"], tag = "work")
        if (!existing?.source.isNullOrBlank()) {
            Text("${S("line.fromWords")}: \"${existing!!.source}\"", style = Type.small)
        }

        Row(horizontalArrangement = Arrangement.spacedBy(Tokens.gap)) {
            PaperButton(text = S("line.add"), onClick = { credit = false }, kind = if (!credit) PaperButtonKind.Primary else PaperButtonKind.Secondary, tag = "line-add")
            PaperButton(text = S("line.take"), onClick = { credit = true }, kind = if (credit) PaperButtonKind.Primary else PaperButtonKind.Secondary, tag = "line-take")
        }

        SectionTitle(S("line.trade"))
        TradePicker(trade, { trade = it; task = null }, only = if (trade in tradeList) tradeList else listOf(trade) + tradeList)

        SectionTitle(S("line.usualJob"))
        val tasks = book.filter { it.kind == "task" && it.trade == trade }
        ChoicePicker(
            options = listOf<Pair<String?, String>>(null to S("line.none")) + tasks.map { it.id to it.name },
            selected = task,
            onPick = { pickTask(it) },
            tagPrefix = "task",
        )

        SFField(label = S("line.qty"), value = qty, onValueChange = { qty = it.take(8) }, limit = 8, error = errs["qty"],
            keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal, tag = "quantity")
        SectionTitle(S("line.unit"))
        ChoicePicker(options = LINE_UNITS.map { it to S("unit.$it") }, selected = unit, onPick = { unit = it ?: "each" }, tagPrefix = "unit")

        SFCounter(label = S("line.hours"), value = h, onValueChange = { typed(it, m) }, min = 0L, max = 100L, tag = "line-hours")
        SFCounter(label = S("line.minutes"), value = m, onValueChange = { typed(h, it) }, min = 0L, max = 59L, tag = "line-minutes")
        if (hoursSet && from != null) Text(S("line.from.$from"), style = Type.small)
        errs["hours"]?.let { ErrorLine(it) }

        SectionTitle(S("line.materials"))
        mats.forEachIndexed { i, x ->
            fun set(nx: MatDraft) { mats = mats.mapIndexed { j, y -> if (j == i) nx else y } }
            PaperCard {
                SFField(label = S("line.materialName"), value = x.name, limit = 80, tag = "material-$i-name", onValueChange = { v ->
                    val hit = com.midknightltd.signedfirst.logic.matchItem(v, book.map { it.item }, com.midknightltd.signedfirst.logic.MatchQuery(kind = "material", currency = cur)).item
                    set(if (hit != null && hit.name.equals(v, ignoreCase = true)) x.copy(name = v, itemId = hit.id, unitPriceCents = hit.unitPriceCents, priceFrom = "book", unit = hit.unit)
                        else x.copy(name = v, itemId = if (x.priceFrom == "book") null else x.itemId, priceFrom = if (x.priceFrom == "book") "none" else x.priceFrom))
                })
                SFField(label = S("line.qty"), value = x.qtyText, placeholder = if (x.clientSupplies) "" else "1",
                    limit = 8, error = errs["qty$i"], tag = "material-$i-qty",
                    keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal, onValueChange = { set(x.copy(qtyText = it)) })
                ChoicePicker(options = LINE_UNITS.map { it to S("unit.$it") }, selected = x.unit, onPick = { set(x.copy(unit = it ?: "each")) }, tagPrefix = "material-$i-unit")
                SFCheckbox(checked = x.clientSupplies, onCheckedChange = { set(x.copy(clientSupplies = it)) }, label = S("line.clientSupplies"), tag = "box:material-$i-client")
                if (!x.clientSupplies && x.priceFrom == "book" && x.unitPriceCents != null) {
                    Text(S("line.priceBook", "money" to Fmt.money(x.unitPriceCents, cur)), style = Type.small)
                }
                if (!x.clientSupplies && x.priceFrom != "book") {
                    SFField(label = S("line.priceOne"), value = x.priceText, limit = 11, error = errs["m$i"], tag = "material-$i-price",
                        keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal, onValueChange = { set(x.copy(priceText = it)) })
                    SFCheckbox(checked = x.save, onCheckedChange = { set(x.copy(save = it)) }, label = S("line.saveToBook"), tag = "box:material-$i-save")
                }
                PaperButton(text = S("common.remove"), onClick = { mats = mats.filterIndexed { j, _ -> j != i } }, kind = PaperButtonKind.Danger, tag = "material-$i-remove")
            }
        }
        PaperButton(
            text = S("line.addMaterial"),
            onClick = { mats = mats + MatDraft("", "", "each", false, null, null, "none", "") },
            enabled = mats.size < 8,
            kind = PaperButtonKind.Secondary,
            fullWidth = true,
            tag = "line-addMaterial",
        )

        KeyboardPinned {
            PaperButton(
                text = S("common.done"),
                onClick = {
                    val e = mutableMapOf<String, String>()
                    val q = com.midknightltd.signedfirst.logic.parseQtyMilli(qty)
                    if (work.isBlank()) e["work"] = S("line.err.work")
                    if (q == null) e["qty"] = S("line.err.qty")
                    if (h * 60L + m > 6000L) e["hours"] = S("line.err.hours")
                    val materials = mats.mapIndexed { i, x ->
                        val mq = com.midknightltd.signedfirst.logic.parseMaterialQtyMilli(x.qtyText, x.clientSupplies)
                        if (x.clientSupplies && mq == null) e["qty$i"] = S("line.err.qty")
                        val price = if (x.clientSupplies || x.priceFrom == "book") x.unitPriceCents else Fmt.parseCents(x.priceText)
                        if (!x.clientSupplies && x.priceFrom != "book" && x.priceText.isNotBlank() && price == null) e["m$i"] = S("line.err.price")
                        Material(
                            name = x.name.trim().ifEmpty { S("line.materialName") },
                            qtyMilli = mq ?: 1000L,
                            unit = x.unit,
                            clientSupplies = x.clientSupplies,
                            itemId = x.itemId,
                            unitPriceCents = if (x.clientSupplies) null else price,
                            priceFrom = when {
                                x.clientSupplies -> "client"
                                x.priceFrom == "book" -> "book"
                                price != null -> "typed"
                                else -> "none"
                            },
                        )
                    }
                    errs = e
                    if (e.isNotEmpty()) return@PaperButton
                    val savedIds = mutableMapOf<Int, String>()
                    mats.forEachIndexed { i, x ->
                        val price = Fmt.parseCents(x.priceText)
                        if (x.save && !x.clientSupplies && x.priceFrom != "book" && price != null) {
                            val id = "m-${java.lang.Long.toString(core.env.clock.nowMs(), 36)}-$i"
                            core.savePriceItem(com.midknightltd.signedfirst.data.PriceBookRecord(id = id, kind = "material", currency = cur, name = x.name.trim(), unit = x.unit, unitPriceCents = price, confirmed = true))
                            savedIds[i] = id
                        }
                    }
                    val taskItem = task?.let { workspace.book[it] }
                    val bookMinutes = taskItem?.minutesPerUnit?.takeIf { existing?.needsQuantity() == true && from != "typed" && from != "stated" }
                        ?.let { (it * q!! + 500L) / 1000L }
                    val taken = order.lines.map { it.id }.toSet()
                    var n = order.lines.size + 1
                    while ("l$n" in taken) n++
                    val base = Line(
                        id = existing?.id ?: "l$n",
                        work = work.trim().take(120),
                        source = existing?.source ?: "",
                        trade = trade,
                        qtyMilli = q!!,
                        unit = unit,
                        credit = credit,
                        taskItemId = task,
                        minutes = bookMinutes ?: if (hoursSet) h * 60L + m else null,
                        minutesFrom = if (bookMinutes != null) "book" else if (hoursSet) (from ?: "typed") else null,
                        bundledUnitCents = taskItem?.unitPriceCents ?: 0L,
                        materials = materials.mapIndexed { i, mm -> savedIds[i]?.let { mm.copy(itemId = it) } ?: mm },
                    )
                    val lines = if (existing != null) order.lines.map { if (it.id == base.id) base else it } else order.lines + base
                    core.saveOrder(order.copy(lines = lines))
                    lineSpan?.end("success")
                    onDone()
                },
                fullWidth = true,
                tag = "line-done",
            )
        }

        if (existing != null) {
            PaperButton(text = S("line.delete"), onClick = { askDelete = true }, kind = PaperButtonKind.Danger, fullWidth = true, tag = "line-delete")
        }
        if (askDelete && existing != null) {
            ConfirmDialog(
                text = S("line.deleteConfirm"), yes = S("common.delete"), no = S("common.keep"), danger = true,
                onYes = { askDelete = false; core.saveOrder(order.copy(lines = order.lines.filter { it.id != existing.id })); onDone() },
                onNo = { askDelete = false },
            )
        }
    }
}

/** One choice from a short list, as chips that wrap (units, usual jobs). */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun <T> ChoicePicker(options: List<Pair<T, String>>, selected: T, onPick: (T) -> Unit, tagPrefix: String) {
    androidx.compose.foundation.layout.FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Tokens.gap),
        verticalArrangement = Arrangement.spacedBy(Tokens.gap),
    ) {
        options.forEach { (id, label) ->
            val on = id == selected
            Box(
                Modifier
                    .testTag("$tagPrefix:${id ?: "none"}")
                    .heightIn(min = Tokens.touch)
                    .widthIn(min = Tokens.touch)
                    .background(if (on) Tokens.copyWash else Tokens.sheet, RoundedCornerShape(Tokens.corner))
                    .border(Tokens.outline, if (on) Tokens.copy else Tokens.rule, RoundedCornerShape(Tokens.corner))
                    .selectable(selected = on, role = Role.RadioButton) { onPick(id) }
                    .padding(horizontal = Tokens.edge, vertical = Tokens.pad),
                contentAlignment = Alignment.Center,
            ) { Text(label, style = Type.label) }
        }
    }
}

/** Spec 3.8: a line's sub row, "2 x 1 h 30 min, Electrical" (web: card.lineSub). */
fun lineSubText(line: Line): String {
    val hours = line.minutes?.let { com.midknightltd.signedfirst.logic.fmtHours(it) } ?: "?"
    val trade = tradeWord(line.trade)
    if (line.qtyMilli == 0L || line.needsQuantity()) return "$hours, $trade"
    return S("card.lineSub", "qty" to com.midknightltd.signedfirst.logic.fmtQty(line.qtyMilli, line.unit), "hours" to hours, "trade" to trade)
}

/** Spec 3.8: one material's sub row, "Pot light fixture x 2, client supplies" or "Wire x 3 m, $4.00". */
fun materialText(m: Material, cur: String, unknownPrice: String = "?"): String {
    if (m.clientSupplies && m.qtyMilli == 0L) return S("card.materialClientUncounted", "name" to m.name)
    val qty = com.midknightltd.signedfirst.logic.fmtQty(m.qtyMilli, m.unit)
    return if (m.clientSupplies) S("card.materialClient", "name" to m.name, "qty" to qty)
    else S("card.materialPriced", "name" to m.name, "qty" to qty, "money" to (m.unitPriceCents?.let { Fmt.money(it, cur) } ?: unknownPrice))
}

/** Spec 3.8: a needs code in words ("hours" is "Add hours"); web's needLabel. */
fun needWords(need: String): String = when (need) {
    "qty" -> S("line.qty")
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
    ThemedDialog(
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
                Chip(text = S("card.detailsChecked"), style = ChipStyle.Pencil, icon = "check", tag = "details-chip")
            } else {
                Chip(text = S("card.checkDetails"), onClick = if (order.lines.isNotEmpty()) onDetails else null, icon = "fact_check", tag = "details-chip")
            }
        }
        val sr = order.secondReader
            ?.takeUnless { it.status == "agrees" && it.at == null && it.missed == null }
            ?: com.midknightltd.signedfirst.data.SecondReaderRecord(status = "off")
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
                sr.status == "seen" -> S("reader.seen") to ChipStyle.Outline
                sr.status == "failed" -> S("reader.failed") to ChipStyle.Outline
                sr.status == "unavailable" -> S("reader.unavailable") to ChipStyle.Outline
                else -> S("reader.off") to ChipStyle.Outline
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
    ThemedDialog(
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
                        DetailRow(S("card.details.qty"), if (l.needsQuantity()) "" else com.midknightltd.signedfirst.logic.fmtQty(l.qtyMilli, l.unit))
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
    ThemedDialog(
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
        ThemedDateDialog(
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
        ) { ThemedDatePicker(state = state) }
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

/** Price rows (web .pricerows): labour, materials, markup, subtotal, tax, then the ruled bold total. Draft and signed. */
@Composable
fun PriceRows(order: com.midknightltd.signedfirst.data.OrderRecord) {
    PaperCard { PriceRowsBody(order) }
}

/** The rows without a card around them, for a sheet that holds more (the price card). */
@Composable
fun PriceRowsBody(order: com.midknightltd.signedfirst.data.OrderRecord) {
    val cur = order.rates.currency
    if (order.lines.hasBlankQuantity()) {
        TotalRow(S("card.total"), S("card.totalNotReady"))
        return
    }
    @Composable fun row(label: String, amount: String) {
        Column(Modifier.fillMaxWidth()) {
            @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
            androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth().padding(vertical = Tokens.tight), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(label, style = Type.rowText, modifier = Modifier.padding(end = Tokens.gap))
                Text(amount, style = Type.money)
            }
            Spacer(Modifier.fillMaxWidth().height(Tokens.hair).background(Tokens.rule))
        }
    }
    row(S("card.labour"), Fmt.money(order.totals.labourCents, cur))
    row(S("card.materials"), Fmt.money(order.totals.materialsCents, cur))
    row(S("card.markup", "pct" to com.midknightltd.signedfirst.logic.fmtPercent(order.rates.markupBp)), Fmt.money(order.totals.markupCents, cur))
    row(S("card.subtotal"), Fmt.money(order.totals.subtotalCents, cur))
    row(S("card.taxLine", "label" to order.rates.taxLabel, "pct" to com.midknightltd.signedfirst.logic.fmtPercent(order.rates.taxBp)), Fmt.money(order.totals.taxCents, cur))
    Perforation()
    TotalRow(S("card.total"), if (order.totals.complete) Fmt.delta(order.totals.totalCents, cur) else S("card.totalNotReady"))
}
