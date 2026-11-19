package com.midknightltd.signedfirst.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.midknightltd.signedfirst.data.ClauseRecord
import com.midknightltd.signedfirst.data.StoreJson
import com.midknightltd.signedfirst.logic.TestShared
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals

/**
 * R40 parity (SF-IOS-GAPS I22), as web tests/unit/source-not-reported.test.ts and source-chip-unknown.test.ts. Web and
 * the iPhone store the source UNKNOWN when the SDK reply named no side. Android reads such a record as it is, and its chip
 * says "Source not reported", never "In the cloud" or "On this device", on the chip and on the sheet it opens.
 */
@RunWith(RobolectricTestRunner::class)
class SourceNotReportedTest {
    @get:Rule val rule = createComposeRule()

    @Before fun setUp() = TestShared.install()

    @Test fun anUnknownSourceIsReadFromTheStoreAndOldOnesAsTheyWere() {
        val old = ClauseRecord(text = "The contractor supplies all fixtures.", cards = emptyList(), status = "read", source = "IN_CLOUD")
        val sent = StoreJson.encodeToString(ClauseRecord.serializer(), old)
        assertEquals("IN_CLOUD", StoreJson.decodeFromString(ClauseRecord.serializer(), sent).source)
        assertEquals("UNKNOWN", StoreJson.decodeFromString(ClauseRecord.serializer(), sent.replace("\"IN_CLOUD\"", "\"UNKNOWN\"")).source)
    }

    @Test fun theChipAndItsSheetSaySourceNotReported() {
        rule.setContent { Column { SourceChip(source = "UNKNOWN", tag = "unknown"); SourceChip(source = "IN_CLOUD", tag = "cloud") } }
        rule.waitForIdle()
        assertEquals(1, rule.onAllNodesWithText("Source not reported", useUnmergedTree = true).fetchSemanticsNodes().size)
        assertEquals(1, rule.onAllNodesWithText("In the cloud", useUnmergedTree = true).fetchSemanticsNodes().size, "only the reported cloud chip")
        assertEquals(0, rule.onAllNodesWithText("On this device", useUnmergedTree = true).fetchSemanticsNodes().size)
        rule.onNodeWithText("Source not reported").performClick()
        rule.waitForIdle()
        assertEquals(1, rule.onAllNodesWithText("In the cloud", useUnmergedTree = true).fetchSemanticsNodes().size, "the sheet does not say cloud")
        assertEquals(true, rule.onAllNodesWithText("Source not reported", useUnmergedTree = true).fetchSemanticsNodes().size >= 2)
    }
}
