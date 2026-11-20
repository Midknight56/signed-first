import FirebaseAILogic
import Foundation
import HybridKit

/// A shared JSON Schema file as the SDK's response `Schema` (Android AnswerSchema.kt answerSchemaFromText). The
/// cloud refused a bounded schema ("The specified schema produces a constraint that has too many states for
/// serving", 17 Nov), so no bound goes up as a bound: each becomes words after the description (Android ModelBounds.kt).
enum AnswerSchema {
  static func schema(from json: HybridKit.JSONValue) throws -> Schema {
    guard case let .object(root) = json, root["type"] == HybridKit.JSONValue.string("object") else { throw bad("the root is not an object") }
    return try node(json)
  }

  private static func bad(_ why: String) -> HybridError { HybridError(.badOutput, "answer schema: \(why)") }

  private static func node(_ json: HybridKit.JSONValue) throws -> Schema {
    guard case let .object(o) = json else { throw bad("a node is not an object") }
    if o["$ref"] != nil { throw bad("$ref") }
    let title = o["title"]?.stringValue
    let description = words(o)
    if let values = o["enum"] ?? o["const"].map({ .array([$0]) }) {
      guard case let .array(list) = values else { throw bad("enum is not a list") }
      let strings = try list.compactMap { v -> String? in
        if v == .null { return nil }
        guard let s = v.stringValue else { throw bad("an enum value is not a string") }
        return s
      }
      return .enumeration(values: strings, description: description, title: title, nullable: list.contains(.null))
    }
    if case let .array(options)? = o["anyOf"] ?? o["oneOf"] { return .anyOf(schemas: try options.map(node)) }
    var types: [String] = []
    switch o["type"] {
    case let .string(t)?: types = [t]
    case let .array(list)?: types = list.compactMap(\.stringValue)
    default: throw bad("no type")
    }
    let nullable = types.contains("null")
    switch types.first(where: { $0 != "null" }) {
    case "object":
      guard case let .object(props)? = o["properties"] else { return .object(properties: [:], description: description, title: title, nullable: nullable) }
      let required = o["required"]?.arrayValue?.compactMap(\.stringValue) ?? []
      let properties = try props.mapValues(node)
      let order = required.filter { props[$0] != nil } + props.keys.filter { !required.contains($0) }.sorted()
      return .object(properties: properties, optionalProperties: props.keys.filter { !required.contains($0) }.sorted(),
                     propertyOrdering: order, description: description, title: title, nullable: nullable)
    case "array":
      guard let items = o["items"] else { throw bad("an array has no items") }
      return .array(items: try node(items), description: description, title: title, nullable: nullable)
    case "string": return .string(description: description, title: title, nullable: nullable)
    case "integer": return .integer(description: description, title: title, nullable: nullable)
    case "number": return .double(description: description, title: title, nullable: nullable)
    case "boolean": return .boolean(description: description, title: title, nullable: nullable)
    default: throw bad("unknown type \(types)")
    }
  }

  /// The description, then the bounds in words, joined with "; " (Android ModelBounds.kt withoutBounds).
  static func words(_ o: [String: HybridKit.JSONValue]) -> String? {
    func n(_ key: String) -> Double? { o[key]?.numberValue }
    func f(_ v: Double) -> String { v == v.rounded() ? String(Int(v)) : String(v) }
    var text: [String] = []
    if let v = n("minLength"), v > 1 { text.append("at least \(f(v)) characters") }
    if let v = n("maxLength") { text.append("at most \(f(v)) characters") }
    if let v = n("exclusiveMinimum") { text.append("more than \(f(v))") }
    if let v = n("exclusiveMaximum") { text.append("less than \(f(v))") }
    var limits: [String] = []
    if let v = n("minimum") { limits.append("at least \(f(v))") }
    if let v = n("maximum") { limits.append("at most \(f(v))") }
    if let v = n("minItems"), v > 0 { limits.append(v == 1 ? "at least 1 item" : "at least \(f(v)) items") }
    if let v = n("maxItems") { limits.append(v == 1 ? "at most 1 item" : "at most \(f(v)) items") }
    let parts = [o["description"]?.stringValue, text.isEmpty ? nil : text.joined(separator: ", "),
                 limits.isEmpty ? nil : limits.joined(separator: ", ")].compactMap { $0 }
    return parts.isEmpty ? nil : parts.joined(separator: "; ")
  }
}
