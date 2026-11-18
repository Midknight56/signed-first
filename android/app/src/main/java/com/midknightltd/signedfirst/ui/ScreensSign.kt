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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.midknightltd.signedfirst.data.begin
import com.midknightltd.signedfirst.data.Core
import com.midknightltd.signedfirst.data.SigningSession
import com.midknightltd.signedfirst.data.replaceDraft
import com.midknightltd.signedfirst.data.sign
import com.midknightltd.signedfirst.data.waitingCount
import com.midknightltd.signedfirst.data.title
import com.midknightltd.signedfirst.data.verify
import com.midknightltd.signedfirst.data.voidOrder
import com.midknightltd.signedfirst.logic.Stroke
import com.midknightltd.signedfirst.logic.signOn
import com.midknightltd.signedfirst.logic.strokesPass
import com.midknightltd.signedfirst.logic.strokesValid

// 3.10 Sign (the client's screen)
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

    var strokes by remember { mutableStateOf<List<Stroke>>(emptyList()) }
    var signerName by remember { mutableStateOf("") }
    var declared by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val strokesOk = remember(strokes) { strokesValid(strokes) && strokesPass(strokes) }
    val canSign = remember(signerName, declared, strokesOk) {
        signOn(name = signerName.trim(), declared = declared, strokesOk = strokesOk)
    }

    ScreenScaffold(
        title = session.core.displayLabel,
        onBack = onBack,
        syncWords = core.syncWords(),
        online = core.online,
        waitingCount = core.waitingCount,
    ) {
        if (order == null) {
            ErrorLine(S("job.error"))
            return@ScreenScaffold
        }

        // Business & Job header
        PaperCard {
            Text(session.core.businessName, style = Type.bodyStrong)
            Text(session.core.jobName, style = Type.heading)
            Text(session.core.approvalText, style = Type.body)
        }

        // Lines and total summary
        PaperCard(wash = true) {
            order.lines.forEach { line ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(line.work, style = Type.small, modifier = Modifier.weight(1f))
                    Text(Fmt.money(line.calc?.lineCents ?: 0L, order.rates.currency), style = Type.small)
                }
            }
            Perforation()
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(S("card.total"), style = Type.heading)
                Text(Fmt.delta(order.totals.totalCents, order.rates.currency), style = Type.heading)
            }
            if (order.daysAdded > 0L) {
                Text(S("pdf.daysAdded", "n" to order.daysAdded), style = Type.small)
            }
        }

        // Work not started declaration
        SFCheckbox(
            checked = declared,
            onCheckedChange = { declared = it },
            label = S("sign.notStarted"),
            tag = "check:declared",
        )

        // Signature box
        SectionTitle(S("sign.boxLabel"))
        SignaturePad(
            strokes = strokes,
            onStrokesChanged = { strokes = it },
            live = true,
            modifier = Modifier.testTag("signature-pad"),
        )

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            PaperButton(
                text = S("sign.clear"),
                onClick = { strokes = emptyList() },
                kind = PaperButtonKind.Text,
                tag = "sign-clear",
            )
        }

        SFField(
            label = S("sign.name"),
            value = signerName,
            onValueChange = { signerName = it },
            limit = 80,
            tag = "signerName",
        )

        if (error != null) {
            ErrorLine(error!!)
        }

        PaperButton(
            text = S("sign.sign"),
            onClick = {
                if (!canSign) return@PaperButton
                val signed = core.sign(session, signerName.trim(), strokes)
                signSpan?.end("success", mapOf("signal" to if (core.online) "online" else "offline"))
                if (signed.revisionOf != null) core.telemetry.log("replace_done", mapOf("outcome" to "success"))
                onSigned(signed.id)
            },
            enabled = canSign,
            fullWidth = true,
            tag = "sign-accept",
        )
    }
}

// 3.11 Signed
@Composable
fun SignedScreen(
    core: Core,
    orderId: String,
    onDone: () -> Unit,
) {
    val workspace by core.workspace.collectAsState()
    val order = workspace.orders[orderId]

    ScreenScaffold(
        title = order?.displayLabel ?: S("signed.stamp"),
        onBack = onDone,
        syncWords = core.syncWords(),
        online = core.online,
        waitingCount = core.waitingCount,
    ) {
        if (order == null || order.signature == null) {
            ErrorLine(S("job.error"))
            return@ScreenScaffold
        }

        Column(
            Modifier
                .fillMaxWidth()
                .padding(vertical = Tokens.hero),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Tokens.edge),
        ) {
            StampBox(
                text = S("signed.stamp"),
                subtext = Fmt.dateText(order.signature.signedAtDevice),
            )
            Text(
                text = S("signed.by", "name" to order.signature.signerName),
                style = Type.title,
            )
            Text(
                text = "${Fmt.dayText(order.signature.signedAtDevice)}, ${Fmt.timeText(order.signature.signedAtDevice, order.signature.signedZoneOffsetMinutes)}",
                style = Type.small,
            )
        }

        PaperCard {
            Text(S("signed.recordCode", "code" to order.signature.recordHash.take(12)), style = Type.monoSmall)
            Text(
                text = S("extra.verifyNote"),
                style = Type.small.copy(color = Tokens.inkSoft),
            )
        }

        val context = LocalContext.current
        var pdfFailed by remember { mutableStateOf(false) }
        PaperButton(
            text = S("signed.share"),
            onClick = { pdfFailed = !core.shareOrderPdf(context, order) },
            kind = PaperButtonKind.Secondary,
            fullWidth = true,
            tag = "signed-sharePdf",
        )
        if (pdfFailed) ErrorLine(S("signed.pdfFailed"))

        PaperButton(
            text = S("common.done"),
            onClick = onDone,
            fullWidth = true,
            tag = "signed-done",
        )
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
