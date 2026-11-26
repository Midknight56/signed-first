package com.midknightltd.signedfirst.ui

import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.junit4.createComposeRule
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
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File
import kotlin.test.assertTrue

/**
 * New job after the phone's model split the client line: the "On this device" chip under each filled field. Light and
 * dark, and 320 dp wide with the text at 200%. Written to build/captures/side-chip/<variant>/job-edit.png.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
class ClientFilledPicturesTest(private val variant: Variant) {
    data class Variant(val name: String, val w: Int, val h: Int, val fontScale: Float, val dark: Boolean) {
        override fun toString() = name
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun variants(): List<Array<Any>> = listOf(
            Variant("390-light", 390, 1500, 1f, false),
            Variant("390-dark", 390, 1500, 1f, true),
            Variant("320-text200-light", 320, 3000, 2f, false),
            Variant("320-text200-dark", 320, 3000, 2f, true),
        ).map { arrayOf<Any>(it) }
    }

    @get:Rule val rule = createComposeRule()

    @Before fun setUp() {
        TestShared.install()
        Tokens.dark = variant.dark
        LinearFont.on(variant.fontScale)
        RuntimeEnvironment.setQualifiers("w${variant.w}dp-h${variant.h}dp-${if (variant.dark) "night" else "notnight"}-xxhdpi")
        RuntimeEnvironment.setFontScale(variant.fontScale)
    }

    @After fun tearDown() {
        Tokens.dark = false
        LinearFont.off()
    }

    @Test fun missingClientModelOffersTheDownload() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        try {
            val world = DebugWorld(scope = scope, device = FakeDeviceControl(DeviceStatus.DOWNLOADABLE))
            Seed.ready(world.core)
            kotlinx.coroutines.runBlocking { world.core.gate.refresh() }
            rule.setContent { SignedApp(world.core, ScreenDest.JobEdit(null, false)) }
            rule.onNodeWithText("Download the model").assertExists()
            rule.onNodeWithText("Nothing was filled. Type the details.").assertDoesNotExist()
        } finally {
            scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
        }
    }

    @Test fun jobEditAfterTheSplit() {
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
        w.core.save({ it.copy(unsynced = emptySet()) })
        rule.setContent { SignedApp(w.core, ScreenDest.JobEdit(null, false)) }
        rule.waitForIdle()
        rule.onNodeWithTag("field:jobPaste").performTextInput("Dana Whitfield 14 Birch Lane 902 555 0143 dana@example.com")
        rule.onNodeWithTag("btn:job-split").performScrollTo().performClick()
        var tries = 0
        while (tries++ < 100 && rule.onAllNodesWithTag("chip:filled-contact", useUnmergedTree = true).fetchSemanticsNodes().isEmpty()) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            rule.waitForIdle()
            Thread.sleep(10)
        }
        rule.waitForIdle()
        assertTrue(rule.density.fontScale == variant.fontScale, "rendered at font scale ${rule.density.fontScale}")
        CaptureKit.save(rule, "side-chip/${variant.name}/job-edit")
        assertTrue(File(CaptureKit.dir, "side-chip/${variant.name}/job-edit.png").exists())
    }
}
