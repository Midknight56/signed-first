package com.midknightltd.signedfirst.data

import com.midknightltd.signedfirst.logic.Stroke
import com.midknightltd.signedfirst.logic.TestShared
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Spec 9.2 X1: buildPdfModel for signed E1 (hash.cases.json e1, the signed core both apps hash) gives the text items of
 * shared/fixtures/pdf/e1.texts.json, in order, empty table cells left out. Web runs the same fixture (pdf-e1.test.ts).
 */
class PdfVectorTest {
    @BeforeTest fun setUp() = TestShared.install()

    @Test fun theSignedE1PdfHoldsTheSharedTextItemsInOrder() {
        val e1 = TestShared.fixture("hash.cases.json").getValue("e1").jsonObject
        val core = StoreJson.decodeFromJsonElement<SignedCore>(e1.getValue("core"))
        val strokes = StoreJson.decodeFromJsonElement<List<Stroke>>(e1.getValue("strokes"))
        val src = signedPdfSource(core, strokes, e1.getValue("recordHash").jsonPrimitive.content, core.signedAtDevice,
            core.signedZoneOffsetMinutes.toLong(), PdfKind.Signed)
        val want = TestShared.fixture("pdf/e1.texts.json").getValue("texts").jsonArray.map { it.jsonPrimitive.content }
        assertEquals(want, pdfTexts(buildPdfModel(src)).filter { it.isNotEmpty() })

        val lines = core.lines.map { line ->
            line.copy(materials = line.materials.map { if (it.clientSupplies) it.copy(qtyMilli = 0L) else it })
        }
        val uncounted = src.copy(core = src.core.copy(lines = lines))
        assertEquals(want.map { if (it == "Pot light fixture x 2, client supplies") "Pot light fixture, client supplies" else it },
            pdfTexts(buildPdfModel(uncounted)).filter { it.isNotEmpty() })
    }
}
