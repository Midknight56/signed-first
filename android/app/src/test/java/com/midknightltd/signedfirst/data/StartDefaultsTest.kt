package com.midknightltd.signedfirst.data

import com.midknightltd.signedfirst.logic.TestShared
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.serialization.json.jsonPrimitive

/** The real start (MainActivity) reads its Remote Config defaults from a shared file; that file must exist. */
class StartDefaultsTest {
    @BeforeTest fun setUp() = TestShared.install()

    @Test fun theStartDefaultsComeFromTheSharedModelFile() {
        val d = remoteDefaults()
        assertEquals("gemini-3.5-flash-lite,gemini-4-hydrogen,gemini-3.8-flash", d["cloud_model_list"])
        // Read from the shared file, never typed here (the reader moved to gemini-4-hydrogen on 17 Nov).
        val shared = com.midknightltd.signedfirst.logic.Shared.json("rules/model-defaults.json")
        assertEquals(shared.getValue("second_reader_model").jsonPrimitive.content, d["second_reader_model"])
        assertEquals("false", d["cloud_enabled"])
    }

    /** The core's own fallback values (used when Remote Config has no value) are the same shared defaults. */
    @Test fun theCoreFallbackDefaultsAreTheSharedDefaults() = kotlinx.coroutines.test.runTest {
        val core = com.midknightltd.signedfirst.debug.DebugWorld(backgroundScope).core
        assertEquals(remoteDefaults(), core.defaults)
    }
}
