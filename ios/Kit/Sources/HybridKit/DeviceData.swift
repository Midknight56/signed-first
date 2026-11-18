import Foundation

/// A cache the kit keeps on the device for a cloud service. `FirebaseLocalCache` clears Firestore's offline cache.
public protocol LocalCache: Sendable {
  func clearLocalCache() async throws
}

/// A store of the app's own that does not say how to clear itself. Override `clearAll`, `clear` or `clearLocal`.
public struct CannotClear: Error, CustomStringConvertible {
  public let what: String
  public init(what: String) { self.what = what }
  public var description: String { "\(what) does not say how to clear itself" }
}

/// "Delete my data" on this iPhone: empties every store the kit owns. The key value stores (every key under the
/// store's prefix, "hybridkit." by default), the ledger, the queue's jobs held on this iPhone, and the Firestore offline
/// cache. The cloud copy is the app's to delete (its own call to the server). Every step runs even when one fails; then
/// the first failure is thrown.
public func deleteDeviceData(
  stores: [any KeyValueStore],
  ledger: (any LedgerStore)? = nil,
  queue: CloudQueue? = nil,
  cache: (any LocalCache)? = nil
) async throws {
  var failures: [any Error] = []
  do { try await queue?.clearLocal() } catch { failures.append(error) }
  do { try await ledger?.clear() } catch { failures.append(error) }
  for store in stores {
    do { try store.clearAll() } catch { failures.append(error) }
  }
  do { try await cache?.clearLocalCache() } catch { failures.append(error) }
  if let first = failures.first { throw first }
}

/// A yes or no kept in UserDefaults, so it survives the app closing. Its key starts "hybridkit-pending.", outside the
/// kit store's "hybridkit." prefix, so the same delete's `UserDefaultsStore.clearAll()` does not wipe it.
public struct PendingFlag: @unchecked Sendable {
  private let defaults: UserDefaults
  private let key: String

  public init(_ name: String, defaults: UserDefaults = .standard) {
    self.defaults = defaults
    self.key = "hybridkit-pending." + name
  }

  public var isSet: Bool {
    get { defaults.bool(forKey: key) }
    nonmutating set { if newValue { defaults.set(true, forKey: key) } else { defaults.removeObject(forKey: key) } }
  }
}

/// A local cache clear plus a step that needs the network (deleting the Firebase Installations id). The local part
/// decides success. The network step is tried after it; a failure goes to `onFail` (log it, try again later), so a
/// delete with no signal still reports done.
public struct LocalCacheWithLaterStep: LocalCache {
  let local: any LocalCache
  let later: @Sendable () async throws -> Void
  let onFail: @Sendable (any Error) -> Void

  public init(local: any LocalCache, later: @escaping @Sendable () async throws -> Void, onFail: @escaping @Sendable (any Error) -> Void) {
    self.local = local
    self.later = later
    self.onFail = onFail
  }

  public func clearLocalCache() async throws {
    try await local.clearLocalCache()
    do { try await later() } catch { onFail(error) }
  }
}
