package com.midknightltd.signedfirst.data

import com.midknightltd.hybridkit.queue.CloudJob
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.logic.TestShared
import com.midknightltd.signedfirst.ui.Seed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/**
 * Delete my data on this device goes through the kit's deleteDeviceData (spec 4.8): the queued jobs file, the ledger,
 * the key value store and Firestore's offline cache. FileJobStore must say how it clears itself (the kit throws if not).
 */
@RunWith(RobolectricTestRunner::class)
class DeviceDeleteTest {
    @Before fun setUp() = TestShared.install()

    @Test fun fileJobStoreClearsItsFileAndItsMemory() = runBlocking {
        val f = File.createTempFile("jobs", ".json").also { it.delete() }
        val store = FileJobStore(f)
        store.put(CloudJob(id = "j1", kind = "scope_draft", payload = "words"))
        assert(f.exists())
        store.clearLocal()
        assertFalse(f.exists(), "the file is gone")
        assertEquals(0, store.all().size, "memory is empty")
        assertEquals(0, FileJobStore(f).all().size, "a restart finds nothing")
    }

    @Test fun eraseLocalClearsEveryKitStoreAndTheCache() = runBlocking {
        val w = DebugWorld(CoroutineScope(SupervisorJob() + Dispatchers.Main))
        Seed.ready(w.core)
        w.env.prefs.putString("kit.skip_preview.scope_draft", "true")
        w.env.jobStore.put(CloudJob(id = "j1", kind = "scope_draft", payload = "words"))
        w.core.eraseLocal()
        assertEquals(1, w.cacheCleared, "Firestore's offline cache is cleared")
        assertNull(w.env.prefs.getString("kit.skip_preview.scope_draft"), "the key value store is empty")
        assertEquals(0, w.env.jobStore.all().size)
        assertEquals(0, w.env.ledgerStore.all().size)
    }
}
