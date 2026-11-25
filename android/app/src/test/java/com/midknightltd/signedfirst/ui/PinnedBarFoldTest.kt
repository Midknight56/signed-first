package com.midknightltd.signedfirst.ui

import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.midknightltd.hybridkit.gate.DeviceStatus
import com.midknightltd.signedfirst.data.approveDetails
import com.midknightltd.signedfirst.data.beginSigning
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.debug.FakeDeviceControl
import com.midknightltd.signedfirst.logic.TestShared
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import kotlin.test.assertTrue

/**
 * A screen with a pinned action bar on a 320 x 568 dp phone. At a large text size the bar scrolls with the page (as the
 * iPhone apps do), so the page keeps the room: at 200% Home showed no job at all under the pinned New extra. At a normal
 * text size the bar stays pinned (spec 3.4).
 */
@RunWith(RobolectricTestRunner::class)
class PinnedBarFoldTest {
    @get:Rule val rule = createComposeRule()

    @Before fun setUp() = TestShared.install()

    @After fun tearDown() = LinearFont.off()

    private fun phone(scale: Float) {
        RuntimeEnvironment.setQualifiers("w320dp-h568dp-xxhdpi")
        RuntimeEnvironment.setFontScale(scale)
        LinearFont.on(scale)
    }

    private fun world() = DebugWorld(
        CoroutineScope(SupervisorJob() + Dispatchers.Main),
        FakeDeviceControl(DeviceStatus.UNAVAILABLE),
        online = true,
        config = mutableMapOf("cloud_enabled" to "true"),
    ).also { Seed.ready(it.core) }

    private val barInPage get() = rule.onAllNodes(hasTestTag("bottom-action") and hasAnyAncestor(hasTestTag("page-scroll"))).fetchSemanticsNodes().size
    private val bars get() = rule.onAllNodes(hasTestTag("bottom-action")).fetchSemanticsNodes().size

    private fun largeText(screen: String, w: DebugWorld, start: ScreenDest, act: () -> Unit = {}) {
        phone(2f)
        rule.setContent { SignedApp(w.core, start) }
        rule.waitForIdle()
        act()
        rule.waitForIdle()
        val d = rule.density.density
        val file = "fold/" + screen.replace(' ', '-')
        // Pictures for the review: the first screenful, then the page scrolled to its action bar.
        CaptureKit.save(rule, file)
        val page = rule.onNodeWithTag("page-scroll").fetchSemanticsNode().boundsInRoot.height / d
        assertTrue(page >= 568f / 3f, "$screen: the page has $page dp of 568")
        assertTrue(barInPage == 1, "$screen: the action bar is pinned at 200% text (in the page: $barInPage); the page has $page dp of 568")
        rule.onNodeWithTag("bottom-action").performScrollTo()
        rule.waitForIdle()
        CaptureKit.save(rule, "$file-end")
    }

    @Test fun homeAtLargeTextShowsAJobAndTheBarScrolls() {
        val w = world()
        val job = Seed.signed(w.core).let { w.core.workspace.value.jobs.getValue(it.jobId) }
        largeText("home", w, ScreenDest.Home)
        val names = rule.onAllNodes(hasText(job.name, substring = true), useUnmergedTree = true).fetchSemanticsNodes()
        val d = rule.density.density
        val page = rule.onNodeWithTag("page-scroll").fetchSemanticsNode().boundsInRoot
        val jobsAt = rule.onAllNodes(hasText(S("home.jobs")), useUnmergedTree = true).fetchSemanticsNodes().map { it.positionInRoot.y / d }
        val link = rule.onNodeWithTag("btn:home-newJob").fetchSemanticsNode().positionInRoot.y / d
        assertTrue(names.any { it.boundsInRoot.height > 0f }, "no job shows on Home without scrolling: the page ends at ${page.bottom / d} dp, Jobs at $jobsAt, New job at $link, the job name at ${names.map { it.positionInRoot.y / d }}")
    }

    @Test fun thePriceCardBarScrollsAtLargeText() = world().let { w -> largeText("price card", w, ScreenDest.PriceCard(Seed.draft(w.core).id)) }

    @Test fun theSignBarScrollsAtLargeText() = world().let { w ->
        val d = Seed.draft(w.core)
        w.core.approveDetails(d)
        val session = w.core.beginSigning(w.core.workspace.value.orders[d.id]!!)!!
        largeText("sign", w, ScreenDest.Sign(session)) { rule.onNodeWithText(S("sign.notStarted")).performClick() }
    }

    @Test fun atNormalTextTheBarStaysPinned() {
        phone(1f)
        val w = world()
        Seed.signed(w.core)
        rule.setContent { SignedApp(w.core, ScreenDest.Home) }
        rule.waitForIdle()
        assertTrue(bars == 1 && barInPage == 0, "at normal text the bar is pinned (bars $bars, in the page $barInPage)")
    }
}
