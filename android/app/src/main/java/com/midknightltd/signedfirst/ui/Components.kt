package com.midknightltd.signedfirst.ui

import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke as DrawStroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.midknightltd.signedfirst.logic.Currency
import com.midknightltd.signedfirst.logic.Stroke

enum class PaperButtonKind { Primary, Secondary, Text, Danger }

private val buttonShape = RoundedCornerShape(Tokens.corner)

/**
 * Paper styled button. Primary has an ink body and a yellow copy accent bar at the bottom.
 * Height is always at least 48 dp (Tokens.touch).
 */
/** The total under a navy rule, label left, amount right, bold (web .totalrow). */
@Composable
fun TotalRow(label: String, amount: String) {
    Column(Modifier.fillMaxWidth().testTag("total-row")) {
        Box(Modifier.fillMaxWidth().height(Tokens.outline).background(Tokens.ink))
        Row(Modifier.fillMaxWidth().padding(top = Tokens.pad), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = Type.heading)
            Text(amount, style = Type.heading)
        }
    }
}

/** A button's fill, words and edge colours. [dashed]: the edge is drawn dashed. */
data class ButtonLook(val bg: Color, val fg: Color, val border: Color, val dashed: Boolean = false)

fun paperButtonLook(kind: PaperButtonKind, enabled: Boolean, pressed: Boolean = false): ButtonLook {
    // Disabled, every kind: the primary at lower strength on the paper, navy words, a dashed navy edge (web styles.css).
    if (!enabled) return ButtonLook(Tokens.offFill, Tokens.ink, Tokens.ink, dashed = true)
    val bg = when (kind) {
        PaperButtonKind.Primary -> if (!enabled) Tokens.ruleWash else if (pressed) Tokens.inkSoft else Tokens.ink
        PaperButtonKind.Secondary -> if (pressed) Tokens.ruleWash else Tokens.sheet
        // Pressed red turns solid red with white words (5.2 to 1); red on the pale blue read 4.4.
        PaperButtonKind.Danger -> if (pressed) Tokens.stamp else Tokens.sheet
        PaperButtonKind.Text -> if (pressed) Tokens.ruleWash else Color.Transparent
    }
    val fg = when (kind) {
        PaperButtonKind.Primary -> if (enabled) Tokens.paper else Tokens.inkSoft
        PaperButtonKind.Danger -> if (pressed) Tokens.sheet else Tokens.stamp
        else -> Tokens.ink
    }
    val border = when (kind) {
        PaperButtonKind.Danger -> Tokens.stamp
        PaperButtonKind.Primary -> if (!enabled) Tokens.rule else Tokens.ink
        PaperButtonKind.Secondary -> Tokens.ink
        PaperButtonKind.Text -> Color.Transparent
    }
    return ButtonLook(bg, fg, border)
}

@Composable
fun PaperButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: PaperButtonKind = PaperButtonKind.Primary,
    enabled: Boolean = true,
    fullWidth: Boolean = false,
    tag: String = text,
    /** A greyed button still takes the tap, to point at what it is waiting for. */
    tapWhenGreyed: Boolean = false,
    /** What TalkBack says when the face is only a mark ("+"), as web's aria-label. Null: the face text. */
    spoken: String? = null,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()

    val look = paperButtonLook(kind, enabled, pressed)
    val bg = look.bg
    val fg = look.fg
    val borderCol = look.border
    val borderW = if (kind == PaperButtonKind.Text && enabled) 0.dp else Tokens.outline

    var m = modifier
        .testTag("btn:$tag")
        .heightIn(min = Tokens.touch)
        .widthIn(min = Tokens.touch)
    if (fullWidth) m = m.fillMaxWidth()

    Box(
        m
            .background(bg, buttonShape)
            .then(if (look.dashed) Modifier.drawBehind {
                val w = Tokens.outline.toPx()
                val r = Tokens.corner.toPx()
                drawRoundRect(
                    color = borderCol,
                    topLeft = Offset(w / 2, w / 2),
                    size = androidx.compose.ui.geometry.Size(size.width - w, size.height - w),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(r, r),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = w, pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))),
                )
            } else Modifier.border(borderW, borderCol, buttonShape))
            .drawBehind {
                if (kind == PaperButtonKind.Primary && enabled) {
                    val barH = 3.dp.toPx()
                    drawRect(
                        color = Tokens.copy,
                        topLeft = Offset(2.dp.toPx(), size.height - barH - 1.dp.toPx()),
                        size = androidx.compose.ui.geometry.Size(size.width - 4.dp.toPx(), barH),
                    )
                }
            }
            .clickable(interactionSource = source, indication = null, enabled = enabled || tapWhenGreyed, role = Role.Button, onClick = onClick)
            .then(if (spoken != null) Modifier.semantics { contentDescription = spoken } else Modifier)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = Type.title.copy(fontSize = 17.sp, color = fg),
            textAlign = TextAlign.Center,
            modifier = if (spoken != null) Modifier.clearAndSetSemantics {} else Modifier,
        )
    }
}

enum class ChipStyle { Solid, Outline, Copy, Pencil, Stamp, Wash }

/**
 * Status pill: an extra's state in one glance (web .pill). Contrast: navy on yellow 9.1, white on green 5.0, white on
 * red 5.2, navy on pink 7.7.
 */
@Composable
fun StatusPill(status: String, text: String, modifier: Modifier = Modifier) {
    val (bg, fg) = when (status) {
        "signed" -> Tokens.pencil to Tokens.sheet
        "void" -> Tokens.stamp to Tokens.sheet
        "declined" -> Tokens.refused to Tokens.ink
        else -> Tokens.copy to Tokens.ink
    }
    Box(
        modifier
            .testTag("pill:$status")
            .background(bg, RoundedCornerShape(percent = 50))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = Type.title.copy(fontSize = 13.sp, color = fg), maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** A suggestion the user taps to fill a field (web .chip): a rounded pill, so it never reads as another input box. */
@Composable
fun SuggestionPill(text: String, onClick: () -> Unit, tag: String, modifier: Modifier = Modifier) {
    Box(
        modifier
            .testTag("pill:$tag")
            .heightIn(min = Tokens.touch)
            .clip(RoundedCornerShape(percent = 50))
            .background(Tokens.copyWash)
            .border(Tokens.outline, Tokens.copy, RoundedCornerShape(percent = 50))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(text, style = Type.bodyStrong)
    }
}

@Composable
fun Chip(
    text: String,
    modifier: Modifier = Modifier,
    style: ChipStyle = ChipStyle.Outline,
    onClick: (() -> Unit)? = null,
    tag: String = text,
) {
    val fg = when (style) {
        ChipStyle.Solid -> Tokens.paper
        ChipStyle.Stamp -> Tokens.stamp
        ChipStyle.Pencil -> Tokens.pencil
        else -> Tokens.ink
    }
    val bg = when (style) {
        ChipStyle.Solid -> Tokens.ink
        ChipStyle.Copy -> Tokens.copyWash
        ChipStyle.Pencil -> Tokens.pencilWash
        ChipStyle.Wash -> Tokens.ruleWash
        else -> Tokens.sheet
    }
    val borderCol = when (style) {
        ChipStyle.Stamp -> Tokens.stamp
        ChipStyle.Pencil -> Tokens.pencil
        ChipStyle.Copy -> Tokens.copy
        ChipStyle.Wash -> Tokens.rule
        else -> Tokens.ink
    }

    val chipContent: @Composable () -> Unit = {
        Box(
            Modifier
                .background(bg, RoundedCornerShape(Tokens.corner))
                .border(Tokens.outline, borderCol, RoundedCornerShape(Tokens.corner))
                .padding(horizontal = 10.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(text, style = Type.title.copy(fontSize = 13.sp, color = fg), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }

    if (onClick != null) {
        Box(
            modifier
                .testTag("chip:$tag")
                .heightIn(min = Tokens.touch)
                .widthIn(min = Tokens.touch)
                .clickable(role = Role.Button, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            chipContent()
        }
    } else {
        Box(
            modifier.testTag("chip:$tag"),
            contentAlignment = Alignment.Center,
        ) {
            chipContent()
        }
    }
}

@Composable
fun SyncChip(
    words: String,
    online: Boolean,
    waiting: Int,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val style = when {
        !online -> ChipStyle.Stamp
        waiting > 0 -> ChipStyle.Copy
        else -> ChipStyle.Pencil
    }
    Chip(text = words, modifier = modifier, style = style, onClick = onClick, tag = "sync")
}

@Composable
fun SourceChip(
    source: String, // "ON_DEVICE", "IN_CLOUD", "UNKNOWN", "APP", "HAND", "TYPED"
    factsText: String? = null,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    meta: com.midknightltd.signedfirst.data.RunMeta? = null,
    tag: String = "source:$source",
) {
    val (label, style) = when (source) {
        "ON_DEVICE" -> S("chip.onDevice") to ChipStyle.Solid
        "IN_CLOUD" -> S("chip.inCloud") to ChipStyle.Copy
        "TYPED", "HAND" -> S("chip.typed") to ChipStyle.Outline
        "UNKNOWN" -> S("chip.unknown") to ChipStyle.Outline // R40: the SDK reply named no side; never said as cloud or device
        else -> S("chip.byApp") to ChipStyle.Outline
    }
    // Spec 3.0: a tap shows the model, the time taken, the checks passed and the items dropped (web core.tsx SourceChip).
    var open by remember { mutableStateOf(false) }
    Chip(text = label, modifier = modifier, style = style, onClick = onClick ?: { open = true }, tag = tag)
    if (open) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(label, style = Type.title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(Tokens.pad)) {
                    val model = meta?.model ?: when (source) { "ON_DEVICE" -> S("gate.title"); "IN_CLOUD", "TYPED", "HAND", "UNKNOWN" -> label; else -> S("chip.byApp") }
                    listOf(
                        S("chipSheet.model") to model,
                        S("chipSheet.time") to (meta?.let { String.format(java.util.Locale.ROOT, "%.1f s", it.ms / 1000.0) } ?: "0 s"),
                        S("chipSheet.checks") to "${meta?.kept ?: 0}",
                        S("chipSheet.dropped") to "${meta?.dropped ?: 0}",
                    ).forEach { (k2, v) ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Tokens.gap)) {
                            Text(k2, style = Type.label, modifier = Modifier.weight(1f))
                            Text(v, style = Type.body)
                        }
                    }
                }
            },
            confirmButton = { PaperButton(text = S("common.ok"), onClick = { open = false }, tag = "chip-ok") },
            containerColor = Tokens.paper,
            shape = RoundedCornerShape(Tokens.corner),
        )
    }
}

@Composable
fun PaperCard(
    modifier: Modifier = Modifier,
    wash: Boolean = false,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(Tokens.corner)
    var m = modifier
        .fillMaxWidth()
        .background(if (wash) Tokens.ruleWash else Tokens.sheet, shape)
        .border(Tokens.outline, Tokens.rule, shape)
    if (onClick != null) {
        m = m.heightIn(min = Tokens.touch).clickable(role = Role.Button, onClick = onClick)
    }
    Box(m.padding(Tokens.gap)) {
        Column(verticalArrangement = Arrangement.spacedBy(Tokens.pad)) {
            content()
        }
    }
}

@Composable
fun Perforation(modifier: Modifier = Modifier) {
    Canvas(modifier.fillMaxWidth().height(3.dp)) {
        drawLine(
            color = Tokens.rule,
            start = Offset(0f, 1.5f),
            end = Offset(size.width, 1.5f),
            strokeWidth = 3.dp.toPx(),
            cap = StrokeCap.Round,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(1.dp.toPx(), 8.dp.toPx())),
        )
    }
}

@Composable
fun StampBox(text: String, subtext: String? = null, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(Tokens.corner)
    Column(
        modifier
            .background(Tokens.sheet, shape)
            .border(2.dp, Tokens.stamp, shape)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(text.uppercase(), style = Type.title.copy(fontSize = 18.sp, color = Tokens.stamp))
        if (!subtext.isNullOrEmpty()) {
            Text(subtext, style = Type.small.copy(color = Tokens.stamp, fontSize = 11.sp))
        }
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, style = Type.heading, modifier = modifier)
}

@Composable
fun Hint(text: String, modifier: Modifier = Modifier) {
    Text(text, style = Type.small, modifier = modifier)
}

@Composable
fun ErrorLine(text: String, modifier: Modifier = Modifier) {
    Text(text, style = Type.small.copy(color = Tokens.stamp), modifier = modifier)
}

@Composable
fun SFField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    limit: Int? = null,
    error: String? = null,
    singleLine: Boolean = true,
    keyboardType: KeyboardType = KeyboardType.Text,
    tag: String = label,
) {
    val shape = RoundedCornerShape(Tokens.corner)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = Type.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Medium))
            if (limit != null) {
                Text("${value.length}/$limit", style = Type.small)
            }
        }
        BasicTextField(
            value = value,
            onValueChange = { new ->
                if (limit == null || new.length <= limit) onValueChange(new)
            },
            modifier = modifier
                .fillMaxWidth()
                .heightIn(min = Tokens.touch)
                .semantics { contentDescription = label }
                .testTag("field:$tag"),
            textStyle = Type.body,
            singleLine = singleLine,
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
            cursorBrush = SolidColor(Tokens.ink),
            decorationBox = { innerTextField ->
                Box(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = Tokens.touch)
                        .background(Tokens.sheet, shape)
                        .border(Tokens.outline, if (error != null) Tokens.stamp else Tokens.rule, shape)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (value.isEmpty() && placeholder.isNotEmpty()) {
                        Text(placeholder, style = Type.body.copy(color = Tokens.placeholder))
                    }
                    innerTextField()
                }
            },
        )
        if (error != null) {
            ErrorLine(error)
        }
    }
}

@Composable
fun SwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtext: String? = null,
    enabled: Boolean = true,
    tag: String = label,
) {
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = Tokens.touch)
            .clickable(enabled = enabled, role = Role.Switch) { onCheckedChange(!checked) }
            .testTag("switch:$tag")
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(label, style = Type.bodyStrong)
            if (!subtext.isNullOrEmpty()) {
                Text(subtext, style = Type.small.copy(color = Tokens.inkSoft))
            }
        }
        Spacer(Modifier.width(Tokens.gap))
        Switch(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Tokens.sheet,
                checkedTrackColor = Tokens.ink,
                uncheckedThumbColor = Tokens.sheet,
                uncheckedTrackColor = Tokens.rule,
            ),
        )
    }
}

@Composable
fun SFCheckbox(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    enabled: Boolean = true,
    tag: String? = null,
) {
    val m = modifier
        .heightIn(min = Tokens.touch)
        .clickable(enabled = enabled, role = Role.Checkbox) { onCheckedChange(!checked) }
        .let { if (tag != null) it.testTag(tag) else it }
        .padding(horizontal = 8.dp, vertical = 8.dp)

    Row(
        m,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Tokens.gap),
    ) {
        Box(
            Modifier
                .size(24.dp)
                .background(if (checked) Tokens.ink else Tokens.sheet, RoundedCornerShape(4.dp))
                .border(Tokens.outline, Tokens.ink, RoundedCornerShape(4.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (checked) {
                Text("✓", style = Type.bodyStrong.copy(color = Tokens.sheet, fontSize = 14.sp))
            }
        }
        if (label != null) {
            Text(label, style = Type.body)
        }
    }
}

@Composable
fun SFMoneyField(
    label: String,
    cents: Long?,
    onCentsChange: (Long?) -> Unit,
    currency: Currency,
    modifier: Modifier = Modifier,
    error: String? = null,
    tag: String = label,
) {
    val sym = Fmt.symbol(currency)
    var textVal by remember(cents) { mutableStateOf(cents?.let { Fmt.centsText(it) } ?: "") }

    SFField(
        label = label,
        value = textVal,
        onValueChange = { s ->
            textVal = s
            onCentsChange(Fmt.parseCents(s))
        },
        modifier = modifier,
        placeholder = "${sym}0.00",
        error = error,
        keyboardType = KeyboardType.Decimal,
        tag = tag,
    )
}

@Composable
fun SFCounter(
    label: String,
    value: Long,
    onValueChange: (Long) -> Unit,
    min: Long = 0L,
    max: Long = 60L,
    step: Long = 1L,
    modifier: Modifier = Modifier,
    tag: String = "counter",
) {
    Row(
        modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = Type.body)
        Row(
            horizontalArrangement = Arrangement.spacedBy(Tokens.gap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("$value", style = Type.title, modifier = Modifier.padding(horizontal = 4.dp))
            PaperButton(
                text = "-",
                onClick = { if (value - step >= min) onValueChange(value - step) },
                kind = PaperButtonKind.Secondary,
                enabled = value - step >= min,
                tag = "$tag-minus",
                spoken = "$label -$step",
            )
            PaperButton(
                text = "+",
                onClick = { if (value + step <= max) onValueChange(value + step) },
                kind = PaperButtonKind.Secondary,
                enabled = value + step <= max,
                tag = "$tag-plus",
                spoken = "$label +$step",
            )
        }
    }
}

@Composable
fun BookDrawing(modifier: Modifier = Modifier) {
    Box(modifier.size(110.dp, 86.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val w = 96.dp.toPx()
            val h = 72.dp.toPx()
            val offX = 6.dp.toPx()
            val offY = 6.dp.toPx()
            // Yellow copy backing
            drawRoundRect(
                color = Tokens.copy,
                topLeft = Offset(offX + 4.dp.toPx(), offY + 4.dp.toPx()),
                size = androidx.compose.ui.geometry.Size(w, h),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(4.dp.toPx()),
                style = DrawStroke(width = 3.dp.toPx()),
            )
            // Navy book outline
            drawRoundRect(
                color = Tokens.ink,
                topLeft = Offset(4.dp.toPx(), 4.dp.toPx()),
                size = androidx.compose.ui.geometry.Size(w, h),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(4.dp.toPx()),
                style = DrawStroke(width = 2.dp.toPx()),
            )
            // Ruled lines
            for (i in 0 until 3) {
                val y = 24.dp.toPx() + i * 14.dp.toPx()
                drawLine(
                    color = Tokens.rule,
                    start = Offset(20.dp.toPx(), y),
                    end = Offset(84.dp.toPx(), y),
                    strokeWidth = 2.dp.toPx(),
                )
            }
        }
    }
}

/**
 * Signature pad with 3:1 aspect ratio.
 * Captures points (x, y, t) normalized to 0..1000.
 */
@Composable
fun SignaturePad(
    strokes: List<Stroke>,
    onStrokesChanged: ((List<Stroke>) -> Unit)? = null,
    modifier: Modifier = Modifier,
    live: Boolean = true,
) {
    // The strokes come from the caller only, so "Clear" empties the box (a copy here kept them and they came back).
    val latest by androidx.compose.runtime.rememberUpdatedState(strokes)
    val report by androidx.compose.runtime.rememberUpdatedState(onStrokesChanged)
    val boxLabel = S("sign.boxLabel")
    var currentPoints = remember { mutableListOf<Long>() }
    var startTime by remember { mutableStateOf(0L) }

    Box(
        modifier
            .fillMaxWidth()
            .aspectRatio(3f)
            .background(Tokens.sheet)
            .border(Tokens.outline, Tokens.ink)
            .semantics { contentDescription = boxLabel }
            .then(
                if (live && onStrokesChanged != null) {
                    Modifier.pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = { offset ->
                                if (startTime == 0L) startTime = System.currentTimeMillis()
                                val now = (System.currentTimeMillis() - startTime).coerceIn(0L, 100_000L)
                                val x = ((offset.x / size.width) * 1000f).toLong().coerceIn(0L, 1000L)
                                val y = ((offset.y / size.height) * 1000f).toLong().coerceIn(0L, 1000L)
                                currentPoints = mutableListOf(x, y, now)
                            },
                            onDrag = { change, _ ->
                                change.consume()
                                val now = (System.currentTimeMillis() - startTime).coerceIn(0L, 100_000L)
                                val x = ((change.position.x / size.width) * 1000f).toLong().coerceIn(0L, 1000L)
                                val y = ((change.position.y / size.height) * 1000f).toLong().coerceIn(0L, 1000L)
                                currentPoints.add(x)
                                currentPoints.add(y)
                                currentPoints.add(now)
                            },
                            onDragEnd = {
                                if (currentPoints.size >= 3) {
                                    val next = Stroke(currentPoints.toList())
                                    if (latest.size < 100) report?.invoke(latest + next)
                                }
                                currentPoints = mutableListOf()
                            },
                            onDragCancel = {
                                currentPoints = mutableListOf()
                            },
                        )
                    }
                } else Modifier
            ),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height

            // Guide rule line at 72% height
            drawLine(
                color = Tokens.rule,
                start = Offset(12.dp.toPx(), h * 0.72f),
                end = Offset(w - 12.dp.toPx(), h * 0.72f),
                strokeWidth = 1.5.dp.toPx(),
            )

            // Render all strokes
            val allStrokes = strokes
            for (st in allStrokes) {
                val pts = st.p
                if (pts.size < 3) continue
                val p = Path()
                val x0 = (pts[0].toFloat() / 1000f) * w
                val y0 = (pts[1].toFloat() / 1000f) * h
                p.moveTo(x0, y0)
                var i = 3
                while (i + 2 < pts.size) {
                    val xi = (pts[i].toFloat() / 1000f) * w
                    val yi = (pts[i + 1].toFloat() / 1000f) * h
                    p.lineTo(xi, yi)
                    i += 3
                }
                drawPath(
                    path = p,
                    color = Tokens.ink,
                    style = DrawStroke(
                        width = 2.5.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round,
                    ),
                )
            }
        }
        if (live && strokes.isEmpty()) {
            Text(S("sign.here"), style = Type.title.copy(color = Tokens.rule))
        }
    }
}
