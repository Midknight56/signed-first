package com.midknightltd.signedfirst.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import com.midknightltd.signedfirst.data.approveDetails
import com.midknightltd.signedfirst.data.beginSigning
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.logic.TestShared
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.math.max
import kotlin.math.min
import kotlin.test.assertTrue

/**
 * Lead's design rule, 18 Nov (web: tests/e2e/disabled-look.spec.ts): a disabled button is never grey and never looks
 * like its enabled self. Every kind shows the primary at lower strength on the paper (Tokens.offFill), navy words at
 * 4.5 to 1 or more, a dashed edge, and a reason line under it says why it is off.
 */
@RunWith(RobolectricTestRunner::class)
class DisabledLookTest {
    @get:Rule val rule = createComposeRule()

    @Before fun setUp() = TestShared.install()

    private fun ratio(a: Color, b: Color): Double {
        val x = a.luminance().toDouble(); val y = b.luminance().toDouble()
        return (max(x, y) + 0.05) / (min(x, y) + 0.05)
    }

    private fun sat(c: Color) = (max(c.red, max(c.green, c.blue)) - min(c.red, min(c.green, c.blue))) * 255

    @Test fun everyDisabledKindIsTintedNotGreyAndReadsAt45() {
        for (kind in PaperButtonKind.values()) {
            val off = paperButtonLook(kind, enabled = false)
            val on = paperButtonLook(kind, enabled = true)
            assertTrue(off.bg != on.bg || off.fg != on.fg, "$kind: disabled looks the same as enabled")
            assertTrue(off.dashed, "$kind: a disabled edge is dashed")
            assertTrue(off.bg.alpha == 1f && sat(off.bg) >= 12f, "$kind: the fill carries the primary's tint, sat ${sat(off.bg)}")
            assertTrue(ratio(off.fg, off.bg) >= 4.5, "$kind: words at ${ratio(off.fg, off.bg)} to 1")
        }
    }

    private fun count(text: String) = rule.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().size

    @Test fun aDisabledSignSaysWhy() {
        val w = DebugWorld(CoroutineScope(SupervisorJob() + Dispatchers.Main), online = true).also { Seed.ready(it.core); runBlocking { it.core.start() } }
        val d = Seed.draft(w.core)
        w.core.approveDetails(d)
        val s = w.core.beginSigning(w.core.workspace.value.orders[d.id]!!)!!
        rule.setContent { SignedApp(w.core, ScreenDest.Sign(s)) }
        rule.onNodeWithTag("btn:sign-accept").assertIsNotEnabled()
        assertTrue(count("Type the name, tick the box and draw a signature to sign.") == 1)
    }

    @Test fun aShortAskKeepsDraftOffAndSaysWhy() {
        val w = DebugWorld(CoroutineScope(SupervisorJob() + Dispatchers.Main), online = true).also { Seed.ready(it.core); runBlocking { it.core.start() } }
        val job = w.core.workspace.value.jobs.values.first()
        rule.setContent { SignedApp(w.core, ScreenDest.Ask(job.id)) }
        rule.onNodeWithTag("btn:ask-draft").assertIsNotEnabled()
        assertTrue(count("Write a few more words to draft it.") == 1)
    }
}
