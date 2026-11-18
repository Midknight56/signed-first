import Foundation

/// Time, so tests can move it by hand.
public protocol Clock: Sendable {
  func now() -> Date
  func sleep(for duration: Duration) async throws
}

public struct SystemClock: Clock {
  public init() {}
  public func now() -> Date { Date() }
  public func sleep(for duration: Duration) async throws { try await Task.sleep(for: duration) }
}

/// Whether the phone has a network path right now.
public protocol SignalSource: Sendable {
  var isOnline: Bool { get }
}

/// The person's cloud switch and the Remote Config `cloud_enabled` value, read at call time.
public protocol CloudSwitch: Sendable {
  var isCloudOn: Bool { get }
}

public struct FixedSignal: SignalSource, CloudSwitch {
  public var isOnline: Bool
  public var isCloudOn: Bool

  public init(online: Bool = true, cloudOn: Bool = true) {
    self.isOnline = online
    self.isCloudOn = cloudOn
  }
}

/// A small key value store for flags such as "do not show this again". UserDefaults in the app.
public protocol KeyValueStore: Sendable {
  func bool(_ key: String) -> Bool
  func set(_ value: Bool, for key: String)
  /// Removes every key this store holds ("Delete my data").
  func clearAll() throws
}

extension KeyValueStore {
  /// A store of the app's own must say how to clear itself; there is no silent default.
  public func clearAll() throws { throw CannotClear(what: String(describing: Self.self)) }
}

public final class MemoryKeyValueStore: KeyValueStore, @unchecked Sendable {
  private let lock = NSLock()
  private var values: [String: Bool] = [:]

  public init() {}

  public func bool(_ key: String) -> Bool {
    lock.lock()
    defer { lock.unlock() }
    return values[key] ?? false
  }

  public func set(_ value: Bool, for key: String) {
    lock.lock()
    values[key] = value
    lock.unlock()
  }

  public func clearAll() {
    lock.lock()
    values.removeAll()
    lock.unlock()
  }
}

public struct UserDefaultsStore: KeyValueStore, @unchecked Sendable {
  private let defaults: UserDefaults
  private let prefix: String

  public init(_ defaults: UserDefaults = .standard, prefix: String = "hybridkit.") {
    self.defaults = defaults
    self.prefix = prefix
  }

  public func bool(_ key: String) -> Bool { defaults.bool(forKey: prefix + key) }
  public func set(_ value: Bool, for key: String) { defaults.set(value, forKey: prefix + key) }

  /// Removes every UserDefaults key under this store's prefix; other keys stay.
  public func clearAll() {
    for key in defaults.dictionaryRepresentation().keys where key.hasPrefix(prefix) {
      defaults.removeObject(forKey: key)
    }
  }
}
