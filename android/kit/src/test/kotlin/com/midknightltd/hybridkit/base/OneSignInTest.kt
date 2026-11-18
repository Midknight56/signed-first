package com.midknightltd.hybridkit.base

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** Two callers at once on a first run (the app's start and its first sync) must make one anonymous user, not two. */
class OneSignInTest {
    private class FakeAuth {
        var uid: String? = null
        var calls = 0
        var fail = false
        val gate = CompletableDeferred<Unit>()
        suspend fun signIn(): String {
            calls += 1
            val n = calls
            gate.await()
            if (fail) error("network")
            return "u$n".also { uid = it }
        }
    }

    @Test fun twoCallersAtOnceMakeOneSignIn() = runTest {
        val auth = FakeAuth()
        val one = OneSignIn({ auth.uid }) { auth.signIn() }
        val a = async { one.uid() }
        val b = async { one.uid() }
        runCurrent()
        auth.gate.complete(Unit)
        assertEquals("u1", a.await())
        assertEquals("u1", b.await(), "the second caller gets the first caller's user")
        assertEquals(1, auth.calls, "one signInAnonymously call")
    }

    @Test fun signedInAlreadyMakesNoCall() = runTest {
        val auth = FakeAuth().apply { uid = "kept"; gate.complete(Unit) }
        assertEquals("kept", OneSignIn({ auth.uid }) { auth.signIn() }.uid())
        assertEquals(0, auth.calls)
    }

    @Test fun aFailedSignInLetsTheNextCallerTry() = runTest {
        val auth = FakeAuth().apply { fail = true; gate.complete(Unit) }
        val one = OneSignIn({ auth.uid }) { auth.signIn() }
        assertFailsWith<IllegalStateException> { one.uid() }
        auth.fail = false
        assertEquals("u2", one.uid())
        assertEquals(2, auth.calls)
    }
}
