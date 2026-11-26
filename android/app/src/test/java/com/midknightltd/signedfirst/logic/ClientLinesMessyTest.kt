package com.midknightltd.signedfirst.logic

import com.midknightltd.hybridkit.guard.AnswerJson
import kotlinx.serialization.json.*
import kotlin.test.*

class ClientLinesMessyTest {
    @Test fun keyAndValueLinesNeedASharedReader() {
        TestShared.install()
        for (item in Json.parseToJsonElement(Shared.text("fixtures/messy-reads.json")).jsonArray) {
            val row = item.jsonObject
            val id = row.getValue("id").jsonPrimitive.content
            val raw = row.getValue("raw").jsonPrimitive.content
            assertNull(AnswerJson.parse(raw), id)
            assertTrue(checkClientFields(raw, row.getValue("input").jsonPrimitive.content).nothingFilled, id)
        }
    }
}
