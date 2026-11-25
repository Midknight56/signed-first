package com.midknightltd.signedfirst.ui

import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.midknightltd.hybridkit.fake.FakeAnswer
import com.midknightltd.hybridkit.fake.FakeWorld
import com.midknightltd.hybridkit.gate.DeviceStatus
import com.midknightltd.signedfirst.data.Features
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.debug.FakeDeviceControl
import com.midknightltd.signedfirst.logic.Shared
import com.midknightltd.signedfirst.logic.TestShared
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import kotlin.test.assertEquals

/**
 * As the web (jobs.tsx): after the phone's model splits the pasted client line, each field it filled carries the
 * "On this device" chip. No chip before, and none on a field it left alone.
 */
@RunWith(RobolectricTestRunner::class)
class ClientFilledChipTest {
    @get:Rule val rule = createComposeRule()

    @Before fun setUp() {
        TestShared.install()
        RuntimeEnvironment.setQualifiers("w360dp-h640dp-xxhdpi")
    }

    private val tags = listOf("chip:filled-client", "chip:filled-site", "chip:filled-contact")

    private fun count(tag: String) = rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().size

    @Test fun eachFilledFieldSaysItWasReadOnThisDevice() {
        val w = DebugWorld(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main),
            device = FakeDeviceControl(status = DeviceStatus.AVAILABLE),
            world = FakeWorld(deviceAvailable = true),
            answers = listOf(
                FakeAnswer(
                    feature = Features.CLIENT_LINE,
                    text = Shared.json("fixtures/model/client_line/ok.json")["raw"]!!.jsonPrimitive.content,
                ),
            ),
        )
        Seed.ready(w.core)
        kotlinx.coroutines.runBlocking { w.core.start(); w.core.gate.refresh() }
        rule.setContent { SignedApp(w.core, ScreenDest.JobEdit(null, false)) }
        rule.waitForIdle()
        assertEquals(listOf(0, 0, 0), tags.map(::count), "no chip before the split")
        rule.onNodeWithTag("field:jobPaste").performTextInput("Dana Whitfield 14 Birch Lane 902 555 0143 dana@example.com")
        rule.onNodeWithTag("btn:job-split").performScrollTo().performClick()
        var tries = 0
        fun filled() = rule.onAllNodes(hasTestTag("field:clientName") and hasText("Dana Whitfield", substring = true), useUnmergedTree = true)
            .fetchSemanticsNodes().size
        while (tries++ < 200 && filled() == 0) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            rule.waitForIdle()
            Thread.sleep(10)
        }
        rule.waitForIdle()
        rule.onNodeWithTag("field:clientName").assertTextContains("Dana Whitfield")
        assertEquals(listOf(1, 1, 1), tags.map(::count), "each filled field carries the chip")
    }
}
