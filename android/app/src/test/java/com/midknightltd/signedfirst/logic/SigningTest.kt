package com.midknightltd.signedfirst.logic

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.contentOrNull
import org.junit.BeforeClass
import org.junit.Test
import kotlin.test.assertEquals

class SigningTest {
    companion object {
        @BeforeClass
        @JvmStatic
        fun setUp() {
            TestShared.install()
        }
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val fixture = TestShared.fixture("gate.cases.json")

    private fun makeStrokes(points: Int, width: Long): List<Stroke> {
        if (points == 0) return emptyList()
        val list = mutableListOf<Long>()
        for (i in 0 until points) {
            val x = if (i == points - 1) width else 0L
            list.add(x)
            list.add(500L)
            list.add((i * 10).toLong())
        }
        return listOf(Stroke(list))
    }

    @Test
    fun testStrokesPass() {
        val cases = fixture.getValue("strokes").jsonArray.map { it.jsonObject }
        for (c in cases) {
            val id = c.getValue("id").jsonPrimitive.content
            val points = c.getValue("points").jsonPrimitive.int
            val width = c.getValue("width").jsonPrimitive.long
            val expected = c.getValue("pass").jsonPrimitive.boolean

            assertEquals(expected, strokesPass(makeStrokes(points, width)), id)
        }
    }

    @Test
    fun testSignOn() {
        val cases = fixture.getValue("signOn").jsonArray.map { it.jsonObject }
        for (c in cases) {
            val name = c.getValue("name").jsonPrimitive.content
            val declared = c.getValue("declared").jsonPrimitive.boolean
            val strokesPassVal = c.getValue("strokesPass").jsonPrimitive.boolean
            val expected = c.getValue("on").jsonPrimitive.boolean

            assertEquals(expected, signOn(name, declared, strokesPassVal), "Sign on: \"$name\" $declared $strokesPassVal")
        }
    }

    @Test
    fun testStrokeChecks() {
        val cases = fixture.getValue("strokeChecks").jsonArray.map { it.jsonObject }
        for (c in cases) {
            val strokes = c.getValue("strokes").jsonArray.map { json.decodeFromJsonElement<Stroke>(it) }
            val expected = c.getValue("ok").jsonPrimitive.boolean
            val why = c["why"]?.jsonPrimitive?.content ?: ""

            assertEquals(expected, strokesValid(strokes), "stroke check $why")
        }
    }

    @Test
    fun testTitles() {
        val cases = fixture.getValue("titles").jsonArray.map { it.jsonObject }
        for (c in cases) {
            val target = json.decodeFromJsonElement<TitleFacts>(c)
            val others = c.getValue("others").jsonArray.map { json.decodeFromJsonElement<TitleFacts>(it) }
            val expected = c.getValue("out").jsonPrimitive.content

            assertEquals(expected, orderTitle(target, others), "title $expected")
        }
    }

    @Test
    fun testNotes() {
        val cases = fixture.getValue("notes").jsonArray.map { it.jsonObject }
        for (c in cases) {
            val intro = c.getValue("intro").jsonPrimitive.content
            val totalCents = c.getValue("totalCents").jsonPrimitive.long
            val days = c.getValue("days").jsonPrimitive.long
            val currency = c.getValue("currency").jsonPrimitive.content
            val complete = c["complete"]?.jsonPrimitive?.booleanOrNull ?: true
            val expected = c.getValue("out").jsonPrimitive.content

            assertEquals(expected, buildNote(intro, totalCents, days, currency, complete), "note $totalCents")
        }
    }

    @Test
    fun testIntroCheck() {
        val cases = fixture.getValue("introCheck").jsonArray.map { it.jsonObject }
        for (c in cases) {
            val text = c.getValue("text").jsonPrimitive.content
            val expected = c.getValue("ok").jsonPrimitive.boolean

            assertEquals(expected, introOk(text), "intro ok: $expected")
        }
    }

    @Test
    fun testCsvCells() {
        val cases = fixture.getValue("csvCells").jsonArray.map { it.jsonObject }
        for (c in cases) {
            val input = c.getValue("in").jsonPrimitive.content
            val expected = c.getValue("out").jsonPrimitive.content

            assertEquals(expected, csvCell(input), "csv \"$input\"")
        }
    }

    /** Spec 6.7, row T6: each "Get it signed" blocker in turn, first failure wins, with its line number (as web). */
    @Test
    fun testCanSignCases() {
        val words = Shared.json("strings/en.json")
        for (c in fixture.getValue("canSign").jsonArray.map { it.jsonObject }) {
            val facts = GateFacts(
                status = c.getValue("status").jsonPrimitive.content,
                complete = c.getValue("complete").jsonPrimitive.boolean,
                recalcEqual = c.getValue("recalcEqual").jsonPrimitive.boolean,
                draftRevision = c.getValue("draftRevision").jsonPrimitive.long,
                detailsApprovedRevision = c.getValue("detailsApprovedRevision").jsonPrimitive.long,
                hasNote = c.getValue("hasNote").jsonPrimitive.boolean,
                lines = c.getValue("lines").jsonArray.map { l ->
                    GateLine(
                        needs = l.jsonObject.getValue("needs").jsonArray.map { it.jsonPrimitive.content },
                        minutes = l.jsonObject["minutes"]?.jsonPrimitive?.content?.toLongOrNull(),
                    )
                },
            )
            val block = signBlockFor(facts)
            val said = block?.let { words.getValue(it.key).jsonPrimitive.content.replace("{n}", it.line.toString()) }
            assertEquals(c["out"]?.jsonPrimitive?.contentOrNull, said, c.getValue("id").jsonPrimitive.content)
        }
    }
}
