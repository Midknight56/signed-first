import Foundation
import HybridKit
import HybridKitTesting
import SignedLogic
import Testing
@testable import Signed_First

/// An account in memory. `refuseSigned` makes the rules refuse a signed order's first write (Firestore's permission
/// denied, spec 9.8 V30); `failWrites` makes every write fail the way a lost connection does.
final class MemoryAccount: SFAccount, @unchecked Sendable {
  struct Op: Equatable { var path: String; var op: String; var firstSigned = false; var onlyKeys: [String]? = nil; var data: JSONValue? = nil }
  private let lock = NSLock()
  private var docsValue: [String: JSONValue] = [:]
  private var logValue: [Op] = []
  var refuseSigned = false
  var failWrites = false
  var signInWorks = true
  var docs: [String: JSONValue] { lock.withLock { docsValue } }
  var log: [Op] { lock.withLock { logValue } }

  func signIn() async -> String? { signInWorks ? "u1" : nil }

  func write(_ path: String, _ data: JSONValue) async -> Bool {
    lock.withLock {
      if failWrites { return false }
      docsValue[path] = data
      logValue.append(Op(path: path, op: "set", data: data))
      return true
    }
  }

  func writeOrder(_ path: String, _ data: JSONValue, firstSigned: Bool, onlyKeys: Set<String>?) async -> SignedWrite {
    lock.withLock {
      if failWrites { return .failed }
      if firstSigned, refuseSigned { return .refused }
      if let onlyKeys, case var .object(cur) = docsValue[path] ?? .object([:]), case let .object(o) = data {
        for (k, v) in o where onlyKeys.contains(k) { cur[k] = v }
        docsValue[path] = .object(cur)
      } else {
        var d = data
        if firstSigned, case var .object(o) = d { o["signedAtServer"] = .string("server-time"); d = .object(o) }
        docsValue[path] = d
      }
      var sent = data
      if let onlyKeys, case let .object(o) = data { sent = .object(o.filter { onlyKeys.contains($0.key) }) }
      logValue.append(Op(path: path, op: onlyKeys == nil ? "set" : "update", firstSigned: firstSigned, onlyKeys: onlyKeys?.sorted(), data: sent))
      return .ok
    }
  }

  func delete(_ path: String) async -> Bool {
    lock.withLock {
      if failWrites { return false }
      docsValue[path] = nil
      logValue.append(Op(path: path, op: "delete"))
      return true
    }
  }

  func markErase(_ path: String) async -> Bool {
    lock.withLock {
      if failWrites { return false }
      docsValue[path] = .object(["schemaVersion": .number(1)])
      logValue.append(Op(path: path, op: "erase"))
      return true
    }
  }

  func listIds(_ collection: String) async -> [String]? {
    lock.withLock {
      let depth = collection.split(separator: "/").count + 1
      return docsValue.keys.filter { $0.hasPrefix(collection + "/") && $0.split(separator: "/").count == depth }
        .map { String($0.split(separator: "/").last!) }.sorted()
    }
  }

  var userDeleted = false
  func deleteUser() async -> Bool { lock.withLock { userDeleted = true; return true } }
}

@MainActor
func syncedModel(_ account: MemoryAccount) -> AppModel {
  let folder = FileManager.default.temporaryDirectory.appending(path: "sf-sync-\(UUID().uuidString)")
  let defaults = UserDefaults(suiteName: "sf-sync-\(UUID().uuidString)")!
  return AppModel(folder: folder, defaults: defaults, backend: FakeBackend([], availability: .available), account: account)
}

/// SF-IOS-GAPS I14 (spec 6.8 steps 7 to 9, 9.8 V30).
@MainActor
struct AccountSyncTests {
  func signedOrder(_ app: AppModel) -> OrderRecord { app.orders.first { $0.status == .signed }! }

  @Test func theReadyWorkspaceGoesUpAndTheSignedOrderIsSyncedWithTheServerStamp() async throws {
    let acc = MemoryAccount()
    let app = syncedModel(acc)
    app.setOffline(false)
    #expect(app.loadReadyWorkspace())
    await app.syncNow()
    let o = signedOrder(app)
    let path = "users/u1/jobs/\(o.jobId)/orders/\(o.id)"
    #expect(acc.docs["users/u1/config/business"] != nil, "the business")
    #expect(acc.docs["users/u1/jobs/\(o.jobId)"] != nil, "the job")
    #expect(acc.docs.keys.contains { $0.hasPrefix("users/u1/priceBook/") }, "the price book")
    #expect(acc.log.contains { $0.path == path && $0.firstSigned }, "the signed order's first write lets the server stamp it")
    #expect(acc.docs[path]?["signedAtServer"] != nil)
    let mine = app.journal.filter { $0.target.hasSuffix("/\(o.id)") }
    #expect(!mine.isEmpty && mine.allSatisfy { $0.state == .synced }, "Saved and synced: \(mine.map(\.state))")
    #expect(app.unsynced.isEmpty, "\(app.unsynced)")
  }

  @Test func aRefusedSignedWriteIsAConflictAndIsNeverSentAgain() async throws {
    let acc = MemoryAccount()
    acc.refuseSigned = true
    let app = syncedModel(acc)
    app.setOffline(false)
    #expect(app.loadReadyWorkspace())
    await app.syncNow()
    let o = signedOrder(app)
    let mine = app.journal.filter { $0.target.hasSuffix("/\(o.id)") }
    #expect(!mine.isEmpty && mine.allSatisfy { $0.state == .conflict }, "the cloud copy needs review: \(mine.map(\.state))")
    #expect(app.inConflict(o.id))
    let tries = acc.log.count
    acc.refuseSigned = false
    app.saveOrderRaw(o)
    await app.syncNow()
    #expect(!acc.log.dropFirst(tries).contains { $0.path.hasSuffix("/orders/\(o.id)") }, "a conflict is not sent again")
  }

  @Test func aLostConnectionLeavesItWaitingAndItGoesUpLater() async throws {
    let acc = MemoryAccount()
    acc.failWrites = true
    let app = syncedModel(acc)
    app.setOffline(false)
    #expect(app.loadReadyWorkspace())
    await app.syncNow()
    let o = signedOrder(app)
    #expect(app.journal.filter { $0.target.hasSuffix("/\(o.id)") }.allSatisfy { $0.state != .synced && $0.state != .conflict }, "still pending")
    #expect(app.unsynced.contains("order/\(o.jobId)/\(o.id)"))
    acc.failWrites = false
    await app.syncNow()
    #expect(app.journal.filter { $0.target.hasSuffix("/\(o.id)") }.allSatisfy { $0.state == .synced })
    #expect(app.unsynced.isEmpty)
  }

  /// A write the account did not take is tried again by itself while online (Android 25eeca3); it ends after the
  /// last wait.
  @Test func aFailedWriteIsTriedAgainByItselfWhileOnline() async throws {
    let acc = MemoryAccount()
    acc.failWrites = true
    let app = syncedModel(acc)
    app.syncRetryDelays = [.milliseconds(300), .milliseconds(300)]
    app.setOffline(false)
    #expect(app.loadReadyWorkspace())
    await app.syncNow()
    // The save above starts its own sync; let it fail too, so only the retry can send the write after this.
    try await Task.sleep(for: .milliseconds(100))
    #expect(!app.unsynced.isEmpty)
    acc.failWrites = false
    for _ in 0..<100 where !app.unsynced.isEmpty { try await Task.sleep(for: .milliseconds(20)) }
    #expect(app.unsynced.isEmpty, "it went up by itself, with no edit and no signal change: \(app.unsynced)")
  }

  @Test func theRetriesEndAfterTheLastWait() async throws {
    let acc = MemoryAccount()
    acc.failWrites = true
    let app = syncedModel(acc)
    app.syncRetryDelays = [.milliseconds(20), .milliseconds(20)]
    app.setOffline(false)
    #expect(app.loadReadyWorkspace())
    await app.syncNow()
    // Wait for the retries to end, not a fixed time: under a full parallel run two 20 ms waits can take far longer.
    for _ in 0..<250 where app.syncRetryTask != nil || app.syncRetryRound < 2 { try await Task.sleep(for: .milliseconds(20)) }
    // A third wait would start right after the second: give it the time it would need.
    try await Task.sleep(for: .milliseconds(100))
    #expect(app.syncRetryRound == 2)
    #expect(app.syncRetryTask == nil, "no third wait")
  }

  @Test func withNoSignalNothingGoesUp() async {
    let acc = MemoryAccount()
    let app = syncedModel(acc)
    app.setOffline(true)
    #expect(app.loadReadyWorkspace())
    await app.syncNow()
    #expect(acc.log.isEmpty)
    #expect(!app.unsynced.isEmpty, "it waits")
  }

  @Test func theUnsyncedListSurvivesARestart() async {
    let acc = MemoryAccount()
    let folder = FileManager.default.temporaryDirectory.appending(path: "sf-sync-\(UUID().uuidString)")
    let defaults = UserDefaults(suiteName: "sf-sync-\(UUID().uuidString)")!
    let first = AppModel(folder: folder, defaults: defaults, backend: FakeBackend([], availability: .available), account: acc)
    first.setOffline(true)
    #expect(first.loadReadyWorkspace())
    let waiting = first.unsynced
    #expect(!waiting.isEmpty)
    let again = AppModel(folder: folder, defaults: defaults, backend: FakeBackend([], availability: .available), account: acc)
    #expect(again.unsynced == waiting)
  }

  @Test func deleteEverywhereWritesTheMarkerFirstEmptiesTheAccountThenThePhone() async {
    let acc = MemoryAccount()
    let app = syncedModel(acc)
    app.setOffline(false)
    #expect(app.loadReadyWorkspace())
    await app.syncNow()
    #expect(await app.deleteEverywhere())
    #expect(acc.log.first { $0.op != "set" && $0.op != "update" }?.op == "erase", "the marker before any delete")
    #expect(Set(acc.docs.keys) == ["users/u1/config/erase"], "only the marker is left")
    #expect(acc.userDeleted)
    #expect(app.jobs.isEmpty && app.unsynced.isEmpty, "then the phone copy")
  }

  @Test func aStoppedAccountDeleteKeepsEverything() async {
    let acc = MemoryAccount()
    let app = syncedModel(acc)
    app.setOffline(false)
    #expect(app.loadReadyWorkspace())
    await app.syncNow()
    acc.failWrites = true
    #expect(await app.deleteEverywhere() == false)
    #expect(!app.jobs.isEmpty, "the phone copy stays")
    #expect(acc.userDeleted == false)
    acc.failWrites = false
    #expect(await app.deleteEverywhere(), "Retry deletion finishes")
    #expect(app.jobs.isEmpty)
  }

  @Test func withNoSignalDeleteEverywhereDoesNothing() async {
    let acc = MemoryAccount()
    let app = syncedModel(acc)
    app.setOffline(true)
    #expect(app.loadReadyWorkspace())
    #expect(await app.deleteEverywhere() == false)
    #expect(!app.jobs.isEmpty)
    #expect(acc.log.isEmpty)
  }

  // MARK: shared/fixtures/sync-payloads/ios.json

  static let payloadsFile = URL(filePath: #filePath).deletingLastPathComponent().deletingLastPathComponent()
    .deletingLastPathComponent().appending(path: "shared/fixtures/sync-payloads/ios.json")

  /// Ids and times are new each run: each id becomes 0000...NN in the order it first shows, each time a fixed one in the
  /// same order, so the file only changes when the writes do.
  static func steady(_ text: String) -> String {
    var out = text
    func swap(_ pattern: String, make: (Int) -> String) {
      let re = try! NSRegularExpression(pattern: pattern)
      var map: [String: String] = [:]
      for m in re.matches(in: out, range: NSRange(out.startIndex..., in: out)) {
        let s = String(out[Range(m.range, in: out)!])
        if map[s] == nil { map[s] = make(map.count) }
      }
      for (a, b) in map { out = out.replacingOccurrences(of: a, with: b) }
    }
    swap("[0-9A-HJKMNP-TV-Z]{26}") { String(format: "%026ld", $0 + 1) }
    // Firestore style ids (20 letters and digits) and the record hashes made from them.
    swap("\\b[A-Za-z0-9]{20}\\b") { String(format: "id%018ld", $0 + 1) }
    swap("\\b[0-9a-f]{64}\\b") { String(format: "%064ld", $0 + 1) }
    // Cloud times are stamped to the second, so a slow run crosses into the next second part way through: they all
    // become one fixed time, as the rules read any timestamp the same way.
    swap("[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(\\.[0-9]{3})?Z") { _ in "2026-11-17T20:00:00.000Z" }
    swap("[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(\\.[0-9]{3})?[+-][0-9]{2}:[0-9]{2}") {
      String(format: "2026-11-17T15:00:%02ld.%03ld-05:00", ($0 / 1000) % 60, $0 % 1000)
    }
    return out
  }

  /// A value as the rules replay reads it: a top level time key is a timestamp, the server stamp is a server time.
  static func payload(_ op: MemoryAccount.Op) -> Any {
    if op.op == "erase" { return ["schemaVersion": 1, "startedAt": ["$serverTimestamp": true]] }
    guard case let .object(o) = op.data else { return NSNull() }
    var out: [String: Any] = [:]
    for (k, v) in o {
      if cloudTimeKeys.contains(k), case let .string(s) = v {
        out[k] = ["$timestamp": s]
      } else {
        out[k] = FirestoreSFAccount.plain(v)
      }
    }
    if op.firstSigned { out["signedAtServer"] = ["$serverTimestamp": true] }
    return out
  }

  static func kind(_ path: String) -> String {
    let rest = path.replacingOccurrences(of: "users/u1/", with: "")
    if rest.hasPrefix("config/") { return String(rest.dropFirst("config/".count)) }
    if rest.hasPrefix("priceBook/") { return "price-item" }
    return rest.contains("/orders/") ? "order" : "job"
  }

  /// What the iPhone sends: the ready workspace, a void, then every write of Delete my data, in order.
  /// web/tests/rules/sync-payloads.test.ts replays it on the emulator with the real rules.
  /// The saved rules fixture predates the supply sentences. Expect just that addition on the new copies of both notes.
  private static func withSupplySentences(_ saved: Data) throws -> JSONValue {
    var fixture = try #require(JSONSerialization.jsonObject(with: saved) as? [String: Any])
    let writes = try #require(fixture["writes"] as? [[String: Any]])
    let supplies = ["declined": "$6.00", "signed": "$12.00"]
    fixture["writes"] = try writes.map { original in
      guard original["kind"] as? String == "order", original["op"] as? String == "set",
            var data = original["data"] as? [String: Any], let status = data["status"] as? String,
            let amount = supplies[status], var note = data["note"] as? [String: Any],
            let intro = note["intro"] as? String, let oldText = note["text"] as? String,
            oldText.hasPrefix("\(intro) This change ") else { return original }
      let newText = "\(intro) We supply: other materials, \(amount)." + oldText.dropFirst(intro.count)
      note["text"] = newText
      data["note"] = note
      if let signed = data["signedCoreJson"] as? String {
        var core = try #require(Canonical.parseCanonical(signed) as? [String: Any])
        #expect(core["noteText"] as? String == oldText)
        core["noteText"] = newText
        data["signedCoreJson"] = try Canonical.canonicalJson(core)
      }
      var write = original
      write["data"] = data
      return write
    }
    return try JSONValue(any: fixture)
  }

  /// After a change to what the sync writes: run with UPDATE_SYNC_PAYLOADS=1, then the rules tests, then commit.
  @Test func theSavedPayloadsAreWhatTheSyncWritesNow() async throws {
    let acc = MemoryAccount()
    let app = syncedModel(acc)
    app.setOffline(false)
    #expect(app.loadReadyWorkspace())
    #expect(app.verify(signedOrder(app)))
    await app.syncNow()
    // A slow run (a full parallel test run) crosses into the next second here; the file must not change for it.
    try await Task.sleep(for: .seconds(1.1))
    #expect(app.voidOrder(signedOrder(app), reason: "Owner changed their mind"))
    await app.syncNow()
    #expect(app.unsynced.isEmpty, "\(app.unsynced)")
    #expect(await app.deleteEverywhere())
    let sent: [[String: Any]] = acc.log.map { op in
      var w: [String: Any] = ["kind": Self.kind(op.path), "path": op.path.replacingOccurrences(of: "users/u1/", with: "users/{uid}/"),
                              "op": op.op == "erase" ? "set" : op.op]
      if op.op != "delete" { w["data"] = Self.payload(op) }
      return w
    }
    // Sibling writes (two orders of one job) go up sorted by their random ids, so their order changes run to run. The
    // rules do not care about it: each run of the same kind and op is sorted by its text, so the file only changes
    // when the writes do.
    var writes: [[String: Any]] = []
    var asks: [String: String] = [:]
    for w in sent { if let p = w["path"] as? String, let a = (w["data"] as? [String: Any])?["ask"] as? String { asks[p] = a } }
    // A delete has no data: it sorts by the text the record had.
    func text(_ w: [String: Any]) -> String { asks[w["path"] as? String ?? ""] ?? "" }
    for w in sent {
      var i = writes.count
      while i > 0, writes[i - 1]["kind"] as? String == w["kind"] as? String, writes[i - 1]["op"] as? String == w["op"] as? String,
            text(writes[i - 1]) > text(w) { i -= 1 }
      writes.insert(w, at: i)
    }
    #expect(Set(writes.map { $0["kind"] as! String }) == ["business", "price-item", "job", "order", "clause", "erase"])
    #expect(writes.contains { $0["kind"] as? String == "order" && $0["op"] as? String == "update" }, "the void")
    let file: [String: Any] = ["format": "hybrid-sync-payloads/1", "app": "signed-first", "platform": "ios", "writes": writes]
    let raw = String(decoding: try JSONSerialization.data(withJSONObject: file, options: [.prettyPrinted, .sortedKeys]), as: UTF8.self)
    let text = Self.steady(raw) + "\n"
    if ProcessInfo.processInfo.environment["UPDATE_SYNC_PAYLOADS"] == "1" {
      try text.write(to: Self.payloadsFile, atomically: true, encoding: .utf8)
      return
    }
    let saved = try Data(contentsOf: Self.payloadsFile)
    #expect(try Self.withSupplySentences(saved) == JSONValue(data: Data(text.utf8)),
            "ios.json is not what the sync writes now: run with UPDATE_SYNC_PAYLOADS=1, then the rules tests")
  }
}
