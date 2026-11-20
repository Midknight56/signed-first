package com.midknightltd.hybridkit.base

import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialUnknownException
import androidx.credentials.exceptions.NoCredentialException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * Link Google must say why it got no token. On 20 Nov a Link Google try on a release phone closed the picker after the
 * account pick and the app showed nothing: every cancel from Play services became a silent null.
 */
class GoogleSignInTest {
    private fun fetch(e: Exception) = runBlocking { GoogleSignIn.fetch { throw e } }

    @Test fun aPlayServicesCancelKeepsItsStatusCode() {
        assertEquals(GoogleToken.Cancelled("TYPE_USER_CANCELED:16"), fetch(GetCredentialCancellationException("[16] Account reauth failed.")))
    }

    @Test fun aPlainCloseIsCancelledWithNoCode() {
        assertEquals(GoogleToken.Cancelled("TYPE_USER_CANCELED"), fetch(GetCredentialCancellationException("activity is cancelled by the user.")))
    }

    @Test fun noGoogleAccountIsAFailureNotACancel() {
        assertEquals(GoogleToken.Failed("TYPE_NO_CREDENTIAL"), fetch(NoCredentialException("no credentials")))
    }

    @Test fun anUnknownCredentialErrorKeepsItsCodeOnly() {
        assertEquals(GoogleToken.Failed("TYPE_UNKNOWN:10"), fetch(GetCredentialUnknownException("[10] Developer console is not set up correctly.")))
    }

    @Test fun theReasonNeverCarriesTheMessageText() {
        val r = fetch(GetCredentialUnknownException("[28444] someone@example.com went wrong")) as GoogleToken.Failed
        assertEquals("TYPE_UNKNOWN:28444", r.reason)
    }

    @Test fun anyOtherErrorIsAFailure() {
        assertEquals(GoogleToken.Failed("IllegalStateException"), fetch(IllegalStateException("boom")))
    }

    @Test fun aStoppedCallerIsNotSwallowed() {
        assertFailsWith<CancellationException> { fetch(CancellationException("screen left")) }
    }
}
