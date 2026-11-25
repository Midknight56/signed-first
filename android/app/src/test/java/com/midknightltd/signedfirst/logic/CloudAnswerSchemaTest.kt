package com.midknightltd.signedfirst.logic

import com.midknightltd.hybridkit.ai.answerSchemaFromText
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

// The real cloud engine turns each answer schema's text into the model's schema before it sends anything, and stops at a
// $ref (a link inside the schema). The test engines never run that step, so a schema it cannot read would only fail on a
// phone. Every schema a cloud feature sends goes through the same step here.
class CloudAnswerSchemaTest {
    @BeforeTest fun setUp() = TestShared.install()

    private val sent get() = OUTPUT_SCHEMA.filterValues { it.endsWith(".schema.json") }

    @Test fun everyCloudAnswerSchemaIsReadByTheEnginesConverter() {
        assertEquals(setOf("scope_draft", "second_reader", "clause_cards"), sent.keys)
        val bad = sent.mapNotNull { (feature, file) ->
            runCatching { answerSchemaFromText(Shared.text("schemas/$file")) }.exceptionOrNull()?.let { "$feature ($file): ${it.message}" }
        }
        assertEquals(emptyList(), bad)
    }

    // The control: the converter does stop at a link, so the test above would see one.
    @Test fun aSchemaWithALinkIsRefused() {
        assertFailsWith<IllegalArgumentException> {
            answerSchemaFromText("""{"type":"object","properties":{"a":{"${'$'}ref":"#/${'$'}defs/x"}}}""")
        }
    }
}
