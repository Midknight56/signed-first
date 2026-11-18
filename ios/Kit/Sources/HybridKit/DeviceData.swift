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
