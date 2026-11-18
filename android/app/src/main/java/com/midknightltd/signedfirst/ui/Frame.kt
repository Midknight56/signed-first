package com.midknightltd.signedfirst.ui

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
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = Tokens.edge, vertical = Tokens.tight),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Tokens.gap),
        ) {
            if (onBack != null) {
                Box(
                    Modifier
                        .testTag("btn:back")
                        .size(Tokens.touch)
                        .clickable(role = Role.Button, onClick = onBack),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("‹", style = Type.backMark)
                }
            }
            Text(
                text = title,
                style = Type.title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = if (onBack == null) Tokens.nudge else Tokens.none),
            )
            actions?.invoke()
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
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = Tokens.edge)
                .padding(bottom = Tokens.tight),
            horizontalArrangement = Arrangement.spacedBy(Tokens.gap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val tabs = listOf(
                Tab.HOME to S("home.title"),
                Tab.BOOK to S("book.title"),
                Tab.LEDGER to S("ledger.title"),
                Tab.SETTINGS to S("settings.title"),
            )
            for ((tab, label) in tabs) {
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
                        .clickable(role = Role.Tab) { onTab(tab) }
                        .testTag("tab:${tab.name.lowercase()}")
                        .padding(horizontal = Tokens.pad, vertical = Tokens.tight),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        style = Type.chip.copy(color = Tokens.ink),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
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
        TopBar(
            title = title,
            onBack = onBack,
            syncWords = syncWords,
            online = online,
            waitingCount = waitingCount,
            onSyncClick = onSyncClick,
            actions = actions,
        )

        var scrollMod: Modifier = Modifier
            .weight(1f)
            .fillMaxWidth()
        if (scrollable) {
            scrollMod = scrollMod.verticalScroll(rememberScrollState())
        }

        Box(scrollMod) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(Tokens.edge),
                verticalArrangement = Arrangement.spacedBy(Tokens.gap),
            ) {
                content()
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
