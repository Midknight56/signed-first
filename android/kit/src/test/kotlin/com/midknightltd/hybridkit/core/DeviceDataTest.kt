package com.midknightltd.hybridkit.core

import com.midknightltd.hybridkit.ledger.FileLedgerStore
import com.midknightltd.hybridkit.ledger.LedgerEntry
import com.midknightltd.hybridkit.preview.LoggedPayload
import com.midknightltd.hybridkit.preview.PayloadLog
import com.midknightltd.hybridkit.queue.CloudQueue
import com.midknightltd.hybridkit.queue.MemoryJobStore
import com.midknightltd.hybridkit.queue.StepBackoff
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

// "Delete my data" on this device: one kit call empties every store the kit owns, so nothing is left behind.
class DeviceDataTest {
    private val clock = TestClock()

    private val jobs = MemoryJobStore()

    private fun planted(): Triple<MemoryKeyValueStore, File, CloudQueue> {
        val prefs = MemoryKeyValueStore()
        PayloadLog(prefs).add(LoggedPayload("f", "a sent line", 11, 1L))
        prefs.putString("kit.payload_log.damaged", "[{")
        prefs.putString("kit.device_option", "PREVIEW")
        val ledgerFile = File(Files.createTempDirectory("kit-ledger").toFile(), "ledger.json")
        return Triple(prefs, ledgerFile, CloudQueue(jobs, StepBackoff(), { listOf("gemini-a") }, "phone-1", clock, hasStandingYes = { true }))
    }

    @Test fun deleteDeviceDataEmptiesEveryKitStore() = runTest {
        val (prefs, ledgerFile, queue) = planted()
        val ledger = FileLedgerStore(ledgerFile)
        ledger.add(LedgerEntry("f", Side.DEVICE, true, null, null, 0, null, 0, 1L))
        queue.enqueue("second_reader", payload = "the ask")
        var cacheCleared = 0
        assertTrue(ledgerFile.exists())
        assertEquals(1, jobs.all().size)

        deleteDeviceData(stores = listOf(prefs), ledger = ledger, queue = queue, cache = LocalCache { cacheCleared++ })

        assertNull(prefs.getString("kit.payload_log"))
        assertNull(prefs.getString("kit.payload_sent_bytes"))
        assertNull(prefs.getString("kit.payload_log.damaged"))
        assertNull(prefs.getString("kit.device_option"))
        assertFalse(ledgerFile.exists(), "the ledger file is deleted, not left empty")
        assertEquals(0, jobs.all().size)
        assertEquals(0, queue.counts.value.waiting)
        assertEquals(1, cacheCleared)
    }

    @Test fun oneStepThatFailsDoesNotStopTheOthers() = runTest {
        val (prefs, ledgerFile, queue) = planted()
        queue.enqueue("second_reader", payload = "the ask")
        val e = assertFailsWith<IllegalStateException> {
            deleteDeviceData(stores = listOf(prefs), ledger = FileLedgerStore(ledgerFile), queue = queue, cache = LocalCache { error("cache busy") })
        }
        assertTrue(e.message!!.contains("cache busy"))
        assertNull(prefs.getString("kit.payload_log"))
        assertEquals(0, jobs.all().size)
    }

    // The app's own job store (FileJobStore keeps local/jobs.json) must say how to clear itself; a silent default
    // would leave the jobs file behind after "Delete my data".
    @Test fun anAppJobStoreWithNoClearMakesTheDeleteFailInsteadOfLeavingJobs() = runTest {
        val m = MemoryJobStore()
        val own = object : com.midknightltd.hybridkit.queue.JobStore {
            override suspend fun all() = m.all()
            override suspend fun put(job: com.midknightltd.hybridkit.queue.CloudJob) = m.put(job)
            override suspend fun remove(id: String) = m.remove(id)
            override suspend fun claim(id: String, deviceId: String, nowMs: Long, leaseMs: Long) = m.claim(id, deviceId, nowMs, leaseMs)
            override fun observe() = m.observe()
        }
        val q = CloudQueue(own, StepBackoff(), { listOf("gemini-a") }, "phone-1", clock, hasStandingYes = { true })
        assertFailsWith<UnsupportedOperationException> { deleteDeviceData(stores = emptyList(), queue = q) }
    }
}
