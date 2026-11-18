import FirebaseAuth
import FirebaseFirestore
import Foundation
import HybridKit
import HybridKitFirebase

/// How a signed order's first write ended (spec 6.8 steps 7 to 9). `refused` is Firestore's permission denied: the
/// rules said no, so the record is a conflict and is never sent again. `failed` is anything a retry can mend.
nonisolated enum SignedWrite: Equatable, Sendable { case ok, refused, failed }

/// The account under `users/{uid}`: the quiet sign in and the writes that copy device records into it (Android
/// `data/Account.kt`). Paths are full. Lists read the server, never the cache.
/// Nonisolated, so a test account outside the app target can stand in for it.
nonisolated protocol SFAccount: Sendable {
  /// The user id after a quiet anonymous sign in, or nil (no signal, sign in refused).
  func signIn() async -> String?
  func write(_ path: String, _ data: JSONValue) async -> Bool
  /// An order the way the rules allow (web sync.ts syncEntry). `firstSigned`: the server stamps signedAtServer.
  /// `onlyKeys`: an update of an order already up there with only these fields (a void, or a reader's result).
  func writeOrder(_ path: String, _ data: JSONValue, firstSigned: Bool, onlyKeys: Set<String>?) async -> SignedWrite
  func delete(_ path: String) async -> Bool
  /// The Delete my data marker; the server stamps startedAt (the rules want request.time).
  func markErase(_ path: String) async -> Bool
  func listIds(_ collection: String) async -> [String]?
  func deleteUser() async -> Bool
}

/// Top level keys that go up as Firestore Timestamps; the rules refuse them as text (Android `CloudShape.TIME_KEYS`).
nonisolated let cloudTimeKeys: Set<String> = ["createdAt", "updatedAt", "signedAtServer", "readAt", "at", "nextTryAt", "claimUntil", "doneAt", "startedAt"]

nonisolated final class FirestoreSFAccount: SFAccount, @unchecked Sendable {
  private var db: Firestore { Firestore.firestore() }

  func signIn() async -> String? {
    guard await FirebaseBase.signInQuietly() == .signedIn else { return nil }
    return FirebaseBase.uid
  }

  func write(_ path: String, _ data: JSONValue) async -> Bool {
    do {
      try await db.document(path).setData(Self.fields(data))
      return true
    } catch {
      return false
    }
  }

  func writeOrder(_ path: String, _ data: JSONValue, firstSigned: Bool, onlyKeys: Set<String>?) async -> SignedWrite {
    do {
      let doc = db.document(path)
      if let onlyKeys {
        guard case let .object(o) = data else { return .failed }
        try await doc.updateData(Self.fields(.object(o.filter { onlyKeys.contains($0.key) })))
      } else {
        var map = Self.fields(data)
        if firstSigned { map["signedAtServer"] = FieldValue.serverTimestamp() }
        try await doc.setData(map)
      }
      return .ok
    } catch {
      let ns = error as NSError
      let denied = ns.domain == FirestoreErrorDomain && ns.code == FirestoreErrorCode.permissionDenied.rawValue
      return denied ? .refused : .failed
    }
  }

  func delete(_ path: String) async -> Bool {
    do {
      try await db.document(path).delete()
      return true
    } catch {
      return false
    }
  }

  func markErase(_ path: String) async -> Bool {
    do {
      try await db.document(path).setData(["schemaVersion": 1, "startedAt": FieldValue.serverTimestamp()])
      return true
    } catch {
      return false
    }
  }

  func listIds(_ collection: String) async -> [String]? {
    try? await db.collection(collection).getDocuments(source: .server).documents.map(\.documentID)
  }

  func deleteUser() async -> Bool {
    do {
      try await Auth.auth().currentUser?.delete()
      return true
    } catch {
      return false
    }
  }

  /// The record as Firestore fields: top level time keys as Timestamps, the rest plain.
  static func fields(_ data: JSONValue) -> [String: Any] {
    guard case let .object(o) = data else { return [:] }
    var out: [String: Any] = [:]
    for (k, v) in o {
      if cloudTimeKeys.contains(k), case let .string(s) = v, let date = Self.date(s) {
        out[k] = Timestamp(date: date)
      } else {
        out[k] = plain(v)
      }
    }
    return out
  }

  static func date(_ s: String) -> Date? {
    let f = ISO8601DateFormatter()
    f.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
    if let d = f.date(from: s) { return d }
    f.formatOptions = [.withInternetDateTime]
    return f.date(from: s)
  }

  static func plain(_ v: JSONValue) -> Any {
    switch v {
    case .null: return NSNull()
    case let .bool(b): return b
    case let .number(n): return n.rounded() == n && abs(n) < 9e15 ? Int64(n) as Any : n as Any
    case let .string(s): return s
    case let .array(a): return a.map { plain($0) }
    case let .object(o): return o.mapValues { plain($0) }
    }
  }
}
