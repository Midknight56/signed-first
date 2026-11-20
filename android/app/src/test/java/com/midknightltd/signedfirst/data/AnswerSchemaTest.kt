package com.midknightltd.signedfirst.data

import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.logic.Shared
import com.midknightltd.signedfirst.logic.TestShared
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.runTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The three features that answer in JSON read through text() carry their shared schema, so the kit sends it with the
 * cloud call (responseMimeType JSON plus the schema, kit 3ef45c0). Without it the cloud made up its own keys on his
 * Pixel 6 (fixtures/model/scope_draft/cloud-own-shape.json). The text features carry none.
 */
class AnswerSchemaTest {
    @BeforeTest fun setUp() = TestShared.install()

    private val json = mapOf(
        Features.SCOPE_DRAFT to "schemas/scope-draft.schema.json",
        Features.SECOND_READER to "schemas/second-reader.schema.json",
        Features.CLAUSE_CARDS to "schemas/clause-cards.schema.json",
    )

    private fun assertSchemas(w: DebugWorld, why: String) {
        for ((f, file) in json) assertEquals(Shared.text(file), w.core.router.feature(f).answerSchema, "$f $why")
        for (f in listOf(Features.CLIENT_LINE, Features.CLIENT_SUMMARY, Features.JOB_SUMMARY)) {
            assertNull(w.core.router.feature(f).answerSchema, "$f answers in plain text $why")
        }
    }

    @Test fun theJsonFeaturesCarryTheirSchemaBeforeAndAfterAYes() = runTest {
        val w = DebugWorld(CoroutineScope(coroutineContext + SupervisorJob()))
        assertSchemas(w, "before any yes")
        // A yes registers the feature again with its cloud mode; the schema must stay on it.
        listOf(Features.SCOPE_DRAFT, Features.CLAUSE_CARDS, Features.JOB_SUMMARY).forEach { w.core.giveConsent(it) }
        assertSchemas(w, "after the yes")
    }
}
