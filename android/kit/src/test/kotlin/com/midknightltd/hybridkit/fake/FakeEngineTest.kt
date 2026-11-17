package com.midknightltd.hybridkit.fake

import com.midknightltd.hybridkit.ai.InstanceSpec
import com.midknightltd.hybridkit.ai.KitPrompt
import com.midknightltd.hybridkit.core.DeviceOption
import com.midknightltd.hybridkit.core.FailureKind
import com.midknightltd.hybridkit.core.KitFailure
import com.midknightltd.hybridkit.core.Mode
import com.midknightltd.hybridkit.core.Side
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest

class FakeEngineTest {
    private fun spec(mode: Mode) = InstanceSpec("f", mode, "gemini-a", DeviceOption.PREVIEW)

    @Test fun theFakeFollowsTheSdkModeRules() = runTest {
        val world = FakeWorld(deviceAvailable = false)
        val fake = FakeEngine(world, listOf(FakeAnswer("f", text = "ok")))
        assertEquals(Side.CLOUD, fake.generateText(spec(Mode.PREFER_ON_DEVICE), KitPrompt("x")).side)
        assertEquals(FailureKind.DEVICE_MISSING,
            assertFailsWith<KitFailure> { fake.generateText(spec(Mode.ONLY_ON_DEVICE), KitPrompt("x")) }.kind)
        world.online = false
        assertEquals(FailureKind.OFFLINE,
            assertFailsWith<KitFailure> { fake.generateText(spec(Mode.PREFER_ON_DEVICE), KitPrompt("x")) }.kind)
        world.deviceAvailable = true
        assertEquals(Side.DEVICE, fake.generateText(spec(Mode.PREFER_IN_CLOUD), KitPrompt("x")).side,
            "prefer in cloud falls back to the device only when offline")
        world.online = true
        assertEquals(Side.CLOUD, fake.generateText(spec(Mode.PREFER_IN_CLOUD), KitPrompt("x")).side)
    }

    @Test fun answersMatchByPromptAndRunOut() = runTest {
        val fake = FakeEngine(FakeWorld(deviceAvailable = true))
        fake.script(
            FakeAnswer("f", match = "outlet", text = "move"),
            FakeAnswer("f", text = "once", times = 1),
            FakeAnswer("f", text = "after"),
        )
        assertEquals("move", fake.generateText(spec(Mode.ONLY_ON_DEVICE), KitPrompt("move the outlet")).value)
        assertEquals("once", fake.generateText(spec(Mode.ONLY_ON_DEVICE), KitPrompt("x")).value)
        assertEquals("after", fake.generateText(spec(Mode.ONLY_ON_DEVICE), KitPrompt("x")).value)
        assertEquals(3, fake.calls.size)
    }

    @Test fun noScriptedAnswerIsAnError() = runTest {
        val fake = FakeEngine(FakeWorld(deviceAvailable = true))
        assertFailsWith<IllegalStateException> { fake.generateText(spec(Mode.ONLY_ON_DEVICE), KitPrompt("x")) }
    }

    @Test fun streamingSplitsTheText() = runTest {
        val fake = FakeEngine(FakeWorld(deviceAvailable = true), listOf(FakeAnswer("f", text = "one two three")))
        val chunks = fake.streamText(spec(Mode.ONLY_ON_DEVICE), KitPrompt("x")).toList()
        assertEquals("one two three", chunks.joinToString("") { it.text })
        assertEquals(setOf(Side.DEVICE), chunks.map { it.side }.toSet())
    }

    @Test fun fixturesLoadFromFolders() {
        val root: File = Files.createTempDirectory("fixtures").toFile()
        File(root, "model/scope_draft").mkdirs()
        File(root, "model/scope_draft/e1.json").writeText("""{"side":"ON_DEVICE","obj":{"lines":[]}}""")
        File(root, "model/many.json").writeText("""[{"feature":"a","text":"x"},{"feature":"b","error":"rate_limited","http":429}]""")
        File(root, "logic").mkdirs()
        File(root, "logic/money.json").writeText("""{"cases":[{"in":1,"out":2},{"in":2,"out":4}]}""")
        val fx = Fixtures(root)
        val answers = fx.answers().sortedBy { it.feature }
        assertEquals(listOf("a", "b", "scope_draft"), answers.map { it.feature })
        assertEquals("e1", answers[2].case)
        assertEquals("ON_DEVICE", answers[2].side)
        assertEquals(429, answers[1].http)
        assertEquals(2, fx.cases("logic/money.json").size)
        root.deleteRecursively()
    }

    @Test fun theWebFixtureShapeIsRead() = runTest {
        // The same shape the web kit reads: { "answers": [ steps in order ] }, each step used once.
        val json = """{"match":"rows","answers":[
            {"error":{"status":429}},
            {"error":{"status":503}},
            {"deviceError":"busy"},
            {"text":"one","source":"device"},
            {"text":"two"}]}"""
        val answers = Fixtures.parseAnswers(json, "f", "case1")
        assertEquals(listOf("rate_limited", "server_busy", "device_busy", null, null), answers.map { it.error })
        assertEquals(429, answers[0].http)
        assertEquals(listOf(1, 1, 1, 1, 1), answers.map { it.times })
        assertEquals("rows", answers[3].match)
        val world = FakeWorld(deviceAvailable = true)
        val fake = FakeEngine(world, answers.drop(3))
        val first = fake.generateText(spec(Mode.ONLY_IN_CLOUD), KitPrompt("rows please"))
        assertEquals(Side.DEVICE, first.side, "a named source wins, so a test can prove the chip reads the SDK")
        assertEquals("two", fake.generateText(spec(Mode.ONLY_IN_CLOUD), KitPrompt("rows please")).text)
        assertFailsWith<IllegalStateException> { fake.generateText(spec(Mode.ONLY_IN_CLOUD), KitPrompt("rows please")) }
    }
}
