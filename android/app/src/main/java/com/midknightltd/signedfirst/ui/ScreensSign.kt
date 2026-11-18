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
import com.midknightltd.signedfirst.data.SigningSession
import com.midknightltd.signedfirst.data.replaceDraft
import com.midknightltd.signedfirst.data.sign
import com.midknightltd.signedfirst.data.jobNowCents
import com.midknightltd.signedfirst.data.waitingCount
import com.midknightltd.signedfirst.data.title
import com.midknightltd.signedfirst.data.verify
import com.midknightltd.signedfirst.data.voidOrder
import com.midknightltd.signedfirst.logic.Stroke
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
    val canSign = signOn(name = signerName.trim(), declared = declared, strokesOk = strokesOk) && !once

    ScreenScaffold(title = snap.displayLabel, onBack = onBack) {
        if (order == null) {
            ErrorLine(S("job.error"))
            return@ScreenScaffold
        }
        if (order.status == "draft" && order.draftRevision != session.draftRevision) {
            ErrorLine(S("sign.edited"))
            PaperButton(text = S("common.back"), onClick = onBack, fullWidth = true, tag = "sign-edited-back")
            return@ScreenScaffold
        }
        if (order.status != "draft") return@ScreenScaffold

        Text(snap.businessName, style = Type.label)
        session.replacesLabel?.let { Text(S("sign.replaces", "label" to it), style = Type.bodyStrong) }
        Text(snap.noteText, style = Type.title)
        Text(
            Fmt.delta(snap.totals.totalCents, cur),
            style = Type.moneyLarge,
            modifier = Modifier.semantics { contentDescription = com.midknightltd.signedfirst.logic.moneySentence(snap.totals.totalCents, cur) },
        )
        Text(com.midknightltd.signedfirst.logic.fmtDaysDelta(snap.daysAdded), style = Type.heading)

        PaperCard(wash = true) {
            snap.lines.forEach { l ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Tokens.gap)) {
                    Column(Modifier.weight(1f)) {
                        Text(l.work, style = Type.bodyStrong)
                        Text(
                            S(
                                "card.lineSub",
                                "qty" to com.midknightltd.signedfirst.logic.fmtQty(l.qtyMilli, l.unit),
                                "hours" to (l.minutes?.let { com.midknightltd.signedfirst.logic.fmtHours(it) } ?: ""),
                                "trade" to S("trade.${l.trade}"),
                            ),
                            style = Type.small,
                        )
                        l.materials.forEach { m ->
                            val q = com.midknightltd.signedfirst.logic.fmtQty(m.qtyMilli, m.unit)
                            Text(
                                if (m.clientSupplies) S("card.materialClient", "name" to m.name, "qty" to q)
                                else S("card.materialPriced", "name" to m.name, "qty" to q, "money" to (m.unitPriceCents?.let { Fmt.money(it, cur) } ?: "")),
                                style = Type.small,
                            )
                        }
                    }
                    val c = l.calc?.lineCents
                    if (c != null) Text(if (l.credit) Fmt.delta(-kotlin.math.abs(c), cur) else Fmt.money(c, cur), style = Type.body)
                }
            }
        }

        Text(snap.approvalText, style = Type.bodyStrong)
        SFCheckbox(checked = declared, onCheckedChange = { declared = it }, label = S("sign.notStarted"), tag = "check:declared")
        SFField(label = S("sign.name"), value = signerName, onValueChange = { signerName = it.take(80) }, limit = 80, tag = "signerName")

        SignaturePad(
            strokes = strokes,
            onStrokesChanged = { strokes = it; failed = false },
            live = true,
            modifier = Modifier.testTag("signature-pad"),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Tokens.gap)) {
            PaperButton(text = S("sign.clear"), onClick = { strokes = emptyList() }, kind = PaperButtonKind.Secondary, tag = "sign-clear")
            Spacer(Modifier.weight(1f))
            PaperButton(
                text = S("sign.sign"),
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
                tag = "sign-accept",
            )
        }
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
) {
    val workspace by core.workspace.collectAsState()
    val order = workspace.orders[orderId]

    ScreenScaffold(title = order?.displayLabel ?: S("signed.stamp"), onBack = onDone) {
        val sig = order?.signature
        if (order == null || sig == null) {
            ErrorLine(S("job.error"))
            return@ScreenScaffold
        }
        val cur = order.rates.currency
        val job = workspace.jobs[order.jobId]
        Column(
            Modifier.fillMaxWidth().padding(vertical = Tokens.hero),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Tokens.edge),
        ) {
            StampBox(
                text = S("signed.stamp"),
                subtext = "${Fmt.timeText(sig.signedAtDevice, sig.signedZoneOffsetMinutes)}, ${Fmt.dateText(sig.signedAtDevice)}",
            )
            Text("${Fmt.delta(order.totals.totalCents, cur)}, ${com.midknightltd.signedfirst.logic.fmtDaysDelta(order.daysAdded)}", style = Type.moneyLarge)
            Text(S("signed.by", "name" to sig.signerName), style = Type.title)
            Perforation()
            Text(signedSaveLine(core, workspace, order.id), style = Type.body)
            if (job?.contractCents != null) Text(S("signed.jobNow", "money" to Fmt.money(core.jobNowCents(job), cur)), style = Type.bodyStrong)
            Text(S("signed.recordCode", "code" to com.midknightltd.signedfirst.logic.recordCode(sig.recordHash)), style = Type.monoSmall)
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
            enabled = !making,
            fullWidth = true,
            tag = "signed-sharePdf",
        )
        if (pdfFailed) ErrorLine(S("signed.pdfFailed"))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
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

// 3.12 Signed Extra (read-only, refused, void)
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
    var showVoidDialog by remember { mutableStateOf(false) }
    var voidSpan by remember { mutableStateOf<com.midknightltd.signedfirst.data.Span?>(null) }
    var voidReason by remember { mutableStateOf("") }

    ScreenScaffold(
        title = order?.let { core.title(it) } ?: S("home.newExtra"),
        onBack = onBack,
        syncWords = core.syncWords(),
        online = core.online,
        waitingCount = core.waitingCount,
    ) {
        if (order == null) {
            ErrorLine(S("job.error"))
            return@ScreenScaffold
        }

        when (order.status) {
            "signed" -> {
                StampBox(
                    text = S("signed.stamp"),
                    subtext = order.signature?.let { Fmt.dateText(it.signedAtDevice) },
                )

                PaperCard {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PaperButton(
                            text = S("extra.verify"),
                            onClick = { verifyResult = core.verify(order) },
                            kind = PaperButtonKind.Text,
                            tag = "extra-verify",
                        )
                    }
                    if (verifyResult != null) {
                        val msg = if (verifyResult == true) S("extra.matches") else S("extra.noMatch")
                        Text(msg, style = Type.label.copy(color = if (verifyResult == true) Tokens.pencil else Tokens.stamp))
                        Hint(S("extra.verifyNote"))
                    }
                }

                // Render signature
                order.signature?.let { sig ->
                    SectionTitle(S("sign.boxLabel"))
                    SignaturePad(strokes = sig.strokes, live = false)
                    Text(S("signed.by", "name" to sig.signerName), style = Type.small)
                }

                val context = LocalContext.current
                var pdfFailed by remember { mutableStateOf(false) }
                PaperButton(
                    text = S("signed.share"),
                    onClick = { pdfFailed = !core.shareOrderPdf(context, order) },
                    kind = PaperButtonKind.Secondary,
                    fullWidth = true,
                    tag = "extra-sharePdf",
                )
                if (pdfFailed) ErrorLine(S("signed.pdfFailed"))

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Tokens.gap),
                ) {
                    PaperButton(
                        text = S("extra.replace"),
                        onClick = {
                            core.telemetry.log("replace_start")
                            val next = core.replaceDraft(order)
                            if (next != null) {
                                onNavigate(ScreenDest.PriceCard(next.id))
                            }
                        },
                        kind = PaperButtonKind.Secondary,
                        modifier = Modifier.weight(1f),
                        tag = "extra-replace",
                    )
                    PaperButton(
                        text = S("extra.void"),
                        onClick = { voidSpan = core.telemetry.begin("void"); showVoidDialog = true },
                        kind = PaperButtonKind.Danger,
                        modifier = Modifier.weight(1f),
                        tag = "extra-void",
                    )
                }
            }
            "declined" -> {
                StampBox(text = S("job.status.declined"))
                val at = order.declinedAtDevice ?: order.askedOn
                Text(S("extra.refusedAt", "time" to Fmt.timeText(at), "date" to Fmt.dayText(at)), style = Type.body)

                PaperButton(
                    text = S("extra.newDraft"),
                    onClick = {
                        core.telemetry.log("replace_start")
                        val next = core.replaceDraft(order)
                        if (next != null) {
                            onNavigate(ScreenDest.PriceCard(next.id))
                        }
                    },
                    fullWidth = true,
                    tag = "extra-remake",
                )
            }
            "void" -> {
                StampBox(text = S("job.status.void"))
                Text(S("extra.voidReason", "reason" to (order.voidReason ?: "")), style = Type.body)
                if (!order.replacedBy.isNullOrEmpty()) {
                    Text(S("extra.replacedBy"), style = Type.small)
                }
            }
        }

        // Void Dialog
        if (showVoidDialog) {
            PaperCard(wash = true) {
                SectionTitle(S("extra.void"))
                SFField(
                    label = S("extra.why"),
                    value = voidReason,
                    onValueChange = { voidReason = it },
                    limit = 120,
                    tag = "voidWhy",
                )
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Tokens.gap),
                ) {
                    PaperButton(
                        text = S("extra.voidIt"),
                        onClick = {
                            if (voidReason.trim().isNotEmpty()) {
                                core.voidOrder(order, voidReason.trim())
                                voidSpan?.end("success")
                                showVoidDialog = false
                            }
                        },
                        kind = PaperButtonKind.Danger,
                        modifier = Modifier.weight(1f),
                        enabled = voidReason.trim().isNotEmpty(),
                        tag = "extra-confirmVoid",
                    )
                    PaperButton(
                        text = S("common.keep"),
                        onClick = { voidSpan?.end("cancelled"); showVoidDialog = false },
                        kind = PaperButtonKind.Secondary,
                        modifier = Modifier.weight(1f),
                        tag = "extra-cancelVoid",
                    )
                }
            }
        }
    }
}
