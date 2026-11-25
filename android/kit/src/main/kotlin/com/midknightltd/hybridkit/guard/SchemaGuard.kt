package com.midknightltd.hybridkit.guard

import java.io.File
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonPrimitive

/** Where the shared JSON Schema files are read from. Paths are relative to the schema root, with forward slashes. */
fun interface SchemaSource {
    fun read(path: String): String
}

/** Reads schema files from a folder (tests and tools). */
class DirSchemaSource(private val root: File) : SchemaSource {
    override fun read(path: String): String = File(root, path).readText(Charsets.UTF_8)
}

/** Reads schema files packed into the app as Java resources or assets. */
class LoaderSchemaSource(private val open: (String) -> java.io.InputStream?) : SchemaSource {
    override fun read(path: String): String =
        (open(path) ?: error("schema file not found: $path")).use { it.readBytes().toString(Charsets.UTF_8) }
}

data class GuardError(val path: String, val word: String, val message: String)

data class GuardResult(val errors: List<GuardError>) {
    val ok: Boolean get() = errors.isEmpty()
    /** The first broken word, for the ledger's reject reason. */
    val reason: String? get() = errors.firstOrNull()?.word
}

/** One array checked item by item, so one bad line does not sink the rest. */
data class ItemsResult(val kept: List<JsonElement>, val dropped: List<Pair<Int, GuardResult>>)

/**
 * The schema guard: a small JSON Schema 2020-12 checker that knows exactly these words and refuses a schema file
 * that uses any other: type (a name or a list), properties, required, additionalProperties (true, false or a schema),
 * enum, const, minimum, maximum, exclusiveMinimum, exclusiveMaximum, multipleOf, minLength, maxLength, pattern,
 * format (date, date-time), minItems, maxItems, items, uniqueItems, allOf, anyOf, oneOf, not, if, then, else,
 * $ref (a sibling file, a file with #/$defs/name, or #/$defs/name), $defs. Notes that change nothing:
 * $schema, $id, $comment, title, description, default, examples.
 */
class SchemaGuard(private val source: SchemaSource) {
    private val files = ConcurrentHashMap<String, JsonElement>()
    private val patterns = ConcurrentHashMap<String, Regex>()
    private val json = Json { encodeDefaults = true; explicitNulls = false }

    private class Node(val file: String, val schema: JsonElement)

    fun check(file: String, value: JsonElement): GuardResult {
        val errors = mutableListOf<GuardError>()
        validate(Node(normalize(file), load(normalize(file))), value, "", errors)
        return GuardResult(errors)
    }

    /**
     * A model's answer text as JSON for [file] (AnswerJson): the JSON inside a ``` fence anywhere, and a bare list put
     * into the schema's one list field. Null when it is not JSON. Check the result with [check] as before.
     */
    fun shape(file: String, text: String): JsonElement? = AnswerJson.parse(text, listField(file))

    /** The one list field a bare list belongs in: the root is an object whose only property, or only required one, is a list. */
    fun listField(file: String): String? {
        val root = deref(Node(normalize(file), load(normalize(file))))
        val s = root.schema as? JsonObject ?: return null
        val type = (s["type"] as? JsonPrimitive)?.content
        if (type != null && type != "object") return null
        val props = s["properties"] as? JsonObject ?: return null
        val lists = props.filter { (_, p) -> ((deref(Node(root.file, p)).schema as? JsonObject)?.get("type") as? JsonPrimitive)?.content == "array" }.keys
        if (lists.size != 1) return null
        val list = lists.first()
        val req = (s["required"] as? JsonArray)?.map { (it as? JsonPrimitive)?.content } ?: emptyList()
        return if (req.all { it == list } && (req.size == 1 || props.size == 1)) list else null
    }

    /** Parses [json] first; text that is not JSON fails with the word "json". */
    fun checkText(file: String, json: String): GuardResult {
        val element = runCatching { Json.parseToJsonElement(json) }.getOrElse {
            return GuardResult(listOf(GuardError("", "json", "not JSON")))
        }
        return check(file, element)
    }

    /** Turns a typed answer into plain JSON and checks that. */
    fun <T> checkObject(file: String, serializer: KSerializer<T>, value: T): GuardResult =
        check(file, json.encodeToJsonElement(serializer, value))

    /** Checks each item of the array at [property] against that property's item schema. */
    fun checkItems(file: String, value: JsonElement, property: String): ItemsResult {
        val root = deref(Node(normalize(file), load(normalize(file))))
        val prop = (root.schema as? JsonObject)?.get("properties")?.let { it as? JsonObject }?.get(property)
            ?: error("$file has no property $property")
        val arraySchema = deref(Node(root.file, prop))
        val itemSchema = (arraySchema.schema as? JsonObject)?.get("items") ?: error("$property has no items")
        val itemNode = Node(arraySchema.file, itemSchema)
        val array = (value as? JsonObject)?.get(property) as? JsonArray ?: JsonArray(emptyList())
        val kept = mutableListOf<JsonElement>()
        val dropped = mutableListOf<Pair<Int, GuardResult>>()
        array.forEachIndexed { i, item ->
            val errors = mutableListOf<GuardError>()
            validate(itemNode, item, "/$property/$i", errors)
            if (errors.isEmpty()) kept += item else dropped += i to GuardResult(errors)
        }
        return ItemsResult(kept, dropped)
    }

    /** The words in [file] (and every file it points to) that this guard does not know. Empty means usable. */
    fun unknownWords(file: String): List<String> {
        val found = sortedSetOf<String>()
        val seen = mutableSetOf<String>()
        fun walkFile(f: String) {
            if (!seen.add(f)) return
            walk(f, load(f), found, ::walkFile)
        }
        walkFile(normalize(file))
        return found.toList()
    }

    // ---- loading and references ----

    private fun load(file: String): JsonElement = files.getOrPut(file) { Json.parseToJsonElement(source.read(file)) }

    private fun resolveRef(from: String, ref: String): Node {
        val hash = ref.indexOf('#')
        val filePart = if (hash >= 0) ref.substring(0, hash) else ref
        val pointer = if (hash >= 0) ref.substring(hash + 1) else ""
        val target = if (filePart.isEmpty()) from else normalize(parentOf(from) + filePart)
        var node: JsonElement = load(target)
        if (pointer.isNotEmpty()) {
            for (raw in pointer.trimStart('/').split('/')) {
                val key = raw.replace("~1", "/").replace("~0", "~")
                node = (node as? JsonObject)?.get(key) ?: error("bad \$ref $ref in $from")
            }
        }
        return Node(target, node)
    }

    private fun deref(node: Node): Node {
        var n = node
        repeat(16) {
            val ref = (n.schema as? JsonObject)?.get("\$ref")?.jsonPrimitive?.content ?: return n
            n = resolveRef(n.file, ref)
        }
        error("\$ref loop at ${node.file}")
    }

    private fun parentOf(file: String): String = file.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }

    private fun normalize(path: String): String {
        val out = ArrayDeque<String>()
        for (part in path.replace('\\', '/').split('/')) {
            when (part) {
                "", "." -> Unit
                ".." -> out.removeLastOrNull()
                else -> out.addLast(part)
            }
        }
        return out.joinToString("/")
    }

    // ---- validation ----

    private fun validate(node: Node, value: JsonElement, path: String, errors: MutableList<GuardError>) {
        val schema = node.schema
        if (schema is JsonPrimitive) {
            if (schema.booleanOrNull == false) errors += GuardError(path, "false", "nothing is allowed here")
            return
        }
        val s = schema as? JsonObject ?: return
        fun fail(word: String, message: String) { errors += GuardError(path, word, message) }

        s["\$ref"]?.let { validate(resolveRef(node.file, it.jsonPrimitive.content), value, path, errors) }

        s["type"]?.let { t ->
            val names = if (t is JsonArray) t.map { it.jsonPrimitive.content } else listOf(t.jsonPrimitive.content)
            if (names.none { isType(value, it) }) fail("type", "expected ${names.joinToString(" or ")}")
        }
        s["enum"]?.let { e -> if ((e as JsonArray).none { same(it, value) }) fail("enum", "not one of the allowed values") }
        s["const"]?.let { c -> if (!same(c, value)) fail("const", "must be $c") }

        number(value)?.let { n ->
            s["minimum"]?.let { if (n < dec(it)) fail("minimum", "below ${it}") }
            s["maximum"]?.let { if (n > dec(it)) fail("maximum", "above ${it}") }
            s["exclusiveMinimum"]?.let { if (n <= dec(it)) fail("exclusiveMinimum", "must be above ${it}") }
            s["exclusiveMaximum"]?.let { if (n >= dec(it)) fail("exclusiveMaximum", "must be below ${it}") }
            s["multipleOf"]?.let { m ->
                if (n.remainder(dec(m)).compareTo(BigDecimal.ZERO) != 0) fail("multipleOf", "not a multiple of $m")
            }
        }

        if (value is JsonPrimitive && value.isString) {
            val text = value.content
            val length = text.codePointCount(0, text.length)
            s["minLength"]?.let { if (length < it.jsonPrimitive.content.toInt()) fail("minLength", "too short") }
            s["maxLength"]?.let { if (length > it.jsonPrimitive.content.toInt()) fail("maxLength", "too long") }
            s["pattern"]?.let { p ->
                val regex = patterns.getOrPut(p.jsonPrimitive.content) { Regex(p.jsonPrimitive.content) }
                if (!regex.containsMatchIn(text)) fail("pattern", "does not match ${p.jsonPrimitive.content}")
            }
            s["format"]?.let { f -> if (!formatOk(f.jsonPrimitive.content, text)) fail("format", "not a ${f.jsonPrimitive.content}") }
        }

        if (value is JsonArray) {
            s["minItems"]?.let { if (value.size < it.jsonPrimitive.content.toInt()) fail("minItems", "too few items") }
            s["maxItems"]?.let { if (value.size > it.jsonPrimitive.content.toInt()) fail("maxItems", "too many items") }
            s["uniqueItems"]?.let { u ->
                if (u.jsonPrimitive.booleanOrNull == true && value.map { canonical(it) }.toSet().size != value.size) {
                    fail("uniqueItems", "items repeat")
                }
            }
            s["items"]?.let { items -> value.forEachIndexed { i, v -> validate(Node(node.file, items), v, "$path/$i", errors) } }
        }

        if (value is JsonObject) {
            s["required"]?.let { r ->
                for (name in r as JsonArray) {
                    if (name.jsonPrimitive.content !in value) fail("required", "missing ${name.jsonPrimitive.content}")
                }
            }
            val props = s["properties"] as? JsonObject
            props?.forEach { (name, sub) -> value[name]?.let { validate(Node(node.file, sub), it, "$path/$name", errors) } }
            s["additionalProperties"]?.let { extra ->
                val others = value.keys.filter { props == null || it !in props }
                if (extra is JsonPrimitive && extra.booleanOrNull == false) {
                    others.forEach { fail("additionalProperties", "unexpected field $it") }
                } else if (extra is JsonObject) {
                    others.forEach { validate(Node(node.file, extra), value.getValue(it), "$path/$it", errors) }
                }
            }
        }

        s["allOf"]?.let { all -> (all as JsonArray).forEach { validate(Node(node.file, it), value, path, errors) } }
        s["anyOf"]?.let { any ->
            if ((any as JsonArray).none { passes(Node(node.file, it), value, path) }) fail("anyOf", "matches no choice")
        }
        s["oneOf"]?.let { one ->
            if ((one as JsonArray).count { passes(Node(node.file, it), value, path) } != 1) fail("oneOf", "must match exactly one choice")
        }
        s["not"]?.let { if (passes(Node(node.file, it), value, path)) fail("not", "matches what is not allowed") }
        s["if"]?.let { cond ->
            val branch = if (passes(Node(node.file, cond), value, path)) s["then"] else s["else"]
            branch?.let { validate(Node(node.file, it), value, path, errors) }
        }
    }

    private fun passes(node: Node, value: JsonElement, path: String): Boolean {
        val errors = mutableListOf<GuardError>()
        validate(node, value, path, errors)
        return errors.isEmpty()
    }

    private fun isType(value: JsonElement, type: String): Boolean = when (type) {
        "null" -> value is JsonNull
        "object" -> value is JsonObject
        "array" -> value is JsonArray
        "string" -> value is JsonPrimitive && value.isString
        "boolean" -> value is JsonPrimitive && !value.isString && value.booleanOrNull != null
        "number" -> number(value) != null
        "integer" -> number(value)?.let { it.stripTrailingZeros().scale() <= 0 } ?: false
        else -> false
    }

    private fun number(value: JsonElement): BigDecimal? =
        if (value is JsonPrimitive && !value.isString && value !is JsonNull) value.content.toBigDecimalOrNull() else null

    private fun dec(e: JsonElement): BigDecimal = BigDecimal(e.jsonPrimitive.content)

    private fun same(a: JsonElement, b: JsonElement): Boolean = canonical(a) == canonical(b)

    /** Numbers compare by value (1 equals 1.0); objects compare without key order. */
    private fun canonical(e: JsonElement): Any? = when (e) {
        is JsonNull -> null
        is JsonPrimitive -> if (e.isString) "s:" + e.content else e.booleanOrNull ?: e.content.toBigDecimalOrNull()?.stripTrailingZeros()
        is JsonArray -> e.map { canonical(it) }
        is JsonObject -> e.mapValues { canonical(it.value) }.toSortedMap()
    }

    private fun formatOk(format: String, text: String): Boolean = when (format) {
        "date-time" -> DATE_TIME.matches(text) && runCatching { OffsetDateTime.parse(text, DateTimeFormatter.ISO_OFFSET_DATE_TIME) }.isSuccess
        "date" -> DATE.matches(text) && runCatching { LocalDate.parse(text) }.isSuccess
        else -> true
    }

    private fun walk(file: String, schema: JsonElement, found: MutableSet<String>, followFile: (String) -> Unit) {
        val s = schema as? JsonObject ?: return
        for ((key, v) in s) {
            when (key) {
                in NOTES, "type", "required", "enum", "const", "minimum", "maximum", "exclusiveMinimum",
                "exclusiveMaximum", "multipleOf", "minLength", "maxLength", "pattern", "format", "minItems",
                "maxItems", "uniqueItems" -> Unit
                "\$ref" -> {
                    val ref = v.jsonPrimitive.content
                    val filePart = ref.substringBefore('#')
                    if (filePart.isNotEmpty()) followFile(normalize(parentOf(file) + filePart))
                }
                "properties", "\$defs" -> (v as? JsonObject)?.values?.forEach { walk(file, it, found, followFile) }
                "items", "additionalProperties", "not", "if", "then", "else" -> walk(file, v, found, followFile)
                "allOf", "anyOf", "oneOf" -> (v as? JsonArray)?.forEach { walk(file, it, found, followFile) }
                else -> found += key
            }
        }
    }

    companion object {
        private val NOTES = setOf("\$schema", "\$id", "\$comment", "title", "description", "default", "examples")
        private val DATE_TIME = Regex("""^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d+)?(Z|[+-]\d{2}:\d{2})$""")
        private val DATE = Regex("""^\d{4}-\d{2}-\d{2}$""")
    }
}
