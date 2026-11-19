import Foundation
import HybridKit

/// The ledger kept on this device (Settings, Ledger): one entry per model run, the newest 200, in the defaults so they
/// survive a restart, as web (key value store) and Android (local/ledger.json) keep theirs. Delete my data clears it.
/// A lock, not an actor, so the app model can make it with its own defaults.
nonisolated final class DefaultsLedgerStore: LedgerStore, @unchecked Sendable {
  static let key = "signedfirst.ledger"
  static let keep = 200
  private let defaults: UserDefaults
  private let lock = NSLock()

  init(_ defaults: UserDefaults) { self.defaults = defaults }

  func append(_ entry: LedgerEntry) async {
    lock.withLock {
      let list = (read() + [entry]).suffix(Self.keep)
      if let data = try? JSONEncoder().encode(Array(list)) { defaults.set(data, forKey: Self.key) }
    }
  }

  func entries() async -> [LedgerEntry] { lock.withLock { read() } }

  func clear() async throws { lock.withLock { defaults.removeObject(forKey: Self.key) } }

  private func read() -> [LedgerEntry] {
    guard let data = defaults.data(forKey: Self.key) else { return [] }
    return (try? JSONDecoder().decode([LedgerEntry].self, from: data)) ?? []
  }
}
