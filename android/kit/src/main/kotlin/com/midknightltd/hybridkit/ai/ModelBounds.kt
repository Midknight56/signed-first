package com.midknightltd.hybridkit.ai

import com.google.firebase.ai.type.JsonSchema
import com.google.firebase.ai.type.StringFormat
import kotlin.reflect.KClass

/**
 * The schema the model is given. It carries no item or number bounds: the cloud model answered a bounded schema with
 * HTTP 400 "The specified schema produces a constraint that has too many states for serving" (17 Nov 2026). Each bound
 * is written into the field's description instead. The answer is then checked against the FULL shared schema, bounds
 * included (HybridRouter.objChecked). Opted-in device answers are retyped and repaired first, with omissions reported.
 * An answer that still fails the full schema, typed decoding or the app check is refused whole. A failed check
 * gets one retry on the same side. A passing repair goes straight to the app check.
 *
 * Built again with the SDK's public builders (its constructor is internal), keeping each field's class, so the answer
 * still decodes into the same type.
 */
@Suppress("UNCHECKED_CAST")
fun <T : Any> JsonSchema<T>.withoutBounds(): JsonSchema<T> = rebuild(this) as JsonSchema<T>

@Suppress("UNCHECKED_CAST")
private fun rebuild(s: JsonSchema<*>): JsonSchema<*> {
    val words = boundWords(s.minimum, s.maximum, s.minItems, s.maxItems)
    val desc = listOfNotNull(s.description?.takeIf { it.isNotEmpty() }, words.takeIf { it.isNotEmpty() }?.joinToString(", "))
        .joinToString("; ").ifEmpty { null }
    val nullable = s.nullable ?: false
    val c = s.clazz as KClass<Any>
    val type = s.type.uppercase()
    return when {
        s.anyOf != null -> JsonSchema.anyOf(s.anyOf!!.map { rebuild(it) })
        s.enum != null -> JsonSchema.enumeration(s.enum!!, c, desc, nullable, s.title)
        type == "OBJECT" -> {
            val props = s.properties.orEmpty().mapValues { rebuild(it.value) }
            val required = s.required.orEmpty().toSet()
            JsonSchema.obj(props, c, props.keys.filter { it !in required }, desc, nullable, s.title)
        }
        type == "ARRAY" -> JsonSchema.array(rebuild(s.items!!) as JsonSchema<Any>, desc, nullable, s.title)
        type == "STRING" -> JsonSchema.string(desc, nullable, s.format?.let { StringFormat.Custom(it) }, s.title)
        type == "INTEGER" -> if (s.clazz == Long::class) JsonSchema.long(desc, nullable, s.title) else JsonSchema.integer(desc, nullable, s.title)
        type == "NUMBER" -> if (s.clazz == Float::class) JsonSchema.float(desc, nullable, s.title) else JsonSchema.double(desc, nullable, s.title)
        type == "BOOLEAN" -> JsonSchema.boolean(desc, nullable, s.title)
        else -> error("withoutBounds: no rule for schema type ${s.type}")
    }
}

private fun num(d: Double): String = if (d == Math.floor(d) && !d.isInfinite()) d.toLong().toString() else d.toString()

internal fun boundWords(minimum: Double?, maximum: Double?, minItems: Int?, maxItems: Int?): List<String> = buildList {
    minimum?.let { add("at least ${num(it)}") }
    maximum?.let { add("at most ${num(it)}") }
    if (minItems != null && minItems > 0) add(if (minItems == 1) "at least 1 item" else "at least $minItems items")
    maxItems?.let { add(if (it == 1) "at most 1 item" else "at most $it items") }
}
