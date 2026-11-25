import Foundation

// Account sync for the app's own records (claims, tickets, documents ...), the same logic web and Android use:
// a journal of changes saved on the phone, pushed in order to `users/{uid}/...` when the phone is online, signed in and
// sync is on. Each record is checked against its schema before it goes up, and every update steps `revision` by one
// (firestore.rules `stepped`). A rules refusal is read back from the server: when the account already holds this exact
// record (same id, revision and updated_at) the change is done, which covers an app killed after the write and before
// the journal was cleared (Highwater spec A T15). Otherwise the change is a conflict (the account holds another
// revision) or refused (the rules said no to this record). Delete my data writes the deletion marker first. A new
// device pulls the account's records.

/// One change waiting to go up. `path` is under `users/{uid}/`, for example `claims/<id>/items/<id>`.
public struct SyncChange: Sendable, Equatable, Codable {
  public enum State: String, Sendable, Codable {
    case pending
    /// The account holds another revision of this record. Later changes of this path and its children wait.
    case conflict
    /// The rules refused this record, or it does not fit its schema. Later changes of this path wait.
    case refused
  }

  public var id: String
  public var path: String
  /// The app's record kind, which names the schema the record is checked against.
  public var kind: String
  /// The record after the change; nil deletes it.
  public var after: JSONValue?
  public var state: State
  /// Why it waits: "conflict", "rules" or the first schema issue.
  public var reason: String?

  public init(id: String, path: String, kind: String, after: JSONValue?, state: State = .pending, reason: String? = nil) {
    self.id = id
    self.path = path
    self.kind = kind
    self.after = after
    self.state = state
    self.reason = reason
  }

  enum CodingKeys: String, CodingKey { case id, path, kind, after, state, reason }

  public init(from decoder: any Decoder) throws {
    let c = try decoder.container(keyedBy: CodingKeys.self)
    id = try c.decode(String.self, forKey: .id)
    path = try c.decode(String.self, forKey: .path)
    kind = try c.decode(String.self, forKey: .kind)
    after = try c.decodeIfPresent(String.self, forKey: .after).map { try JSONValue(json: $0) }
    state = try c.decode(State.self, forKey: .state)
    reason = try c.decodeIfPresent(String.self, forKey: .reason)
  }

  public func encode(to encoder: any Encoder) throws {
    var c = encoder.container(keyedBy: CodingKeys.self)
    try c.encode(id, forKey: .id)
    try c.encode(path, forKey: .path)
    try c.encode(kind, forKey: .kind)
    try c.encodeIfPresent(after?.serialized(), forKey: .after)
    try c.encode(state, forKey: .state)
    try c.encodeIfPresent(reason, forKey: .reason)
  }
}

/// Where the journal lives on the phone. Changes come back in the order they were added.
public protocol SyncJournal: Sendable {
  func all() async throws -> [SyncChange]
  func add(_ change: SyncChange) async throws
  func update(_ change: SyncChange) async throws
  func remove(id: String) async throws
  /// "Delete my data" and a sign out: the phone's journal goes.
  func clear() async throws
}

public actor MemorySyncJournal: SyncJournal {
  private var changes: [SyncChange]

  public init(_ changes: [SyncChange] = []) { self.changes = changes }

  public func all() -> [SyncChange] { changes }
  public func add(_ change: SyncChange) { changes.append(change) }
  public func update(_ change: SyncChange) {
    if let i = changes.firstIndex(where: { $0.id == change.id }) { changes[i] = change }
  }
  public func remove(id: String) { changes.removeAll { $0.id == id } }
  public func clear() { changes.removeAll() }
}

/// The journal as one JSON file, written whole on each change (the lists are small). A file that cannot be read is
/// never written over: `all()` throws, so sync stops and the app can say so.
public actor FileSyncJournal: SyncJournal {
  private let url: URL

  public init(url: URL) { self.url = url }

  public func all() throws -> [SyncChange] {
    guard FileManager.default.fileExists(atPath: url.path) else { return [] }
    return try JSONDecoder().decode([SyncChange].self, from: Data(contentsOf: url))
  }

  private func write(_ changes: [SyncChange]) throws {
    try FileManager.default.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
    try JSONEncoder().encode(changes).write(to: url, options: .atomic)
  }

  public func add(_ change: SyncChange) throws { try write(try all() + [change]) }
  public func update(_ change: SyncChange) throws { try write(try all().map { $0.id == change.id ? change : $0 }) }
  public func remove(id: String) throws { try write(try all().filter { $0.id != id }) }
  public func clear() throws {
    if FileManager.default.fileExists(atPath: url.path) { try FileManager.default.removeItem(at: url) }
  }
}

/// What a write or delete in the account came to.
public enum RemoteWrite: Sendable, Equatable {
  case ok
  /// Firestore's rules said no (permission denied).
  case refused
  /// No signal, or the server could not be reached. Nothing is known about the account.
  case offline
}

/// The quiet anonymous sign in, as `FirebaseBase.SignIn` answers it.
public enum AccountSignIn: Sendable, Equatable {
  case signedIn(uid: String)
  case needsSignal
  case failed
}

/// One document the account holds.
public struct RemoteDocument: Sendable, Equatable {
  public var id: String
  public var data: JSONValue

  public init(id: String, data: JSONValue) {
    self.id = id
    self.data = data
  }
}

/// The account side. Paths are full: `users/{uid}/...`. Reads come from the server, never the cache.
/// `FirestoreAccountRemote` (HybridKitFirebase) is the real one; `FakeAccountRemote` (HybridKitTesting) is for tests.
public protocol AccountRemote: Sendable {
  func signInQuietly() async -> AccountSignIn
  func write(_ path: String, _ data: JSONValue) async -> RemoteWrite
  func delete(_ path: String) async -> RemoteWrite
  /// Throws with no signal; nil when the document is not there.
  func read(_ path: String) async throws -> JSONValue?
  /// Every document of one collection. Throws with no signal.
  func documents(_ collection: String) async throws -> [RemoteDocument]
  /// Writes the deletion marker when it is not there yet (it never changes once written).
  func markDeletion(_ path: String) async -> RemoteWrite
  /// A fresh sign in token and a fresh connection, after a refusal that may come from a stale session.
  func refreshSession() async
  /// Deletes the anonymous user. False when it cannot (no signal, or the server wants a recent sign in).
  func deleteUser() async -> Bool
}

/// The steps of one record's life the app tells the journal about. `revision` and the times follow the rules: a new
/// record starts at revision 1, an update keeps `id` and `created_at` and steps `revision` by exactly one.
public enum SyncRecord {
  /// `record` with `revision`, `created_at` and `updated_at` set for saving over `previous` (nil for a new record).
  public static func stepped(_ record: JSONValue, previous: JSONValue?, at stamp: String) -> JSONValue {
    guard case var .object(o) = record else { return record }
    let before = previous?["revision"]?.numberValue ?? 0
    o["revision"] = .number(before + 1)
    o["created_at"] = previous?["created_at"] ?? o["created_at"] ?? .string(stamp)
    o["updated_at"] = .string(stamp)
    return .object(o)
  }

  /// True when the account's copy is this exact record: same id, revision and updated_at.
  public static func same(_ cloud: JSONValue?, _ record: JSONValue?) -> Bool {
    guard let cloud, let record else { return cloud == nil && record == nil }
    for key in ["id", "revision", "updated_at"] {
      guard let a = cloud[key], let b = record[key], a == b else { return false }
    }
    return true
  }
}

/// One collection the app keeps in the account, with the sub collections under each of its documents, for the pull
/// on a new device and for Delete my data. Highwater: `claims` with `items`, `rooms`, `cards`, `jobs`.
public struct SyncCollection: Sendable, Equatable {
  public var name: String
  public var children: [String]
  /// One level more: the collections under each record of a child collection (an app table's `parent`).
  public var nested: [String: [String]]

  public init(_ name: String, children: [String] = [], nested: [String: [String]] = [:]) {
    self.name = name
    self.children = children
    self.nested = nested
  }
}

public struct SyncReport: Sendable, Equatable {
  public var sent = 0
  /// Changes the account already held (a kill after the write): done without a write.
  public var same = 0
  public var conflicts = 0
  public var refused = 0
  /// Records that do not fit their schema: they never leave the phone.
  public var invalid = 0
  /// Stopped for no signal; what is left waits.
  public var offline = false
  /// Nothing ran: sync is off, no signal, or the sign in did not work.
  public var skipped: String?

  public init() {}
}

public actor AccountSync {
  private let remote: any AccountRemote
  private let journal: any SyncJournal
  private let schemas: [String: SchemaGuard]
  private let signal: any SignalSource
  private let syncOn: @Sendable () -> Bool
  private let newId: @Sendable () -> String
  /// The app's collections table. With it every path and cloud body is checked as web and Android check them; without
  /// it (apps that name their own collections) the paths are the app's to choose.
  private let table: SyncTable?
  private var running = false

  /// `schemas` maps each record kind to its guard; a kind with no guard is refused, so nothing unchecked goes up.
  public init(
    remote: any AccountRemote,
    journal: any SyncJournal,
    schemas: [String: SchemaGuard],
    signal: any SignalSource,
    syncOn: @escaping @Sendable () -> Bool,
    newId: @escaping @Sendable () -> String = { UUID().uuidString.lowercased() },
    table: SyncTable? = nil
  ) {
    self.table = table
    self.remote = remote
    self.journal = journal
    self.schemas = schemas
    self.signal = signal
    self.syncOn = syncOn
    self.newId = newId
  }

  /// Adds a change to the journal. Call it in the same step that saves the record on the phone. `after` nil deletes.
  public func record(path: String, kind: String, after: JSONValue?) async throws {
    try await journal.add(SyncChange(id: newId(), path: path, kind: kind, after: after))
  }

  /// Changes not yet in the account (the "waiting" count on the sync chip).
  public func waitingCount() async throws -> Int { try await journal.all().count }

  public func waiting() async throws -> [SyncChange] { try await journal.all() }

  /// The account's user id after a quiet sign in, or nil (sync off, no signal, sign in refused).
  public func signedInUid() async -> String? {
    guard syncOn(), signal.isOnline else { return nil }
    if case let .signedIn(uid) = await remote.signInQuietly() { return uid }
    return nil
  }

  /// Sends the waiting changes in order. A conflict holds later changes of that path and its children; a refusal holds
  /// only later changes of the same path, so one bad record cannot keep the rest of the list from the account.
  public func syncNow() async throws -> SyncReport {
    var report = SyncReport()
    guard !running else { report.skipped = "running"; return report }
    running = true
    defer { running = false }
    guard syncOn() else { report.skipped = "sync_off"; return report }
    guard signal.isOnline else { report.skipped = "offline"; return report }
    let uid: String
    switch await remote.signInQuietly() {
    case let .signedIn(id): uid = id
    case .needsSignal: report.skipped = "offline"; return report
    case .failed: report.skipped = "sign_in"; return report
    }

    var held = Set<String>()
    var heldSelf = Set<String>()
    for var change in try await journal.all() {
      if change.state == .refused || heldSelf.contains(change.path) {
        heldSelf.insert(change.path)
        continue
      }
      if change.state == .conflict || held.contains(where: { change.path == $0 || change.path.hasPrefix($0 + "/") }) {
        held.insert(change.path)
        continue
      }
      if let table, let reason = table.refusal(change.path, table.cloudBody(change.path, change.after)) {
        change.state = .refused
        change.reason = reason
        try await journal.update(change)
        heldSelf.insert(change.path)
        report.invalid += 1
        continue
      }
      let body = table?.cloudBody(change.path, change.after) ?? change.after
      if let after = body {
        guard let guardOf = schemas[change.kind] else {
          change.state = .refused
          change.reason = "no schema for \(change.kind)"
          try await journal.update(change)
          heldSelf.insert(change.path)
          report.invalid += 1
          continue
        }
        if let issue = guardOf.validate(after).first {
          change.state = .refused
          change.reason = issue.description
          try await journal.update(change)
          heldSelf.insert(change.path)
          report.invalid += 1
          continue
        }
      }
      let full = "users/\(uid)/\(change.path)"
      let out: RemoteWrite
      if let after = body {
        out = await remote.write(full, after)
      } else {
        out = await remote.delete(full)
      }
      switch out {
      case .ok:
        try await journal.remove(id: change.id)
        report.sent += 1
      case .offline:
        report.offline = true
        return report
      case .refused:
        let cloud: JSONValue?
        do {
          cloud = try await remote.read(full)
        } catch {
          report.offline = true
          return report
        }
        if SyncRecord.same(cloud, body) {
          try await journal.remove(id: change.id)
          report.same += 1
        } else if let cloud, let after = body, !Self.isNextOf(after, cloud) {
          change.state = .conflict
          change.reason = "conflict"
          try await journal.update(change)
          held.insert(change.path)
          report.conflicts += 1
        } else {
          change.state = .refused
          change.reason = "rules"
          try await journal.update(change)
          heldSelf.insert(change.path)
          report.refused += 1
        }
      }
    }
    return report
  }

  /// True when `after` is the next revision of `cloud` (so a refusal is the rules saying no to the record itself,
  /// not another device's revision in the way).
  static func isNextOf(_ after: JSONValue, _ cloud: JSONValue) -> Bool {
    guard let a = after["revision"]?.numberValue, let c = cloud["revision"]?.numberValue else { return true }
    return a == c + 1
  }

  /// A new device: every record the account holds under `collections`, by its path under `users/{uid}/`. Nil when not
  /// signed in (sync off, no signal). Throws when the signal goes during the read.
  public func pull(_ collections: [SyncCollection]) async throws -> [String: JSONValue]? {
    guard let uid = await signedInUid() else { return nil }
    var out: [String: JSONValue] = [:]
    for c in collections {
      for doc in try await remote.documents("users/\(uid)/\(c.name)") {
        out["\(c.name)/\(doc.id)"] = doc.data
        for child in c.children {
          for kid in try await remote.documents("users/\(uid)/\(c.name)/\(doc.id)/\(child)") {
            let path = "\(c.name)/\(doc.id)/\(child)/\(kid.id)"
            out[path] = kid.data
            for grand in c.nested[child] ?? [] {
              for row in try await remote.documents("users/\(uid)/\(path)/\(grand)") {
                out["\(path)/\(grand)/\(row.id)"] = row.data
              }
            }
          }
        }
      }
    }
    guard let table else { return out }
    return out.filter { accepts($0.key, $0.value, table) }
  }

  /// A cloud record the table and its schema accept. A refused one stays in the account and never reaches the phone.
  private func accepts(_ path: String, _ record: JSONValue, _ table: SyncTable) -> Bool {
    guard table.refusal(path, record) == nil, let target = table.target(path) else { return false }
    switch target {
    case .job: return true
    case .workspace: return schemas["workspace"].map { $0.validate(record).isEmpty } ?? true
    case let .app(collection, _): return schemas[collection].map { $0.validate(record).isEmpty } ?? false
    }
  }

  /// Delete my data, the account part, in the order web and Android use: the deletion marker first (after it the rules
  /// refuse every record write from any device; a refused marker gets a fresh session and one more try), then each
  /// collection's children read again from the server until none are left, then the documents, a read that none is
  /// left, and the user. Then the phone's journal. False when a step fails or there is no signal; every step can run
  /// again from the top.
  public func deleteAccountData(_ collections: [SyncCollection]) async throws -> Bool {
    guard signal.isOnline, case let .signedIn(uid) = await remote.signInQuietly() else { return false }
    let marker = "users/\(uid)/deletion/marker"
    if await remote.markDeletion(marker) != .ok {
      await remote.refreshSession()
      if await remote.markDeletion(marker) != .ok { return false }
    }
    do {
      for c in collections {
        let top = "users/\(uid)/\(c.name)"
        for doc in try await remote.documents(top) {
          for child in c.children {
            let sub = "\(top)/\(doc.id)/\(child)"
            while true {
              let kids = try await remote.documents(sub)
              if kids.isEmpty { break }
              for kid in kids {
                // Nested rows go before their parent, so no row is ever left under a deleted one.
                for grand in c.nested[child] ?? [] {
                  let rows = "\(sub)/\(kid.id)/\(grand)"
                  while true {
                    let left = try await remote.documents(rows)
                    if left.isEmpty { break }
                    for row in left where await remote.delete("\(rows)/\(row.id)") != .ok { return false }
                  }
                }
                if await remote.delete("\(sub)/\(kid.id)") != .ok { return false }
              }
            }
          }
          if await remote.delete("\(top)/\(doc.id)") != .ok { return false }
        }
        let left = try await remote.documents(top)
        if !left.isEmpty { return false }
      }
    } catch {
      return false
    }
    guard await remote.deleteUser() else { return false }
    try await journal.clear()
    return true
  }
}
