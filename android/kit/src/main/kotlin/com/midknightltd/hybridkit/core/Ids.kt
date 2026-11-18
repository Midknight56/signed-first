package com.midknightltd.hybridkit.core

import java.security.SecureRandom
import java.util.UUID

/** Ids made on the device. */
object Ids {
    private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
    private val random = SecureRandom()

    /**
     * Tests only: a seeded source for the random part of [ulid], so a saved sync payload file (and any digest over its
     * ids) is the same on every run. Always null in an app; a test sets it and puts it back to null in a finally.
     */
    @Volatile var testRandom: java.util.Random? = null

    /** A ULID: 26 characters, Crockford base32, time first so ids sort by time. */
    fun ulid(clock: Clock = Clock.SYSTEM): String {
        val out = CharArray(26)
        var time = clock.nowMs()
        for (i in 9 downTo 0) {
            out[i] = ALPHABET[(time and 31).toInt()]
            time = time ushr 5
        }
        val bytes = ByteArray(10).also { (testRandom ?: random).nextBytes(it) }
        // 80 random bits as 16 base32 characters.
        var bitBuffer = 0L
        var bits = 0
        var pos = 10
        for (b in bytes) {
            bitBuffer = (bitBuffer shl 8) or (b.toLong() and 0xFF)
            bits += 8
            while (bits >= 5) {
                bits -= 5
                out[pos++] = ALPHABET[((bitBuffer ushr bits) and 31).toInt()]
            }
        }
        return String(out)
    }

    fun uuid(): String = UUID.randomUUID().toString()
}
