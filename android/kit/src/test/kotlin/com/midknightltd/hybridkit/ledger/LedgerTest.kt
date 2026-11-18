package com.midknightltd.hybridkit.ledger

import com.midknightltd.hybridkit.ai.RunRecord
import com.midknightltd.hybridkit.core.FailureKind
import com.midknightltd.hybridkit.core.Side
import com.midknightltd.hybridkit.core.TestClock
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest

class LedgerTest {
    private fun rec(feature: String, side: Side?, ok: Boolean = true, bytes: Int = 0, failure: FailureKind? = null) =
        RunRecord(feature, side, ok, failure, null, if (side == Side.CLOUD) "gemini-a" else null, 10, bytes, 1)

    @Test fun countsBySide() = runTest {
        val ledger = HybridLedger(MemoryLedgerStore(), TestClock())
        ledger.onRun(rec("rows", Side.DEVICE))
        ledger.onRun(rec("rows", Side.DEVICE))
        ledger.onRun(rec("rows", Side.CLOUD, bytes = 120))
        ledger.onRun(rec("letter", Side.CLOUD, bytes = 30))
        ledger.onRun(rec("letter", null, ok = false, failure = FailureKind.OFFLINE))
        ledger.note("rows", Side.APP, ok = true)
        ledger.note("rows", Side.DEVICE, ok = false, rejectReason = "required")
        val counts = ledger.counts(listOf("rows", "letter", "booklet"), mapOf("booklet" to 2))
        assertEquals(FeatureCounts("rows", onDevice = 2, inCloud = 1, byApp = 1, rejected = 1, waiting = 0), counts[0])
        assertEquals(FeatureCounts("letter", onDevice = 0, inCloud = 1, byApp = 0, rejected = 0, waiting = 0), counts[1])
        assertEquals(FeatureCounts("booklet", 0, 0, 0, 0, 2), counts[2])
        assertEquals(150L, ledger.sentBytes())
    }

    @Test fun theFileStoreKeepsEntriesAcrossRuns() = runTest {
        val file = Files.createTempFile("ledger", ".jsonl").toFile()
        val a = FileLedgerStore(file)
        a.add(LedgerEntry("rows", Side.DEVICE, true, null, null, 12, null, 0, 5))
        a.add(LedgerEntry("rows", Side.CLOUD, false, "schema", null, 30, "gemini-a", 99, 6))
        val b = FileLedgerStore(file)
        assertEquals(2, b.all().size)
        assertEquals("schema", b.all()[1].rejectReason)
        b.clear()
        assertEquals(0, FileLedgerStore(file).all().size)
        file.delete()
    }
}
