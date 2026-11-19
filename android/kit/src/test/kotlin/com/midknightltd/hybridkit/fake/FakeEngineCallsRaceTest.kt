package com.midknightltd.hybridkit.fake

import com.midknightltd.hybridkit.ai.InstanceSpec
import com.midknightltd.hybridkit.ai.KitPrompt
import com.midknightltd.hybridkit.core.DeviceOption
import com.midknightltd.hybridkit.core.Mode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A test waits for a call with `engine.calls.none { ... }` while the app's router adds calls on another thread. A Chalk
 * run threw ConcurrentModificationException there once (QueueReceiptTest). Reading the list while calls are added must
 * never throw, and no call may be lost.
 */
class FakeEngineCallsRaceTest {
    @Test fun readingTheCallsWhileCallsAreAddedNeverThrowsAndLosesNone() = runBlocking {
        val spec = InstanceSpec("f", Mode.ONLY_IN_CLOUD, "gemini-a", DeviceOption.PREVIEW)
        repeat(20) { round ->
            val fake = FakeEngine(FakeWorld(), List(400) { FakeAnswer("f", text = "ok") })
            val done = AtomicBoolean(false)
            val readers = List(3) {
                async(Dispatchers.Default) {
                    var walks = 0
                    while (!done.get()) { fake.calls.none { it.prompt == "never" }; fake.calls.count { it.prompt.startsWith("p") }; walks++ }
                    walks
                }
            }
            val writers = List(4) { w -> async(Dispatchers.Default) { repeat(100) { fake.generateText(spec, KitPrompt("p$w-$it")) } } }
            writers.awaitAll()
            done.set(true)
            readers.awaitAll()
            assertEquals(400, fake.calls.size, "round $round: every call kept")
        }
    }
}
