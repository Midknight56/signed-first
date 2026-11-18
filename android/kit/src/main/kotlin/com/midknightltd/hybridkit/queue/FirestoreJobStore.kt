package com.midknightltd.hybridkit.queue

import com.google.firebase.Timestamp
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentSnapshot
import java.util.Date
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await

/**
 * Turns a [CloudJob] into one app's Firestore document and back. Each app writes its own, so the field names and
 * types match the security rules in its `firestore.rules`.
 */
interface JobCodec {
    fun encode(job: CloudJob): Map<String, Any?>
    fun decode(doc: DocumentSnapshot): CloudJob?
}

/**
 * A plain codec with the kit's own field names, for apps whose rules use them. Times are Firestore Timestamps.
 * Fields: kind, status, tries, modelIndex, quotaHits, nextTryAt, lastError, payload, payloadRef, deviceId, target,
 * createdAt, updatedAt, leaseUntil, result, and approved (written only when true; rules must allow it as a bool).
 */
object DefaultJobCodec : JobCodec {
    override fun encode(job: CloudJob): Map<String, Any?> = mapOf(
        "kind" to job.kind,
        "status" to job.status.word,
        "tries" to job.tries,
        "modelIndex" to job.modelIndex,
        "quotaHits" to job.quotaHits,
        "nextTryAt" to ts(job.nextTryAt),
        "lastError" to job.lastError,
        "payload" to job.payload,
        "payloadRef" to job.payloadRef,
        "deviceId" to job.deviceId,
        "target" to job.target,
        "createdAt" to ts(job.createdAt),
        "updatedAt" to ts(job.updatedAt),
        "leaseUntil" to ts(job.leaseUntil),
        "result" to job.result,
    ) + (if (job.approved) mapOf("approved" to true) else emptyMap())

    override fun decode(doc: DocumentSnapshot): CloudJob? {
        val kind = doc.getString("kind") ?: return null
        return CloudJob(
            id = doc.id,
            kind = kind,
            status = JobStatus.fromWord(doc.getString("status")),
            tries = doc.getLong("tries")?.toInt() ?: 0,
            modelIndex = doc.getLong("modelIndex")?.toInt() ?: 0,
            quotaHits = doc.getLong("quotaHits")?.toInt() ?: 0,
            nextTryAt = ms(doc.getTimestamp("nextTryAt")),
            lastError = doc.getString("lastError"),
            payload = doc.getString("payload"),
            payloadRef = doc.getString("payloadRef"),
            deviceId = doc.getString("deviceId"),
            target = doc.getString("target"),
            createdAt = ms(doc.getTimestamp("createdAt")),
            updatedAt = ms(doc.getTimestamp("updatedAt")),
            leaseUntil = ms(doc.getTimestamp("leaseUntil")),
            result = doc.getString("result"),
            approved = doc.getBoolean("approved") == true,
        )
    }

    fun ts(ms: Long): Timestamp = Timestamp(Date(ms))
    fun ms(t: Timestamp?): Long = t?.toDate()?.time ?: 0L
}

/**
 * Jobs in a Firestore collection (for example `users/{uid}/cloudJobs`). With the persistent cache on, a job written
 * with no signal waits in the cache and syncs later. [claim] runs in a transaction, so two devices never run one job;
 * a transaction needs the server, so a phone with no signal never claims (and never calls the cloud either).
 */
class FirestoreJobStore(
    private val collection: CollectionReference,
    private val codec: JobCodec = DefaultJobCodec,
) : JobStore {
    override suspend fun all(): List<CloudJob> =
        collection.get().await().documents.mapNotNull { codec.decode(it) }

    override suspend fun put(job: CloudJob) {
        collection.document(job.id).set(codec.encode(job))
    }

    override suspend fun remove(id: String) {
        collection.document(id).delete()
    }

    override suspend fun claim(id: String, deviceId: String, nowMs: Long, leaseMs: Long): CloudJob? {
        val ref = collection.document(id)
        return runCatching {
            collection.firestore.runTransaction { tx ->
                val snap = tx.get(ref)
                val job = codec.decode(snap) ?: return@runTransaction null
                val busy = job.status == JobStatus.RUNNING && job.leaseUntil > nowMs
                if (busy || job.status == JobStatus.DONE) return@runTransaction null
                val taken = job.copy(status = JobStatus.RUNNING, leaseUntil = nowMs + leaseMs, updatedAt = nowMs)
                tx.set(ref, codec.encode(taken))
                taken
            }.await()
        }.getOrNull()
    }

    override fun observe(): Flow<List<CloudJob>> = callbackFlow {
        val reg = collection.addSnapshotListener { snap, _ ->
            if (snap != null) trySend(snap.documents.mapNotNull { codec.decode(it) })
        }
        awaitClose { reg.remove() }
    }
}
