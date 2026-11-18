package com.midknightltd.signedfirst.data

import kotlin.test.Test
import kotlin.test.assertEquals

/** The time buckets match web's: exactly 30 s is "10to30s"; "gt30s" means more than 30 s. */
class TrackTest {
    @Test fun bucketsSplitAt2s10sAnd30s() {
        assertEquals(
            listOf("lt2s", "lt2s", "2to10s", "10to30s", "10to30s", "gt30s"),
            listOf(0L, 1999L, 2000L, 29999L, 30000L, 30001L).map { msBucket(it) },
        )
    }
}
