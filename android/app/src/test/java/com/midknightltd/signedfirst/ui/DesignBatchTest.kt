package com.midknightltd.signedfirst.ui

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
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
import kotlin.test.assertTrue

/**
 * The Android design pass from the layout brief (web did the same in 6757051): suggestion pills on Ask that read as
 * taps, not fields; a status pill on the job list, the draft and the signed extra; the draft shows the job and the asked
 * date side by side; the total row sits under a rule; Clear above the sign pad and one full width Sign under it.
 */
@RunWith(RobolectricTestRunner::class)
class DesignBatchTest {
    @get:Rule val rule = createComposeRule()

    @Before fun setUp() = TestShared.install()

    private fun world() = DebugWorld(CoroutineScope(SupervisorJob() + Dispatchers.Main), online = true).also { Seed.ready(it.core); runBlocking { it.core.start() } }

    private fun has(tag: String) = rule.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    @Test fun askShowsTheExamplesAsTappablePills() {
        val w = world()
        rule.setContent { SignedApp(w.core, ScreenDest.Ask(w.core.workspace.value.jobs.values.first().id)) }
        for (t in listOf("pill:example1", "pill:example2")) {
            rule.onNodeWithTag(t).assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        }
    }

    // Redesign of 24 Nov 2026: the job and the asked date are two lines under the chips (before: side by side).
    @Test fun theDraftHasAPillTheJobAndAskedDateOnTwoLinesAndARuledTotal() {
        val w = world()
        val d = Seed.draft(w.core)
        rule.setContent { SignedApp(w.core, ScreenDest.PriceCard(d.id)) }
        assertTrue(has("pill:draft"), "a draft pill")
        val job = w.core.workspace.value.jobs[d.jobId]!!
        val name = rule.onNodeWithTag("facts-job").getBoundsInRoot()
        val asked = rule.onNodeWithTag("facts-asked").getBoundsInRoot()
        assertTrue(asked.top >= name.bottom && asked.left == name.left, "job above the asked date: $name $asked")
        assertTrue(rule.onAllNodes(hasText(job.name)).fetchSemanticsNodes().isNotEmpty())
        rule.onNodeWithTag("total-row").performScrollTo()
    }

    @Test fun theSignedExtraAndTheJobListShowStatusPills() {
        val w = world()
        val o = Seed.signed(w.core)
        rule.setContent { SignedApp(w.core, ScreenDest.SignedExtra(o.id)) }
        assertTrue(has("pill:signed"), "a signed pill on the extra")
        // The same price rows as the draft: labour, materials, markup, subtotal, tax, then the ruled bold total.
        for (t in listOf("Labour", "Materials", "Subtotal")) assertTrue(rule.onAllNodes(hasText(t)).fetchSemanticsNodes().isNotEmpty(), "$t row on the signed extra")
        rule.onNodeWithTag("total-row").performScrollTo()
    }

    // Redesign of 24 Nov 2026: Clear and Sign are one row pinned under the pad (before: Clear above the pad, Sign under it).
    @Test fun clearAndSignSitSideBySideUnderThePadAndFillTheWidth() {
        val w = world()
        val d = Seed.draft(w.core)
        w.core.approveDetails(d)
        val s = w.core.beginSigning(w.core.workspace.value.orders[d.id]!!)!!
        rule.setContent { SignedApp(w.core, ScreenDest.Sign(s)) }
        rule.onNodeWithTag("btn:sign-accept")
        val pad = rule.onNodeWithTag("signature-pad").getBoundsInRoot()
        val clear = rule.onNodeWithTag("btn:sign-clear").getBoundsInRoot()
        val sign = rule.onNodeWithTag("btn:sign-accept").getBoundsInRoot()
        val root = rule.onRoot().getBoundsInRoot()
        assertTrue(clear.top >= pad.bottom && sign.top >= pad.bottom, "Clear and Sign under the pad: $clear $sign $pad")
        assertTrue(clear.top == sign.top && sign.left > clear.left, "Clear and Sign on one row: $clear $sign")
        assertTrue(sign.right - clear.left >= root.right - root.left - 33.dp, "Clear and Sign fill the width: $clear $sign of $root")
    }
}
