package com.midknightltd.signedfirst.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.midknightltd.signedfirst.data.Core
import com.midknightltd.signedfirst.data.PreviewAnswer
import com.midknightltd.signedfirst.data.SheetRequest
import com.midknightltd.signedfirst.data.Span
import com.midknightltd.signedfirst.data.begin

internal val FEATURE_TITLE = mapOf(
    "scope_draft" to "feature.draft",
    "second_reader" to "feature.second_reader",
    "clause_cards" to "feature.clause",
    "job_summary" to "feature.job_summary",
)

/** The event's feature word for payload_edit (shared/tables/events.json). */
private fun eventFeature(f: String) = when (f) {
    "scope_draft" -> "draft"
    "clause_cards" -> "clause"
    "job_summary" -> "job_summary"
    else -> "second_reader"
}

/**
 * The preview sheet (spec 3.11, web ui/app.tsx PreviewBody): the exact words a cloud call would send, with Send, Edit
 * words, Use this device and Do it by hand. Nothing goes up until Send.
 */
@Composable
fun PreviewSheet(core: Core, req: SheetRequest) {
    ThemedDialog(
        onDismissRequest = { req.answer.complete(PreviewAnswer("cancel")) },
        modifier = Modifier.testTag("sheet:preview"),
        title = { Text(S("preview.title"), style = Type.title) },
        text = { PreviewBody(core, req) },
        confirmButton = {},
        containerColor = Tokens.paper,
        shape = RoundedCornerShape(Tokens.corner),
    )
}

/** The sheet's body: its own composable so a screen test can drive it without the dialog window. */
@Composable
fun PreviewBody(core: Core, req: SheetRequest) {
    val ask = req.ask
    var words by remember(req) { mutableStateOf(ask.words) }
    var editing by remember(req) { mutableStateOf(false) }
    var always by remember(req) { mutableStateOf(false) }
    var showInstructions by remember(req) { mutableStateOf(false) }
    val edit = remember(req) { arrayOfNulls<Span>(1) }
    val feature = eventFeature(ask.feature)
    DisposableEffect(req) { onDispose { edit[0]?.end("cancelled", mapOf("feature" to feature)) } }

    fun close(decision: String) {
        val changed = words != ask.words
        edit[0]?.end(if (decision == "send" && changed) "success" else "cancelled", mapOf("feature" to feature))
        edit[0] = null
        req.answer.complete(PreviewAnswer(decision, words.takeIf { changed }, always))
    }

    val input = if (editing || words == ask.words || ask.words.isEmpty()) ask.input else ask.input.replace(ask.words, words)
    val bytes = (ask.instructions + input).toByteArray(Charsets.UTF_8).size

    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(Tokens.gap),
    ) {
        Text(S(FEATURE_TITLE[ask.feature] ?: "feature.draft"), style = Type.small)
        if (ask.words.isNotEmpty()) {
            if (editing) {
                SFField(
                    label = S("preview.words"),
                    value = words,
                    onValueChange = { words = it.take(600) },
                    limit = 600,
                    singleLine = false,
                    tag = "previewWords",
                )
            } else {
                Text(S("preview.words"), style = Type.bodyStrong)
                Text(words, style = Type.monoSmall, modifier = Modifier.testTag("preview-words"))
            }
        }
        PaperButton(
            text = S("preview.instructions"),
            onClick = { showInstructions = !showInstructions },
            kind = PaperButtonKind.Text,
            tag = "preview-instructions",
        )
        if (showInstructions) {
            Text(ask.instructions, style = Type.monoSmall)
            Text(input, style = Type.monoSmall)
        }
        Hint("${S("preview.shape")}: ${ask.schemaId}. ${S("preview.bytes", "n" to bytes)}")
        // Only a feature that may be remembered has the standing yes (spec 16 C2, lines 1683-1686, 3803, 3981).
        if (core.whatGoesUp.canRemember(ask.feature)) SwitchRow(label = S("preview.always"), checked = always, onCheckedChange = { always = it }, tag = "previewAlways")
        PaperButton(
            text = S("preview.send"),
            onClick = { close("send") },
            enabled = !(ask.words.isNotEmpty() && words.trim().isEmpty()),
            fullWidth = true,
            tag = "preview-send",
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Tokens.gap)) {
            if (ask.words.isNotEmpty()) {
                PaperButton(
                    text = if (editing) S("common.done") else S("preview.edit"),
                    onClick = {
                        if (!editing && edit[0] == null) edit[0] = core.telemetry.begin("payload_edit")
                        editing = !editing
                    },
                    kind = PaperButtonKind.Secondary,
                    modifier = Modifier.weight(1f),
                    tag = "preview-edit",
                )
            }
            if (ask.deviceReady) {
                PaperButton(
                    text = S("preview.useDevice"),
                    onClick = { close("device") },
                    kind = PaperButtonKind.Secondary,
                    modifier = Modifier.weight(1f),
                    tag = "preview-device",
                )
            }
        }
        PaperButton(
            text = S("preview.byHand"),
            onClick = { close("hand") },
            kind = PaperButtonKind.Text,
            fullWidth = true,
            tag = "preview-byHand",
        )
    }
}

/** "For adults using this for work. Are you 18 or older?" (spec 3.18, R G13). Closing it is No. */
@Composable
fun AgeSheet(req: kotlinx.coroutines.CompletableDeferred<Boolean>) {
    ThemedDialog(
        onDismissRequest = { req.complete(false) },
        modifier = Modifier.testTag("sheet:age"),
        text = { Text(S("models.age"), style = Type.body) },
        confirmButton = { PaperButton(text = S("common.yes"), onClick = { req.complete(true) }, tag = "age-yes") },
        dismissButton = { PaperButton(text = S("common.no"), onClick = { req.complete(false) }, kind = PaperButtonKind.Secondary, tag = "age-no") },
        containerColor = Tokens.paper,
        shape = RoundedCornerShape(Tokens.corner),
    )
}
