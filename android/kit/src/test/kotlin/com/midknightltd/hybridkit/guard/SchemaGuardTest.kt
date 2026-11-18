package com.midknightltd.hybridkit.guard

import com.midknightltd.hybridkit.ai.Row
import com.midknightltd.hybridkit.ai.Rows
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

class SchemaGuardTest {
    private val root = File(javaClass.classLoader!!.getResource("schemas/enums.json")!!.toURI()).parentFile
    private val guard = SchemaGuard(DirSchemaSource(root))
    private fun j(s: String): JsonElement = Json.parseToJsonElement(s)

    private val good = """{"id":"0b6f1c2e-1a2b-4c3d-8e9f-0123456789ab","name":"Sofa","qty":1,"cat":"furniture",
        "price_cents":120000,"added":"2026-11-17T15:04:05Z","bought":"2024-03-01","kind":"item","tags":["a","b"],
        "receipt":null}"""

    private fun words(file: String, json: String) = guard.check(file, j(json)).errors.map { it.word }.toSet()

    @Test fun aGoodItemPasses() {
        val r = guard.check("item.schema.json", j(good))
        assertTrue(r.ok, r.errors.toString())
    }

    @Test fun aRowWithNoNameIsRejected() {
        // The fake model returns a row with a missing name; the guard must reject it.
        val r = guard.check("ai/rows.schema.json", j("""{"items":[{"qty":1,"cat":"furniture"}]}"""))
        assertFalse(r.ok)
        assertEquals("required", r.reason)
        assertEquals("/items/0", r.errors.first().path)
    }

    @Test fun eachWordIsEnforced() {
        val base = j(good).toString()
        fun with(field: String, value: String) =
            base.replaceFirst(Regex("\"$field\":(\\[[^\\]]*]|\\{[^}]*}|[^,}]*)"), Regex.escapeReplacement("\"$field\":$value"))
        assertEquals(setOf("minLength"), words("item.schema.json", with("name", "\"\"")))
        assertEquals(setOf("minimum"), words("item.schema.json", with("qty", "0")))
        assertEquals(setOf("type"), words("item.schema.json", with("qty", "1.5")))
        assertEquals(setOf("enum"), words("item.schema.json", with("cat", "\"car\"")))
        assertEquals(setOf("pattern"), words("item.schema.json", with("id", "\"nope\"")))
        assertEquals(setOf("format"), words("item.schema.json", with("added", "\"yesterday\"")))
        assertEquals(setOf("format"), words("item.schema.json", with("bought", "\"2024-13-01\"")))
        assertEquals(setOf("const"), words("item.schema.json", with("kind", "\"thing\"")))
        assertEquals(setOf("uniqueItems"), words("item.schema.json", with("tags", "[\"a\",\"a\"]")))
        assertEquals(setOf("maxItems"), words("item.schema.json", with("tags", "[\"a\",\"b\",\"c\",\"d\"]")))
        assertEquals(setOf("oneOf"), words("item.schema.json", with("receipt", "{\"href\":1}")))
        assertTrue(guard.check("item.schema.json", j(with("price_cents", "null"))).ok, "null is allowed by the type list")
    }

    @Test fun extraFieldsAreRefused() {
        assertEquals(setOf("additionalProperties"), words("item.schema.json", good.replace("\"qty\":1", "\"qty\":1,\"owner\":\"Dana\"")))
    }

    @Test fun ifThenIsApplied() {
        val electronics = good.replace("\"furniture\"", "\"electronics\"")
        assertEquals(setOf("required"), words("item.schema.json", electronics))
        assertTrue(guard.check("item.schema.json", j(electronics.replace("\"qty\":1", "\"qty\":1,\"age_years\":2.5"))).ok)
        assertEquals(setOf("multipleOf"), words("item.schema.json", electronics.replace("\"qty\":1", "\"qty\":1,\"age_years\":2.3")))
        assertEquals(setOf("exclusiveMinimum"), words("item.schema.json", electronics.replace("\"qty\":1", "\"qty\":1,\"age_years\":0")))
    }

    @Test fun refsAcrossFoldersResolve() {
        assertEquals(setOf("enum"), words("ai/rows.schema.json", """{"items":[{"name":"tv","qty":1,"cat":"car"}]}"""))
    }

    @Test fun textThatIsNotJsonFails() {
        assertEquals("json", guard.checkText("ai/rows.schema.json", "Sure! Here are your rows").reason)
    }

    @Test fun typedObjectsAreChecked() {
        assertFalse(guard.checkObject("ai/rows.schema.json", Rows.serializer(), Rows(listOf(Row("", 1)))).ok)
        assertFalse(guard.checkObject("ai/rows.schema.json", Rows.serializer(), Rows(emptyList())).ok)
    }

    @Test fun itemsAreCheckedOneByOne() {
        val r = guard.checkItems(
            "ai/rows.schema.json",
            j("""{"items":[{"name":"tv","qty":1,"cat":"electronics"},{"name":"","qty":1,"cat":"other"},{"name":"mug","qty":2,"cat":"kitchen"}]}"""),
            "items",
        )
        assertEquals(2, r.kept.size)
        assertEquals(listOf(1), r.dropped.map { it.first })
    }

    @Test fun unknownWordsAreFound() {
        assertEquals(listOf("contentEncoding", "patternProperties"), guard.unknownWords("bad-word.schema.json").sorted())
        assertEquals(emptyList(), guard.unknownWords("item.schema.json"))
        assertEquals(emptyList(), guard.unknownWords("ai/rows.schema.json"))
    }
}
