package com.midknightltd.signedfirst.logic

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.BeforeClass
import org.junit.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SchemasTest {
    companion object {
        @BeforeClass
        @JvmStatic
        fun setUp() {
            TestShared.install()
        }
    }

    @Test
    fun testSchemaGuardValidatesSchemas() {
        val guard = schemaGuard()
        val validClient = buildJsonObject {
            put("name", "Dana")
            put("siteAddress", "14 Birch Lane")
            put("phone", "902 555 0143")
            put("email", "dana@example.com")
        }
        val validRes = guard.check("client-fields.schema.json", validClient)
        assertTrue(validRes.ok, "valid client-fields should pass")

        val invalidClient = buildJsonObject {
            put("name", "Dana")
        }
        val invalidRes = guard.check("client-fields.schema.json", invalidClient)
        assertFalse(invalidRes.ok, "client-fields missing required fields should fail")
    }
}
