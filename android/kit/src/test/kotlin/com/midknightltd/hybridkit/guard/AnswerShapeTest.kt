package com.midknightltd.hybridkit.guard

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Kit row 21: device models answered a bare list in a ```json fence where the schema wants one wrapped list field.
 * The answer is taken out of the fence and wrapped; the schema check still runs on the result.
 */
class AnswerShapeTest {
    private val root = File(javaClass.classLoader!!.getResource("schemas/enums.json")!!.toURI()).parentFile
    private val guard = SchemaGuard(DirSchemaSource(root))
    private val mark = """[{"part_label":"Camera body","text":"scratch on the lens hood","kind":"scratch"}]"""
    private val want = Json.parseToJsonElement("""{"marks":$mark}""")
    private val fence = "```"

    @Test fun aBareListIsWrappedIntoTheOneListField() {
        val v = guard.shape("ai/marks.schema.json", mark)
        assertEquals(want, v)
        assertTrue(guard.check("ai/marks.schema.json", v!!).ok)
    }

    @Test fun aFencedBareListWithWordsAroundIsRead() {
        assertEquals(want, guard.shape("ai/marks.schema.json", "Here are the marks:\n${fence}json\n$mark\n$fence\nDone."))
    }

    @Test fun aFencedObjectWithWordsBeforeIsRead() {
        assertEquals(want, guard.shape("ai/marks.schema.json", "Sure.\n${fence}json\n$want\n$fence"))
    }

    @Test fun theSchemaCheckStillRuns() {
        val v = guard.shape("ai/marks.schema.json", mark.replace("scratch\"", "crack\""))!!
        assertFalse(guard.check("ai/marks.schema.json", v).ok)
    }

    @Test fun aBareListIsNotWrappedWhenTheSchemaWantsMore() {
        // item.schema.json is an object with many fields: a list stays a list and the check refuses it.
        val v = guard.shape("item.schema.json", mark)!!
        assertEquals(Json.parseToJsonElement(mark), v)
        assertFalse(guard.check("item.schema.json", v).ok)
    }

    @Test fun textThatIsNotJsonIsNull() {
        assertNull(guard.shape("ai/marks.schema.json", "I could not find any marks."))
    }

    @Serializable data class Mark(val part_label: String, val text: String, val kind: String)
    @Serializable data class Marks(val marks: List<Mark>)

    @Test fun aTypedAnswerDecodesFromAFencedBareList() {
        val v = AnswerJson.decode("${fence}json\n$mark\n$fence", Marks.serializer())
        assertEquals(Marks(listOf(Mark("Camera body", "scratch on the lens hood", "scratch"))), v)
        assertNull(AnswerJson.decode("no marks", Marks.serializer()))
    }
}
