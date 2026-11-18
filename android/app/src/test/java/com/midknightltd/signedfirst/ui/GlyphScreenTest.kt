package com.midknightltd.signedfirst.ui

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import com.midknightltd.signedfirst.data.approveDetails
import com.midknightltd.signedfirst.data.beginSigning
import com.midknightltd.signedfirst.data.saveOrder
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
import java.io.File
import kotlin.test.assertEquals

/** V57 on the sign screen: the character that would not print is named in words, and Sign stays off. */
@RunWith(RobolectricTestRunner::class)
class GlyphScreenTest {
    @get:Rule val rule = createComposeRule()

    @Before fun setUp() = TestShared.install()

    @Test fun v57TheSignScreenNamesACharacterThatCannotBePrintedAndKeepsSignOff() {
        val w = DebugWorld(
            CoroutineScope(SupervisorJob() + Dispatchers.Main),
            online = true,
            fontBytes = { File("src/main/assets/fonts/Barlow-Regular.ttf").readBytes() },
        ).also { Seed.ready(it.core); runBlocking { it.core.start() } }
        val d = Seed.draft(w.core)
        val first = d.lines.first()
        runBlocking { w.core.saveOrder(d.copy(lines = listOf(first.copy(work = "Snow ☃ guard")) + d.lines.drop(1))) }
        w.core.approveDetails(w.core.workspace.value.orders[d.id]!!)
        val s = w.core.beginSigning(w.core.workspace.value.orders[d.id]!!)!!
        rule.setContent { SignedApp(w.core, ScreenDest.Sign(s)) }
        rule.onNodeWithTag("btn:sign-accept").assertIsNotEnabled()
        assertEquals(1, rule.onAllNodes(hasText("This character cannot be printed: ☃", substring = true)).fetchSemanticsNodes().size)
    }
}
