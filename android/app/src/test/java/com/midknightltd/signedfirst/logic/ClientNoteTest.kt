package com.midknightltd.signedfirst.logic

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(Parameterized::class)
class ClientNoteTest(private val group: String, private val id: String, private val row: JsonObject) {
    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        @JvmStatic
        @Parameterized.Parameters(name = "{1}")
        fun cases(): List<Array<Any>> {
            TestShared.install()
            val fixture = TestShared.fixture("client-note.cases.json")
            return listOf("intros", "notes", "quantities").flatMap { group ->
                TestShared.cases(fixture, group).map { row ->
                    arrayOf(group, row.getValue("id").jsonPrimitive.content, row)
                }
            }
        }
    }

    private fun text(key: String) = row.getValue(key).jsonPrimitive.content

    @Test
    fun clientNoteCase() {
        when (group) {
            "intros" -> {
                val raw = row.getValue("text").jsonPrimitive.contentOrNull
                val works = row.getValue("works").jsonArray.map { it.jsonPrimitive.content }
                val checked = checkIntro(raw.orEmpty(), works)
                val ok = row.getValue("ok").jsonPrimitive.boolean
                assertEquals(ok, checked.ok, id)
                assertEquals(if (ok) raw?.trim() else CODE_INTRO, if (checked.ok) checked.text else CODE_INTRO)
            }
            "notes" -> {
                val lines = row.getValue("lines").jsonArray.map { json.decodeFromJsonElement<Line>(it) }
                val note = buildNote(text("intro"), row.getValue("totalCents").jsonPrimitive.long,
                    1L, text("currency"), row.getValue("complete").jsonPrimitive.boolean, lines)
                assertEquals(text("expected"), note, id)
                assertTrue(note.codePointCount(0, note.length) <= 400)
            }
            "quantities" -> {
                val reply = row["reply"]?.jsonPrimitive?.content
                val raw = if (reply != null) TestShared.fixture(reply).getValue("raw").jsonPrimitive.content else text("text")
                val book = TestShared.fixture("workspace.w1.json").getValue("priceBook").jsonArray.map {
                    json.decodeFromJsonElement<PriceItem>(it)
                }
                val out = checkScopeDraft(raw, ScopeContext(text("ask"), listOf("electrical"), book, "CAD"))
                assertFalse(out.failed, id)
                val line = out.lines.single()
                val original = line.materials.single()
                val edit = row["edit"]?.jsonPrimitive?.content
                val material = if (edit == null) original else {
                    assertEquals(0L, original.qtyMilli, id)
                    original.copy(qtyMilli = requireNotNull(parseMaterialQtyMilli(edit, original.clientSupplies)))
                }
                assertEquals(row.getValue("bundledCents").jsonPrimitive.long, bundledCents(line))
                assertEquals(row.getValue("expected").jsonPrimitive.long, material.qtyMilli, id)
                assertEquals(text("materialText"), materialName(material), id)
                assertEquals(row.getValue("materialCents").jsonPrimitive.long, materialCents(material), id)
                if (material.clientSupplies) {
                    val note = buildNote(CODE_INTRO, 0, out.daysAdded, "CAD", true, listOf(line.copy(materials = listOf(material))))
                    val supply = if (line.credit) "You no longer supply" else "You supply"
                    assertTrue(note.contains("$supply: ${text("materialText")}."), note)
                }
            }
        }
    }
}
