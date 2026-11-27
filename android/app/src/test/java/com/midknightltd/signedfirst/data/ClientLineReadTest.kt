package com.midknightltd.signedfirst.data

import com.midknightltd.hybridkit.fake.FakeAnswer
import com.midknightltd.hybridkit.fake.FakeWorld
import com.midknightltd.hybridkit.gate.DeviceStatus
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.debug.FakeDeviceControl
import com.midknightltd.signedfirst.logic.ClientFields
import com.midknightltd.signedfirst.logic.Shared
import com.midknightltd.signedfirst.logic.TestShared
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

@RunWith(Parameterized::class)
class ClientLineReadTest(private val id: String, private val row: JsonObject, private val shown: JsonObject) {
    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun rows(): List<Array<Any>> {
            TestShared.install()
            val shownById = Json.parseToJsonElement(Shared.text("fixtures/phone-replay-bank.json")).jsonArray
                .map { it.jsonObject }
                .associate { it.getValue("id").jsonPrimitive.content to it.getValue("shown").jsonObject }
            return Json.parseToJsonElement(Shared.text("fixtures/messy-reads.json")).jsonArray
                .map { it.jsonObject }
                .filter { it.getValue("expected") != JsonNull }
                .map {
                    val id = it.getValue("id").jsonPrimitive.content
                    val shown = shownById.getValue(id)
                    arrayOf(id, it, (shown["android"] ?: shown.getValue("web")).jsonObject)
                }
        }
    }

    @Test fun readsOnlySupportedClientDetails() = runTest {
        TestShared.install()
        val expected = Json.decodeFromJsonElement(ClientFields.serializer(), shown.getValue("fields"))
        val world = DebugWorld(
            backgroundScope,
            device = FakeDeviceControl(status = DeviceStatus.AVAILABLE),
            world = FakeWorld(deviceAvailable = true),
            answers = listOf(FakeAnswer(feature = Features.CLIENT_LINE, text = row.getValue("raw").jsonPrimitive.content)),
        )
        world.core.gate.refresh()

        val result = assertNotNull(world.core.splitClientLine(row.getValue("input").jsonPrimitive.content), id)
        assertEquals(expected, result.fields, id)
        assertEquals(shown.getValue("leftOut").jsonArray.map { it.jsonPrimitive.content }, result.leftOut, id)
        assertEquals(shown.getValue("nothingFilled").jsonPrimitive.boolean, result.nothingFilled, id)
    }
}
