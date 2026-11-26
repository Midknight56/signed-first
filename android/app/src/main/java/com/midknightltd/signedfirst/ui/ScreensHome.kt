package com.midknightltd.signedfirst.ui

import com.midknightltd.signedfirst.data.exportLedger
import com.midknightltd.signedfirst.logic.workWithUncountedMaterials
import com.midknightltd.signedfirst.logic.hasBlankQuantity
import androidx.compose.ui.platform.LocalContext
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.sp
import com.midknightltd.signedfirst.data.Core
import com.midknightltd.signedfirst.data.JobRecord
import com.midknightltd.signedfirst.data.OrderRecord
import com.midknightltd.signedfirst.data.canDelete
import com.midknightltd.signedfirst.data.deleteJob
import com.midknightltd.signedfirst.data.reopenJob
import com.midknightltd.signedfirst.data.closeJob
import com.midknightltd.signedfirst.data.jobNowCents
import com.midknightltd.signedfirst.data.rollup
import com.midknightltd.signedfirst.data.draftExtra
import com.midknightltd.signedfirst.data.makeDraft
import com.midknightltd.signedfirst.data.makeJob
import com.midknightltd.signedfirst.data.openJobs
import com.midknightltd.signedfirst.data.runJobSummary
import com.midknightltd.signedfirst.data.typeJobSummaryIntro
import com.midknightltd.signedfirst.data.saveJob
import com.midknightltd.signedfirst.data.splitClientLine
import kotlinx.coroutines.launch

// 3.4 Home
@Composable
fun HomeScreen(
    core: Core,
    onNavigate: (ScreenDest) -> Unit,
    onTab: (Tab) -> Unit,
) {
    val workspace by core.workspace.collectAsState()
    val loadError by core.loadError.collectAsState()
    val jobs = workspace.jobs.values.filter { it.status != "deleted" }.sortedByDescending { it.createdAt }
    val b = workspace.business
    val gate by core.gate.state.collectAsState()
    var pickJob by remember { mutableStateOf(false) }

    ScreenScaffold(
        title = S("home.title"),
        currentTab = Tab.HOME,
        onTab = onTab,
        syncWords = core.syncWords(),
        online = core.online,
        waitingCount = core.waitingNow(),
        lead = b?.businessName,
        bottomBarAction = {
            PaperButton(
                text = S("home.newExtra"),
                icon = "add",
                onClick = {
                    val open = core.openJobs()
                    when {
                        open.isEmpty() -> onNavigate(ScreenDest.JobEdit(jobId = null, thenAsk = true))
                        open.size == 1 -> onNavigate(ScreenDest.Ask(jobId = open.first().id))
                        // More than one open job: ask which (it went to the first one with no ask).
                        else -> pickJob = true
                    }
                },
                fullWidth = true,
                tag = "home-newExtra",
            )
        },
    ) {
        if (loadError) {
            // Spec 3.4 Error: the saved jobs could not be read.
            PaperCard(wash = true) {
                ErrorLine(S("err.load"))
                PaperButton(text = S("common.tryAgain"), onClick = { core.reload() }, kind = PaperButtonKind.Secondary, tag = "home-retry")
            }
            return@ScreenScaffold
        }
        (gate as? com.midknightltd.hybridkit.gate.GateState.Downloading)?.let { d ->
            val total = d.bytesTotal
            if (total != null && total > 0L) Text(S("home.downloading", "pct" to (d.bytesDownloaded * 100L / total).coerceIn(0L, 100L)), style = Type.small)
        }
        // The Jobs heading with New job beside it (the board); at large text the link drops under the heading.
        // "Jobs" and "New job" on one row while both fit, as the board draws them, also at a large text size; else the second
        // goes under the first.
        @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
        androidx.compose.foundation.layout.FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(S("home.jobs"), style = Type.title)
            PaperButton(
                text = S("home.newJob"),
                icon = "add",
                onClick = { onNavigate(ScreenDest.JobEdit(jobId = null, thenAsk = false)) },
                kind = PaperButtonKind.Text,
                tag = "home-newJob",
            )
        }
        if (pickJob) {
            ThemedDialog(
                onDismissRequest = { pickJob = false },
                title = { Text(S("home.pickJob"), style = Type.title) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(Tokens.gap)) {
                        core.openJobs().forEach { j ->
                            PaperButton(text = j.name, onClick = { pickJob = false; onNavigate(ScreenDest.Ask(jobId = j.id)) }, kind = PaperButtonKind.Secondary, fullWidth = true, tag = "pick-${j.id}")
                        }
                    }
                },
                confirmButton = {
                    PaperButton(text = S("home.newJob"), onClick = { pickJob = false; onNavigate(ScreenDest.JobEdit(jobId = null, thenAsk = true)) }, kind = PaperButtonKind.Text, tag = "pick-new")
                },
                containerColor = Tokens.paper,
                shape = RoundedCornerShape(Tokens.corner),
            )
        }

        if (jobs.isEmpty()) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = Tokens.emptyPad),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Tokens.gap),
            ) {
                BookDrawing()
                Text(S("home.empty"), style = Type.heading)
            }
        } else {
            jobs.forEach { job ->
                val r = core.rollup(job)
                PaperCard(onClick = { onNavigate(ScreenDest.JobLedger(job.id)) }, stripe = true) {
                    TitleAside(
                        title = { m -> NameText(job.name, style = Type.rowName, maxLines = 3, modifier = m) },
                        aside = { Text(Fmt.delta(r.signedTotalCents, job.currency), style = Type.money) },
                    )
                    if (!job.clientName.isNullOrEmpty()) {
                        Text(job.clientName, style = Type.meta)
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Tokens.gap)) {
                        androidx.compose.foundation.layout.FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(Tokens.pad), verticalArrangement = Arrangement.spacedBy(Tokens.pad)) {
                            if (r.signedCount > 0) Chip(text = S("home.signedCount", "n" to r.signedCount), style = ChipStyle.Pencil, icon = "check", tag = "job-signed-${job.id}")
                            if (r.draftCount > 0) Chip(text = S("home.draftCount", "n" to r.draftCount), style = ChipStyle.Copy, icon = "edit", tag = "job-drafts-${job.id}")
                            if (job.status == "closed") Chip(text = S("job.closed"), style = ChipStyle.Wash, tag = "job-closed-${job.id}")
                        }
                        AppIcon("chevron_right", tint = Tokens.inkSoft)
                    }
                }
            }
        }
    }
}

// 3.5 Job Edit
@Composable
fun JobEditScreen(
    core: Core,
    jobId: String?,
    thenAsk: Boolean,
    onDone: (String) -> Unit,
    onBack: () -> Unit,
) {
    val jobSpan = rememberSpan(core, "job_create", on = jobId == null)
    val workspace by core.workspace.collectAsState()
    val existing = jobId?.let { workspace.jobs[it] }

    var name by remember { mutableStateOf(existing?.name ?: "") }
    var paste by remember { mutableStateOf("") }
    var splitting by remember { mutableStateOf(false) }
    var nothingFilled by remember { mutableStateOf(false) }
    var leftOut by remember { mutableStateOf(emptyList<String>()) }
    // The fields the phone's model filled from the pasted line; each says so, as on the web (jobs.tsx).
    var filled by remember { mutableStateOf(emptySet<String>()) }
    var clientName by remember { mutableStateOf(existing?.clientName ?: "") }
    var siteAddress by remember { mutableStateOf(existing?.siteAddress ?: "") }
    var clientContact by remember { mutableStateOf(existing?.clientContact ?: "") }
    var contractCents by remember { mutableStateOf(existing?.contractCents) }
    var error by remember { mutableStateOf<String?>(null) }
    var askDelete by remember { mutableStateOf(false) }

    ScreenScaffold(
        title = if (existing == null) S("jobEdit.titleNew") else S("jobEdit.title"),
        onBack = onBack,
        syncWords = core.syncWords(),
        online = core.online,
        waitingCount = core.waitingNow(),
    ) {
        SFField(
            label = S("jobEdit.name"),
            value = name,
            onValueChange = { name = it; error = null },
            limit = 60,
            placeholder = S("jobEdit.namePlaceholder"),
            error = error,
            tag = "jobName",
        )
        val gate by core.gate.state.collectAsState()
        ReadModelNotice(core)
        if (gate is com.midknightltd.hybridkit.gate.GateState.Ready) {
            SFField(
                label = S("jobEdit.paste"),
                value = paste,
                onValueChange = {
                    paste = it
                    nothingFilled = false
                },
                limit = 200,
                tag = "jobPaste",
            )
            PaperButton(
                text = if (splitting) S("jobEdit.splitting") else S("jobEdit.split"),
                onClick = {
                    if (paste.trim().isNotEmpty()) {
                        splitting = true
                        nothingFilled = false
                        leftOut = emptyList()
                        core.env.scope.launch {
                            val res = core.splitClientLine(paste.trim())
                            splitting = false
                            paste = ""
                            leftOut = res?.leftOut.orEmpty()
                            if (res == null || res.nothingFilled) {
                                nothingFilled = true
                            } else {
                                val f = res.fields
                                val now = mutableSetOf<String>()
                                if (f.name.isNotEmpty()) { clientName = f.name; now += "client" }
                                if (f.siteAddress.isNotEmpty()) { siteAddress = f.siteAddress; now += "site" }
                                val contact = f.phone.ifEmpty { f.email }
                                if (contact.isNotEmpty()) { clientContact = contact; now += "contact" }
                                filled = now
                            }
                        }
                    }
                },
                enabled = !splitting && paste.trim().isNotEmpty(),
                fullWidth = true,
                tag = "job-split",
            )
            if (nothingFilled) {
                Hint(S("jobEdit.nothingFilled"))
            }
            leftOut.forEach { Hint(S("jobEdit.omitted.$it")) }
        }
        SFField(
            label = S("jobEdit.client"),
            value = clientName,
            onValueChange = { clientName = it },
            limit = 80,
            tag = "clientName",
        )
        if ("client" in filled) SourceChip(source = "ON_DEVICE", tag = "filled-client")
        SFField(
            label = S("jobEdit.site"),
            value = siteAddress,
            onValueChange = { siteAddress = it },
            limit = 120,
            tag = "siteAddress",
        )
        if ("site" in filled) SourceChip(source = "ON_DEVICE", tag = "filled-site")
        SFField(
            label = S("jobEdit.contact"),
            value = clientContact,
            onValueChange = { clientContact = it },
            limit = 80,
            tag = "clientContact",
        )
        if ("contact" in filled) SourceChip(source = "ON_DEVICE", tag = "filled-contact")
        SFMoneyField(
            label = S("jobEdit.contract"),
            cents = contractCents,
            onCentsChange = { contractCents = it },
            currency = existing?.currency ?: core.business?.currency ?: "CAD",
            tag = "contractCents",
        )

        val bizCur = core.business?.currency
        if (existing != null && bizCur != null && existing.currency != bizCur) {
            Hint(S("jobEdit.currency", "currency" to existing.currency))
        }

        PaperButton(
            text = S("common.save"),
            onClick = {
                if (name.trim().isEmpty()) {
                    error = S("jobEdit.nameError")
                    return@PaperButton
                }
                val cur = existing?.currency ?: core.business?.currency ?: "CAD"
                val job = if (existing == null) {
                    core.makeJob(
                        name = name.trim(),
                        clientName = clientName.trim(),
                        siteAddress = siteAddress.trim(),
                        clientContact = clientContact.trim(),
                        contractCents = contractCents,
                    )
                } else {
                    val updated = existing.copy(
                        name = name.trim(),
                        clientName = clientName.trim().ifEmpty { null },
                        siteAddress = siteAddress.trim().ifEmpty { null },
                        clientContact = clientContact.trim().ifEmpty { null },
                        contractCents = contractCents,
                    )
                    core.saveJob(updated)
                    updated
                }
                if (job != null) {
                    jobSpan?.end("success")
                    onDone(job.id)
                }
            },
            fullWidth = true,
            tag = "job-save",
        )

        if (existing != null && core.canDelete(existing)) {
            PaperButton(
                text = S("jobEdit.delete"),
                onClick = { askDelete = true },
                kind = PaperButtonKind.Danger,
                fullWidth = true,
                tag = "job-delete",
            )
        }
        if (askDelete && existing != null) {
            ConfirmDialog(
                text = S("jobEdit.deleteConfirm"), yes = S("common.delete"), no = S("common.keep"), danger = true,
                onYes = { askDelete = false; core.deleteJob(existing); onBack() },
                onNo = { askDelete = false },
            )
        }
    }
}

// 3.6 Job Ledger
@Composable
fun JobLedgerScreen(
    core: Core,
    jobId: String,
    onNavigate: (ScreenDest) -> Unit,
    onBack: () -> Unit,
    onTab: ((Tab) -> Unit)? = null,
) {
    val workspace by core.workspace.collectAsState()
    val job = workspace.jobs[jobId]
    val orders = workspace.ordersOf(jobId).sortedByDescending { it.number }
    val signedCount = orders.count { it.status == "signed" }
    var writingSummary by remember { mutableStateOf(false) }
    var summaryError by remember(jobId) { mutableStateOf<String?>(null) }
    var summaryEdit by remember(jobId) { mutableStateOf<String?>(null) }
    val writeSummary: () -> Unit = {
        writingSummary = true
        summaryError = null
        core.env.scope.launch {
            try {
                summaryError = core.runJobSummary(jobId)
            } finally {
                writingSummary = false
            }
        }
        Unit
    }
    var exporting by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }

    ScreenScaffold(
        title = job?.name ?: S("ledger.title"),
        onBack = onBack,
        syncWords = core.syncWords(),
        online = core.online,
        waitingCount = core.waitingNow(),
        currentTab = if (onTab != null) Tab.HOME else null,
        onTab = onTab,
    ) {
        if (job == null) {
            ErrorLine(S("job.error"))
            PaperButton(text = S("common.tryAgain"), onClick = { core.reload() }, fullWidth = true, tag = "job-retry")
            return@ScreenScaffold
        }
        val r = core.rollup(job)
        PaperCard(stripe = true) {
            // The client and the ... menu in the head of the sheet, then a dotted rule (the board).
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(Tokens.gap)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Tokens.nudge)) {
                    if (!job.clientName.isNullOrEmpty()) NameText(job.clientName, style = Type.rowName)
                    if (!job.siteAddress.isNullOrEmpty()) Text(job.siteAddress, style = Type.meta)
                    job.contractCents?.let { Text(S("job.contract", "money" to Fmt.money(it, job.currency)), style = Type.meta) }
                }
                Box {
                    IconButton(icon = "more_horiz", spoken = S("job.editJob"), onClick = { menu = true }, tag = "job-more")
                    ThemedMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text(S("job.editJob"), style = Type.body) },
                            onClick = { menu = false; onNavigate(ScreenDest.JobEdit(jobId = jobId)) },
                            modifier = Modifier.testTag("btn:job-edit"),
                        )
                        val open = job.status == "open"
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text(if (open) S("job.close") else S("job.reopen"), style = Type.body) },
                            onClick = { menu = false; if (open) core.closeJob(job) else core.reopenJob(job) },
                            modifier = Modifier.testTag(if (open) "btn:job-close" else "btn:job-reopen"),
                        )
                    }
                }
            }
            Perforation()
            if (job.contractCents != null) {
                val now = Fmt.money(core.jobNowCents(job), job.currency)
                val full = S("job.now", "money" to now)
                // The words stay one line of text for a screen reader (one merged group); the amount is drawn large on a line of
                // its own, a smaller size when it is wider than the room.
                val at = full.indexOf(now)
                if (at < 0) Text(full, style = Type.body)
                else Column(Modifier.clearAndSetSemantics { text = androidx.compose.ui.text.AnnotatedString(full.substring(0, at).trimEnd() + "\n" + full.substring(at)) }) {
                    Text(full.substring(0, at).trimEnd(), style = Type.rowText)
                    FitText(now + full.substring(at + now.length), style = Type.moneyBig)
                }
            } else Text("${S("job.signedExtras")} ${Fmt.delta(r.signedTotalCents, job.currency)}", style = Type.moneyLarge)
            if (r.signedCount > 0) {
                val days = "+" + com.midknightltd.signedfirst.logic.daysPhrase(r.signedDays)
                val delta = Fmt.delta(r.signedTotalCents, job.currency)
                Text(
                    if (r.signedCount == 1) S("job.summaryLineOne", "delta" to delta, "days" to days)
                    else S("job.summaryLine", "delta" to delta, "days" to days, "n" to r.signedCount),
                    style = Type.body,
                )
            }
            if (job.status == "closed") Chip(text = S("job.closed"), style = ChipStyle.Wash, tag = "job-closed")
            PaperButton(
                text = S("home.newExtra"),
                icon = "add",
                onClick = { onNavigate(ScreenDest.Ask(jobId = jobId)) },
                enabled = job.status == "open",
                fullWidth = true,
                tag = "job-newExtra",
            )
            if (job.summary == null) {
                if (signedCount > 0) ReadModelNotice(core)
                SideBySide(
                    { m ->
                        PaperButton(
                            text = S("job.jobSummary"),
                            onClick = writeSummary,
                            enabled = !writingSummary && signedCount > 0,
                            kind = PaperButtonKind.Secondary,
                            fullWidth = true,
                            modifier = m,
                            tag = "job-summary",
                        )
                    },
                    { m -> PaperButton(text = S("job.export"), icon = "ios_share", onClick = { exporting = true }, kind = PaperButtonKind.Secondary, fullWidth = true, modifier = m, tag = "job-export") },
                )
            } else {
                PaperButton(text = S("job.export"), icon = "ios_share", onClick = { exporting = true }, kind = PaperButtonKind.Secondary, fullWidth = true, tag = "job-export")
            }
        }

        // Summary Card
        if (job.summary != null) {
            PaperCard(wash = true) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(S("job.jobSummary"), style = Type.label)
                    SourceChip(source = job.summary.source)
                }
                summaryError?.let { ErrorLine(S(it)) }
                val edit = summaryEdit
                if (edit == null) {
                    Text(job.summary.text, style = Type.body)
                    Spacer(Modifier.height(Tokens.gap))
                    val clip = androidx.compose.ui.platform.LocalClipboardManager.current
                    PaperButton(
                        text = S("common.copy"),
                        onClick = { clip.setText(androidx.compose.ui.text.AnnotatedString(job.summary.text)) },
                        kind = PaperButtonKind.Secondary,
                        tag = "job-summary-copy",
                    )
                    PaperButton(
                        text = S("job.writeAgain"),
                        onClick = writeSummary,
                        enabled = !writingSummary,
                        kind = PaperButtonKind.Secondary,
                        tag = "job-summary-again",
                    )
                    if (summaryError == "err.deviceReadTimeout" || summaryError == "err.readTimeout") {
                        PaperButton(
                            text = S("job.typeSummary"),
                            onClick = { summaryEdit = "" },
                            enabled = !writingSummary,
                            kind = PaperButtonKind.Secondary,
                            tag = "job-summary-type",
                        )
                    }
                } else {
                    val validIntro = com.midknightltd.signedfirst.logic.introOk(edit.trim())
                    SFField(
                        label = S("job.typeSummary"), value = edit, onValueChange = { summaryEdit = it },
                        limit = 240, error = if (edit.isNotBlank() && !validIntro) S("card.introFail") else null,
                        singleLine = false, tag = "job-summary",
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(Tokens.gap)) {
                        PaperButton(text = S("common.cancel"), onClick = { summaryEdit = null }, kind = PaperButtonKind.Secondary)
                        PaperButton(
                            text = S("common.save"),
                            enabled = validIntro,
                            onClick = {
                                if (core.typeJobSummaryIntro(jobId, edit)) {
                                    summaryEdit = null
                                    summaryError = null
                                }
                            },
                            tag = "job-summary-save",
                        )
                    }
                }
            }
        }

        if (job.summary == null) {
            summaryError?.let { ErrorLine(S(it)) }
        }

        // Export (spec 3.6 and 6.9, web JobView): the ledger as a PDF or a CSV, through the share sheet.
        if (exporting) {
            val context = LocalContext.current
            ThemedDialog(
                onDismissRequest = { exporting = false },
                title = { Text(S("job.export"), style = Type.title) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(Tokens.gap)) {
                        listOf("pdf" to S("job.exportPdf"), "csv" to S("job.exportCsv")).forEach { (format, label) ->
                            PaperButton(
                                text = label,
                                onClick = {
                                    exporting = false
                                    core.exportLedger(context, jobId, format)
                                },
                                kind = PaperButtonKind.Secondary,
                                fullWidth = true,
                                tag = "export-$format",
                            )
                        }
                    }
                },
                confirmButton = {
                    PaperButton(text = S("common.cancel"), onClick = { exporting = false }, kind = PaperButtonKind.Text, tag = "export-cancel")
                },
                containerColor = Tokens.paper,
                shape = RoundedCornerShape(Tokens.corner),
            )
        }


        SectionTitle(S("job.signedExtras"))
        if (orders.isEmpty()) {
            Text(S("job.empty"), style = Type.small)
        } else {
            ListCard {
                orders.forEachIndexed { index, o ->
                    val isDraft = o.status == "draft"
                    ListRowBox(
                        onClick = {
                            if (isDraft) onNavigate(ScreenDest.PriceCard(o.id))
                            else onNavigate(ScreenDest.SignedExtra(o.id))
                        },
                        tag = o.id,
                        divider = index > 0,
                    ) {
                        TitleAside(
                            title = { m -> NameText(o.displayLabel, style = Type.rowName, modifier = m) },
                            aside = {
                                val total = if (o.lines.hasBlankQuantity()) S("card.totalNotReady") else Fmt.delta(o.totals.totalCents, o.rates.currency)
                                Text(total, style = Type.money)
                            },
                        )
                        StatusPill(status = o.status, text = orderChipLabel(o))
                        Text(
                            text = o.lines.firstOrNull()?.let(::workWithUncountedMaterials) ?: o.ask,
                            style = Type.rowText,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val dateLabel = if (o.status == "signed" && o.signature != null) {
                            Fmt.dayText(o.signature.signedAtDevice)
                        } else {
                            Fmt.dayText(o.askedOn)
                        }
                        Text(dateLabel, style = Type.small)
                    }
                }
            }
        }
    }
}

// 3.7 Ask
@Composable
fun AskScreen(
    core: Core,
    jobId: String,
    prefill: String = "",
    onDraftDone: (String) -> Unit,
    onBack: () -> Unit,
) {
    val extraSpan = rememberSpan(core, "extra")
    val workspace by core.workspace.collectAsState()
    val job = workspace.jobs[jobId]
    var askText by remember { mutableStateOf(prefill) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    ScreenScaffold(
        title = S("ask.title"),
        onBack = onBack,
        syncWords = core.syncWords(),
        online = core.online,
        waitingCount = core.waitingNow(),
    ) {
        if (job == null) {
            ErrorLine(S("job.error"))
            return@ScreenScaffold
        }

        Hint(S("ask.hint"))

        SFField(
            label = S("ask.placeholder"),
            value = askText,
            onValueChange = { askText = it },
            limit = 600,
            singleLine = false,
            tag = "askInput",
        )

        SuggestionPill(S("ask.example1"), onClick = { askText = S("ask.example1") }, tag = "example1")
        SuggestionPill(S("ask.example2"), onClick = { askText = S("ask.example2") }, tag = "example2")

        if (error != null) {
            ErrorLine(error!!)
        }

        KeyboardPinned {
            ReadModelNotice(core)
            PaperButton(
                text = S("ask.draft"),
                onClick = {
                    if (askText.trim().isEmpty()) {
                        error = S("line.err.work")
                        return@PaperButton
                    }
                    busy = true
                    val draft = core.makeDraft(job, askText.trim())
                    if (draft != null) {
                        extraSpan?.end("success")
                        core.draftExtra(draft.id)
                        onDraftDone(draft.id)
                    } else {
                        error = S("card.failed")
                    }
                    busy = false
                },
                enabled = !busy && askText.trim().length >= 8,
                fullWidth = true,
                tag = "ask-draft",
            )
        }
        if (askText.trim().length < 8) ErrorLine(S("ask.offReason"))

        PaperButton(
            text = S("ask.byHand"),
            onClick = {
                val draft = core.makeDraft(job, askText.trim().ifEmpty { "Manual Extra" })
                if (draft != null) {
                    extraSpan?.end("success")
                    onDraftDone(draft.id)
                }
            },
            kind = PaperButtonKind.Secondary,
            fullWidth = true,
            tag = "ask-byHand",
        )
    }
}

/** Spec 3.6 row chip (web jobs.tsx orderChip): "Draft", "Signed 2:14 PM, 17 Nov", "Client said no" or "Void". */
fun orderChipLabel(o: com.midknightltd.signedfirst.data.OrderRecord): String = when (o.status) {
    "draft" -> S("job.status.draft")
    "declined" -> S("job.status.declined")
    "void" -> S("job.status.void")
    else -> o.signature?.let {
        S("job.status.signed", "time" to Fmt.timeText(it.signedAtDevice, it.signedZoneOffsetMinutes), "date" to Fmt.dateText(it.signedAtDevice).replace(Regex(" \\d{4}$"), ""))
    } ?: S("job.status.draft")
}
