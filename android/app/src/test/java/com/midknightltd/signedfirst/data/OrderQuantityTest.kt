package com.midknightltd.signedfirst.data

import com.midknightltd.hybridkit.guard.SchemaGuard
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.logic.NOT_READY_SENTENCE
import com.midknightltd.signedfirst.logic.TestShared
import com.midknightltd.signedfirst.logic.Totals
import com.midknightltd.signedfirst.logic.priceOrder
import com.midknightltd.signedfirst.logic.schemaGuard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.OffsetDateTime
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class OrderQuantityTest {
    private val schema = "order.schema.json"
    private fun old(path: String): String {
        val process = ProcessBuilder("git", "show", "df428da:shared/$path")
            .directory(TestShared.dir.canonicalFile.parentFile).start()
        val text = process.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        assertEquals(0, process.waitFor(), path)
        return text
    }

    private fun writes(platform: String) = StoreJson.parseToJsonElement(old("fixtures/sync-payloads/$platform.json"))
        .jsonObject.getValue("writes").jsonArray.map { it.jsonObject }

    private fun JsonObject.field(name: String) = this[name]?.let { (it as? JsonPrimitive)?.content }
    private fun JsonObject.data() = getValue("data").jsonObject
    private fun JsonObject.timestamps() = JsonObject(mapValues { (key, value) ->
        if (value is JsonObject) value["\$timestamp"] ?: (if (key == "signedAtServer") getValue("signature").jsonObject.getValue("signedAtDevice") else value)
        else value
    })

    private val web by lazy { writes("web") }
    private val handset by lazy { writes("android") }
    private val draft by lazy { web.first { it.field("kind") == "order" && it.field("op") == "set" &&
        it.data().field("status") == "draft" && it.data().getValue("lines").jsonArray.isNotEmpty() }.data() }
    private val signed by lazy { handset.first { it.field("kind") == "order" && it.data().field("status") == "signed" }.data().timestamps() }
    private val voided by lazy { JsonObject(signed + handset.first { it.field("kind") == "order" &&
        it.field("op") == "update" && it.data().field("status") == "void" }.data().timestamps()) }
    private val waiting by lazy { JsonObject(draft + ("draftSource" to JsonPrimitive("WAITING"))) }

    private suspend fun load(scope: CoroutineScope, data: JsonObject): Pair<DebugWorld, OrderRecord> {
        val normalized = data.timestamps()
        val from = if (normalized.field("jobKey") != null) web else handset
        val rawJob = from.first { it.field("kind") == "job" }.data().timestamps()
        val jobId = rawJob.field("jobKey")!!
        val job = StoreJson.decodeFromJsonElement<JobRecord>(rawJob).copy(id = jobId)
        val business = StoreJson.decodeFromJsonElement<BusinessRecord>(from.first { it.field("kind") == "business" }.data().timestamps())
        val decoded = StoreJson.decodeFromJsonElement<OrderRecord>(normalized)
        val record = decoded.copy(id = decoded.orderKey, jobId = jobId)
        val stored = Workspace(business = business, jobs = mapOf(jobId to job), orders = mapOf(record.id to record))
        val world = DebugWorld(scope, online = false, store = MemoryStore(stored))
        world.core.start()
        return world to world.core.workspace.value.orders.getValue(record.id)
    }

    @BeforeTest fun setup() = TestShared.install()

    @Test fun oldDraftWaitingSignedAndVoidedLoadWithTheSamePrice() = runTest {
        val oldGuard = SchemaGuard { old("schemas/$schema") }
        for (data in listOf(draft, waiting, signed, voided)) {
            val shape = JsonObject(data.filterKeys { it != "jobKey" })
            assertTrue(oldGuard.check(schema, shape).ok)
            assertTrue(schemaGuard().check(schema, shape).ok)
            val (world, order) = load(backgroundScope, data)
            assertEquals(StoreJson.decodeFromJsonElement<OrderRecord>(data).totals, order.totals)
            assertEquals(order.totals, priceOrder(order.lines, order.rates).totals)
            if (order.signature != null) {
                assertEquals(data.field("signedCoreJson"), order.signedCoreJson)
                assertTrue(world.core.verify(order))
            }
        }
    }

    @Test fun oldDraftStillSignsWithItsOriginalPriceAndWork() = runTest {
        val (world, order) = load(backgroundScope, draft)
        val core = world.core
        core.approveDetails(order)
        val ready = core.workspace.value.orders.getValue(order.id)
        val session = assertNotNull(core.beginSigning(ready))
        val original = StoreJson.decodeFromJsonElement<OrderRecord>(signed).signature!!
        val stamp = OffsetDateTime.parse(original.signedAtDevice)
        val result = core.sign(session, original.signerName, original.strokes, stamp.toInstant(), stamp.offset)
        assertEquals(order.totals, result.totals)
        assertEquals(order.lines, result.lines)
        assertTrue(core.verify(result))
    }

    @Test fun oldDraftWithMissingHoursKeepsItsPriceAndNeeds() = runTest {
        val ask = StoreJson.parseToJsonElement(old("fixtures/asks.json")).jsonObject.getValue("asks").jsonArray
            .map { it.jsonObject }.single { it.field("id") == "E5" }
        val business = web.first { it.field("kind") == "business" }.data()
        val rates = JsonObject(business.filterKeys { it in setOf("currency", "taxLabel", "taxBp", "markupBp", "tradeRates") })
        val data = JsonObject(draft + mapOf("lines" to ask.getValue("lines"), "totals" to ask.getValue("totals"), "rates" to rates))
        val shape = JsonObject(data.filterKeys { it != "jobKey" })
        assertTrue(SchemaGuard { old("schemas/$schema") }.check(schema, shape).ok)
        assertTrue(schemaGuard().check(schema, shape).ok)
        val (_, order) = load(backgroundScope, data)
        val priced = priceOrder(order.lines, order.rates)
        assertEquals(StoreJson.decodeFromJsonElement<Totals>(ask.getValue("totals")), priced.totals)
        assertEquals(StoreJson.decodeFromJsonElement<List<List<String>>>(ask.getValue("lineNeeds")), priced.lines.map { it.needs })
    }

    @Test fun onlyDraftsWithTheQuantityFlagCanStoreABlankQuantity() {
        val guard = schemaGuard()
        val line = draft.getValue("lines").jsonArray.first().jsonObject
        val shape = JsonObject(draft.filterKeys { it != "jobKey" })
        val qty = JsonArray(listOf(JsonPrimitive("qty")))
        val blankLine = JsonObject(line + mapOf("qtyMilli" to JsonPrimitive(0), "needs" to qty))
        fun withLine(record: JsonObject, row: JsonObject) =
            JsonObject(record + ("lines" to JsonArray(listOf(row))))
        assertTrue(guard.check(schema, withLine(shape, blankLine)).ok)
        assertFalse(guard.check(schema, withLine(shape, JsonObject(blankLine + ("needs" to line.getValue("needs"))))).ok)
        assertFalse(guard.check(schema, withLine(shape, JsonObject(line + ("needs" to qty)))).ok)
        assertFalse(guard.check(schema, withLine(signed, blankLine)).ok)
        assertFalse(guard.check(schema, withLine(voided, blankLine)).ok)
        val core = StoreJson.parseToJsonElement(signed.field("signedCoreJson")!!).jsonObject
        assertFalse(guard.check("signed-core.schema.json", withLine(core, blankLine)).ok)
    }

    @Test fun syncedBlankQuantitySurvivesEditingAndNeverExportsAPartialPrice() = runTest {
        val previous = StoreJson.decodeFromJsonElement<OrderRecord>(draft)
        val blank = previous.copy(
            lines = listOf(previous.lines.first().copy(qtyMilli = 0L, needs = listOf("qty"))),
            totals = previous.totals.copy(complete = false),
        )
        val data = StoreJson.encodeToJsonElement(OrderRecord.serializer(), blank).jsonObject
        assertTrue(CloudShape.shape("order", data) is CloudShape.Result.Ok)
        val (world, order) = load(backgroundScope, JsonObject(data + ("jobKey" to draft.getValue("jobKey"))))
        val core = world.core
        assertEquals("block.qty", core.signBlocker(order))
        assertEquals(null, core.beginSigning(order))
        val request = core.readerRequest(order, order.ask)
        assertTrue(NOT_READY_SENTENCE in request.input)
        assertFalse("qtyMilli" in request.text)
        assertFalse("12696" in request.text)
        assertTrue(order.withDraftNote().note!!.text.contains(NOT_READY_SENTENCE))
        assertFalse(order.withDraftNote().note!!.text.contains('$'))
        val pdf = pdfTexts(buildPdfModel(core.pdfSource(order)!!))
        assertTrue(pdf.any { NOT_READY_SENTENCE in it })
        assertTrue(pdf.none { '$' in it })
        val job = core.workspace.value.jobs.getValue(order.jobId)
        assertTrue(pdfTexts(ledgerPdfModel("", job, listOf(order))).any { NOT_READY_SENTENCE in it })
        assertTrue(NOT_READY_SENTENCE in ledgerCsvOf(listOf(order)).lineSequence().drop(1).first())
        assertTrue(NOT_READY_SENTENCE in core.ledgerCsv(job).lineSequence().drop(1).first())
        assertTrue(core.saveOrder(order.copy(daysAdded = 2)))
        val business = core.business!!
        assertTrue(core.saveBusiness(business.copy(tradeRates = business.tradeRates + ("electrical" to 12000L))))
        core.reviewNewRates(core.workspace.value.orders.getValue(order.id))
        val repriced = core.workspace.value.orders.getValue(order.id)
        assertEquals(listOf("qty"), repriced.lines.single().needs)
        assertFalse(repriced.totals.complete)
        assertTrue(core.saveOrder(repriced.copy(lines = listOf(repriced.lines.single().copy(qtyMilli = 1000L)))))
        val filled = core.workspace.value.orders.getValue(order.id)
        assertTrue(filled.lines.single().needs.isEmpty())
        assertTrue(filled.totals.complete)
        assertEquals(15456L, filled.totals.totalCents)
        assertFalse(NOT_READY_SENTENCE in core.readerRequest(filled, filled.ask).input)
    }
}
