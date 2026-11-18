package com.midknightltd.hybridkit.base

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * One anonymous sign in at a time. Seen on an Android emulator on 18 Nov: 2 of 6 fresh installs made two users, and
 * the second replaced the first. A second caller waits for the first one, then reads the signed in user again before
 * it signs in.
 */
internal class OneSignIn(
    private val currentUid: () -> String?,
    private val signInAnonymously: suspend () -> String,
) {
    private val lock = Mutex()

    suspend fun uid(): String = currentUid() ?: lock.withLock { currentUid() ?: signInAnonymously() }
}
