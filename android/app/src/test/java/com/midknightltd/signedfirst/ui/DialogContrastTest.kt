package com.midknightltd.signedfirst.ui

import android.graphics.Bitmap
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import com.midknightltd.hybridkit.a11y.Contrast
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Pixel 6 report, 19 Nov (Highwater's "Save your changes?", the same cause here): Material's dialogs draw a default
 * lilac grey box when no colours are given. Every dialog, menu and date picker must draw on the paper, with navy ink at
 * 4.5 to 1 or more. The box colour is read from the drawn pixels.
 */
@RunWith(RobolectricTestRunner::class)
class DialogContrastTest {
    @get:Rule val rule = createComposeRule()

    @Test fun noScreenCallsMaterialsDialogsMenusOrPickersDirectly() {
        val direct = Regex("""(?<![\w])(AlertDialog|DatePickerDialog|DatePicker|TimePicker|DropdownMenu|ModalBottomSheet)\(""")
        val found = File("src/main/java/com/midknightltd/signedfirst/ui").walk().filter { it.isFile && it.name.endsWith(".kt") && it.name != "Dialogs.kt" }
            .flatMap { f -> f.readLines().mapIndexedNotNull { i, l -> if (direct.containsMatchIn(l)) "${f.name}:${i + 1}" else null } }.toList()
        assertEquals(emptyList(), found, "use ThemedDialog, ThemedMenu or ThemedDateDialog")
    }

    private fun boxColour(b: Bitmap): Int = (0 until b.height step 2).flatMap { y -> (0 until b.width step 2).map { x -> b.getPixel(x, y) } }
        .filter { (it ushr 24) == 0xFF }.groupingBy { it }.eachCount().maxBy { it.value }.key

    private fun check(what: String): String? {
        rule.waitForIdle()
        val box = boxColour(rule.onNode(isDialog()).captureToImage().asAndroidBitmap())
        val r = Contrast.ratio(Tokens.ink.toArgb(), box)
        return if (box != Tokens.paper.toArgb() || r < 4.5) "$what: box #%08X, ink %.2f to 1".format(box, r) else null
    }

    @Test fun aDialogDrawsOnThePaper() {
        rule.setContent { ThemedDialog(onDismissRequest = {}, title = { Text(S("common.back"), style = Type.title) }, confirmButton = { PaperButton(text = S("common.ok"), onClick = {}) }) }
        val f = check("dialog")
        assertTrue(f == null, f)
    }

    @Test fun theDatePickerDrawsOnThePaper() {
        rule.setContent { ThemedDateDialog(onDismissRequest = {}, confirmButton = { PaperButton(text = S("common.ok"), onClick = {}) }) { ThemedDatePicker(rememberDatePickerState()) } }
        val f = check("date picker")
        assertTrue(f == null, f)
    }
}
