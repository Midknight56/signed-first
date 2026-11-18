package com.midknightltd.signedfirst.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.performClick
import com.midknightltd.signedfirst.data.BusinessRecord
import com.midknightltd.signedfirst.data.FileStore
import com.midknightltd.signedfirst.data.MemoryStore
import com.midknightltd.signedfirst.data.Workspace
import com.midknightltd.signedfirst.data.saveBusiness
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.logic.TestShared
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Spec 3.4 and 3.13 Error: the saved workspace could not be read. Home says "Your saved work on this device could not be read. Nothing was changed." and Price book
 * "Your saved work on this device could not be read. Nothing was changed.", each with "Try again"; the app is not sent to the Tour; and nothing is written
 * over the saved file until it has been read (an empty workspace once replaced every job and signed record).
 */
@RunWith(RobolectricTestRunner::class)
class LoadErrorTest {
    @get:Rule val rule = createComposeRule()

    private val saved = Workspace(
        business = BusinessRecord(businessName = "Apex Renos", currency = "CAD", taxLabel = "HST", taxBp = 1500L, markupBp = 0L, tradeRates = mapOf("electrical" to 9500L)),
        tourDone = true,
    )

    @Before fun setUp() {
        TestShared.install()
        RuntimeEnvironment.setQualifiers("w360dp-h640dp-xxhdpi")
    }

    private fun world(failReads: Int) = DebugWorld(CoroutineScope(SupervisorJob() + Dispatchers.Main), store = MemoryStore(saved, failReads = failReads))

    @Test fun aDamagedFileIsAnErrorAndOnlyAMissingFileIsEmpty() {
        val dir = Files.createTempDirectory("sf-load").toFile()
        assertEquals(Workspace(), FileStore(dir).loadWorkspace())
        File(dir, "local").mkdirs()
        File(dir, "local/workspace.json").writeText("{\"business\": {\"businessName\": ")
        assertFailsWith<Exception> { FileStore(dir).loadWorkspace() }
        // The damaged file is kept beside it, byte for byte, before anything else can touch it.
        assertEquals("{\"business\": {\"businessName\": ", File(dir, "local/workspace.damaged.json").readText())
        assertEquals("{\"business\": {\"businessName\": ", File(dir, "local/workspace.json").readText())
    }

    @Test fun aLoadErrorWritesNothingOverTheSavedFileAndTryAgainLoadsIt() {
        val w = world(failReads = 1)
        assertTrue(w.core.loadError.value)
        assertFalse(w.core.saveBusiness(saved.business!!.copy(businessName = "Other")))
        assertEquals("Apex Renos", w.store.workspace.business!!.businessName)
        assertTrue(w.core.reload())
        assertFalse(w.core.loadError.value)
        assertEquals("Apex Renos", w.core.business!!.businessName)
    }

    @Test fun theAppOpensHomeWithTheErrorNotTheTourAndTryAgainShowsTheJobs() {
        val w = world(failReads = 1)
        rule.setContent { SignedApp(w.core) }
        rule.onNodeWithText("Your saved work on this device could not be read. Nothing was changed.").assertIsDisplayed()
        rule.onNodeWithTag("btn:home-retry").performClick()
        rule.waitForIdle()
        assertEquals(0, rule.onAllNodesWithTextCount("Your saved work on this device could not be read. Nothing was changed."))
    }

    @Test fun priceBookShowsItsOwnError() {
        val w = world(failReads = 1)
        rule.setContent { PriceBookScreen(w.core, onNavigate = {}, onTab = {}) }
        rule.onNodeWithText("Your saved work on this device could not be read. Nothing was changed.").assertIsDisplayed()
        rule.onNodeWithTag("btn:book-retry").performClick()
        rule.waitForIdle()
        assertEquals(0, rule.onAllNodesWithTextCount("Your saved work on this device could not be read. Nothing was changed."))
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTextCount(text: String): Int =
        onAllNodes(androidx.compose.ui.test.hasText(text)).fetchSemanticsNodes().size
}
