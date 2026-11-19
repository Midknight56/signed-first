package com.midknightltd.signedfirst

import android.app.Instrumentation
import android.os.Bundle
import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.midknightltd.hybridkit.ai.HybridRouter
import com.midknightltd.hybridkit.ai.KitPrompt
import com.midknightltd.hybridkit.ai.RunResult
import com.midknightltd.hybridkit.core.Side
import com.midknightltd.signedfirst.data.Features
import com.midknightltd.signedfirst.data.DraftProof
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Spec 9.7 Android step 4: all eight asks of shared/fixtures/asks.json, three runs each, drafted the way the app drafts:
 * the app's own scope_draft prompt, its own check on each answer and its one retry (data/DraftProof). One CSV row per
 * run with the check result and the time. Build and run: android/kit/proof.gradle. Instrumentation arguments:
 * - `side`: `device` (default: every call pinned to the on device model, never the cloud) or `any` (the feature's mode).
 * - `only`: these row ids, comma separated. `limit`: the first N rows.
 * - `fake`: `1` answers each ask with its recorded answer (shared/fixtures/model/scope_draft/e1.json to e8.json) and
 *   sends nothing, to prove the batch on an emulator with no model.
 * Output: each row in logcat (tag BatchProof), the CSV at the end of the am instrument output, and
 * /sdcard/Android/data/<app id>/files/proof/signed-first-asks.csv.
 */
@RunWith(AndroidJUnit4::class)
class BatchProofTest {
    @Test fun batch() = runBlocking {
        // It calls the real models through the judges' build: it runs only in the -Pproof build (kit proof.gradle).
        assumeTrue("batch proof runs only in the -Pproof build (./gradlew :app:assembleProof :app:assembleProofAndroidTest -Pproof)", BuildConfig.BUILD_TYPE == "proof")
        val inst = InstrumentationRegistry.getInstrumentation()
        val args = InstrumentationRegistry.getArguments()
        fun asset(path: String) = inst.context.assets.open(path).use { it.readBytes().toString(Charsets.UTF_8) }
        val setup = DraftProof.setup(asset("workspace.w1.json"))
        val all = DraftProof.repeat(DraftProof.asks(asset("asks.json")), 3)
        val only = args.getString("only")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet()
        var rows = if (only != null) all.filter { it.id in only } else all
        args.getString("limit")?.toIntOrNull()?.let { rows = rows.take(it) }
        val fake = args.getString("fake") == "1"
        val anySide = args.getString("side") == "any"
        val mode = if (fake) "FAKE" else if (anySide) "ANY" else "DEVICE"

        ActivityScenario.launch(MainActivity::class.java).use {
            val app = inst.targetContext.applicationContext as SignedFirstApp
            var core = app.core
            while (core == null) { delay(200); core = app.core }
            val call: suspend (String, String?) -> DraftProof.Answer = if (fake) {
                { prompt, _ ->
                    val ask = rows.first { DraftProof.prompt(it.ask, setup) == prompt }
                    val id = ask.id.substringBefore("-r").lowercase()
                    val raw = Json.parseToJsonElement(asset("model/scope_draft/$id.json")).jsonObject.getValue("raw").jsonPrimitive.content
                    DraftProof.Answer(true, "FAKE", "recorded $id", 0, raw, "")
                }
            } else {
                // The gate reads the model state when the app starts; give it time before the first device call.
                val readyBy = System.currentTimeMillis() + 30_000
                while (!core.gate.isReady && System.currentTimeMillis() < readyBy) delay(500)
                routerCall(core.router, if (anySide) null else Side.DEVICE)
            }
            status(inst, "BatchProof signed-first-asks: ${rows.size} rows, mode $mode, model ready ${core.gate.isReady}\n")
            val results = DraftProof.run(rows, setup, mode, core.router.retryLine, call) { r ->
                Log.i(TAG, DraftProof.csvLine(r))
                status(inst, DraftProof.csvLine(r) + "\n")
            }
            val csv = DraftProof.csv(results)
            val dir = File(inst.targetContext.getExternalFilesDir(null), "proof").also { it.mkdirs() }
            val file = File(dir, "signed-first-asks.csv").also { it.writeText(csv) }
            val pass = results.count { it.checkPass }
            val passAfterRetry = results.count { it.checkPass || it.retryCheckPass == true }
            status(inst, "BatchProof signed-first-asks: ${results.size} rows, ${results.count { it.ok }} answered, " +
                "$pass passed the check, $passAfterRetry after the retry, ${results.count { it.itemsMatch }} kept the expected lines. File $file\n$csv")
            Log.i(TAG, "end rows=${results.size} pass=$pass retryPass=$passAfterRetry file=$file")
            // The recorded answers are known good, so a fake run that does not pass every row is a broken batch.
            if (fake) assertEquals("every recorded answer passes", results.size, results.count { it.checkPass && it.itemsMatch })
        }
        Unit
    }

    /**
     * A call through the app's router, as draftExtra makes it ([side] pins the retry to the first answer's side). It
     * lives in the test, not the app: a batch run on the phone is the tester's own act, so it shows no consent sheet.
     */
    private fun routerCall(router: HybridRouter, force: Side?): suspend (String, String?) -> DraftProof.Answer = { prompt, side ->
        val pin = side?.let { s -> Side.entries.firstOrNull { it.name == s } } ?: force
        when (val res = router.text(Features.SCOPE_DRAFT, KitPrompt(prompt), force = pin)) {
            is RunResult.Ok -> {
                val reply = res.reply
                DraftProof.Answer(true, reply.side.name, (if (reply.side == Side.DEVICE) reply.deviceModelName else reply.cloudModel).orEmpty(), reply.ms, reply.text, "")
            }
            is RunResult.Failed -> DraftProof.Answer(false, "NONE", res.triedModels.joinToString("|"), 0, "", "${res.failure.kind.name}: ${res.failure.message}")
        }
    }

    private fun status(instrumentation: Instrumentation, text: String) {
        instrumentation.sendStatus(2, Bundle().apply { putString(Instrumentation.REPORT_KEY_STREAMRESULT, text) })
    }

    private companion object { const val TAG = "BatchProof" }
}
