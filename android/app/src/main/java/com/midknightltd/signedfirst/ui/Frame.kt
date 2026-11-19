package com.midknightltd.signedfirst.ui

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

@Composable
fun TopBar(
    title: String,
    onBack: (() -> Unit)? = null,
    syncWords: String? = null,
    online: Boolean = true,
    waitingCount: Int = 0,
    onSyncClick: (() -> Unit)? = null,
    actions: (@Composable () -> Unit)? = null,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(Tokens.paper),
    ) {
        val bigText = bigText()
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = Tokens.edge, vertical = Tokens.tight),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Tokens.gap),
        ) {
            if (onBack != null) {
                val backLabel = S("common.back")
                Box(
                    Modifier
                        .testTag("btn:back")
                        .size(Tokens.touch)
                        .clickable(role = Role.Button, onClick = onBack)
                        .semantics { contentDescription = backLabel },
                    contentAlignment = Alignment.Center,
                ) {
                    // The mark is drawn only; TalkBack says "Back" (common.back, as web's aria-label).
                    Text("‹", style = Type.backMark, modifier = Modifier.clearAndSetSemantics {})
                }
            }
            Text(
                text = title,
                style = Type.title,
                // At large text the whole title shows: the bar then scrolls with the page (ScreenScaffold).
                maxLines = if (bigText) Int.MAX_VALUE else 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = if (onBack == null) Tokens.nudge else Tokens.none),
            )
            if (!bigText) actions?.invoke()
        }
        // At large font sizes the buttons beside the title leave it too little room ("Whitfiel" / "d"), so they get
        // their own row under it.
        if (bigText && actions != null) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Tokens.edge),
                horizontalArrangement = Arrangement.spacedBy(Tokens.gap, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) { actions() }
        }
        // The sync chip has its own row, so a long title is never cut short on a small phone.
        if (syncWords != null) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = Tokens.edge, end = Tokens.edge, bottom = Tokens.pad),
                horizontalArrangement = Arrangement.End,
            ) {
                SyncChip(
                    words = syncWords,
                    online = online,
                    waiting = waitingCount,
                    onClick = onSyncClick,
                )
            }
        }
        Perforation(Modifier.padding(horizontal = Tokens.edge))
    }
}

@Composable
fun BottomBar(
    currentTab: Tab,
    onTab: (Tab) -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(Tokens.paper)
            .navigationBarsPadding(),
    ) {
        Perforation(Modifier.padding(horizontal = Tokens.edge))
        Spacer(Modifier.height(Tokens.gap))
        val tabs = listOf(
            Tab.HOME to S("home.title"),
            Tab.BOOK to S("book.title"),
            Tab.LEDGER to S("ledger.title"),
            Tab.SETTINGS to S("settings.title"),
        )
        // At large font sizes four tabs on one row cut their words short ("Set..."), so they sit two by two.
        val perRow = if (bigText()) 2 else 4
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = Tokens.edge)
                .padding(bottom = Tokens.tight),
            verticalArrangement = Arrangement.spacedBy(Tokens.gap),
        ) {
            for (row in tabs.chunked(perRow)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Tokens.gap),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                for ((tab, label) in row) {
                    val selected = tab == currentTab
                    val shape = RoundedCornerShape(Tokens.corner)
                    val bg = if (selected) Tokens.copyWash else Tokens.sheet
                    val borderCol = if (selected) Tokens.copy else Tokens.rule
                    Box(
                        Modifier
                            .weight(1f)
                            .heightIn(min = Tokens.touch)
                            .background(bg, shape)
                            .border(Tokens.outline, borderCol, shape)
                            .selectable(selected = selected, role = Role.Tab) { onTab(tab) }
                            .testTag("tab:${tab.name.lowercase()}")
                            .padding(horizontal = Tokens.pad, vertical = Tokens.tight),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            style = Type.chip.copy(color = Tokens.ink),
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
            )
        }
        // At large text a pinned top bar leaves the page almost no room (320 x 568 at 200%), so it scrolls with the
        // page, as web's top bar does on a short screen (R-44).
        val barScrolls = scrollable && bigText()
        if (!barScrolls) topBar()

        var scrollMod: Modifier = Modifier
            .weight(1f)
            .fillMaxWidth()
        if (scrollable) {
            scrollMod = scrollMod.verticalScroll(rememberScrollState())
        }

        Box(scrollMod) {
            Column(Modifier.fillMaxWidth()) {
                if (barScrolls) topBar()
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(Tokens.edge),
                    verticalArrangement = Arrangement.spacedBy(Tokens.gap),
                ) {
                    content()
                }
            }
        }

        if (bottomBarAction != null) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(Tokens.paper)
                    .padding(start = Tokens.edge, end = Tokens.edge, top = Tokens.gap, bottom = Tokens.pad),
            ) {
                bottomBarAction()
            }
        }

        if (currentTab != null && onTab != null) {
            BottomBar(currentTab = currentTab, onTab = onTab)
        }
    }
}
