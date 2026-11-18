package com.midknightltd.hybridkit.base

import android.content.Context
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.appCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import com.google.firebase.appcheck.playintegrity.PlayIntegrityAppCheckProviderFactory
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.firestore
import com.google.firebase.firestore.firestoreSettings
import com.google.firebase.firestore.persistentCacheSettings
import com.google.firebase.initialize
import com.google.firebase.remoteconfig.FirebaseRemoteConfig
import com.google.firebase.remoteconfig.remoteConfig
import com.google.firebase.remoteconfig.remoteConfigSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await

/** Where sign in stands. A first run with no signal waits in [NeedsSignal] and the app keeps working on the device. */
sealed interface SignInState {
    data object Unknown : SignInState
    data object NeedsSignal : SignInState
    data class SignedIn(val uid: String, val linkedEmail: String?) : SignInState
    data class Failed(val reason: String) : SignInState
}

/**
 * The Firebase base: App Check by build type (debug provider in debug builds, Play Integrity in release), sign in
 * without a name that can link to Google later, Firestore with its offline cache, and Remote Config with in app
 * defaults. Call [start] once from Application.onCreate.
 *
 * App Check is enforced for Firebase AI Logic in every project (a call with no token gets HTTP 401 "Firebase App
 * Check token is invalid."). The debug token is registered by hand and never kept in the repo.
 */
class KitFirebase(
    private val context: Context,
    private val debugBuild: Boolean,
    private val remoteDefaults: Map<String, Any>,
    /** Seconds between Remote Config fetches. Remote Config's own default is 12 hours. */
    private val fetchIntervalSeconds: Long = 3_600,
) {
    private val signIn = MutableStateFlow<SignInState>(SignInState.Unknown)
    val signInState: StateFlow<SignInState> get() = signIn.asStateFlow()

    lateinit var firestore: FirebaseFirestore
        private set
    lateinit var remoteConfig: FirebaseRemoteConfig
        private set
    val auth: FirebaseAuth get() = Firebase.auth

    fun start() {
        if (FirebaseApp.getApps(context).isEmpty()) Firebase.initialize(context)
        Firebase.appCheck.installAppCheckProviderFactory(
            if (debugBuild) DebugAppCheckProviderFactory.getInstance() else PlayIntegrityAppCheckProviderFactory.getInstance(),
        )
        firestore = Firebase.firestore.apply {
            firestoreSettings = firestoreSettings { setLocalCacheSettings(persistentCacheSettings { }) }
        }
        remoteConfig = Firebase.remoteConfig.apply {
            setConfigSettingsAsync(remoteConfigSettings { minimumFetchIntervalInSeconds = fetchIntervalSeconds })
            setDefaultsAsync(remoteDefaults)
        }
        auth.currentUser?.let { signIn.value = SignInState.SignedIn(it.uid, linkedEmail()) }
    }

    /** Signs in with no name if needed. With no signal it says so and the app tries again when signal returns. */
    suspend fun ensureSignedIn(online: Boolean): SignInState {
        auth.currentUser?.let { return SignInState.SignedIn(it.uid, linkedEmail()).also { s -> signIn.value = s } }
        if (!online) return SignInState.NeedsSignal.also { signIn.value = it }
        val state = runCatching {
            val user = auth.signInAnonymously().await().user ?: error("no user")
            SignInState.SignedIn(user.uid, null)
        }.getOrElse { SignInState.Failed(it.message ?: "sign in failed") }
        signIn.value = state
        return state
    }

    /** "Link Google": the app gets a Google ID token from Credential Manager and passes it here. */
    suspend fun linkGoogle(idToken: String): SignInState {
        val user = auth.currentUser ?: return SignInState.Failed("not signed in")
        val credential = GoogleAuthProvider.getCredential(idToken, null)
        val state = runCatching {
            val linked = user.linkWithCredential(credential).await().user ?: error("link failed")
            SignInState.SignedIn(linked.uid, linkedEmail())
        }.getOrElse { SignInState.Failed(it.message ?: "link failed") }
        signIn.value = state
        return state
    }

    suspend fun signOut() {
        auth.signOut()
        signIn.value = SignInState.Unknown
    }

    /**
     * Fetches and activates Remote Config. True when the fetch reached the server (the values are fresh for this
     * session, even when nothing changed); the app then calls ModelConfig.markFresh. With no signal the cached or
     * default values stay and the answer is false.
     */
    suspend fun refreshConfig(): Boolean = runCatching { remoteConfig.fetchAndActivate().await(); true }
        .onSuccess { android.util.Log.i(LOG_TAG, "settings fetch ok") }
        .onFailure { android.util.Log.w(LOG_TAG, "settings fetch failed: ${it.javaClass.simpleName}") }
        .getOrDefault(false)

    /** Reads a Remote Config value as text (for ModelConfig). */
    fun configValue(key: String): String? = remoteConfig.getString(key).takeIf { it.isNotEmpty() }

    private fun linkedEmail(): String? =
        auth.currentUser?.providerData?.firstOrNull { it.providerId == GoogleAuthProvider.PROVIDER_ID }?.email
}

/** The log tag of the kit's start lines; the start check (android/tools/start_check.py) looks for it. */
const val LOG_TAG = "HybridKit"
