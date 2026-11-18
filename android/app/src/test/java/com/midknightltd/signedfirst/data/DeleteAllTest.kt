package com.midknightltd.signedfirst.data

import android.content.Context
import com.midknightltd.hybridkit.base.SignInState
import com.midknightltd.hybridkit.core.Clock
import com.midknightltd.hybridkit.core.PrefsKeyValueStore
import com.midknightltd.hybridkit.fake.FakeEngine
import com.midknightltd.hybridkit.ledger.FileLedgerStore
import com.midknightltd.hybridkit.queue.CloudJob
import com.midknightltd.signedfirst.debug.FakeDeviceControl
import com.midknightltd.hybridkit.core.FixedSignal
import com.midknightltd.signedfirst.logic.TestShared
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Spec 4.8 Delete my data: after it, nothing the app owns is left on this device. Not the workspace, not a damaged
 * copy, not the ledger of model runs, not a queued cloud job with its words, not the kit's log of words sent, not the
 * settings file, not an exported PDF or CSV in the cache. The test lists every file and every setting the app owns.
 */
@RunWith(RobolectricTestRunner::class)
class DeleteAllTest {
    @Before fun setUp() = TestShared.install()

    private fun owned(ctx: Context, root: File): List<String> {
        val files = (root.walkTopDown() + File(ctx.cacheDir, "orders").walkTopDown()).filter { it.isFile }.map { it.path }
        val prefs = ctx.getSharedPreferences("hybrid_kit", Context.MODE_PRIVATE).all.keys.map { "pref:$it" }
        return (files + prefs).toList()
    }

    @Test fun deleteMyDataLeavesNoFileAndNoSetting() = runTest {
        val ctx = RuntimeEnvironment.getApplication()
        val root = File(ctx.noBackupFilesDir, "t-${System.nanoTime()}").apply { mkdirs() }
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val prefs = PrefsKeyValueStore(ctx)
        val jobs = FileJobStore(File(root, "local/jobs.json"))
        val env = Env(
            store = FileStore(root),
            account = LocalOnlyAccount(SignInState.NeedsSignal, acceptWrites = false),
            engine = FakeEngine(),
            deviceControl = FakeDeviceControl(),
            prefs = prefs,
            signal = FixedSignal(true),
            configValue = { null },
            refreshConfig = { true },
            ledgerStore = FileLedgerStore(File(root, "local/ledger.json")),
            jobStore = jobs,
            clock = Clock.SYSTEM,
            deviceId = "dev-1",
            scope = scope,
            today = { "2026-11-18" },
            wipeDevice = { androidWipeDevice(ctx) },
        )
        val core = Core(env)
        assertTrue(core.loadReadyWorkspace())
        prefs.putString("device.id", "dev-1")
        prefs.putString("kit.payload_log", "[{\"words\":\"add two pot lights\"}]")
        jobs.put(CloudJob(id = "j1", kind = "scope_draft", payload = "add two pot lights", createdAt = 1L, updatedAt = 1L))
        env.ledgerStore.add(com.midknightltd.hybridkit.ledger.LedgerEntry("scope_draft", null, true, null, null, 10L, "m", 18, 1L))
        File(root, "local/workspace.damaged.json").writeText("{")
        File(ctx.cacheDir, "orders").apply { mkdirs() }.resolve("CO-1.pdf").writeBytes(byteArrayOf(1, 2, 3))
        assertTrue(owned(ctx, root).size >= 6, "before: ${owned(ctx, root)}")

        assertTrue(core.deleteMyData())

        assertEquals(emptyList(), owned(ctx, root))
        assertEquals(emptyList(), jobs.all())
        scope.cancel()
    }
}
