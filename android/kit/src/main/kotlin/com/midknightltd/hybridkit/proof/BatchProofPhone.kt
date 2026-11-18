package com.midknightltd.hybridkit.proof

import android.app.Instrumentation
import android.os.Bundle
import android.util.Log
import com.midknightltd.hybridkit.ai.HybridRouter
import com.midknightltd.hybridkit.gate.DeviceStatusSource
import java.io.File
import kotlinx.coroutines.delay

/**
 * The phone side of [BatchProof], called from each app's BatchProofTest. Instrumentation arguments (`-e name value`
 * on the am instrument line):
 * - `side`: `device` (default; every call pinned to the on device model, never the cloud) or `any` (each feature's mode).
 * - `limit`: run only the first N rows.
 * - `only`: run only these row ids, comma separated.
 *
 * Output: each row as it ends in logcat (tag BatchProof), the whole CSV at the end of the am instrument output, and the
 * file `<app external files>/proof/<name>.csv` (adb pull /sdcard/Android/data/<app id>/files/proof/<name>.csv).
 */
object BatchProofPhone {
    const val TAG = "BatchProof"

    suspend fun run(
        instrumentation: Instrumentation,
        args: Bundle,
        router: HybridRouter,
        gate: DeviceStatusSource,
        rows: List<ProofRow>,
        name: String,
    ): File {
        val side = if (args.getString("side") == "any") BatchProof.Side.ANY else BatchProof.Side.DEVICE
        val only = args.getString("only")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet()
        val limit = args.getString("limit")?.toIntOrNull()
        var picked = if (only != null) rows.filter { it.id in only } else rows
        if (limit != null) picked = picked.take(limit)

        // The gate reads the model state when the app starts; give it time before the first device call.
        val readyBy = System.currentTimeMillis() + 30_000
        while (!gate.isReady && System.currentTimeMillis() < readyBy) delay(500)
        status(instrumentation, "BatchProof $name: ${picked.size} rows, side $side, model ready ${gate.isReady}\n")
        Log.i(TAG, "$name start rows=${picked.size} side=$side ready=${gate.isReady}")

        val results = BatchProof.run(router, picked, side) { r ->
            Log.i(TAG, BatchProof.csvLine(r))
            status(instrumentation, BatchProof.csvLine(r) + "\n")
        }
        val csv = BatchProof.csv(results)
        val dir = File(instrumentation.targetContext.getExternalFilesDir(null), "proof").also { it.mkdirs() }
        val file = File(dir, "$name.csv")
        file.writeText(csv)
        val ok = results.count { it.ok }
        val device = results.count { it.source == "DEVICE" }
        status(instrumentation, "BatchProof $name: ${results.size} rows, $ok ok, $device on the device. File $file\n$csv")
        Log.i(TAG, "$name end rows=${results.size} ok=$ok device=$device file=$file")
        return file
    }

    private fun status(instrumentation: Instrumentation, text: String) {
        instrumentation.sendStatus(2, Bundle().apply { putString(Instrumentation.REPORT_KEY_STREAMRESULT, text) })
    }
}
