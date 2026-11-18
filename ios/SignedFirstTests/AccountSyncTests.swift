import Foundation
import HybridKit
import HybridKitTesting
import SignedLogic
import Testing
@testable import Signed_First

/// An account in memory. `refuseSigned` makes the rules refuse a signed order's first write (Firestore's permission
/// denied, spec 9.8 V30); `failWrites` makes every write fail the way a lost connection does.
final class MemoryAccount: SFAccount, @unchecked Sendable {
  struct Op: Equatable { var path: String; var op: String; var firstSigned = false; var onlyKeys: [String]? = nil }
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
      logValue.append(Op(path: path, op: "set"))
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
      logValue.append(Op(path: path, op: onlyKeys == nil ? "set" : "update", firstSigned: firstSigned, onlyKeys: onlyKeys?.sorted()))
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
}
