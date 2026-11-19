package com.midknightltd.signedfirst.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.junit4.createComposeRule
import com.midknightltd.signedfirst.logic.TestShared
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import kotlin.test.assertEquals

/** The unfilled slot check the screen walk runs (CaptureKit.slotProblems, kit UnfilledSlots) finds a planted slot. */
@RunWith(RobolectricTestRunner::class)
class BadSlotsTest {
    @get:Rule val rule = createComposeRule()

    @Before fun setUp() {
        TestShared.install()
        RuntimeEnvironment.setQualifiers("w360dp-h640dp-xxhdpi")
    }

    @Test fun aSlotInATextAContentDescriptionOrADialogIsNamed() {
        rule.setContent {
            Column {
                Text("Signed by {name}")
                Text("Price book", Modifier.semantics { contentDescription = "Open {screen}" })
                Text("Totals: {a: 1} {} {1}") // not slots
            }
            AlertDialog(onDismissRequest = {}, confirmButton = {}, text = { Text("Change order {label} is saved") })
        }
        assertEquals(
            listOf(
                "planted: shows the unfilled slot \"{name}\"",
                "planted: shows the unfilled slot \"{screen}\"",
                "planted: shows the unfilled slot \"{label}\"",
            ),
            CaptureKit.slotProblems(rule, "planted"),
        )
    }

    @Test fun aCleanScreenHasNone() {
        rule.setContent { Text("Signed by Dana Whitfield") }
        assertEquals(emptyList(), CaptureKit.slotProblems(rule, "clean"))
    }
}
