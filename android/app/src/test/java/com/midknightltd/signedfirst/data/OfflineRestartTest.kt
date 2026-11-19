package com.midknightltd.signedfirst.data

import androidx.test.core.app.ApplicationProvider
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.logic.TestShared
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * V53 (spec 9.8, line 3311): a cold restart with no signal after setup. The job and the journal load from the saved
 * file (FileStore, as on a phone), nothing in them changes, and the fonts come from the app's own assets, never the
 * network. Web: tools/dev/offline_v53.mjs.
 */
@RunWith(RobolectricTestRunner::class)
class OfflineRestartTest {
    @Before fun setUp() = TestShared.install()

    @Test fun aColdRestartWithNoSignalLoadsTheJobTheJournalAndTheFonts() = runTest {
        val dir = Files.createTempDirectory("sf-v53").toFile()
        // 1. Setup with signal: the ready workspace, written to the device file.
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val first = DebugWorld(scope, online = true)
        first.core.start()
        assertTrue(first.core.loadReadyWorkspace())
        advanceUntilIdle()
        val before = first.core.workspace.value
        assertTrue(before.jobs.isNotEmpty() && before.journal.isNotEmpty(), "setup saved a job and a journal entry")
        FileStore(dir).saveWorkspace(before)
        scope.cancel()

        // 2. Cold restart with no signal: a new world reads the file.
        val scope2 = CoroutineScope(coroutineContext + SupervisorJob())
        val again = DebugWorld(scope2, online = false, store = MemoryStore(FileStore(dir).loadWorkspace()))
        again.core.start()
        advanceUntilIdle()
        val after = again.core.workspace.value
        assertEquals(before.jobs, after.jobs, "the jobs load whole")
        assertEquals(before.orders, after.orders, "the orders load whole")
        assertEquals(before.journal, after.journal, "the journal loads unchanged")
        assertTrue(after.openJobs().any { it.name == "Whitfield basement" }, "the ready job is open: ${after.openJobs().map { it.name }}")
        scope2.cancel()

        // 3. The fonts are in the app (MainActivity and Pdf.kt read assets/fonts); no font comes from the network.
        val assets = ApplicationProvider.getApplicationContext<android.content.Context>().assets
        for (f in listOf("Barlow-Regular.ttf", "Barlow-SemiBold.ttf")) {
            val bytes = assets.open("fonts/$f").use { it.readBytes() }
            assertTrue(bytes.size > 10_000, "fonts/$f ships in the app")
        }
        dir.deleteRecursively()
    }
}
