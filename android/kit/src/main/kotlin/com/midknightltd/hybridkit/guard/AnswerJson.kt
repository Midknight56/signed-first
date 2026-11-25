package com.midknightltd.hybridkit.guard

import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * A model's JSON answer as a value (web kit answerJson.ts). Device models wrap their JSON in a ```json fence,
 * sometimes with words around it, and answer a bare list where the schema wants an object with one list field. Both
 * are read here; the schema guard and every app check still run on the value after.
 */
object AnswerJson {
    private val FENCE = Regex("""```[A-Za-z]*[ \t]*\r?\n?([\s\S]*?)(?:```|$)""")
    private val json = Json { ignoreUnknownKeys = true }

    /** The JSON inside the first ``` fence, else the whole text. */
    fun unfence(text: String): String {
        val t = text.trim()
        return (FENCE.find(t)?.groupValues?.get(1) ?: t).trim()
    }

    /** The answer as JSON, or null when it is not JSON. A bare list goes into [listField] when one is given. */
    fun parse(text: String, listField: String? = null): JsonElement? {
        val value = runCatching { Json.parseToJsonElement(unfence(text)) }.getOrNull() ?: return null
        return if (value is JsonArray && listField != null) JsonObject(mapOf(listField to value)) else value
    }

    /** A typed answer from its text: a bare list goes into the type's one field when that field is a list. */
    fun <T> decode(text: String, serializer: KSerializer<T>): T? {
        val d = serializer.descriptor
        val field = if (d.elementsCount == 1 && d.getElementDescriptor(0).kind == StructureKind.LIST) d.getElementName(0) else null
        val value = parse(text, field) ?: return null
        return runCatching { json.decodeFromJsonElement(serializer, value) }.getOrNull()
    }
}
