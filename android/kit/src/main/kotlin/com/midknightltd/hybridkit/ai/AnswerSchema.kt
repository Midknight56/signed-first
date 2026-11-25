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
 * exclusiveMinimum, exclusiveMaximum, minItems, maxItems, minLength, maxLength. Local $ref pointers into $defs,
 * definitions or other parts of the root are resolved. Use [flatSchemaText] first for refs to other files.
 * A number enum or an unknown type is refused. Other words ($schema, $id, additionalProperties) are left out.
 * The cloud gets it through [withoutBounds]; the length and exclusive bounds go into the description
 * here, the rest there. The schema guard checks every answer against the FULL file afterwards.
 */
fun answerSchemaFromText(text: String): JsonSchema<JsonObject> {
    val root = Json.parseToJsonElement(text).jsonObject
    val out = convert(root, "#", root, emptySet())
    require(out.type.uppercase() == "OBJECT" && out.anyOf == null) { "answer schema: the root must be an object" }
    @Suppress("UNCHECKED_CAST")
    return out as JsonSchema<JsonObject>
}

/**
 * Inline local and file refs in a schema using [load] to read paths relative to the schema root.
 * Apps pass `flatSchemaText("ai/<feature>.schema.json") { Shared.text("schemas/" + it) }` as `Feature.answerSchema`.
 */
fun flatSchemaText(path: String, load: (String) -> String): String = SchemaFlattener(load).flatten(path)

private data class SchemaLocation(val file: String, val pointer: String = "#") {
    fun child(key: String): SchemaLocation = copy(pointer = "$pointer/${key.replace("~", "~0").replace("/", "~1")}")
    override fun toString(): String = file + pointer
}

private class SchemaFlattener(private val load: (String) -> String) {
    private data class Keyword(val value: JsonElement, val at: SchemaLocation, val ancestors: Set<SchemaLocation>)

    private val documents = mutableMapOf<String, JsonObject>()

    fun flatten(path: String): String {
        val at = SchemaLocation(normalize(path, SchemaLocation(path)))
        return flatten(document(at, at), at, emptySet()).toString()
    }

    private fun document(at: SchemaLocation, from: SchemaLocation): JsonObject = documents.getOrPut(at.file) {
        val text = try {
            load(at.file)
        } catch (error: Exception) {
            throw IllegalArgumentException("answer schema: $from could not load $at", error)
        }
        try {
            Json.parseToJsonElement(text).jsonObject
        } catch (error: IllegalArgumentException) {
            throw IllegalArgumentException("answer schema: $from could not read a schema object from $at", error)
        }
    }

    private fun flatten(value: JsonElement, at: SchemaLocation, ancestors: Set<SchemaLocation>): JsonElement {
        if (value !is JsonObject) return value
        return JsonObject(keywords(value, at, ancestors).mapValues { (name, keyword) ->
            val (child, location, active) = keyword
            when (name) {
                "properties", "patternProperties", "dependentSchemas", "dependencies" ->
                    if (child is JsonObject) JsonObject(child.mapValues { (key, schema) ->
                        flatten(schema, location.child(key), active)
                    }) else child
                "items", "prefixItems", "allOf", "anyOf", "oneOf" ->
                    if (child is JsonArray) JsonArray(child.mapIndexed { index, schema ->
                        flatten(schema, location.child(index.toString()), active)
                    }) else flatten(child, location, active)
                "additionalItems", "additionalProperties", "unevaluatedItems", "unevaluatedProperties",
                "contains", "contentSchema", "propertyNames", "not", "if", "then", "else" ->
                    flatten(child, location, active)
                else -> child
            }
        })
    }

    // Keep each keyword's source file so a ref inside an override still uses the caller's document.
    private fun keywords(schema: JsonObject, at: SchemaLocation, ancestors: Set<SchemaLocation>): Map<String, Keyword> {
        val active = ancestors + at
        val inherited = if ("\$ref" in schema) {
            val ref = requireNotNull(schema.str("\$ref")) { "answer schema: $at has a \$ref that is not a string" }
            val filePart = ref.substringBefore('#')
            val pointer = "#" + ref.substringAfter('#', "")
            require(pointer == "#" || pointer.startsWith("#/")) { "answer schema: $at has an invalid pointer: $ref" }
            val file = if (filePart.isEmpty()) at.file else {
                val folder = at.file.substringBeforeLast('/', "")
                normalize(if (folder.isEmpty()) filePart else "$folder/$filePart", at)
            }
            val targetAt = SchemaLocation(file, pointer)
            require(targetAt !in active) { "answer schema: $at has a cyclic \$ref to $targetAt" }
            val target = requireNotNull(localRefTarget(document(targetAt, at), pointer) as? JsonObject) {
                "answer schema: $at has a \$ref that does not point to a schema object: $targetAt"
            }
            keywords(target, targetAt, active)
        } else emptyMap()

        return buildMap {
            putAll(inherited)
            for ((name, value) in schema) {
                if (name == "\$ref" || name == "\$defs" || name == "definitions") continue
                put(name, Keyword(value, at.child(name), active))
            }
        }
    }

    private fun normalize(path: String, from: SchemaLocation): String {
        val parts = ArrayDeque<String>()
        for (part in path.split('/')) {
            when (part) {
                "", "." -> Unit
                ".." -> require(parts.removeLastOrNull() != null) { "answer schema: $from refers outside the schema root: $path" }
                else -> parts.addLast(part)
            }
        }
        return parts.joinToString("/")
    }
}

private fun convert(s: JsonObject, at: String, root: JsonObject, seen: Set<String>, nullableIn: Boolean = false): JsonSchema<*> {
    if ("\$ref" in s) {
        val ref = requireNotNull(s.str("\$ref")) { "answer schema: $at has a \$ref that is not a string" }
        require(ref == "#" || ref.startsWith("#/")) { "answer schema: $at has an unsupported \$ref: $ref" }
        require(ref !in seen) { "answer schema: $at has a cyclic \$ref: $ref" }
        val target = requireNotNull(localRefTarget(root, ref) as? JsonObject) {
            "answer schema: $at has a \$ref that does not point to a schema object: $ref"
        }
        return convert(JsonObject(target + (s - "\$ref")), at, root, seen + ref, nullableIn)
    }
    val title = s.str("title")
    val (types, nullableType) = types(s["type"], at)
    val enumValues = s["enum"]?.jsonArray ?: s["const"]?.let { JsonArray(listOf(it)) }
    val nullable = nullableIn || nullableType || (enumValues?.any { it is JsonNull } ?: false)
    val words = buildList {
        s.int("minLength")?.takeIf { it > 1 }?.let { add("at least $it characters") }
        s.int("maxLength")?.let { add(if (it == 1) "at most 1 character" else "at most $it characters") }
        s.num("exclusiveMinimum")?.let { add("more than ${num(it)}") }
        s.num("exclusiveMaximum")?.let { add("less than ${num(it)}") }
    }
    val desc = listOfNotNull(s.str("description")?.takeIf { it.isNotEmpty() }, words.takeIf { it.isNotEmpty() }?.joinToString(", "))
        .joinToString("; ").ifEmpty { null }

    (s["anyOf"] ?: s["oneOf"])?.let { list ->
        // anyOf [{a shape}, {"type":"null"}] is the shape marked nullable: the cloud schema has no null type.
        val branches = list.jsonArray.map { it.jsonObject }
        val kept = branches.filterNot { it["type"] == JsonPrimitive("null") && it.size == 1 }
        if (kept.size < branches.size) {
            val words = s - setOf("anyOf", "oneOf")
            if (kept.size == 1) return convert(JsonObject(kept.single() + words), "$at/anyOf/${branches.indexOf(kept.single())}", root, seen, true)
            return JsonSchema.anyOf(kept.mapIndexed { i, e -> convert(e, "$at/anyOf/$i", root, seen) })
        }
        return JsonSchema.anyOf(list.jsonArray.mapIndexed { i, e -> convert(e.jsonObject, "$at/anyOf/$i", root, seen) })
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
            val props = (s["properties"]?.jsonObject ?: JsonObject(emptyMap())).mapValues { (k, v) ->
                convert(v.jsonObject, "$at/properties/$k", root, seen)
            }
            val required = s["required"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty().toSet()
            JsonSchema.obj(props, props.keys.filter { it !in required }, desc, nullable, title)
        }
        "array" -> {
            val items = s["items"]?.jsonObject ?: throw IllegalArgumentException("answer schema: $at is an array with no items")
            @Suppress("UNCHECKED_CAST")
            JsonSchema.array(convert(items, "$at/items", root, seen) as JsonSchema<Any>, desc, nullable, title, s.int("minItems"), s.int("maxItems"))
        }
        "string" -> JsonSchema.string(desc, nullable, s.str("format")?.let { StringFormat.Custom(it) }, title)
        "integer" -> JsonSchema.integer(desc, nullable, title, s.num("minimum"), s.num("maximum"))
        "number" -> JsonSchema.double(desc, nullable, title, s.num("minimum"), s.num("maximum"))
        "boolean" -> JsonSchema.boolean(desc, nullable, title)
        else -> throw IllegalArgumentException("answer schema: $at has the type $type, which the cloud schema does not take")
    }
}

private fun localRefTarget(root: JsonObject, ref: String): JsonElement? {
    if (ref == "#") return root
    var target: JsonElement = root
    for (token in ref.removePrefix("#/").split('/')) {
        val key = token.replace("~1", "/").replace("~0", "~")
        target = when (val current = target) {
            is JsonObject -> current[key]
            is JsonArray -> key.toIntOrNull()?.takeIf { it.toString() == key }?.let(current::getOrNull)
            else -> null
        } ?: return null
    }
    return target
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
