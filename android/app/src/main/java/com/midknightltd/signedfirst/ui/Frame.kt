package com.midknightltd.signedfirst.ui

import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.group
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.midknightltd.signedfirst.data.Core
import com.midknightltd.signedfirst.data.waitingCount

/**
 * The sync chip's words (spec B top bar, lead 18 Nov): with signal, what the account has not taken yet is "not saved to
 * your account yet"; "waiting for signal" only with no signal; "No signal" when nothing waits.
 */
fun Core.syncWords(): String {
    val n = waitingCount
    if (n > 0) return S(if (online) "sync.sending" else "sync.waiting", "n" to n)
    return S(if (online) "sync.saved" else "sync.noSignal")
}

/**
 * [waitingCount] for a screen: it draws again when the queue's counts change, also when nothing else on it did. At a
 * start with no signal the jobs from the last run are counted after the first screen is up.
 */
@Composable
fun Core.waitingNow(): Int {
    queue.counts.collectAsState().value
    return waitingCount
}

/** Large text (Android font size over 1.3): parts that sit side by side stack instead, so no word breaks (R-44). */
@Composable
fun bigText(): Boolean = LocalDensity.current.fontScale > 1.3f

/**
 * A title with something beside it (an amount, a chip). At large text the title takes the full width and the other
 * part goes under it, so the title never breaks inside a word (R-44: 320 wide at 200% text).
 */
@Composable
fun TitleAside(title: @Composable (Modifier) -> Unit, aside: @Composable () -> Unit) {
    if (bigText()) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Tokens.pad)) {
            title(Modifier.fillMaxWidth())
            aside()
        }
    } else {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Tokens.gap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            title(Modifier.weight(1f))
            aside()
        }
    }
}

/** Parts of equal width side by side; at large text each takes its own full width row (R-44). */
@Composable
fun SideBySide(vararg parts: @Composable (Modifier) -> Unit) {
    if (bigText()) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Tokens.gap)) {
            for (part in parts) part(Modifier.fillMaxWidth())
        }
    } else {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Tokens.gap)) {
            for (part in parts) part(Modifier.weight(1f))
        }
    }
}

/** Back: an icon and the word, a 48 high target with 8 of padding each side. */
@Composable
fun BackButton(onBack: () -> Unit, modifier: Modifier = Modifier) {
    val backLabel = S("common.back")
    Row(
        modifier
            .testTag("btn:back")
            .heightIn(min = Tokens.touch)
            .clip(RoundedCornerShape(Tokens.corner))
            .clickable(role = Role.Button, onClick = onBack)
            .semantics { contentDescription = backLabel }
            .padding(horizontal = Tokens.pad),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Tokens.tight),
    ) {
        AppIcon("arrow_back", tint = Tokens.ink, modifier = Modifier.clearAndSetSemantics {})
        Text(backLabel, style = Type.button, modifier = Modifier.clearAndSetSemantics {})
    }
}

/**
 * The header in two rows (redesign of 24 Nov 2026). Row 1: Back, or [lead] (the business name on Home), and the sync
 * chip; they wrap under each other when there is no room. Row 2: the large title, with [actions] beside it. [kicker]
 * is a quiet line between the two (the business name on the sign screen).
 */
@Composable
fun TopBar(
    title: String,
    onBack: (() -> Unit)? = null,
    syncWords: String? = null,
    online: Boolean = true,
    waitingCount: Int = 0,
    onSyncClick: (() -> Unit)? = null,
    actions: (@Composable () -> Unit)? = null,
    lead: String? = null,
    kicker: String? = null,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(Tokens.paper)
            .padding(horizontal = Tokens.edge),
    ) {
        val bigText = bigText()
        FlowRow(
            Modifier.fillMaxWidth().padding(top = Tokens.edge),
            horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            // 12 after Back (outside its tap area): the row spreads Back and the chip apart, so with no gap of its own
            // they met when they only just fit (10 dp at 320 dp with a true 200% text size).
            if (onBack != null) BackButton(onBack, modifier = Modifier.padding(end = Tokens.gap))
            else Text(
                lead.orEmpty(),
                style = Type.meta,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(end = Tokens.gap).widthIn(max = Tokens.leadMax),
            )
            if (syncWords != null) {
                SyncChip(words = syncWords, online = online, waiting = waitingCount, onClick = onSyncClick)
            }
        }
        if (!kicker.isNullOrEmpty()) Text(kicker, style = Type.meta)
        Row(
            Modifier.fillMaxWidth().padding(top = Tokens.nudge, bottom = Tokens.gap),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Tokens.gap),
        ) {
            // At large text the whole title shows: the bar then scrolls with the page (ScreenScaffold).
            FitTitle(title, modifier = Modifier.weight(1f), maxLines = if (bigText) Int.MAX_VALUE else 3)
            if (!bigText) actions?.invoke()
        }
        // At large font sizes the buttons beside the title leave it too little room ("Whitfiel" / "d"), so they get
        // their own row under it.
        if (bigText && actions != null) {
            Row(
                Modifier.fillMaxWidth().padding(bottom = Tokens.gap),
                horizontalArrangement = Arrangement.spacedBy(Tokens.gap, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) { actions() }
        }
    }
}

/** The tab icons, in tab order. The active tab draws the filled cut. */
private fun Tab.icon(): String = when (this) {
    Tab.HOME -> "home"
    Tab.BOOK -> "menu_book"
    Tab.LEDGER -> "receipt_long"
    Tab.SETTINGS -> "settings"
}

/** Icon over label, 12 dp between tabs; the active tab is the filled icon on the yellow tint. */
@Composable
fun BottomBar(
    currentTab: Tab,
    onTab: (Tab) -> Unit,
) {
    // A label grows in full at a large text size (two by two); four in a row it grows up to 1.1 times (see Type.tabFit).
    val label = Type.tabFit(LocalDensity.current.fontScale)
    Column(
        Modifier
            .fillMaxWidth()
            .background(Tokens.sheet)
            .navigationBarsPadding(),
    ) {
        Spacer(Modifier.fillMaxWidth().height(Tokens.outline).background(Tokens.rule))
        val tabs = listOf(
            Tab.HOME to S("home.title"),
            Tab.BOOK to S("book.title"),
            Tab.LEDGER to S("ledger.title"),
            Tab.SETTINGS to S("settings.title"),
        )
        // The board draws the four tabs two by two at a large text size (Home, Price book / Ledger, Settings), with the labels
        // at full size; four on one row would shrink the words to a third. Two by two keeps every label whole.
        val perRow = if (bigText()) 2 else 4
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = Tokens.edge)
                .padding(top = Tokens.gap, bottom = Tokens.tight),
            verticalArrangement = Arrangement.spacedBy(Tokens.gap),
        ) {
            for (row in tabs.chunked(perRow)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Tokens.gap),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    for ((tab, text) in row) {
                        val selected = tab == currentTab
                        val tint = if (selected) Tokens.ink else Tokens.inkSoft
                        Column(
                            Modifier
                                .weight(1f)
                                .heightIn(min = Tokens.rowMin)
                                .clip(RoundedCornerShape(Tokens.corner))
                                .background(if (selected) Tokens.copyWash else Color.Transparent)
                                .semantics(mergeDescendants = true) { role = Role.Tab; this.selected = selected }
                                .clickable(role = Role.Tab) { onTab(tab) }
                                .testTag("tab:${tab.name.lowercase()}")
                                .padding(horizontal = Tokens.pad, vertical = Tokens.nudge),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            AppIcon(tab.icon(), tint = tint, fill = selected)
                            Text(
                                text = text,
                                style = label.copy(color = tint, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Where the screen's main button goes while the keyboard is up; null: it stays in its place in the page. */
private val LocalKeyboardSlot = androidx.compose.runtime.compositionLocalOf<androidx.compose.runtime.MutableState<(@Composable () -> Unit)?>?> { null }

/**
 * The screen's main button: in its place in the page; while the keyboard is up, pinned just above it instead, so the
 * person sees it without closing the keyboard or scrolling.
 */
@Composable
fun KeyboardPinned(content: @Composable () -> Unit) {
    val slot = LocalKeyboardSlot.current
    if (slot == null) {
        content()
    } else {
        androidx.compose.runtime.SideEffect { slot.value = content }
        androidx.compose.runtime.DisposableEffect(slot) { onDispose { slot.value = null } }
    }
}

@Composable
fun ScreenScaffold(
    title: String,
    onBack: (() -> Unit)? = null,
    currentTab: Tab? = null,
    onTab: ((Tab) -> Unit)? = null,
    syncWords: String? = null,
    online: Boolean = true,
    waitingCount: Int = 0,
    onSyncClick: (() -> Unit)? = null,
    actions: (@Composable () -> Unit)? = null,
    lead: String? = null,
    kicker: String? = null,
    bottomBarAction: (@Composable () -> Unit)? = null,
    scrollable: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .background(Tokens.paper)
            .imePadding(),
    ) {
        val topBar = @Composable {
            TopBar(
                title = title,
                onBack = onBack,
                syncWords = syncWords,
                online = online,
                waitingCount = waitingCount,
                onSyncClick = onSyncClick,
                actions = actions,
                lead = lead,
                kicker = kicker,
            )
        }
        // At large text a pinned top bar leaves the page almost no room (320 x 568 at 200%), so it scrolls with the
        // page, as web's top bar does on a short screen (R-44).
        val barScrolls = scrollable && bigText()
        if (!barScrolls) topBar()

        // The next step of the screen: the sheet colour with a rule above it. Pinned under the page at a normal text size
        // (spec 3.4). At a large text size it scrolls with the page, as the top bar does and as the iPhone apps do: pinned,
        // it left Home on a 320 x 568 phone at 200% with no job in sight.
        val actionBar = @Composable {
            if (bottomBarAction != null) {
                Column(Modifier.fillMaxWidth().background(Tokens.sheet).testTag("bottom-action")) {
                    Spacer(Modifier.fillMaxWidth().height(Tokens.outline).background(Tokens.rule))
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = Tokens.edge, vertical = Tokens.gap),
                        verticalArrangement = Arrangement.spacedBy(Tokens.gap),
                    ) {
                        bottomBarAction()
                    }
                }
            }
        }

        var scrollMod: Modifier = Modifier
            .weight(1f)
            .fillMaxWidth()
        if (scrollable) {
            scrollMod = scrollMod.verticalScroll(rememberScrollState())
        }

        // At a normal text size with the keyboard up, the screen's main button leaves the page for the place above the keyboard.
        val keyboardUp = WindowInsets.ime.getBottom(LocalDensity.current) > 0
        val slot = remember { mutableStateOf<(@Composable () -> Unit)?>(null) }
        val pinning = keyboardUp && !bigText()

        Box(scrollMod.testTag("page-scroll")) {
            Column(Modifier.fillMaxWidth()) {
                if (barScrolls) topBar()
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(Tokens.edge),
                    verticalArrangement = Arrangement.spacedBy(Tokens.gap),
                ) {
                    androidx.compose.runtime.CompositionLocalProvider(LocalKeyboardSlot provides (if (pinning) slot else null)) { content() }
                }
                if (barScrolls) actionBar()
            }
        }

        if (!barScrolls) actionBar()

        val main = slot.value
        if (pinning && main != null) {
            Column(Modifier.fillMaxWidth().background(Tokens.sheet).testTag("keyboard-action")) {
                Spacer(Modifier.fillMaxWidth().height(Tokens.outline).background(Tokens.rule))
                Column(Modifier.fillMaxWidth().padding(horizontal = Tokens.edge, vertical = Tokens.gap)) { main() }
            }
        }

        // At large text the two rows of tabs wait while the keyboard is up: with both, the page had 131 dp of a 568 dp
        // phone, too little to reach its rows.
        if (currentTab != null && onTab != null && !(keyboardUp && bigText())) {
            BottomBar(currentTab = currentTab, onTab = onTab)
        }
    }
}
