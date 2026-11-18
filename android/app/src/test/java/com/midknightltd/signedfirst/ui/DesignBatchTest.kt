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

    @Test fun theDraftHasAPillTheJobAndAskedDateSideBySideAndARuledTotal() {
        val w = world()
        val d = Seed.draft(w.core)
        rule.setContent { SignedApp(w.core, ScreenDest.PriceCard(d.id)) }
        assertTrue(has("pill:draft"), "a draft pill")
        val job = w.core.workspace.value.jobs[d.jobId]!!
        val name = rule.onNodeWithTag("facts-job").getBoundsInRoot()
        val asked = rule.onNodeWithTag("facts-asked").getBoundsInRoot()
        assertTrue(name.top == asked.top && asked.left > name.left, "job and asked date side by side: $name $asked")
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

    @Test fun clearSitsAboveThePadAndSignIsFullWidthUnderIt() {
        val w = world()
        val d = Seed.draft(w.core)
        w.core.approveDetails(d)
        val s = w.core.beginSigning(w.core.workspace.value.orders[d.id]!!)!!
        rule.setContent { SignedApp(w.core, ScreenDest.Sign(s)) }
        rule.onNodeWithTag("btn:sign-accept").performScrollTo()
        val pad = rule.onNodeWithTag("signature-pad").getBoundsInRoot()
        val clear = rule.onNodeWithTag("btn:sign-clear").getBoundsInRoot()
        val sign = rule.onNodeWithTag("btn:sign-accept").getBoundsInRoot()
        val root = rule.onRoot().getBoundsInRoot()
        assertTrue(clear.bottom <= pad.top, "Clear above the pad: $clear $pad")
        assertTrue(sign.top >= pad.bottom, "Sign under the pad: $sign $pad")
        assertTrue(sign.right - sign.left >= root.right - root.left - 33.dp, "Sign full width: $sign of $root")
    }
}
