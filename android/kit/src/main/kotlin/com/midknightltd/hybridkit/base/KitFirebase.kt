package com.midknightltd.hybridkit.base

import android.content.Context
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.appCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import com.google.firebase.appcheck.playintegrity.PlayIntegrityAppCheckProviderFactory
import com.google.firebase.auth.AuthCredential
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.firestore
import com.google.firebase.firestore.firestoreSettings
import com.google.firebase.firestore.persistentCacheSettings
import com.google.firebase.firestore.MemoryCacheSettings
import com.midknightltd.hybridkit.core.LocalCache
import com.google.firebase.initialize
import com.google.firebase.remoteconfig.FirebaseRemoteConfig
import com.google.firebase.remoteconfig.remoteConfig
import com.google.firebase.remoteconfig.remoteConfigSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await

/** The answer to Link Google. [InUse] carries the other sign in's credential for [KitFirebase.peek] and [KitFirebase.signInWith]. */
sealed interface LinkResult {
    data class Linked(val email: String?) : LinkResult
    data class InUse(val credential: AuthCredential) : LinkResult
    data object Cancelled : LinkResult
    data class Failed(val reason: String) : LinkResult
}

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
) : LocalCache {
    private val signIn = MutableStateFlow<SignInState>(SignInState.Unknown)
    val signInState: StateFlow<SignInState> get() = signIn.asStateFlow()

    lateinit var firestore: FirebaseFirestore
        private set
    lateinit var remoteConfig: FirebaseRemoteConfig
        private set
    val auth: FirebaseAuth get() = Firebase.auth

    /** A second caller on a first run waits for the first sign in instead of making a second user. */
    private val oneSignIn = OneSignIn({ auth.currentUser?.uid }) {
        auth.signInAnonymously().await().user?.uid ?: error("no user")
    }

    fun start() {
        if (FirebaseApp.getApps(context).isEmpty()) Firebase.initialize(context)
        Firebase.appCheck.installAppCheckProviderFactory(
            if (debugBuild) DebugAppCheckProviderFactory.getInstance() else PlayIntegrityAppCheckProviderFactory.getInstance(),
        )
        firestore = newFirestore()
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
            SignInState.SignedIn(oneSignIn.uid(), linkedEmail())
        }.getOrElse { SignInState.Failed(it.message ?: "sign in failed") }
        signIn.value = state
        return state
    }

    /**
     * "Link Google", as web: the app gets a Google ID token (see [GoogleSignIn]) and passes it here. When that Google
     * account already has its own sign in, the answer is [LinkResult.InUse] with its credential, so the app can show
     * both lists ([peek]) and let the person pick ([signInWith] or keep this one).
     */
    suspend fun linkGoogle(idToken: String): LinkResult {
        val user = auth.currentUser ?: return LinkResult.Failed("not signed in")
        val credential = GoogleAuthProvider.getCredential(idToken, null)
        return try {
            val linked = user.linkWithCredential(credential).await().user ?: error("link failed")
            signIn.value = SignInState.SignedIn(linked.uid, linkedEmail())
            LinkResult.Linked(linkedEmail())
        } catch (e: com.google.firebase.auth.FirebaseAuthUserCollisionException) {
            LinkResult.InUse(e.updatedCredential ?: credential)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // The reason is the auth error code (ERROR_...) or the error type: never the message, a token or an email.
            LinkResult.Failed(GoogleSignIn.reason(e)).also { android.util.Log.w("HybridKit", "Link Google refused: ${it.reason}") }
        }
    }

    /**
     * Looks at another sign in without leaving this one (web: a second app instance, deleted after). [block] gets that
     * account's Firestore and user id. Null when the sign in or the read fails.
     */
    suspend fun <T> peek(credential: AuthCredential, block: suspend (FirebaseFirestore, String) -> T): T? {
        val side = FirebaseApp.initializeApp(context, FirebaseApp.getInstance().options, "inspect-${System.currentTimeMillis()}")
        return try {
            val user = FirebaseAuth.getInstance(side).signInWithCredential(credential).await().user ?: return null
            // The look at the other account keeps nothing on disk: memory cache only, gone with the side app.
            val db = FirebaseFirestore.getInstance(side).apply {
                firestoreSettings = firestoreSettings { setLocalCacheSettings(MemoryCacheSettings.newBuilder().build()) }
            }
            block(db, user.uid)
        } catch (e: Exception) {
            null
        } finally {
            runCatching { side.delete() }
        }
    }

    /** "Use my account": signs in as the other Google sign in. This device's list is the app's to keep or archive. */
    suspend fun signInWith(credential: AuthCredential): SignInState {
        val state = runCatching {
            val user = auth.signInWithCredential(credential).await().user ?: error("no user")
            SignInState.SignedIn(user.uid, linkedEmail())
        }.getOrElse { SignInState.Failed(it.javaClass.simpleName) }
        signIn.value = state
        return state
    }

    private fun newFirestore(): FirebaseFirestore = Firebase.firestore.apply {
        firestoreSettings = firestoreSettings { setLocalCacheSettings(persistentCacheSettings { }) }
    }

    /**
     * "Delete my data": stops Firestore, deletes its offline cache on this device (records the user synced and then
     * turned sync off for stay there otherwise), and starts a fresh one. FirebaseFirestore: "terminate" then
     * "clearPersistence" (both on the 27.2.0 class); a fresh instance is taken after terminate.
     */
    override suspend fun clearLocalCache() {
        firestore.terminate().await()
        firestore.clearPersistence().await()
        firestore = newFirestore()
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
