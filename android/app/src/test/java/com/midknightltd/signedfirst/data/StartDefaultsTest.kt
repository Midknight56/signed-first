package com.midknightltd.signedfirst.data

import com.midknightltd.signedfirst.logic.TestShared
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** The real start (MainActivity) reads its Remote Config defaults from a shared file; that file must exist. */
class StartDefaultsTest {
    @BeforeTest fun setUp() = TestShared.install()

    @Test fun theStartDefaultsComeFromTheSharedModelFile() {
        val d = remoteDefaults()
        assertEquals("gemini-3.5-flash-lite,gemini-4-hydrogen,gemini-3.8-flash", d["cloud_model_list"])
        assertEquals("gemini-3.8-flash", d["second_reader_model"])
        assertEquals("false", d["cloud_enabled"])
    }
}
