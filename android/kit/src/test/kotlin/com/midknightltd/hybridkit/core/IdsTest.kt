package com.midknightltd.hybridkit.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class IdsTest {
    @Test fun ulidHas26CrockfordCharacters() {
        val id = Ids.ulid(TestClock())
        assertEquals(26, id.length)
        assertTrue(id.all { it in "0123456789ABCDEFGHJKMNPQRSTVWXYZ" }, id)
    }

    @Test fun ulidsSortByTime() {
        val clock = TestClock()
        val a = Ids.ulid(clock)
        clock.advance(1)
        val b = Ids.ulid(clock)
        assertTrue(a < b, "$a < $b")
    }

    @Test fun ulidTimePartIsTheMillis() {
        // 0 ms gives ten zeros in front.
        assertEquals("0000000000", Ids.ulid(TestClock(0)).take(10))
    }
}
