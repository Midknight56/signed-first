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
                        Text(if (phase.onDevice) S("card.draftingDevice") else S("card.draftingCloud"), style = Type.bodyStrong)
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
                PaperCard(onClick = { onNavigate(ScreenDest.LineEdit(orderId = order.id, lineId = line.id)) }) {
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
                if (order.totals.markupCents > 0L) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(S("card.markup", "pct" to "${order.rates.markupBp / 100.0}".removeSuffix(".0") + "%"), style = Type.small)
                        Text(Fmt.money(order.totals.markupCents, order.rates.currency), style = Type.small)
                    }
                }
                Perforation()
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(S("card.subtotal"), style = Type.body)
                    Text(Fmt.money(order.totals.subtotalCents, order.rates.currency), style = Type.body)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(order.rates.taxLabel, style = Type.small)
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
                    Text(order.note.text, style = Type.body)
                }
            }

            // Checks strip
            if (order.secondReader != null || order.clauseCheck != null) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Tokens.pad),
                ) {
                    order.secondReader?.let { sr ->
                        val (lbl, st) = when (sr.status) {
                            "agrees" -> S("reader.agrees") to ChipStyle.Pencil
                            "missed" -> S("reader.missed") to ChipStyle.Stamp
                            "waiting" -> (if (readerQuota) S("cloud.quota") else S("reader.waiting")) to ChipStyle.Copy
                            "seen" -> S("reader.seen") to ChipStyle.Wash
                            "failed" -> S("reader.failed") to ChipStyle.Wash
                            "unavailable" -> S("reader.unavailable") to ChipStyle.Wash
                            else -> S("reader.off") to ChipStyle.Wash
                        }
                        val canRun = order.status == "draft" && order.lines.isNotEmpty() && (sr.status == "off" || sr.status == "failed")
                        Chip(text = lbl, style = st, onClick = if (canRun) ({ core.runSecondReader(order.id, fromTap = true) }) else null, tag = "reader-chip")
                    }
                    order.clauseCheck?.let { cc ->
                        val ok = cc.all { it.met == "yes" }
                        val lbl = if (ok) S("clause.match") else S("clause.read")
                        Chip(text = lbl, style = if (ok) ChipStyle.Pencil else ChipStyle.Copy)
                    }
                }
            }
        }

        // Blocker / Approval / Signing action
        val blocker = core.signBlocker(order)
        if (blocker == "block.details") {
            PaperButton(
                text = S("card.detailsRight"),
                onClick = {
                    val span = core.telemetry.begin("details_check")
                    core.approveDetails(order)
                    span.end("success")
                },
                fullWidth = true,
                tag = "card-approveDetails",
            )
        }
        if (blocker != null) {
            // Get it signed stays on screen, greyed. The reason names the place, and a tap on the button or on the
            // reason opens that place (a line, a new line). Details are approved on the button above.
            val fix = core.signFix(order)
            val go: (() -> Unit)? = when (fix) {
                SignFix.AddLine -> ({ onNavigate(ScreenDest.LineEdit(orderId = order.id, lineId = null)) })
                is SignFix.OnLine -> ({ onNavigate(ScreenDest.LineEdit(orderId = order.id, lineId = fix.id)) })
                SignFix.Details, null -> null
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
                onClick = {
                    val span = core.telemetry.begin("decline")
                    core.decline(order)
                    span.end("success")
                    onNavigate(ScreenDest.SignedExtra(order.id))
                },
                kind = PaperButtonKind.Secondary,
                modifier = Modifier.weight(1f),
                tag = "card-decline",
            )
            PaperButton(
                text = S("card.deleteDraft"),
                onClick = {
                    core.deleteDraft(order)
                    onBack()
                },
                kind = PaperButtonKind.Danger,
                modifier = Modifier.weight(1f),
                tag = "card-deleteDraft",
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
