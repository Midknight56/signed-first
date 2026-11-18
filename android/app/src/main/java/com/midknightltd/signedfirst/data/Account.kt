package com.midknightltd.signedfirst.data

import com.midknightltd.hybridkit.base.KitFirebase
import com.midknightltd.hybridkit.base.LinkResult
import com.midknightltd.hybridkit.base.SignInState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

/** The user's account: sign in, and the writes that copy device records into it. */
interface Account {
    val state: StateFlow<SignInState>
    suspend fun ensure(online: Boolean): SignInState
    /** Writes one record. True once the account has it. */
    suspend fun write(path: String, data: JsonObject): Boolean
    suspend fun delete(path: String): Boolean
    /** The ids in one collection, or null when the account could not be read. */
    suspend fun listIds(collection: String): List<String>?
    /** Deletes the sign in account itself. False when Firebase wants a fresh sign in first. */
    suspend fun deleteUser(): Boolean
    suspend fun signOut()
    /** Links this device's sign in to a Google account, from a Google ID token (web auth.linkGoogle). */
    suspend fun linkGoogle(idToken: String): LinkOutcome
}

/** The answer to Link Google, in web's words: linked, cancelled, in_use (that Google account has its own jobs), other. */
enum class LinkOutcome { LINKED, CANCELLED, IN_USE, OTHER }

/** No account at all (tests, captures, and a first run before sign in works). */
class LocalOnlyAccount(initial: SignInState = SignInState.NeedsSignal, var acceptWrites: Boolean = false) : Account {
    private val s = MutableStateFlow(initial)
    override val state: StateFlow<SignInState> get() = s
    val written = mutableMapOf<String, JsonObject>()

    override suspend fun ensure(online: Boolean): SignInState = s.value

    override suspend fun write(path: String, data: JsonObject): Boolean {
        if (!acceptWrites) return false
        written[path] = data
        return true
    }

    override suspend fun delete(path: String): Boolean {
        written.remove(path)
        return acceptWrites
    }

    override suspend fun listIds(collection: String): List<String>? =
        if (!acceptWrites) null
        else written.keys
            .filter { it.startsWith("$collection/") && it.removePrefix("$collection/").none { c -> c == '/' } }
            .map { it.substringAfterLast('/') }

    var userDeleted = false
    override suspend fun deleteUser(): Boolean {
        userDeleted = true
        s.value = SignInState.Unknown
        return true
    }

    override suspend fun signOut() {
        s.value = SignInState.Unknown
    }

    /** What the next Link Google answers, and the token it was given. */
    var linkAnswer: LinkOutcome = LinkOutcome.OTHER
    var linkedWith: String? = null
    var linkEmail: String = "dana@example.com"
    override suspend fun linkGoogle(idToken: String): LinkOutcome {
        linkedWith = idToken
        if (linkAnswer == LinkOutcome.LINKED) {
            val uid = (s.value as? SignInState.SignedIn)?.uid ?: "uid-test"
            s.value = SignInState.SignedIn(uid, linkEmail)
        }
        return linkAnswer
    }
}

/** Firestore under users/{uid}. */
class FirestoreAccount(private val kit: KitFirebase) : Account {
    override val state: StateFlow<SignInState> get() = kit.signInState
    override suspend fun ensure(online: Boolean): SignInState = kit.ensureSignedIn(online)

    override suspend fun linkGoogle(idToken: String): LinkOutcome = when (kit.linkGoogle(idToken)) {
        is LinkResult.Linked -> LinkOutcome.LINKED
        is LinkResult.InUse -> LinkOutcome.IN_USE
        LinkResult.Cancelled -> LinkOutcome.CANCELLED
        is LinkResult.Failed -> LinkOutcome.OTHER
    }

    override suspend fun write(path: String, data: JsonObject): Boolean = runCatching {
        kit.firestore.document(path).set(cloudMap(data)).await()
        true
    }.getOrDefault(false)

    override suspend fun delete(path: String): Boolean = runCatching {
        kit.firestore.document(path).delete().await()
        true
    }.getOrDefault(false)

    override suspend fun listIds(collection: String): List<String>? = runCatching {
        kit.firestore.collection(collection).get().await().documents.map { it.id }
    }.getOrNull()

    override suspend fun deleteUser(): Boolean = runCatching {
        kit.auth.currentUser?.delete()?.await()
        true
    }.getOrDefault(false)

    override suspend fun signOut() = kit.signOut()

    /** Top level time keys become Firestore timestamps; the rules refuse them as text. */
    private fun cloudMap(o: JsonObject): Map<String, Any?> = o.mapValues { (k, v) ->
        if (k in CloudShape.TIME_KEYS && v is JsonPrimitive && v.isString) {
            runCatching {
                com.google.firebase.Timestamp(java.util.Date.from(java.time.Instant.parse(v.content)))
            }.getOrElse { plain(v) }
        } else {
            plain(v)
        }
    }

    private fun toMap(o: JsonObject): Map<String, Any?> = o.mapValues { plain(it.value) }

    private fun plain(e: JsonElement): Any? = when (e) {
        is JsonNull -> null
        is JsonObject -> toMap(e)
        is JsonArray -> e.map { plain(it) }
        is JsonPrimitive -> when {
            e.isString -> e.content
            e.booleanOrNull != null -> e.booleanOrNull
            e.longOrNull != null -> e.longOrNull
            e.doubleOrNull != null -> e.doubleOrNull
            else -> e.content
        }
    }
}
