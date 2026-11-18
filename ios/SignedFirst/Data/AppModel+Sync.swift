import Foundation
import HybridKit

/// Account sync (spec 6.8, SF-IOS-GAPS I14), as Android `data/Core.kt` `syncNow` and web `src/app/sync.ts`: every saved
/// business, price item, job, order and clause is marked unsynced in the same step as the phone save, and goes up to
/// `users/{uid}/...` when the phone is online and signed in. Each record is cut to its schema's keys and checked first.
/// A signed order's first write lets the server stamp signedAtServer; when the account takes it, every journal entry
/// of that order is `.synced` ("Saved and synced."). When the rules refuse it, they are `.conflict` ("The cloud copy
/// needs review.") and the order is never sent again. Any other failure leaves it unsynced, to be tried again.
extension AppModel {
  /// The kinds that go up, in the order they are sent.
  static let syncOrder = ["business", "price-item", "job", "order", "clause"]
  static let readerKeys: Set<String> = ["secondReader", "clauseCheck", "updatedAt"]
  static let voidKeys: Set<String> = ["status", "voidReason", "voidedAtDevice", "replacedBy", "updatedAt"]

  /// The unsynced list beside the workspace file, so it survives a restart.
  var unsyncedURL: URL { store.url.deletingLastPathComponent().appending(path: "unsynced.json") }

  func loadUnsynced() -> Set<String> {
    guard let data = try? Data(contentsOf: unsyncedURL), let list = try? JSONDecoder().decode([String].self, from: data) else { return [] }
    return Set(list)
  }

  func saveUnsynced(_ keys: Set<String>) {
    if keys.isEmpty {
      try? FileManager.default.removeItem(at: unsyncedURL)
    } else if let data = try? JSONEncoder().encode(keys.sorted()) {
      try? data.write(to: unsyncedURL, options: [.atomic, .completeFileProtection])
    }
    unsynced = keys
  }

  /// Called by `put` after the phone save: the synced kinds among the records are marked unsynced, then sent.
  func markUnsynced(_ items: [(kind: String, id: String)]) {
    let keys = items.filter { Self.syncOrder.contains($0.kind) }.map { "\($0.kind)/\($0.id)" }
    guard !keys.isEmpty else { return }
    saveUnsynced(unsynced.union(keys))
    syncRetryRound = 0
    if account != nil, online { Task { await syncNow() } }
  }

  /// The account path of one record key, under `users/{uid}`.
  static func cloudPath(uid: String, key: String) -> String? {
    let p = key.split(separator: "/").map(String.init)
    let base = "users/\(uid)"
    switch p.first {
    case "business": return "\(base)/config/business"
    case "price-item": return p.count >= 2 ? "\(base)/priceBook/\(p[1])" : nil
    case "job": return p.count >= 2 ? "\(base)/jobs/\(p[1])" : nil
    case "order": return p.count >= 3 ? "\(base)/jobs/\(p[1])/orders/\(p[2])" : nil
    case "clause": return "\(base)/config/clause"
    default: return nil
    }
  }

  enum CloudRecord { case ok(path: String, data: JSONValue), bad([String]) }

  /// Only the keys the record's schema names (Android `CloudShape.shape`), checked by that schema. Nil when the record
  /// is gone from the phone.
  func cloudRecord(uid: String, key: String) -> CloudRecord? {
    guard let raw = store.records[key], let path = Self.cloudPath(uid: uid, key: key), case let .object(o) = raw else { return nil }
    let kind = String(key.prefix { $0 != "/" })
    guard let g = guards["\(kind).schema.json"] else { return .bad(["no schema for \(kind)"]) }
    let props = Set(g.schema["properties"]?.objectValue?.keys.map { $0 } ?? o.keys.map { $0 })
    let shaped = JSONValue.object(o.filter { props.contains($0.key) })
    let issues = g.validate(shaped)
    return issues.isEmpty ? .ok(path: path, data: shaped) : .bad(issues.map(\.description))
  }

  private func journalEntries(of orderId: String) -> [JournalEntry] {
    journal.filter { $0.target.hasSuffix("/\(orderId)") && $0.state != .synced }
  }

  func inConflict(_ orderId: String) -> Bool {
    journal.contains { $0.target.hasSuffix("/\(orderId)") && $0.state == .conflict }
  }

  private func setJournal(_ entries: [JournalEntry], to state: JournalState) {
    guard !entries.isEmpty else { return }
    _ = put(entries.map { var e = $0; e.state = state; return ("local-journal", e.id, e) })
  }

  /// Sends every unsynced record in the kinds' order. Runs one at a time: a run waits for the one before it.
  func syncNow() async {
    let before = syncTask
    let run = Task {
      await before?.value
      await syncOnce()
    }
    syncTask = run
    await run.value
  }

  private func syncOnce() async {
    guard let account, online else { return }
    guard let uid = await account.signIn() else { return }
    accountUid = uid
    var done = Set<String>()
    var problems: [String: [String]] = [:]
    func rank(_ key: String) -> Int { Self.syncOrder.firstIndex(of: String(key.prefix { $0 != "/" })) ?? 99 }
    let keys = unsynced.sorted { (rank($0), $0) < (rank($1), $1) }
    for key in keys {
      // A copy in conflict stays on this phone only (spec 6.8 step 9).
      if key.hasPrefix("order/"), inConflict(String(key.split(separator: "/").last ?? "")) { done.insert(key); continue }
      switch cloudRecord(uid: uid, key: key) {
      case .none: done.insert(key)
      case let .bad(p): problems[key] = p
      case let .ok(path, data):
        if await writeRecord(account, key: key, path: path, data: data) {
          done.insert(key)
          if key.hasPrefix("order/") { setJournal(journalEntries(of: String(key.split(separator: "/").last ?? "")), to: .synced) }
        }
      }
    }
    syncProblems = problems
    if !done.isEmpty { saveUnsynced(unsynced.subtracting(done)) }
    retryLater(left: !unsynced.subtracting(problems.keys).isEmpty)
  }

  /// Tries the sync again after the next wait in `syncRetryDelays` while writes are left and the phone is online.
  /// A record that fails its schema is not counted: sending it again would not help. A conflict leaves the list.
  private func retryLater(left: Bool) {
    guard left, online else { syncRetryRound = 0; return }
    guard syncRetryTask == nil, syncRetryRound < syncRetryDelays.count else { return }
    let wait = syncRetryDelays[syncRetryRound]
    syncRetryRound += 1
    syncRetryTask = Task { [weak self] in
      try? await Task.sleep(for: wait)
      self?.syncRetryTask = nil
      await self?.syncNow()
    }
  }

  /// One record to the account. A signed order's first write lets the server stamp signedAtServer; once it is up, a
  /// void sends only the void fields and a reader only its result. A void order whose signed form never went up goes in
  /// two steps: signed first, then the void.
  private func writeRecord(_ account: any SFAccount, key: String, path: String, data: JSONValue) async -> Bool {
    guard key.hasPrefix("order/") else { return await account.write(path, data) }
    let orderId = String(key.split(separator: "/").last ?? "")
    let status = data["status"]?.stringValue
    guard status == "signed" || status == "void" else { return await account.write(path, data) }
    let up = journal.contains { $0.kind == .sign && $0.target.hasSuffix("/\(orderId)") && $0.state == .synced }
    if status == "signed" {
      if up { return await account.writeOrder(path, data, firstSigned: false, onlyKeys: Self.readerKeys) == .ok }
      return await firstSignedWrite(account, orderId: orderId, path: path, data: data)
    }
    if !up {
      guard case let .object(o) = data else { return false }
      var asSigned = o.filter { !Self.voidKeys.contains($0.key) }
      asSigned["status"] = .string("signed")
      guard await firstSignedWrite(account, orderId: orderId, path: path, data: .object(asSigned)) else { return false }
    }
    return await account.writeOrder(path, data, firstSigned: false, onlyKeys: Self.voidKeys) == .ok
  }

  /// A refusal by the rules makes every unsynced journal entry of the order a conflict (spec 6.8 step 9, V30).
  private func firstSignedWrite(_ account: any SFAccount, orderId: String, path: String, data: JSONValue) async -> Bool {
    switch await account.writeOrder(path, data, firstSigned: true, onlyKeys: nil) {
    case .ok: return true
    case .failed: return false
    case .refused:
      setJournal(journalEntries(of: orderId), to: .conflict)
      return false
    }
  }

  /// Delete my data, the account part (spec 4.8 steps 1 to 4, Android `CoreActs.deleteMyData`): the marker once, every
  /// order then its job, the price book, cloud jobs and AI runs, the business and clause, a read that only the marker is
  /// left, then the sign in. True when there is no account copy or every step finished.
  func deleteAccountCopy() async -> Bool {
    guard let account else { return true }
    guard online else { return false }
    guard let uid = await account.signIn() else { return false }
    let base = "users/\(uid)"
    guard let config = await account.listIds("\(base)/config") else { return false }
    if !config.contains("erase") {
      guard await account.markErase("\(base)/config/erase") else { return false }
    }
    func deleteAll(_ collection: String) async -> Bool {
      guard let ids = await account.listIds(collection) else { return false }
      for id in ids {
        if !(await account.delete("\(collection)/\(id)")) { return false }
      }
      return true
    }
    guard let jobIds = await account.listIds("\(base)/jobs") else { return false }
    for job in jobIds {
      guard await deleteAll("\(base)/jobs/\(job)/orders"), await account.delete("\(base)/jobs/\(job)") else { return false }
    }
    for c in ["priceBook", "cloudJobs", "aiRuns"] {
      guard await deleteAll("\(base)/\(c)") else { return false }
    }
    for d in ["business", "clause"] {
      guard await account.delete("\(base)/config/\(d)") else { return false }
    }
    for c in ["jobs", "priceBook", "cloudJobs", "aiRuns"] {
      guard await account.listIds("\(base)/\(c)")?.isEmpty == true else { return false }
    }
    guard await account.listIds("\(base)/config") == ["erase"] else { return false }
    guard await account.deleteUser() else { return false }
    accountUid = nil
    return true
  }
}
