#if DEBUG
// Test code only: a release build compiles this module empty.
import Foundation
import HybridKit

/// An account in memory that keeps the same rules as firestore.rules: an update keeps `id` and `created_at` and steps
/// `revision` by exactly one (so the same record written twice is refused), and after the deletion marker every record
/// write is refused. A test can take the signal away, refuse the sign in, or refuse one path.
public final class FakeAccountRemote: AccountRemote, @unchecked Sendable {
  private let lock = NSLock()
  private var docs: [String: JSONValue] = [:]
  private var online = true
  private var signIn: AccountSignIn
  private var refusedPaths: Set<String> = []
  private var markerRefusals = 0
  public private(set) var writes: [String] = []
  public private(set) var deletes: [String] = []
  public private(set) var refreshCount = 0
  public private(set) var userDeleted = false
  /// Every write and delete in the order it reached the account, the marker among them.
  public private(set) var log: [String] = []

  /// With a table, app rows under `users/{uid}/workspaces/` follow the same path and body rules as the Firestore rules.
  public var table: SyncTable? {
    get { lock.withLock { tableValue } }
    set { lock.withLock { tableValue = newValue } }
  }
  private var tableValue: SyncTable?

  public init(uid: String = "u1") { signIn = .signedIn(uid: uid) }

  /// Every document the account holds, by full path.
  public var stored: [String: JSONValue] { lock.withLock { docs } }

  public func set(online: Bool) { lock.withLock { self.online = online } }
  public func set(signIn: AccountSignIn) { lock.withLock { self.signIn = signIn } }
  /// The rules refuse writes to this full path, whatever the record.
  public func refuse(_ path: String) { lock.withLock { _ = refusedPaths.insert(path) } }
  /// The next `count` marker writes are refused (a stale session).
  public func refuseMarker(_ count: Int) { lock.withLock { markerRefusals = count } }
  /// Puts a document in the account as another device would.
  public func put(_ path: String, _ data: JSONValue) { lock.withLock { docs[path] = data } }

  /// True when the account of this path (`users/{uid}/...`) holds the deletion marker.
  private func marked(_ path: String) -> Bool {
    let parts = path.split(separator: "/")
    guard parts.count >= 2, parts[0] == "users" else { return false }
    return docs["users/\(parts[1])/deletion/marker"] != nil
  }

  public func signInQuietly() async -> AccountSignIn { lock.withLock { online ? signIn : .needsSignal } }

  public func write(_ path: String, _ data: JSONValue) async -> RemoteWrite {
    lock.withLock {
      guard online else { return .offline }
      if refusedPaths.contains(path) || marked(path) { return .refused }
      let parts = path.split(separator: "/")
      if let tableValue, parts.count > 2, parts[2] == "workspaces",
         tableValue.refusal(parts.dropFirst(2).joined(separator: "/"), data) != nil { return .refused }
      if let cur = docs[path], cur["revision"] != nil {
        let stepped = data["id"] == cur["id"] && data["created_at"] == cur["created_at"]
          && data["revision"]?.numberValue == (cur["revision"]?.numberValue ?? 0) + 1
        if !stepped { return .refused }
      }
      docs[path] = data
      writes.append(path)
      log.append("set \(path)")
      return .ok
    }
  }

  public func delete(_ path: String) async -> RemoteWrite {
    lock.withLock {
      guard online else { return .offline }
      if refusedPaths.contains(path) { return .refused }
      docs[path] = nil
      deletes.append(path)
      log.append("delete \(path)")
      return .ok
    }
  }

  public func read(_ path: String) async throws -> JSONValue? {
    try lock.withLock {
      guard online else { throw URLError(.notConnectedToInternet) }
      return docs[path]
    }
  }

  public func documents(_ collection: String) async throws -> [RemoteDocument] {
    try lock.withLock {
      guard online else { throw URLError(.notConnectedToInternet) }
      let depth = collection.split(separator: "/").count + 1
      return docs.filter { $0.key.hasPrefix(collection + "/") && $0.key.split(separator: "/").count == depth }
        .map { RemoteDocument(id: String($0.key.split(separator: "/").last!), data: $0.value) }
        .sorted { $0.id < $1.id }
    }
  }

  public func markDeletion(_ path: String) async -> RemoteWrite {
    lock.withLock {
      guard online else { return .offline }
      if markerRefusals > 0 { markerRefusals -= 1; return .refused }
      if docs[path] == nil { docs[path] = .object(["schema_version": .number(1)]) }
      log.append("marker \(path)")
      return .ok
    }
  }

  public func refreshSession() async { lock.withLock { refreshCount += 1 } }

  public func deleteUser() async -> Bool {
    lock.withLock {
      guard online else { return false }
      userDeleted = true
      log.append("delete user")
      return true
    }
  }
}
#endif
