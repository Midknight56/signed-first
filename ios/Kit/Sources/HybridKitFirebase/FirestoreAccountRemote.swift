import FirebaseAuth
import FirebaseFirestore
import Foundation
import HybridKit

/// The account side of `AccountSync` in Firestore. Paths are full (`users/{uid}/...`). Reads come from the server,
/// never the offline cache, so the read back after a refusal sees what the account really holds. A write waits for the
/// server for at most `timeout`; past it, or with no signal, the answer is `.offline` and the change waits.
public final class FirestoreAccountRemote: AccountRemote, @unchecked Sendable {
  private let db: Firestore?
  private let timeout: Duration
  /// Read on each use: after "Delete my data" stops Firestore, the default instance is a fresh one.
  private var store: Firestore { db ?? .firestore() }

  /// With no `db`, the remote follows the default instance across a delete; a given `db` is used as it is.
  public init(db: Firestore? = nil, timeout: Duration = .seconds(30)) {
    self.db = db
    self.timeout = timeout
  }

  public func signInQuietly() async -> AccountSignIn {
    switch await FirebaseBase.signInQuietly() {
    case .signedIn: if let uid = FirebaseBase.uid { return .signedIn(uid: uid) } else { return .failed }
    case .needsSignal: return .needsSignal
    case .failed: return .failed
    }
  }

  public func write(_ path: String, _ data: JSONValue) async -> RemoteWrite {
    guard data.firestoreFields != nil else { return .refused }
    // The fields are made inside the step: [String: Any] cannot cross into the task.
    return await answer { try await self.store.document(path).setData(data.firestoreFields ?? [:]) }
  }

  public func delete(_ path: String) async -> RemoteWrite {
    await answer { try await self.store.document(path).delete() }
  }

  public func read(_ path: String) async throws -> JSONValue? {
    let snap = try await store.document(path).getDocument(source: .server)
    guard snap.exists, let data = snap.data() else { return nil }
    return JSONValue.fromFirestore(data)
  }

  public func documents(_ collection: String) async throws -> [RemoteDocument] {
    try await store.collection(collection).getDocuments(source: .server).documents
      .map { RemoteDocument(id: $0.documentID, data: JSONValue.fromFirestore($0.data())) }
  }

  public func markDeletion(_ path: String) async -> RemoteWrite {
    await answer {
      let ref = self.store.document(path)
      let snap = try await ref.getDocument(source: .server)
      if !snap.exists {
        try await ref.setData(["schema_version": 1, "started_at": FieldValue.serverTimestamp()])
      }
    }
  }

  public func refreshSession() async {
    _ = try? await Auth.auth().currentUser?.getIDTokenResult(forcingRefresh: true)
  }

  public func deleteUser() async -> Bool {
    guard let user = Auth.auth().currentUser else { return true }
    do {
      try await user.delete()
      return true
    } catch {
      return false
    }
  }

  /// Runs one server step with the time limit: a rules refusal is `.refused`, any other failure or the limit `.offline`.
  private func answer(_ step: @escaping @Sendable () async throws -> Void) async -> RemoteWrite {
    let limit = timeout
    do {
      return try await withThrowingTaskGroup(of: RemoteWrite.self) { group in
        group.addTask {
          try await step()
          return .ok
        }
        group.addTask {
          try await Task.sleep(for: limit)
          return .offline
        }
        let first = try await group.next() ?? .offline
        group.cancelAll()
        return first
      }
    } catch {
      let ns = error as NSError
      let denied = ns.domain == FirestoreErrorDomain && ns.code == FirestoreErrorCode.permissionDenied.rawValue
      return denied ? .refused : .offline
    }
  }
}

extension JSONValue {
  /// The record as Firestore fields. Nil when it is not an object (a document is always one).
  var firestoreFields: [String: Any]? {
    guard case let .object(o) = self else { return nil }
    return o.mapValues(\.firestoreValue)
  }

  var firestoreValue: Any {
    switch self {
    case .null: return NSNull()
    case let .bool(b): return b
    case let .number(n): return n.rounded() == n && abs(n) < 9e15 ? Int64(n) as Any : n as Any
    case let .string(s): return s
    case let .array(a): return a.map(\.firestoreValue)
    case let .object(o): return o.mapValues(\.firestoreValue)
    }
  }

  /// Firestore fields back as JSON. A server time becomes its ISO 8601 text; any other type the kit does not write
  /// becomes null rather than failing the whole read.
  static func fromFirestore(_ value: Any) -> JSONValue {
    switch value {
    case let t as Timestamp: return .string(ISO8601DateFormatter().string(from: t.dateValue()))
    case let d as [String: Any]: return .object(d.mapValues { fromFirestore($0) })
    case let a as [Any]: return .array(a.map { fromFirestore($0) })
    default: return (try? JSONValue(any: value)) ?? .null
    }
  }
}
