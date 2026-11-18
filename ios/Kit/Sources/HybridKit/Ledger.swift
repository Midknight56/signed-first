import Foundation

/// One model run, written once per user act.
public struct LedgerEntry: Codable, Sendable, Equatable {
  public var feature: String
  /// Nil when no answer was used (the run failed and showed no model text).
  public var source: AnswerSource?
  public var ok: Bool
  public var rejectReason: String?
  /// Why the call itself failed, when it did.
  public var failure: FailureKind?
  public var modelName: String?
  public var milliseconds: Int
  public var bytesUp: Int
  public var at: Date

  public init(
    feature: String,
    source: AnswerSource?,
    ok: Bool,
    rejectReason: String? = nil,
    failure: FailureKind? = nil,
    modelName: String? = nil,
    milliseconds: Int = 0,
    bytesUp: Int = 0,
    at: Date
  ) {
    self.feature = feature
    self.source = source
    self.ok = ok
    self.rejectReason = rejectReason
    self.failure = failure
    self.modelName = modelName
    self.milliseconds = milliseconds
    self.bytesUp = bytesUp
    self.at = at
  }
}

/// The ledger screen's numbers for one feature (the web kit's `LedgerCounts`).
public struct LedgerCounts: Sendable, Equatable {
  public var device = 0
  public var cloud = 0
  public var app = 0
  public var rejected = 0
  public var waiting = 0

  public init(device: Int = 0, cloud: Int = 0, app: Int = 0, rejected: Int = 0, waiting: Int = 0) {
    self.device = device
    self.cloud = cloud
    self.app = app
    self.rejected = rejected
    self.waiting = waiting
  }
}

/// Where ledger entries are kept. In memory for tests; the app stores them in Firestore or on disk.
public protocol LedgerStore: Sendable {
  func append(_ entry: LedgerEntry) async
  func entries() async -> [LedgerEntry]
  /// Empties the entries this store holds on the iPhone ("Delete my data").
  func clear() async throws
}

extension LedgerStore {
  /// A store of the app's own (a file on the iPhone) must say how; there is no silent default.
  public func clear() async throws { throw CannotClear(what: String(describing: Self.self)) }
}

public actor MemoryLedgerStore: LedgerStore {
  private var list: [LedgerEntry] = []
  public init() {}
  public func append(_ entry: LedgerEntry) { list.append(entry) }
  public func entries() -> [LedgerEntry] { list }
  public func clear() { list.removeAll() }
}

public struct Ledger: Sendable {
  public let store: any LedgerStore

  public init(store: any LedgerStore = MemoryLedgerStore()) {
    self.store = store
  }

  public func record(_ entry: LedgerEntry) async {
    await store.append(entry)
  }

  /// Counts per feature. `waiting` comes from the cloud queue, keyed by feature.
  public func counts(waiting: [String: Int] = [:]) async -> [String: LedgerCounts] {
    var result: [String: LedgerCounts] = [:]
    for entry in await store.entries() {
      var c = result[entry.feature] ?? LedgerCounts()
      if !entry.ok {
        c.rejected += 1
      } else {
        switch entry.source {
        case .onDevice: c.device += 1
        case .inCloud: c.cloud += 1
        case .byApp: c.app += 1
        case nil: c.rejected += 1
        }
      }
      result[entry.feature] = c
    }
    for (feature, n) in waiting {
      var c = result[feature] ?? LedgerCounts()
      c.waiting = n
      result[feature] = c
    }
    return result
  }

  /// Bytes sent to the cloud in total, for the "bytes sent" number.
  public func bytesUp() async -> Int {
    await store.entries().reduce(0) { $0 + $1.bytesUp }
  }
}
