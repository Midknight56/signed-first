package com.midknightltd.hybridkit.ai

import com.google.firebase.ai.type.JsonSchema
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The cloud model refused a bounded schema with HTTP 400 "The specified schema produces a constraint that has too many
 * states for serving" (17 Nov 2026). The schema it gets carries no item or number bounds; each goes into the description.
 */
class ModelBoundsTest {
    @Test fun boundsLeaveTheSchemaAndGoIntoTheDescription() {
        val schema = JsonSchema.obj(
            clazz = Rows::class,
            properties = mapOf(
                "items" to JsonSchema.array(
                    items = JsonSchema.obj(
                        properties = mapOf(
                            "name" to JsonSchema.string(nullable = false),
                            "qty" to JsonSchema.integer(description = "How many", nullable = false, minimum = 1.0, maximum = 99.0),
                        ),
                        nullable = false,
                    ),
                    description = "The rows",
                    minItems = 1,
                    maxItems = 10,
                    nullable = false,
                ),
            ),
            nullable = false,
        )
        val out = schema.withoutBounds()
        val items = out.properties!!.getValue("items")
        assertNull(items.maxItems)
        assertNull(items.minItems)
        assertEquals("The rows; at least 1 item, at most 10 items", items.description)
        val qty = items.items!!.properties!!.getValue("qty")
        assertNull(qty.minimum)
        assertNull(qty.maximum)
        assertEquals("How many; at least 1, at most 99", qty.description)
        assertEquals(Rows::class, out.clazz)
        assertEquals(listOf("items"), out.properties!!.keys.toList())
    }
}
