import CryptoKit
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

  private let canRememberFor: @Sendable (String) -> Bool
  private let account: @Sendable () -> String?

  /// `canRemember`: per feature, may the person tick "do not ask again"? False (spec C 16.A7) means the yes is a
  /// receipt bound to the exact payload, and no standing yes is ever stored. The default is true (today).
  /// `account`: the signed in account, part of each receipt, so another account is asked again.
  public init(
    store: any KeyValueStore, denyList: DenyList = DenyList(),
    canRemember: @escaping @Sendable (String) -> Bool = { _ in true },
    account: @escaping @Sendable () -> String? = { nil }
  ) {
    self.store = store
    self.denyList = denyList
    self.canRememberFor = canRemember
    self.account = account
  }

  /// False when the app declared that this feature's yes is given for each payload: the sheet shows no box.
  public func canRemember(feature: String) -> Bool { canRememberFor(feature) }

  /// The receipt of a payload: SHA-256 hex of the account, the feature, the exact text and the files. A saved job
  /// carries it; the same payload sends again with its receipt, one changed character asks again.
  public func receipt(for payload: CloudPayload) -> String {
    let files = payload.attachments.map { [$0.kind, $0.name, String($0.bytes)].joined(separator: "\u{0}") }
    let parts = [account() ?? "", payload.feature, payload.text] + files
    let digest = SHA256.hash(data: Data(parts.joined(separator: "\u{1}").utf8))
    return digest.map { String(format: "%02x", $0) }.joined()
  }

  /// True when the sheet must show before this payload goes up: files always ask; a feature that can remember asks
  /// until "do not ask again"; a feature that cannot asks for each payload it has no receipt for.
  public func needsSheet(for payload: CloudPayload) -> Bool {
    if !payload.attachments.isEmpty { return true }
    if canRemember(feature: payload.feature) { return !store.bool("skipSheet.\(payload.feature)") }
    return !store.bool("sheetReceipt.\(receipt(for: payload))")
  }

  /// The person pressed Send on this payload. For a feature that cannot remember, this keeps its receipt.
  public func approve(_ payload: CloudPayload) {
    if !canRemember(feature: payload.feature) { store.set(true, for: "sheetReceipt.\(receipt(for: payload))") }
  }

  /// True when the sheet must show before this feature's next cloud send.
  public func needsSheet(feature: String, hasFiles: Bool) -> Bool {
    // Photos and PDF pages ask every time.
    // A feature that cannot remember asks for each payload: use needsSheet(for:) with the payload.
    hasFiles || !canRemember(feature: feature) || !store.bool("skipSheet.\(feature)")
  }

  /// A feature whose yes is given for each payload never stores a standing yes.
  public func setSkipSheet(_ skip: Bool, feature: String) {
    store.set(skip && canRemember(feature: feature), for: "skipSheet.\(feature)")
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
