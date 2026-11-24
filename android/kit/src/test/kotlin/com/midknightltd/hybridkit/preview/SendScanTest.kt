package com.midknightltd.hybridkit.preview

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import kotlin.test.assertEquals

@RunWith(Parameterized::class)
class SendScanTest(
    private val label: String,
    private val text: String,
    private val values: List<String>,
    private val codes: String,
    private val expected: String?,
) {
    @Test fun findingsMatchTheSharedCase() {
        val deny = DenyList(listOf(DenyRule.phone) + DenyRule.fromCodeTable(codes))
        deny.setValues(values)
        assertEquals(expected, deny.findings(Payload("test", text)).firstOrNull(), label)
    }

    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun cases(): List<Array<Any?>> {
            val fixtures = File(requireNotNull(System.getProperty("kit.fixtures")))
            val cases = Json.parseToJsonElement(fixtures.resolve("logic/personal_scan.json").readText()).jsonObject
            return cases.getValue("cases").jsonArray.map { element ->
                val case = element.jsonObject
                // This list uses the phone and app code rules, as in the web check. Core also checks email.
                val reason = (case["webReason"] ?: case.getValue("reason")).jsonPrimitive.contentOrNull
                arrayOf(
                    case.getValue("label").jsonPrimitive.content,
                    case.getValue("text").jsonPrimitive.content,
                    case.getValue("values").jsonArray.map { it.jsonPrimitive.content },
                    case.getValue("codes").toString(),
                    if (reason == "code") (case["webName"] ?: case.getValue("name")).jsonPrimitive.content else reason,
                )
            }
        }
    }
}
