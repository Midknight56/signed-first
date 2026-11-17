import Foundation

/// The exact text and files a cloud call would send, and their size, shown before the send.
public struct CloudPayload: Sendable, Equatable {
  public struct Attachment: Sendable, Equatable {
    public var kind: String
    public var name: String
    public var bytes: Int

    public init(kind: String, name: String, bytes: Int) {
      self.kind = kind
      self.name = name
      self.bytes = bytes
    }
  }

  public var feature: String
  public var text: String
  public var attachments: [Attachment]

  public init(feature: String, text: String, attachments: [Attachment] = []) {
    self.feature = feature
    self.text = text
    self.attachments = attachments
  }

  /// UTF-8 bytes of the text plus the bytes of each file.
  public var bytes: Int { text.utf8.count + attachments.reduce(0) { $0 + $1.bytes } }
}

/// Fails a payload that carries a personal field. Each app lists its own patterns (policy numbers, booking
/// codes) and the person's own values (their name, address) so a test can prove none can go up.
public struct DenyList: Sendable {
  public struct Rule: Sendable {
    public var name: String
    public var pattern: String

    public init(name: String, pattern: String) {
      self.name = name
      self.pattern = pattern
    }
  }

  public var rules: [Rule]
  /// Exact values that must never leave the device, compared without case.
  public var values: [String: String]

  public init(rules: [Rule] = [], values: [String: String] = [:]) {
    self.rules = rules
    self.values = values
  }

  /// Lower case letters and digits only, so "Dana  Reyes," matches "dana reyes" and "902 579-1492" matches
  /// "9025791492" (the web kit's `findPersonal`: case, space and punctuation blind).
  static func fold(_ text: String) -> String {
    String(text.lowercased().unicodeScalars.filter { CharacterSet.alphanumerics.contains($0) }.map(Character.init))
  }

  /// The names of the rules and values found in the payload's text. Empty means it may be sent.
  public func violations(in payload: CloudPayload) -> [String] {
    let text = payload.text
    var found: [String] = []
    for rule in rules {
      guard let regex = try? NSRegularExpression(pattern: rule.pattern, options: [.caseInsensitive]) else {
        found.append("\(rule.name) (pattern does not compile)")
        continue
      }
      if regex.firstMatch(in: text, range: NSRange(text.startIndex..., in: text)) != nil { found.append(rule.name) }
    }
    let folded = Self.fold(text)
    for (name, value) in values.sorted(by: { $0.key < $1.key }) {
      let needle = Self.fold(value)
      if !needle.isEmpty, folded.contains(needle) { found.append(name) }
    }
    return found
  }
}

/// The sheet's memory: "do not show this again" per feature, the last 50 payloads, and the byte totals.
public actor WhatGoesUp {
  public static let logLimit = 50

  public enum Decision: String, Sendable {
    case send
    case notNow = "not_now"
    /// Keep it on this device: run on device only.
    case keepPrivate = "private"
  }

  private let store: any KeyValueStore
  private let denyList: DenyList
  private(set) public var log: [CloudPayload] = []
  private(set) public var bytesSent = 0

  public init(store: any KeyValueStore, denyList: DenyList = DenyList()) {
    self.store = store
    self.denyList = denyList
  }

  /// True when the sheet must show before this feature's next cloud send.
  public func needsSheet(feature: String, hasFiles: Bool) -> Bool {
    // Photos and PDF pages ask every time.
    hasFiles || !store.bool("skipSheet.\(feature)")
  }

  public func setSkipSheet(_ skip: Bool, feature: String) {
    store.set(skip, for: "skipSheet.\(feature)")
  }

  /// Checks the payload against the deny list. Throws when a personal field would go up.
  public func admit(_ payload: CloudPayload) throws {
    let hits = denyList.violations(in: payload)
    if !hits.isEmpty { throw HybridError(.modeForbidden, "personal field in payload: \(hits.joined(separator: ", "))") }
  }

  /// Call after a send that went through. Keeps the newest 50.
  public func didSend(_ payload: CloudPayload) {
    log.append(payload)
    if log.count > Self.logLimit { log.removeFirst(log.count - Self.logLimit) }
    bytesSent += payload.bytes
  }
}
