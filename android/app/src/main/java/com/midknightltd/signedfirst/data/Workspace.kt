package com.midknightltd.signedfirst.data

import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Everything the app keeps locally, as one value. Every write makes a new one. */
@Serializable
data class Workspace(
    val business: BusinessRecord? = null,
    val book: Map<String, PriceBookRecord> = emptyMap(),
    val jobs: Map<String, JobRecord> = emptyMap(),
    val orders: Map<String, OrderRecord> = emptyMap(),
    val clause: ClauseRecord? = null,
    val preferences: Preferences? = null,
    val journal: Map<String, JournalEntry> = emptyMap(),
    /** Keys (business, job/{id}, order/{jobId}/{orderId}, price-item/{id}, clause) written locally and not yet acknowledged by the cloud. */
    val unsynced: Set<String> = emptySet(),
    val tourDone: Boolean = false,
) {
    fun job(id: String): JobRecord? = jobs[id]
    fun openJobs(): List<JobRecord> = jobs.values.filter { it.status == "open" }.sortedByDescending { it.updatedAt }
    /** A signed copy the cloud will not take (a second replacement, V59): kept here, never counted or sent. */
    fun inConflict(orderId: String): Boolean = journal.values.any { it.target.endsWith("/$orderId") && it.state == "conflict" }

    fun ordersOf(jobId: String): List<OrderRecord> = orders.values.filter { it.jobId == jobId }.sortedByDescending { it.number }
    fun order(id: String): OrderRecord? = orders[id]
    fun bookItems(): List<PriceBookRecord> = book.values.sortedWith(compareBy({ it.order }, { it.id }))
    fun unconfirmedItemIds(): Set<String> = book.values.filter { !it.confirmed }.map { it.id }.toSet()
}

val StoreJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    encodeDefaults = true
}

interface DeviceStore {
    fun loadWorkspace(): Workspace
    fun saveWorkspace(w: Workspace)
    fun clear()
}

class FileStore(private val dir: File) : DeviceStore {
    private val workspaceFile get() = File(dir, "local/workspace.json")

    /** No file yet: a new install, so an empty workspace. A file that cannot be read or decoded throws (spec 3.4 Error). */
    override fun loadWorkspace(): Workspace {
        val f = workspaceFile
        if (!f.exists()) return Workspace()
        return try {
            StoreJson.decodeFromString(Workspace.serializer(), f.readText(Charsets.UTF_8))
        } catch (e: Exception) {
            // Keep a copy of the damaged file beside it first (lead, 18 Nov), so nothing in it is ever lost.
            runCatching { File(dir, "local/workspace.damaged.json").let { if (!it.exists()) f.copyTo(it) } }
            throw e
        }
    }

    override fun saveWorkspace(w: Workspace) =
        write(workspaceFile, StoreJson.encodeToString(Workspace.serializer(), w))

    /** Delete my data: the whole folder, the workspace, a damaged copy, the ledger and the queued cloud jobs. */
    override fun clear() {
        File(dir, "local").deleteRecursively()
    }

    private fun write(f: File, text: String) {
        f.parentFile?.mkdirs()
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(text, Charsets.UTF_8)
        if (!tmp.renameTo(f)) {
            f.delete()
            check(tmp.renameTo(f)) { "could not save ${f.name}" }
        }
    }
}

/** For tests and captures: keeps everything in memory. */
class MemoryStore(var workspace: Workspace = Workspace(), var failWrites: Boolean = false, var failReads: Int = 0) : DeviceStore {
    override fun loadWorkspace(): Workspace {
        if (failReads > 0) { failReads--; error("read failed") }
        return workspace
    }
    override fun saveWorkspace(w: Workspace) {
        check(!failWrites) { "write failed" }
        workspace = w
    }
    override fun clear() {
        workspace = Workspace()
    }
}
