import FirebaseFirestore
import Foundation
import HybridKit

/// Cloud jobs in Firestore, for example at `users/{uid}/cloudJobs`. The offline cache keeps writes until signal.
public final class FirestoreJobStore: JobStore, @unchecked Sendable {
  private let path: String
  private let db: Firestore?
  /// Read on each use: after "Delete my data" stops Firestore, the default instance is a fresh one.
  private var collection: CollectionReference { (db ?? .firestore()).collection(path) }

  /// With no `db`, the store follows the default instance across a delete; a given `db` is used as it is.
  public init(path: String, db: Firestore? = nil) {
    self.path = path
    self.db = db
  }

  public func all() async throws -> [CloudJob] {
    try await collection.getDocuments().documents
      .compactMap { try? $0.data(as: CloudJob.self) }
      .sorted { $0.createdAt < $1.createdAt }
  }

  public func save(_ job: CloudJob) async throws {
    try collection.document(job.id).setData(from: job)
  }

  /// One transaction: the job is taken only if it is free or its lease has passed. Needs signal.
  public func claim(id: String, by device: String, now: Date, until: Date) async throws -> Bool {
    let ref = collection.document(id)
    let result = try await collection.firestore.runTransaction { transaction, errorPointer -> Any? in
      do {
        var job = try transaction.getDocument(ref).data(as: CloudJob.self)
        let free = job.status == .waiting || job.status == .waitingQuota
          || (job.status == .running && (job.claimUntil ?? .distantPast) <= now)
        guard free else { return false }
        job.status = .running
        job.claimedBy = device
        job.claimUntil = until
        job.updatedAt = now
        try transaction.setData(from: job, forDocument: ref)
        return true
      } catch {
        errorPointer?.pointee = error as NSError
        return nil
      }
    }
    return (result as? Bool) ?? false
  }

  /// The iPhone's copy is Firestore's offline cache, which `FirebaseLocalCache` clears. The cloud copy is the app's.
  public func clearLocal() async throws {}
}

/// Ledger rows in Firestore, for example at `users/{uid}/aiRuns`. No text, counts only.
public final class FirestoreLedgerStore: LedgerStore, @unchecked Sendable {
  private let path: String
  private let db: Firestore?
  /// Read on each use: after "Delete my data" stops Firestore, the default instance is a fresh one.
  private var collection: CollectionReference { (db ?? .firestore()).collection(path) }

  /// With no `db`, the store follows the default instance across a delete; a given `db` is used as it is.
  public init(path: String, db: Firestore? = nil) {
    self.path = path
    self.db = db
  }

  public func append(_ entry: LedgerEntry) async {
    _ = try? collection.addDocument(from: entry)
  }

  public func entries() async -> [LedgerEntry] {
    let snapshot = try? await collection.getDocuments()
    return (snapshot?.documents ?? []).compactMap { try? $0.data(as: LedgerEntry.self) }.sorted { $0.at < $1.at }
  }

  /// The iPhone's copy is Firestore's offline cache, which `FirebaseLocalCache` clears. The cloud copy is the app's.
  public func clear() async throws {}
}
