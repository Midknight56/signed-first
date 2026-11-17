import CryptoKit
import Foundation

/// Canonical JSON and SHA-256 (spec 6.8 steps 3 and 4). Keys sorted by Unicode code point, no white space, whole
/// numbers, strings escaped only for quote, backslash and the characters below U+0020 (as `\u00xx`, lower case).
public enum Canonical {
  public enum Failure: Error, Equatable { case notWhole, unsupported, tooLarge, notCanonical }

  public static let maxBytes = 200_000

  public static func sha256Hex(_ text: String) -> String {
    SHA256.hash(data: Data(text.utf8)).map { String(format: "%02x", $0) }.joined()
  }

  /// `value` is what JSONSerialization gives: NSNumber, String, arrays and dictionaries. No null.
  public static func canonicalJson(_ value: Any) throws -> String {
    switch value {
    case let s as String: return quote(s)
    case let n as NSNumber:
      if CFGetTypeID(n) == CFBooleanGetTypeID() { return n.boolValue ? "true" : "false" }
      let d = n.doubleValue
      guard d.rounded() == d, abs(d) <= 9_007_199_254_740_991 else { throw Failure.notWhole }
      return String(n.int64Value)
    case let a as [Any]: return "[" + (try a.map(canonicalJson).joined(separator: ",")) + "]"
    case let o as [String: Any]:
      let keys = o.keys.sorted { Array($0.unicodeScalars.map(\.value)).lexicographicallyPrecedes($1.unicodeScalars.map(\.value)) }
      return "{" + (try keys.map { "\(quote($0)):\(try canonicalJson(o[$0]!))" }.joined(separator: ",")) + "}"
    default: throw Failure.unsupported
    }
  }

  static func quote(_ s: String) -> String {
    var out = "\""
    for u in s.unicodeScalars {
      switch u.value {
      case 0x22: out += "\\\""
      case 0x5C: out += "\\\\"
      case 0..<0x20: out += String(format: "\\u%04x", u.value)
      default: out.unicodeScalars.append(u)
      }
    }
    return out + "\""
  }

  /// Parses text that must already be canonical; throws when it is not.
  public static func parseCanonical(_ text: String) throws -> Any {
    guard let v = try? JSONSerialization.jsonObject(with: Data(text.utf8), options: [.fragmentsAllowed]) else {
      throw Failure.notCanonical
    }
    if try canonicalJson(v) != text { throw Failure.notCanonical }
    if text.utf8.count > maxBytes { throw Failure.tooLarge }
    return v
  }

  /// Any Encodable record as plain JSON values (for canonical text and for the schema guard).
  public static func plain(_ value: some Encodable) throws -> Any {
    try JSONSerialization.jsonObject(with: JSONEncoder().encode(value), options: [.fragmentsAllowed])
  }
}
