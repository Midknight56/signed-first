package com.midknightltd.signedfirst.logic

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.security.MessageDigest

// Canonical JSON and SHA-256 (spec 6.8 step 3 and 4).

const val MAX_CANONICAL_BYTES = 200000

fun compareCodePoints(a: String, b: String): Int {
    var i = 0
    var j = 0
    while (i < a.length && j < b.length) {
        val cpA = a.codePointAt(i)
        val cpB = b.codePointAt(j)
        if (cpA != cpB) return cpA.compareTo(cpB)
        i += Character.charCount(cpA)
        j += Character.charCount(cpB)
    }
    return (a.length - i).compareTo(b.length - j)
}

private fun str(s: String): String {
    val sb = StringBuilder()
    sb.append('"')
    var i = 0
    while (i < s.length) {
        val c = s[i].code
        if (c in 0xd800..0xdbff) {
            if (i + 1 >= s.length) throw IllegalArgumentException("unpaired surrogate")
            val n = s[i + 1].code
            if (n !in 0xdc00..0xdfff) throw IllegalArgumentException("unpaired surrogate")
            sb.append(s[i])
            sb.append(s[i + 1])
            i++
        } else if (c in 0xdc00..0xdfff) {
            throw IllegalArgumentException("unpaired surrogate")
        } else if (c == 0x22) {
            sb.append("\\\"")
        } else if (c == 0x5c) {
            sb.append("\\\\")
        } else if (c < 0x20) {
            sb.append("\\u")
            sb.append("%04x".format(c))
        } else {
            sb.append(s[i])
        }
        i++
    }
    sb.append('"')
    return sb.toString()
}

fun utf8Bytes(s: String): ByteArray = s.toByteArray(Charsets.UTF_8)

fun canonicalJson(v: Any?): String {
    return when (v) {
        null -> throw IllegalArgumentException("value not allowed in canonical JSON")
        is JsonNull -> throw IllegalArgumentException("null not allowed in canonical JSON")
        true -> "true"
        false -> "false"
        is JsonPrimitive -> {
            if (v.isString) {
                str(v.content)
            } else {
                val s = v.content
                if (s == "true" || s == "false") {
                    s
                } else {
                    val longVal = s.toLongOrNull() ?: throw IllegalArgumentException("only whole numbers: $s")
                    if (longVal < MIN_SAFE_INTEGER || longVal > MAX_SAFE_INTEGER) {
                        throw IllegalArgumentException("number out of safe integer range: $longVal")
                    }
                    longVal.toString()
                }
            }
        }
        is JsonArray -> "[" + v.map { canonicalJson(it) }.joinToString(",") + "]"
        is JsonObject -> {
            val keys = v.keys.sortedWith { a, b -> compareCodePoints(a, b) }
            "{" + keys.joinToString(",") { str(it) + ":" + canonicalJson(v.getValue(it)) } + "}"
        }
        is String -> str(v)
        is Byte, is Short, is Int, is Long -> {
            val n = (v as Number).toLong()
            if (n < MIN_SAFE_INTEGER || n > MAX_SAFE_INTEGER) {
                throw IllegalArgumentException("number out of safe integer range: $n")
            }
            n.toString()
        }
        is Float, is Double -> {
            val d = (v as Number).toDouble()
            if (!d.isFinite() || d != kotlin.math.floor(d) || d.equals(-0.0)) {
                if (d.equals(-0.0)) "0" else throw IllegalArgumentException("only whole numbers: $d")
            } else {
                val n = d.toLong()
                if (n < MIN_SAFE_INTEGER || n > MAX_SAFE_INTEGER) {
                    throw IllegalArgumentException("number out of safe integer range: $n")
                }
                n.toString()
            }
        }
        is List<*> -> "[" + v.map { canonicalJson(it) }.joinToString(",") + "]"
        is Array<*> -> "[" + v.map { canonicalJson(it) }.joinToString(",") + "]"
        is Map<*, *> -> {
            val keys = v.keys.map {
                it as? String ?: throw IllegalArgumentException("key must be string")
            }.filter { v[it] != null }.sortedWith { a, b -> compareCodePoints(a, b) }
            "{" + keys.joinToString(",") { str(it) + ":" + canonicalJson(v[it]) } + "}"
        }
        else -> throw IllegalArgumentException("value not allowed in canonical JSON: $v")
    }
}

fun parseCanonical(text: String): JsonElement {
    val bytes = utf8Bytes(text)
    if (bytes.size > MAX_CANONICAL_BYTES) throw IllegalArgumentException("too large")
    val v = Json.parseToJsonElement(text)
    if (canonicalJson(v) != text) throw IllegalArgumentException("not canonical")
    return v
}

fun sha256Hex(text: String): String {
    val md = MessageDigest.getInstance("SHA-256")
    val digest = md.digest(utf8Bytes(text))
    val sb = StringBuilder(digest.size * 2)
    for (b in digest) {
        sb.append("%02x".format(b))
    }
    return sb.toString()
}
