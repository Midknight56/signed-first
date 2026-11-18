package com.midknightltd.hybridkit.core

import com.midknightltd.hybridkit.ledger.LedgerStore
import com.midknightltd.hybridkit.queue.CloudQueue
import kotlinx.coroutines.CancellationException

/** A cache the kit keeps on the device for a cloud service. KitFirebase's is Firestore's offline cache. */
fun interface LocalCache {
    suspend fun clearLocalCache()
}

/**
 * "Delete my data" on this device: empties every store the kit owns. The key value stores (payload log, byte totals,
 * "do not show again" ticks, the device model option, every ".damaged" copy), the ledger (its file is deleted), the
 * queue's jobs held on this device, and the Firestore offline cache. The cloud copy is the app's to delete (its own
 * call to the server). Every step runs even when one fails; then the first failure is thrown, the rest attached.
 */
suspend fun deleteDeviceData(
    stores: List<KeyValueStore>,
    ledger: LedgerStore? = null,
    queue: CloudQueue? = null,
    cache: LocalCache? = null,
) {
    val failures = mutableListOf<Throwable>()
    suspend fun step(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            failures += e
        }
    }
    step { queue?.clearLocal() }
    step { ledger?.clear() }
    for (s in stores) step { s.clearAll() }
    step { cache?.clearLocalCache() }
    failures.firstOrNull()?.let { first ->
        failures.drop(1).forEach { first.addSuppressed(it) }
        throw first
    }
}
