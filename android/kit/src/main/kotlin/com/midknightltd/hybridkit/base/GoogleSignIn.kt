package com.midknightltd.hybridkit.base

import android.content.Context
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential

/**
 * Gets a Google ID token with Credential Manager, for [KitFirebase.linkGoogle]. [serverClientId] is the project's web
 * OAuth client (the type 3 client in google-services.json; the google-services plugin makes it
 * R.string.default_web_client_id), never typed in code. [activity] must be an Activity, since the picker is a window.
 * Null when the person cancels. Any other failure throws, so the app can show it.
 */
object GoogleSignIn {
    suspend fun idToken(activity: Context, serverClientId: String): String? {
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(GetSignInWithGoogleOption.Builder(serverClientId).build())
            .build()
        val result = try {
            CredentialManager.create(activity).getCredential(activity, request)
        } catch (e: GetCredentialCancellationException) {
            return null
        }
        val c = result.credential
        require(c is CustomCredential && c.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) { "not a Google ID token" }
        return GoogleIdTokenCredential.createFrom(c.data).idToken
    }
}
