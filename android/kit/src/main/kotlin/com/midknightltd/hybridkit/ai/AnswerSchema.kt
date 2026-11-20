package com.midknightltd.hybridkit.ai

import com.google.firebase.ai.type.JsonSchema
import com.google.firebase.ai.type.StringFormat
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * An app's shared answer schema file (plain JSON Schema, as in `shared/schemas/`) in the SDK's JsonSchema form, for the
 * cloud's responseJsonSchema. The root must be an object. Read: type (one word or a list with "null"), properties,
 * required, items, enum and const (strings only), anyOf and oneOf, description, title, format, minimum, maximum,
 * exclusiveMinimum, exclusiveMaximum, minItems, maxItems, minLength, maxLength. Every other word ($schema, $id,
 * additionalProperties) is left out. A $ref, a number enum or an unknown type stops at once: the file must be the flat
 * wire schema. The cloud gets it through [withoutBounds]; the length and exclusive bounds go into the description
 * here, the rest there. The schema guard checks every answer against the FULL file afterwards.
 */
fun answerSchemaFromText(text: String): JsonSchema<JsonObject> {
    val root = Json.parseToJsonElement(text).jsonObject
    val out = convert(root, "#")
    require(out.type.uppercase() == "OBJECT" && out.anyOf == null) { "answer schema: the root must be an object" }
    @Suppress("UNCHECKED_CAST")
    return out as JsonSchema<JsonObject>
}

private fun convert(s: JsonObject, at: String): JsonSchema<*> {
    require("\$ref" !in s) { "answer schema: $at has a \$ref; use the flat wire schema" }
    val title = s.str("title")
    val (types, nullableType) = types(s["type"], at)
    val enumValues = s["enum"]?.jsonArray ?: s["const"]?.let { JsonArray(listOf(it)) }
    val nullable = nullableType || (enumValues?.any { it is JsonNull } ?: false)
    val words = buildList {
        s.int("minLength")?.takeIf { it > 1 }?.let { add("at least $it characters") }
        s.int("maxLength")?.let { add(if (it == 1) "at most 1 character" else "at most $it characters") }
        s.num("exclusiveMinimum")?.let { add("more than ${num(it)}") }
        s.num("exclusiveMaximum")?.let { add("less than ${num(it)}") }
    }
    val desc = listOfNotNull(s.str("description")?.takeIf { it.isNotEmpty() }, words.takeIf { it.isNotEmpty() }?.joinToString(", "))
        .joinToString("; ").ifEmpty { null }

    (s["anyOf"] ?: s["oneOf"])?.let { list ->
        return JsonSchema.anyOf(list.jsonArray.mapIndexed { i, e -> convert(e.jsonObject, "$at/anyOf/$i") })
    }
    if (enumValues != null) {
        val values = enumValues.filter { it !is JsonNull }.map {
            require(it is JsonPrimitive && it.isString) { "answer schema: $at has an enum value that is not a string" }
            it.content
        }
        return JsonSchema.enumeration(values, desc, nullable, title)
    }
    return when (val type = types.singleOrNull() ?: throw IllegalArgumentException("answer schema: $at needs one type, has $types")) {
        "object" -> {
            val props = (s["properties"]?.jsonObject ?: JsonObject(emptyMap())).mapValues { (k, v) -> convert(v.jsonObject, "$at/properties/$k") }
            val required = s["required"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty().toSet()
            JsonSchema.obj(props, props.keys.filter { it !in required }, desc, nullable, title)
        }
        "array" -> {
            val items = s["items"]?.jsonObject ?: throw IllegalArgumentException("answer schema: $at is an array with no items")
            @Suppress("UNCHECKED_CAST")
            JsonSchema.array(convert(items, "$at/items") as JsonSchema<Any>, desc, nullable, title, s.int("minItems"), s.int("maxItems"))
        }
        "string" -> JsonSchema.string(desc, nullable, s.str("format")?.let { StringFormat.Custom(it) }, title)
        "integer" -> JsonSchema.integer(desc, nullable, title, s.num("minimum"), s.num("maximum"))
        "number" -> JsonSchema.double(desc, nullable, title, s.num("minimum"), s.num("maximum"))
        "boolean" -> JsonSchema.boolean(desc, nullable, title)
        else -> throw IllegalArgumentException("answer schema: $at has the type $type, which the cloud schema does not take")
    }
}

private fun types(e: JsonElement?, at: String): Pair<List<String>, Boolean> = when (e) {
    null -> emptyList<String>() to false
    is JsonPrimitive -> listOf(e.content) to false
    is JsonArray -> e.map { it.jsonPrimitive.content }.let { all -> all.filter { it != "null" } to ("null" in all) }
    else -> throw IllegalArgumentException("answer schema: $at has a type that is not a word or a list")
}

private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
private fun JsonObject.num(key: String): Double? = (this[key] as? JsonPrimitive)?.takeIf { it.booleanOrNull == null }?.doubleOrNull
private fun num(d: Double): String = if (d == Math.floor(d) && !d.isInfinite()) d.toLong().toString() else d.toString()
