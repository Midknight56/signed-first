package com.midknightltd.hybridkit.base

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The signal follows what the network callbacks pass in, never a fresh ConnectivityManager read from inside a callback:
 * Android's NetworkCallback page says such reads are "prone to race conditions" and may be outdated. Seen on an
 * emulator after a restart: the network was VALIDATED, and two apps stayed on "offline".
 */
class SignalStateTest {
    @Test fun capabilitiesDecide() {
        val s = SignalState(initial = false)
        s.capabilities(internet = true, validated = true)
        assertEquals(true, s.online.value)
        s.capabilities(internet = true, validated = false)
        assertEquals(false, s.online.value, "not validated yet is not online")
        s.capabilities(internet = true, validated = true)
        assertEquals(true, s.online.value, "validated again is online again")
    }

    @Test fun losingTheDefaultNetworkIsOffline() {
        val s = SignalState(initial = true)
        s.lost()
        assertEquals(false, s.online.value)
    }

    @Test fun theStartValueStandsUntilACallbackComes() {
        assertEquals(true, SignalState(initial = true).online.value)
        assertEquals(false, SignalState(initial = false).online.value)
    }

    @Test fun aBlockedNetworkIsOfflineUntilUnblocked() {
        val s = SignalState(initial = false)
        s.capabilities(internet = true, validated = true)
        s.blocked(true)
        assertEquals(false, s.online.value, "blocked for this app is offline")
        s.blocked(false)
        assertEquals(true, s.online.value, "unblocked comes back with no network change (the stuck No signal case)")
    }
}
