package com.midknightltd.hybridkit.base

import android.content.Context
import android.util.Log
import androidx.credentials.Credential
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import kotlinx.coroutines.CancellationException

/**
 * What the Google picker gave. [Cancelled] and [Failed] carry a reason made only of the error type and the Google
 * status code when there is one ("TYPE_USER_CANCELED:16"): never the message, a token or an email.
 */
sealed interface GoogleToken {
    data class Token(val idToken: String) : GoogleToken
    /** The picker closed with no token: the person closed it, or Play services ended it (the code says which). */
    data class Cancelled(val reason: String) : GoogleToken
    data class Failed(val reason: String) : GoogleToken
}

/**
 * Gets a Google ID token with Credential Manager, for [KitFirebase.linkGoogle]. [serverClientId] is the project's web
 * OAuth client (the type 3 client in google-services.json; the google-services plugin makes it
 * R.string.default_web_client_id), never typed in code. [activity] must be an Activity, since the picker is a window.
 */
object GoogleSignIn {
    private const val TAG = "HybridKit"

    suspend fun idToken(activity: Context, serverClientId: String): GoogleToken {
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(GetSignInWithGoogleOption.Builder(serverClientId).build())
            .build()
        return fetch { CredentialManager.create(activity).getCredential(activity, request).credential }
    }

    /** The picker call with its answer sorted; [get] is the Credential Manager call (tests pass their own). */
    suspend fun fetch(get: suspend () -> Credential): GoogleToken {
        val out = try {
            val c = get()
            if (c is CustomCredential && c.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                GoogleToken.Token(GoogleIdTokenCredential.createFrom(c.data).idToken)
            } else {
                GoogleToken.Failed("NOT_GOOGLE_ID_TOKEN")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: GetCredentialCancellationException) {
            GoogleToken.Cancelled(reason(e))
        } catch (e: Exception) {
            GoogleToken.Failed(reason(e))
        }
        when (out) {
            is GoogleToken.Cancelled -> Log.w(TAG, "Google sign in cancelled: ${out.reason}")
            is GoogleToken.Failed -> Log.w(TAG, "Google sign in failed: ${out.reason}")
            is GoogleToken.Token -> {}
        }
        return out
    }

    private val statusCode = Regex("""^\[(\d+)]""")

    /** The error type, plus the Google status code at the start of the message ("[16] ..."), and nothing else. */
    fun reason(e: Throwable): String = when (e) {
        is GetCredentialException -> {
            val code = statusCode.find(e.errorMessage?.toString().orEmpty())?.groupValues?.get(1)
            e.type.substringAfterLast('.') + (code?.let { ":$it" } ?: "")
        }
        is com.google.firebase.auth.FirebaseAuthException -> e.errorCode
        else -> e.javaClass.simpleName
    }
}
