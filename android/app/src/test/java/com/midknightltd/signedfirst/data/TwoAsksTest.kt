package com.midknightltd.signedfirst.data

import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.logic.TestShared
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Two asks at once (the What goes up sheet and the age question): the second must not overwrite the first, which then
 * waited forever. They show one at a time; the second shows when the first is answered, and both get their answer.
 */
class TwoAsksTest {
    @BeforeTest fun setUp() = TestShared.install()

    private fun ask(f: String) = PreviewAsk(f, "i", "x", "s", "", deviceReady = false)

    @Test fun twoPreviewSheetsShowOneAtATimeAndBothGetTheirAnswer() = runTest {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val w = DebugWorld(scope)
        val a = async { w.core.preview(ask(Features.CLAUSE_CARDS)) }
        val b = async { w.core.preview(ask(Features.JOB_SUMMARY)) }
        advanceUntilIdle()
        assertEquals(Features.CLAUSE_CARDS, w.core.sheet.value!!.ask.feature)
        w.core.sheet.value!!.answer.complete(PreviewAnswer("send"))
        advanceUntilIdle()
        assertEquals("send", a.await().decision)
        assertEquals(Features.JOB_SUMMARY, assertNotNull(w.core.sheet.value).ask.feature)
        w.core.sheet.value!!.answer.complete(PreviewAnswer("cancel"))
        assertEquals("cancel", b.await().decision)
        scope.cancel()
    }

    @Test fun twoAgeQuestionsAtOnceBothGetTheAnswer() = runTest {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val w = DebugWorld(scope)
        val a = async { w.core.askAdult() }
        val b = async { w.core.askAdult() }
        advanceUntilIdle()
        w.core.ageAsk.value!!.complete(true)
        advanceUntilIdle()
        w.core.ageAsk.value?.complete(true)
        advanceUntilIdle()
        assertTrue(a.isCompleted && b.isCompleted, "both age asks answered")
        assertTrue(a.await() && b.await())
        scope.cancel()
    }
}
