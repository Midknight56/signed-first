import Foundation

/// Where fetched values come from. Remote Config in the app; a dictionary in tests.
public protocol ConfigSource: Sendable {
  /// The fetched value, or nil when nothing was fetched for the key.
  func string(_ key: String) -> String?
}

public struct DictionaryConfigSource: ConfigSource {
  public var values: [String: String]
  public init(_ values: [String: String] = [:]) { self.values = values }
  public func string(_ key: String) -> String? { values[key] }
}

/// The kit's settings: in app defaults, fetched values, the model allow list and the cloud switch.
/// The same rules as the web kit's `createKitConfig`.
public final class KitConfig: CloudSwitch, @unchecked Sendable {
  public static let cloudEnabledKey = "cloud_enabled"
  private static let userSwitchKey = "userCloudSwitchOff"

  private let defaults: [String: String]
  private let allowList: Set<String>
  private let source: any ConfigSource
  private let store: any KeyValueStore
  private let log: @Sendable (String) -> Void
  private let lock = NSLock()
  private var fetchedThisSession = false

  public init(
    defaults: [String: String],
    allowList: Set<String>,
    source: any ConfigSource,
    store: any KeyValueStore,
    log: @escaping @Sendable (String) -> Void = { _ in }
  ) {
    self.defaults = defaults
    self.allowList = allowList
    self.source = source
    self.store = store
    self.log = log
  }

  public func string(_ key: String) -> String? { source.string(key) ?? defaults[key] }

  public func number(_ key: String) -> Double? { string(key).flatMap(Double.init) }

  public func bool(_ key: String) -> Bool {
    guard let value = string(key)?.lowercased() else { return false }
    return value == "true" || value == "1"
  }

  /// The ordered model list for a key, comma separated. A fetched list with any name off the allow list is ignored
  /// and the in app default is used, with a log line and nothing shown.
  public func modelList(_ key: String) -> [String] {
    let parse: (String) -> [String] = Self.parseList
    let fallback = parse(defaults[key] ?? "").filter(allowList.contains)
    guard let fetched = source.string(key) else { return fallback }
    let names = parse(fetched)
    let off = names.filter { !allowList.contains($0) }
    if !off.isEmpty || names.isEmpty {
      log("model list \(key) ignored: \(off.isEmpty ? "empty" : "not allowed: " + off.joined(separator: ","))")
      return fallback
    }
    return names
  }

  /// A JSON array of names or a comma list.
  static func parseList(_ text: String) -> [String] {
    if let array = try? JSONValue(json: text).arrayValue {
      return array.compactMap(\.stringValue).map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
    }
    return text.split(separator: ",").map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
  }

  /// Call when a Remote Config fetch succeeded. Until then the cloud stays off (lead ruling 17 Nov), because the
  /// template turns `cloud_enabled` on only for the allowed countries.
  public func markFetched() {
    lock.withLock { fetchedThisSession = true }
  }

  /// False until a fetch succeeded this session. Then `cloud_enabled` and the person's own switch.
  public var isCloudOn: Bool {
    guard lock.withLock({ fetchedThisSession }) else { return false }
    let remote = string(Self.cloudEnabledKey).map { $0.lowercased() == "true" || $0 == "1" } ?? false
    return remote && !store.bool(Self.userSwitchKey)
  }

  /// The "Use the cloud" switch.
  public func setUserCloudSwitch(_ on: Bool) {
    store.set(!on, for: Self.userSwitchKey)
  }

  public var userCloudSwitch: Bool { !store.bool(Self.userSwitchKey) }
}
