package com.midknightltd.hybridkit.core

import com.google.firebase.Timestamp
import com.google.firebase.firestore.FieldValue
import java.io.File
import java.nio.file.Files
import java.time.Instant
import java.util.Date
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test

class SyncPayloadsTest {
    private val at = Date.from(Instant.parse("2026-11-18T01:02:03.004Z"))

    @Test fun savesTimestampsServerTimeCountersAndTheUserIdAsTags() {
        val text = SyncPayloads.file("demo", "android", listOf(
            SyncPayloads.Write("claim", "users/uid-9/claims/c1", "set", mapOf(
                "b_created" to Timestamp(at), "a_owner" to "uid-9", "c_signed" to FieldValue.serverTimestamp(),
                "d_count" to FieldValue.increment(2), "e_whole" to 3, "f_list" to listOf("x", null, true, 1.5),
                "g_date" to at, "h_text" to "2026-11-18T01:02:03.004Z",
            )),
            SyncPayloads.Write("room", "users/uid-9/claims/c1/rooms/r1", "delete", null),
        ), "uid-9")
        assertEquals("""
            {
              "format": "hybrid-sync-payloads/1",
              "app": "demo",
              "platform": "android",
              "writes": [
                {
                  "kind": "claim",
                  "path": "users/{uid}/claims/c1",
                  "op": "set",
                  "data": {
                    "a_owner": "{uid}",
                    "b_created": {
                      "${'$'}timestamp": "2026-11-18T01:02:03.004Z"
                    },
                    "c_signed": {
                      "${'$'}serverTimestamp": true
                    },
                    "d_count": {
                      "${'$'}increment": 2
                    },
                    "e_whole": 3,
                    "f_list": [
                      "x",
                      null,
                      true,
                      1.5
                    ],
                    "g_date": {
                      "${'$'}timestamp": "2026-11-18T01:02:03.004Z"
                    },
                    "h_text": "2026-11-18T01:02:03.004Z"
                  }
                },
                {
                  "kind": "room",
                  "path": "users/{uid}/claims/c1/rooms/r1",
                  "op": "delete"
                }
              ]
            }
        """.trimIndent() + "\n", text)
    }

    @Test fun randomIdsBecomeFixedIdsOfTheSameShapeInOrder() {
        val a = "6f1c2a9e-0b7d-4c1e-9a55-3d2f8e7c1b40"
        val b = "0a9b8c7d-6e5f-4a3b-8c2d-1e0f9a8b7c6d"
        assertEquals(
            "x/00000000-0000-4000-8000-000000000001 id 00000000-0000-4000-8000-000000000002 again 00000000-0000-4000-8000-000000000001",
            SyncPayloads.stableIds("x/$a id $b again $a"),
        )
        val u = "01KA0M9ZQ4X7T2B8C3D5E6F7G8"
        assertEquals("t/00000000000000000000000001 \"00000000000000000000000001\" ${"A".repeat(27)}", SyncPayloads.stableIds("t/$u \"$u\" ${"A".repeat(27)}"))
    }

    @Test fun refusesAValueItCannotName() {
        class Odd
        val e = assertFailsWith<IllegalArgumentException> { SyncPayloads.encode(mapOf("o" to Odd()), "u") }
        assertTrue(e.message!!.contains("Odd"), e.message)
    }

    @Test fun theSavedFileMustMatchWhatTheSyncWritesNow() {
        val dir = Files.createTempDirectory("sync-payloads").toFile()
        val f = File(dir, "android.json")
        assertNotNull(SyncPayloads.checkSaved(f, "{}\n")).also { assertTrue(it.contains("UPDATE_SYNC_PAYLOADS=1")) }
        f.writeText("{}\r\n")
        assertNull(SyncPayloads.checkSaved(f, "{}\n"))
        assertNotNull(SyncPayloads.checkSaved(f, "{\"a\":1}\n"))
        dir.deleteRecursively()
    }
}
