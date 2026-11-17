import Foundation

/// Plain JSON, so schemas and answers can be checked the same way on every platform.
public enum JSONValue: Sendable, Equatable, Hashable {
  case null
  case bool(Bool)
  case number(Double)
  case string(String)
  case array([JSONValue])
  case object([String: JSONValue])

  public init(data: Data) throws {
    let any = try JSONSerialization.jsonObject(with: data, options: [.fragmentsAllowed])
    self = try JSONValue(any: any)
  }

  public init(json: String) throws {
    try self.init(data: Data(json.utf8))
  }

  public init(any: Any) throws {
    switch any {
    case is NSNull: self = .null
    case let n as NSNumber:
      // JSONSerialization gives booleans as NSNumber too; CFBoolean tells them apart.
      if CFGetTypeID(n) == CFBooleanGetTypeID() {
        self = .bool(n.boolValue)
      } else {
        self = .number(n.doubleValue)
      }
    case let s as String: self = .string(s)
    case let a as [Any]: self = .array(try a.map { try JSONValue(any: $0) })
    case let o as [String: Any]: self = .object(try o.mapValues { try JSONValue(any: $0) })
    default: throw HybridError(.badOutput, "not JSON: \(type(of: any))")
    }
  }

  public subscript(key: String) -> JSONValue? {
    if case let .object(o) = self { return o[key] }
    return nil
  }

  public var stringValue: String? {
    if case let .string(s) = self { return s }
    return nil
  }

  public var numberValue: Double? {
    if case let .number(n) = self { return n }
    return nil
  }

  public var arrayValue: [JSONValue]? {
    if case let .array(a) = self { return a }
    return nil
  }

  public var objectValue: [String: JSONValue]? {
    if case let .object(o) = self { return o }
    return nil
  }

  /// JSON Schema's type name for this value. Whole numbers also count as "integer" (see `isInteger`).
  var typeName: String {
    switch self {
    case .null: "null"
    case .bool: "boolean"
    case .number: "number"
    case .string: "string"
    case .array: "array"
    case .object: "object"
    }
  }

  var isInteger: Bool {
    if case let .number(n) = self { return n.rounded() == n && n.isFinite }
    return false
  }

  /// Compact JSON with sorted keys, used for byte counts and equality across platforms.
  public func serialized() -> String {
    switch self {
    case .null: return "null"
    case let .bool(b): return b ? "true" : "false"
    case let .number(n):
      if n.rounded() == n, abs(n) < 1e15 { return String(Int64(n)) }
      return String(n)
    case let .string(s):
      let data = (try? JSONSerialization.data(withJSONObject: s, options: [.fragmentsAllowed])) ?? Data()
      return String(decoding: data, as: UTF8.self)
    case let .array(a): return "[" + a.map { $0.serialized() }.joined(separator: ",") + "]"
    case let .object(o):
      let parts = o.keys.sorted().map { key in JSONValue.string(key).serialized() + ":" + o[key]!.serialized() }
      return "{" + parts.joined(separator: ",") + "}"
    }
  }
}
