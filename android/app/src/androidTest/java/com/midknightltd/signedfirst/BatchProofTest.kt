package com.midknightltd.signedfirst

import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.midknightltd.signedfirst.data.Features
import com.midknightltd.hybridkit.proof.BatchProof
import com.midknightltd.hybridkit.proof.BatchProofPhone
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Spec 9.7 Android step 4: every ask in shared/fixtures/asks.json, three runs each, through the app's real router
 * (kit BatchProofPhone). Build and run: see android/kit/proof.gradle. One CSV row per call.
 */
@RunWith(AndroidJUnit4::class)
class BatchProofTest {
    @Test fun batch() = runBlocking {
        val inst = InstrumentationRegistry.getInstrumentation()
        ActivityScenario.launch(MainActivity::class.java).use {
            val app = inst.targetContext.applicationContext as SignedFirstApp
            var core = app.core
            while (core == null) { delay(200); core = app.core }
            val asks = inst.context.assets.open("asks.json").use { it.readBytes().toString(Charsets.UTF_8) }
            val rows = BatchProof.repeat(BatchProof.rowsFromJson(asks, Features.SCOPE_DRAFT, "ask"), 3)
            BatchProofPhone.run(inst, InstrumentationRegistry.getArguments(), core.router, core.gate, rows, "signed-first-asks")
        }
        Unit
    }
}
