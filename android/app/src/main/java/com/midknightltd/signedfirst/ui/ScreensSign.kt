package com.midknightltd.signedfirst.ui

import androidx.compose.ui.platform.LocalContext
import com.midknightltd.signedfirst.data.shareOrderPdf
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.midknightltd.signedfirst.data.begin
import com.midknightltd.signedfirst.data.Core
import com.midknightltd.signedfirst.data.cantPrint
import com.midknightltd.signedfirst.data.SigningSession
import com.midknightltd.signedfirst.data.replaceDraft
import com.midknightltd.signedfirst.data.sign
import com.midknightltd.signedfirst.data.saveOrder
import com.midknightltd.signedfirst.data.jobNowCents
import com.midknightltd.signedfirst.data.title
import com.midknightltd.signedfirst.data.verify
import com.midknightltd.signedfirst.data.voidOrder
import com.midknightltd.signedfirst.data.withDraftNote
import com.midknightltd.signedfirst.logic.NOT_READY_SENTENCE
import com.midknightltd.signedfirst.logic.Stroke
import com.midknightltd.signedfirst.logic.hasBlankQuantity
import com.midknightltd.signedfirst.logic.needsQuantity
import com.midknightltd.signedfirst.logic.signOn
import com.midknightltd.signedfirst.logic.strokesPass
import com.midknightltd.signedfirst.logic.strokesValid

// 3.10 Sign (the client's screen; web: sign.tsx Sign)
@Composable
fun SignScreen(
    core: Core,
    session: SigningSession,
    onSigned: (String) -> Unit,
    onBack: () -> Unit,
) {
    val signSpan = rememberSpan(core, "sign")
    val workspace by core.workspace.collectAsState()
    val order = workspace.orders[session.orderId]
    val snap = session.core
    val cur = snap.currency

    var strokes by remember { mutableStateOf<List<Stroke>>(emptyList()) }
    var signerName by remember { mutableStateOf(snap.clientName) }
    var declared by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var once by remember { mutableStateOf(false) }

    // Portrait only on this screen (spec 3.10).
    val ctx = LocalContext.current
    androidx.compose.runtime.DisposableEffect(Unit) {
        val act = ctx as? android.app.Activity
        val before = act?.requestedOrientation
        act?.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        onDispose { if (act != null && before != null) act.requestedOrientation = before }
    }

    val strokesOk = remember(strokes) { strokesValid(strokes) && strokesPass(strokes) }
    // V57: a character that would not print is named before signing, and Sign stays off until it is gone.
    val nameCant = remember(signerName) { core.cantPrint(signerName) }
    val cantPrint = (session.cantPrint + nameCant).distinct()
    val canSign = signOn(name = signerName.trim(), declared = declared, strokesOk = strokesOk) && cantPrint.isEmpty() && !once

    val blankQuantity = order?.lines?.hasBlankQuantity() == true || snap.lines.hasBlankQuantity()
    val signable = !blankQuantity && order != null && order.status == "draft" && order.draftRevision == session.draftRevision
    ScreenScaffold(
        title = snap.displayLabel,
        onBack = onBack,
        syncWords = core.syncWords(),
        online = core.online,
        waitingCount = core.waitingNow(),
        kicker = snap.businessName,
        // Clear and Sign are the next step of this screen, pinned at the bottom with no tab bar (the board).
        bottomBarAction = if (!signable) null else ({
            SideBySide(
                { m -> PaperButton(text = S("sign.clear"), onClick = { strokes = emptyList() }, kind = PaperButtonKind.Secondary, fullWidth = true, modifier = m, tag = "sign-clear") },
                { m ->
                    PaperButton(
                        text = S("sign.sign"),
                        icon = "draw",
                        onClick = {
                            if (!canSign) return@PaperButton
                            once = true
                            failed = false
                            val signed = runCatching { core.sign(session, signerName.trim(), strokes) }.getOrNull()
                            if (signed == null) {
                                failed = true
                                once = false
                                return@PaperButton
                            }
                            signSpan?.end("success", mapOf("signal" to if (core.online) "online" else "offline"))
                            if (signed.revisionOf != null) core.telemetry.log("replace_done", mapOf("outcome" to "success"))
                            onSigned(signed.id)
                        },
                        enabled = canSign,
                        fullWidth = true,
                        modifier = m,
                        tag = "sign-accept",
                    )
                },
            )
        }),
    ) {
        if (order == null) {
            ErrorLine(S("job.error"))
            return@ScreenScaffold
        }
        if (blankQuantity) {
            ErrorLine(NOT_READY_SENTENCE)
            return@ScreenScaffold
        }
        if (order.status == "draft" && order.draftRevision != session.draftRevision) {
            ErrorLine(S("sign.edited"))
            PaperButton(text = S("common.back"), onClick = onBack, fullWidth = true, tag = "sign-edited-back")
            return@ScreenScaffold
        }
        if (order.status != "draft") return@ScreenScaffold

        session.replacesLabel?.let { Text(S("sign.replaces", "label" to it), style = Type.bodyStrong) }
        Text(snap.noteText, style = Type.noteBody)
        // The amount large with the days beside it on one baseline; the days drop under it when there is no room.
        androidx.compose.foundation.layout.FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Tokens.gap),
            itemVerticalAlignment = Alignment.Bottom,
        ) {
            Text(
                Fmt.delta(snap.totals.totalCents, cur),
                style = Type.moneyBig,
                modifier = Modifier.semantics { contentDescription = com.midknightltd.signedfirst.logic.moneySentence(snap.totals.totalCents, cur) },
            )
            Text(com.midknightltd.signedfirst.logic.fmtDaysDelta(snap.daysAdded), style = Type.daysBeside)
        }

        ReadOnlyLines(snap.lines, cur)

        Text(snap.approvalText, style = Type.approval)
        SFCheckbox(checked = declared, onCheckedChange = { declared = it }, label = S("sign.notStarted"), tag = "check:declared")
        SFField(label = S("sign.name"), value = signerName, onValueChange = { signerName = it.take(80) }, limit = 80, tag = "signerName")

        // The pad's label above it; Clear and Sign are pinned under it (web sign.tsx .padhead, .signdock).
        Text(S("sign.boxLabel"), style = Type.small)
        SignaturePad(
            strokes = strokes,
            onStrokesChanged = { strokes = it; failed = false },
            live = true,
            modifier = Modifier.testTag("signature-pad"),
        )
        if (cantPrint.isNotEmpty()) ErrorLine(S("pdf.cantPrint") + " " + cantPrint.joinToString(" ") { c -> if (c.codePointAt(0) < 32 || c == "") "U+%04X".format(c.codePointAt(0)) else c })
        if (!canSign && !once && cantPrint.isEmpty()) ErrorLine(S("sign.offReason"))
        if (!core.online) Text(S("sign.noSignal"), style = Type.small)
        if (failed) ErrorLine(S("sign.saveFailed"))
    }
}

// 3.11 Signed (web: sign.tsx Signed)
@Composable
fun SignedScreen(
    core: Core,
    orderId: String,
    onDone: () -> Unit,
    onNewExtra: (String) -> Unit = {},
    onTab: ((Tab) -> Unit)? = null,
) {
    val workspace by core.workspace.collectAsState()
    val order = workspace.orders[orderId]

    ScreenScaffold(
        title = order?.displayLabel ?: S("signed.stamp"),
        onBack = onDone,
        syncWords = core.syncWords(),
        online = core.online,
        waitingCount = core.waitingNow(),
        currentTab = if (onTab != null) Tab.HOME else null,
        onTab = onTab,
    ) {
        val sig = order?.signature
        if (order == null || sig == null) {
            ErrorLine(S("job.error"))
            return@ScreenScaffold
        }
        val cur = order.rates.currency
        val job = workspace.jobs[order.jobId]
        PaperCard(stripe = true) {
            Column(
                Modifier.fillMaxWidth().padding(vertical = Tokens.edge),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Tokens.edge),
            ) {
                StampBox(
                    text = S("signed.stamp"),
                    subtext = "${Fmt.timeText(sig.signedAtDevice, sig.signedZoneOffsetMinutes)}, ${Fmt.dateText(sig.signedAtDevice)}",
                )
                FitText(
                    "${Fmt.delta(order.totals.totalCents, cur)}, ${com.midknightltd.signedfirst.logic.fmtDaysDelta(order.daysAdded)}",
                    style = Type.moneyBig,
                    textAlign = TextAlign.Center,
                )
                Text(S("signed.by", "name" to sig.signerName), style = Type.noteBody, textAlign = TextAlign.Center)
                Perforation()
                Row(horizontalArrangement = Arrangement.spacedBy(Tokens.pad), verticalAlignment = Alignment.CenterVertically) {
                    AppIcon("mobile", tint = Tokens.ink)
                    Text(signedSaveLine(core, workspace, order.id), style = Type.body, textAlign = TextAlign.Center, modifier = Modifier.weight(1f, fill = false))
                }
                if (job?.contractCents != null) Text(S("signed.jobNow", "money" to Fmt.money(core.jobNowCents(job), cur)), style = Type.approval, textAlign = TextAlign.Center)
                Text(S("signed.recordCode", "code" to com.midknightltd.signedfirst.logic.recordCode(sig.recordHash)), style = Type.monoSmall, textAlign = TextAlign.Center)
            }
        }

        val context = LocalContext.current
        var making by remember { mutableStateOf(false) }
        var pdfFailed by remember { mutableStateOf(false) }
        PaperButton(
            text = if (making) S("signed.makingPdf") else S("signed.share"),
            onClick = {
                making = true
                pdfFailed = !core.shareOrderPdf(context, order)
                making = false
            },
            icon = "ios_share",
            enabled = !making,
            fullWidth = true,
            tag = "signed-sharePdf",
        )
        if (pdfFailed) ErrorLine(S("signed.pdfFailed"))
        // Side by side while both fit; at a large text size the second goes under the first, so no word breaks.
        @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
        androidx.compose.foundation.layout.FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(Tokens.gap),
        ) {
            PaperButton(text = S("signed.backToJob"), onClick = onDone, kind = PaperButtonKind.Text, tag = "signed-done")
            PaperButton(text = S("signed.newExtra"), onClick = { onNewExtra(order.jobId) }, kind = PaperButtonKind.Text, tag = "signed-newExtra")
        }
    }
}

/** Spec 3.11 save line, from this order's newest journal entry (web: sign.tsx syncLine). */
private fun signedSaveLine(core: Core, w: com.midknightltd.signedfirst.data.Workspace, orderId: String): String {
    val e = w.journal.values.filter { it.target.endsWith("/orders/$orderId") }.maxByOrNull { it.createdAt }
    return when {
        e?.state == "synced" -> S("signed.synced")
        e?.state == "conflict" || e?.state == "failed" -> S("signed.conflict")
        !core.online -> S("signed.offline")
        else -> S("signed.syncing")
    }
}

// 3.12 Signed extra (read only; also refused and void; web: sign.tsx SignedExtra)
@Composable
fun SignedExtraScreen(
    core: Core,
    orderId: String,
    onNavigate: (ScreenDest) -> Unit,
    onBack: () -> Unit,
) {
    val workspace by core.workspace.collectAsState()
    val order = workspace.orders[orderId]
    var verifyResult by remember { mutableStateOf<Boolean?>(null) }
    var menu by remember { mutableStateOf(false) }
    var showVoidDialog by remember { mutableStateOf(false) }
    var voidSpan by remember { mutableStateOf<com.midknightltd.signedfirst.data.Span?>(null) }
    var voidReason by remember { mutableStateOf("") }
    var askMissed by remember { mutableStateOf<com.midknightltd.signedfirst.data.MissedRecord?>(null) }
    var making by remember { mutableStateOf(false) }
    var pdfFailed by remember { mutableStateOf(false) }
    val context = LocalContext.current

    ScreenScaffold(title = order?.displayLabel ?: S("extra.error"), onBack = onBack) {
        if (order == null) {
            ErrorLine(S("extra.error"))
            PaperButton(text = S("common.tryAgain"), onClick = { core.reload() }, fullWidth = true, tag = "extra-retry")
            return@ScreenScaffold
        }
        if (order.status == "draft") {
            androidx.compose.runtime.LaunchedEffect(order.id) { onNavigate(ScreenDest.PriceCard(order.id)) }
            return@ScreenScaffold
        }
        val cur = order.rates.currency
        val sig = order.signature

        val chip = when (order.status) {
            "signed" -> sig?.let { S("job.status.signed", "time" to Fmt.timeText(it.signedAtDevice, it.signedZoneOffsetMinutes), "date" to Fmt.dateText(it.signedAtDevice)) } ?: S("job.status.void")
            "declined" -> S("job.status.declined")
            else -> S("job.status.void")
        }
        // The chip and the menu share a row; at a large text size the menu goes under the chip, so the chip keeps its words.
        TitleAside(
            title = { m -> Box(m) { StatusPill(status = order.status, text = chip) } },
            aside = {
                if (order.status != "void") {
                    Box {
                        PaperButton(text = "⋯", onClick = { menu = true }, kind = PaperButtonKind.Text, tag = "extra-more", spoken = order.displayLabel)
                        ThemedMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            if (order.status == "signed") {
                                androidx.compose.material3.DropdownMenuItem(
                                    text = { Text(S("extra.replace"), style = Type.body) },
                                    onClick = {
                                        menu = false
                                        core.telemetry.log("replace_start")
                                        core.replaceDraft(order)?.let { onNavigate(ScreenDest.PriceCard(it.id)) }
                                    },
                                    modifier = Modifier.testTag("btn:extra-replace"),
                                )
                                androidx.compose.material3.DropdownMenuItem(
                                    text = { Text(S("extra.void"), style = Type.body.copy(color = Tokens.stamp)) },
                                    onClick = { menu = false; voidSpan = core.telemetry.begin("void"); voidReason = ""; showVoidDialog = true },
                                    modifier = Modifier.testTag("btn:extra-void"),
                                )
                            }
                            if (order.status == "declined") {
                                androidx.compose.material3.DropdownMenuItem(
                                    text = { Text(S("extra.newDraft"), style = Type.body) },
                                    onClick = {
                                        menu = false
                                        core.replaceDraft(order)?.let { onNavigate(ScreenDest.PriceCard(it.id)) }
                                    },
                                    modifier = Modifier.testTag("btn:extra-remake"),
                                )
                            }
                        }
                    }
                }
            },
        )

        when (order.status) {
            "void" -> {
                val replaced = order.replacedBy?.takeIf { it.isNotBlank() }?.let { " " + S("extra.replacedBy", "label" to it) } ?: ""
                ErrorLine(S("extra.voidReason", "reason" to (order.voidReason ?: "")) + replaced)
            }
            "declined" -> order.declinedAtDevice?.let { at ->
                Text(S("extra.refusedAt", "time" to Fmt.timeText(at, isoOffsetMinutes(at)), "date" to Fmt.dateText(at)), style = Type.bodyStrong)
            }
        }

        if (sig != null) {
            StampBox(text = S("signed.stamp"), subtext = "${Fmt.timeText(sig.signedAtDevice, sig.signedZoneOffsetMinutes)}, ${Fmt.dateText(sig.signedAtDevice)}")
            Text(S("signed.by", "name" to sig.signerName), style = Type.body)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(S("signed.recordCode", "code" to com.midknightltd.signedfirst.logic.recordCode(sig.recordHash)), style = Type.monoSmall, modifier = Modifier.weight(1f))
                PaperButton(text = S("extra.verify"), onClick = { verifyResult = core.verify(order) }, kind = PaperButtonKind.Text, tag = "extra-verify")
            }
            verifyResult?.let { ok ->
                Text(if (ok) S("extra.matches") else S("extra.noMatch"), style = Type.label.copy(color = if (ok) Tokens.pencil else Tokens.stamp))
                Hint(S("extra.verifyNote"))
            }
        }

        ReadOnlyLines(order.lines, cur)
        PriceRows(order)
        Text(S("pdf.daysAdded", "n" to com.midknightltd.signedfirst.logic.daysPhrase(order.daysAdded)), style = Type.body)

        order.withDraftNote().note?.let { note ->
            PaperCard {
                // The heading and who wrote it; at a large text size the chip goes under the heading, on one line.
                TitleAside(
                    title = { m -> Text(S("card.forClient"), style = Type.label, modifier = m) },
                    aside = { SourceChip(source = note.introSource) },
                )
                Text(note.text, style = Type.body)
            }
        }
        if (sig != null) SignaturePad(strokes = sig.strokes, live = false)
        // Spec 3.12: the checks strip; the contract chip opens the same card sheet as the draft, for the signed order.
        var showClause by remember { mutableStateOf(false) }
        if (order.status == "signed") {
            ChecksStrip(core = core, order = order, readerQuota = false, onDetails = {}, onMissed = { askMissed = it }, onClause = { showClause = true })
        }
        if (showClause) ClauseSheet(core = core, order = order, onClose = { showClause = false })

        PaperButton(
            text = if (making) S("signed.makingPdf") else S("signed.share"),
            onClick = { making = true; pdfFailed = !core.shareOrderPdf(context, order); making = false },
            enabled = !making,
            fullWidth = true,
            tag = "extra-sharePdf",
        )
        if (pdfFailed) ErrorLine(S("signed.pdfFailed"))

        if (showVoidDialog) {
            ThemedDialog(
                onDismissRequest = { voidSpan?.end("cancelled"); showVoidDialog = false },
                title = { Text(S("extra.void"), style = Type.title) },
                text = {
                    SFField(label = S("extra.why"), value = voidReason, onValueChange = { voidReason = it.take(120) }, limit = 120, tag = "voidWhy")
                },
                confirmButton = {
                    PaperButton(
                        text = S("extra.voidIt"),
                        onClick = {
                            if (voidReason.trim().isNotEmpty() && core.voidOrder(order, voidReason.trim())) {
                                voidSpan?.end("success")
                                showVoidDialog = false
                            }
                        },
                        kind = PaperButtonKind.Danger,
                        enabled = voidReason.trim().isNotEmpty(),
                        tag = "extra-confirmVoid",
                    )
                },
                dismissButton = {
                    PaperButton(text = S("extra.keepIt"), onClick = { voidSpan?.end("cancelled"); showVoidDialog = false }, kind = PaperButtonKind.Secondary, tag = "extra-cancelVoid")
                },
                containerColor = Tokens.paper,
                shape = RoundedCornerShape(Tokens.corner),
            )
        }
        askMissed?.let { m ->
            ConfirmDialog(
                text = S("reader.missed", "item" to m.item), detail = "\"${m.quote}\"",
                yes = S("reader.startNew"), no = S("reader.notNeeded"),
                onYes = { askMissed = null; onNavigate(ScreenDest.Ask(jobId = order.jobId, prefill = m.quote)) },
                onNo = {
                    askMissed = null
                    order.secondReader?.let { sr -> core.saveOrder(order.copy(secondReader = sr.copy(status = "seen")), bumpRevision = false) }
                },
                onDismiss = { askMissed = null },
            )
        }
    }
}

/** The lines and their materials, read only (Sign and Signed extra; web: sign.tsx LinesReadOnly). */
@Composable
private fun ReadOnlyLines(lines: List<com.midknightltd.signedfirst.logic.Line>, cur: String) {
    PaperCard(stripe = true) {
        lines.forEach { l ->
            // The words and the amount side by side; at a large text size the amount goes under the words.
            TitleAside(
                title = { mod ->
                    Column(mod) {
                        Text(l.work, style = Type.rowName)
                        Text(
                            if (l.needsQuantity()) S("line.qty") else S(
                                "card.lineSub",
                                "qty" to com.midknightltd.signedfirst.logic.fmtQty(l.qtyMilli, l.unit),
                                "hours" to (l.minutes?.let { com.midknightltd.signedfirst.logic.fmtHours(it) } ?: ""),
                                "trade" to S("trade.${l.trade}"),
                            ),
                            style = Type.small,
                        )
                        l.materials.forEach { m ->
                            Text(
                                materialText(m, cur, ""),
                                style = Type.small,
                            )
                        }
                    }
                },
                aside = {
                    val c = l.calc?.lineCents
                    if (!l.needsQuantity() && c != null) Text(if (l.credit) Fmt.delta(-kotlin.math.abs(c), cur) else Fmt.money(c, cur), style = Type.money)
                },
            )
        }
    }
}

/** The offset at the end of an ISO time ("-04:00" is -240). */
private fun isoOffsetMinutes(iso: String): Int {
    val m = Regex("([+-])(\\d{2}):(\\d{2})$").find(iso) ?: return 0
    val v = m.groupValues[2].toInt() * 60 + m.groupValues[3].toInt()
    return if (m.groupValues[1] == "-") -v else v
}
