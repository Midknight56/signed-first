import Foundation
import FoundationModels

/// One reason a value broke its schema, with the JSON path to it.
public struct SchemaIssue: Sendable, Equatable, CustomStringConvertible {
  public var path: String
  public var message: String

  public var description: String { "\(path.isEmpty ? "(root)" : path): \(message)" }
}

/// A small JSON Schema 2020-12 checker for the words the shared schemas use. The same files drive the web,
/// Android and iPhone checks, so a word the checker does not know is an error (see `unknownKeywords`).
public struct SchemaGuard: Sendable {
  /// The words the checker understands. Annotations are listed so they do not count as unknown.
  public static let knownKeywords: Set<String> = [
    "type", "properties", "required", "additionalProperties", "enum", "const",
    "minimum", "maximum", "exclusiveMinimum", "exclusiveMaximum",
    "minLength", "maxLength", "pattern", "format", "minItems", "maxItems", "uniqueItems", "items",
    "$ref", "$defs", "anyOf", "oneOf", "allOf", "not", "if", "then", "else",
    "$schema", "$id", "$comment", "title", "description", "default", "examples", "nullable",
  ]

  public let schema: JSONValue
  /// Loads a sibling schema file by name for a `$ref` such as "line.schema.json".
  public let resolve: @Sendable (String) -> JSONValue?

  public init(schema: JSONValue, resolve: @escaping @Sendable (String) -> JSONValue? = { _ in nil }) {
    self.schema = schema
    self.resolve = resolve
  }

  /// Loads every `*.json` file in a folder and resolves `$ref` between them by file name.
  public static func folder(_ url: URL) throws -> [String: SchemaGuard] {
    let files = try FileManager.default.contentsOfDirectory(at: url, includingPropertiesForKeys: nil)
      .filter { $0.pathExtension == "json" }
    var schemas: [String: JSONValue] = [:]
    for file in files {
      schemas[file.lastPathComponent] = try JSONValue(data: Data(contentsOf: file))
    }
    let all = schemas
    return schemas.mapValues { SchemaGuard(schema: $0, resolve: { all[$0] }) }
  }

  public func validate(_ value: JSONValue) -> [SchemaIssue] {
    var issues: [SchemaIssue] = []
    check(value, against: schema, root: schema, path: "", issues: &issues)
    return issues
  }

  public func isValid(_ value: JSONValue) -> Bool { validate(value).isEmpty }

  public func isValid(json data: Data) -> Bool {
    guard let value = try? JSONValue(data: data) else { return false }
    return isValid(value)
  }

  /// Checks a typed answer by turning it into plain JSON first.
  public func validate<T: Generable>(_ value: T) -> [SchemaIssue] {
    do {
      return validate(try JSONValue(json: value.generatedContent.jsonString))
    } catch {
      return [SchemaIssue(path: "", message: "could not read the answer as JSON")]
    }
  }

  /// Keeps the items of an array that pass `itemSchema` and reports the rest, so one bad line does not sink
  /// the others.
  public func partition(_ items: [JSONValue], itemSchema: JSONValue) -> (kept: [JSONValue], dropped: [(Int, [SchemaIssue])]) {
    var kept: [JSONValue] = []
    var dropped: [(Int, [SchemaIssue])] = []
    for (i, item) in items.enumerated() {
      var issues: [SchemaIssue] = []
      check(item, against: itemSchema, root: schema, path: "[\(i)]", issues: &issues)
      if issues.isEmpty { kept.append(item) } else { dropped.append((i, issues)) }
    }
    return (kept, dropped)
  }

  /// Every keyword in the schema that the checker does not understand, with its path.
  public static func unknownKeywords(in schema: JSONValue, path: String = "") -> [String] {
    guard case let .object(o) = schema else { return [] }
    var found: [String] = []
    for (key, sub) in o {
      if key == "properties" || key == "$defs", case let .object(children) = sub {
        for (name, child) in children { found += unknownKeywords(in: child, path: "\(path)/\(key)/\(name)") }
        continue
      }
      if !knownKeywords.contains(key) { found.append("\(path)/\(key)") }
      switch key {
      case "items", "additionalProperties", "not", "if", "then", "else":
        found += unknownKeywords(in: sub, path: "\(path)/\(key)")
      case "anyOf", "oneOf", "allOf":
        for (i, child) in (sub.arrayValue ?? []).enumerated() {
          found += unknownKeywords(in: child, path: "\(path)/\(key)/\(i)")
        }
      default: break
      }
    }
    return found.sorted()
  }

  // MARK: Checking

  private func check(_ value: JSONValue, against schema: JSONValue, root: JSONValue, path: String, issues: inout [SchemaIssue]) {
    if case let .bool(allowed) = schema {
      if !allowed { issues.append(SchemaIssue(path: path, message: "no value is allowed here")) }
      return
    }
    guard case let .object(s) = schema else { return }

    if let ref = s["$ref"]?.stringValue {
      guard let (target, targetRoot) = lookup(ref, root: root) else {
        issues.append(SchemaIssue(path: path, message: "unknown $ref \(ref)"))
        return
      }
      check(value, against: target, root: targetRoot, path: path, issues: &issues)
    }

    if let type = s["type"] {
      let names = type.arrayValue?.compactMap(\.stringValue) ?? [type.stringValue].compactMap { $0 }
      let nullable = s["nullable"] == .bool(true) && value == .null
      if !nullable, !names.contains(where: { matches(value, type: $0) }) {
        issues.append(SchemaIssue(path: path, message: "expected \(names.joined(separator: " or ")), got \(value.typeName)"))
        return
      }
    }

    if let options = s["enum"]?.arrayValue, !options.contains(where: { same($0, value) }) {
      issues.append(SchemaIssue(path: path, message: "not one of the allowed values"))
    }
    if let constant = s["const"], !same(constant, value) {
      issues.append(SchemaIssue(path: path, message: "must equal \(constant.serialized())"))
    }

    switch value {
    case let .number(n): checkNumber(n, s, path, &issues)
    case let .string(text): checkString(text, s, path, &issues)
    case let .array(items): checkArray(items, s, root, path, &issues)
    case let .object(fields): checkObject(fields, s, root, path, &issues)
    default: break
    }

    if let all = s["allOf"]?.arrayValue {
      for sub in all { check(value, against: sub, root: root, path: path, issues: &issues) }
    }
    if let any = s["anyOf"]?.arrayValue {
      let passes = any.contains { sub in
        var local: [SchemaIssue] = []
        check(value, against: sub, root: root, path: path, issues: &local)
        return local.isEmpty
      }
      if !passes { issues.append(SchemaIssue(path: path, message: "matches none of anyOf")) }
    }
    if let not = s["not"], passes(value, not, root, path) {
      issues.append(SchemaIssue(path: path, message: "matches the not schema"))
    }
    // if/then/else: the value is checked against then when it fits if, else against else.
    if let condition = s["if"] {
      if let branch = passes(value, condition, root, path) ? s["then"] : s["else"] {
        check(value, against: branch, root: root, path: path, issues: &issues)
      }
    }
    if let one = s["oneOf"]?.arrayValue {
      let count = one.filter { sub in
        var local: [SchemaIssue] = []
        check(value, against: sub, root: root, path: path, issues: &local)
        return local.isEmpty
      }.count
      if count != 1 { issues.append(SchemaIssue(path: path, message: "matches \(count) of oneOf, needs exactly 1")) }
    }
  }

  private func passes(_ value: JSONValue, _ schema: JSONValue, _ root: JSONValue, _ path: String) -> Bool {
    var local: [SchemaIssue] = []
    check(value, against: schema, root: root, path: path, issues: &local)
    return local.isEmpty
  }

  private func checkNumber(_ n: Double, _ s: [String: JSONValue], _ path: String, _ issues: inout [SchemaIssue]) {
    if let min = s["minimum"]?.numberValue, n < min { issues.append(SchemaIssue(path: path, message: "below \(min)")) }
    if let max = s["maximum"]?.numberValue, n > max { issues.append(SchemaIssue(path: path, message: "above \(max)")) }
    if let min = s["exclusiveMinimum"]?.numberValue, n <= min {
      issues.append(SchemaIssue(path: path, message: "must be above \(min)"))
    }
    if let max = s["exclusiveMaximum"]?.numberValue, n >= max {
      issues.append(SchemaIssue(path: path, message: "must be below \(max)"))
    }
  }

  private func checkString(_ text: String, _ s: [String: JSONValue], _ path: String, _ issues: inout [SchemaIssue]) {
    // JSON Schema counts length in code points.
    let length = text.unicodeScalars.count
    if let min = s["minLength"]?.numberValue, Double(length) < min {
      issues.append(SchemaIssue(path: path, message: "shorter than \(Int(min))"))
    }
    if let max = s["maxLength"]?.numberValue, Double(length) > max {
      issues.append(SchemaIssue(path: path, message: "longer than \(Int(max))"))
    }
    if let pattern = s["pattern"]?.stringValue {
      if let regex = try? NSRegularExpression(pattern: pattern),
         regex.firstMatch(in: text, range: NSRange(text.startIndex..., in: text)) == nil {
        issues.append(SchemaIssue(path: path, message: "does not match \(pattern)"))
      }
    }
    if let format = s["format"]?.stringValue, !Self.matchesFormat(text, format: format) {
      issues.append(SchemaIssue(path: path, message: "must be a \(format)"))
    }
  }

  private static func matchesFormat(_ text: String, format: String) -> Bool {
    switch format {
    case "date", "date-time":
      return matchesDateFormat(text, format: format)
    case "uuid":
      let pattern = #/[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}/#
      return text.wholeMatch(of: pattern) != nil
    default:
      return true
    }
  }

  private static func matchesDateFormat(_ text: String, format: String) -> Bool {
    let datePattern = #/([0-9]{4})-([0-9]{2})-([0-9]{2})/#
    guard let date = text.prefix(10).wholeMatch(of: datePattern),
          let year = Int(date.1), let month = Int(date.2), let day = Int(date.3),
          (1...12).contains(month) else { return false }
    let leap = year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)
    let days = [31, leap ? 29 : 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31]
    guard (1...days[month - 1]).contains(day) else { return false }

    let suffix = text.dropFirst(10)
    if format == "date" { return suffix.isEmpty }
    let timePattern = #/T([0-9]{2}):([0-9]{2}):([0-9]{2})(?:\.([0-9]+))?(?:Z|[+-]([0-9]{2}):([0-9]{2}))/#
    guard let time = suffix.wholeMatch(of: timePattern),
          let hour = Int(time.1), let minute = Int(time.2), let second = Int(time.3),
          hour <= 23, minute <= 59, second <= 59, (time.4?.count ?? 0) <= 9 else { return false }
    // Android's offset date time parser allows offsets up to 18 hours.
    guard let offsetHour = time.5.flatMap({ Int($0) }),
          let offsetMinute = time.6.flatMap({ Int($0) }) else { return true } // Z
    return offsetMinute <= 59 && offsetHour * 60 + offsetMinute <= 18 * 60
  }

  private func checkArray(_ items: [JSONValue], _ s: [String: JSONValue], _ root: JSONValue, _ path: String, _ issues: inout [SchemaIssue]) {
    if let min = s["minItems"]?.numberValue, Double(items.count) < min {
      issues.append(SchemaIssue(path: path, message: "fewer than \(Int(min)) items"))
    }
    if let max = s["maxItems"]?.numberValue, Double(items.count) > max {
      issues.append(SchemaIssue(path: path, message: "more than \(Int(max)) items"))
    }
    if s["uniqueItems"] == .bool(true), Set(items.map { $0.serialized() }).count != items.count {
      issues.append(SchemaIssue(path: path, message: "items repeat"))
    }
    if let itemSchema = s["items"] {
      for (i, item) in items.enumerated() {
        check(item, against: itemSchema, root: root, path: "\(path)[\(i)]", issues: &issues)
      }
    }
  }

  private func checkObject(_ fields: [String: JSONValue], _ s: [String: JSONValue], _ root: JSONValue, _ path: String, _ issues: inout [SchemaIssue]) {
    let properties = s["properties"]?.objectValue ?? [:]
    for name in s["required"]?.arrayValue?.compactMap(\.stringValue) ?? [] where fields[name] == nil {
      issues.append(SchemaIssue(path: "\(path).\(name)", message: "is required"))
    }
    for (name, value) in fields.sorted(by: { $0.key < $1.key }) {
      if let sub = properties[name] {
        check(value, against: sub, root: root, path: "\(path).\(name)", issues: &issues)
      } else if let extra = s["additionalProperties"] {
        if extra == .bool(false) {
          issues.append(SchemaIssue(path: "\(path).\(name)", message: "is not allowed"))
        } else {
          check(value, against: extra, root: root, path: "\(path).\(name)", issues: &issues)
        }
      }
    }
  }

  private func matches(_ value: JSONValue, type: String) -> Bool {
    switch type {
    case "integer": value.isInteger
    case "number": value.numberValue != nil
    default: value.typeName == type
    }
  }

  /// JSON equality where 1 and 1.0 are the same number.
  private func same(_ a: JSONValue, _ b: JSONValue) -> Bool { a.serialized() == b.serialized() }

  private func lookup(_ ref: String, root: JSONValue) -> (JSONValue, JSONValue)? {
    if ref.hasPrefix("#") {
      return pointer(String(ref.dropFirst()), in: root).map { ($0, root) }
    }
    let parts = ref.split(separator: "#", maxSplits: 1).map(String.init)
    guard let file = resolve(parts[0]) else { return nil }
    if parts.count == 2 { return pointer(parts[1], in: file).map { ($0, file) } }
    return (file, file)
  }

  private func pointer(_ pointer: String, in root: JSONValue) -> JSONValue? {
    var node = root
    for token in pointer.split(separator: "/") {
      let key = token.replacingOccurrences(of: "~1", with: "/").replacingOccurrences(of: "~0", with: "~")
      if let next = node[key] {
        node = next
      } else if let index = Int(key), let list = node.arrayValue, index < list.count {
        node = list[index]
      } else {
        return nil
      }
    }
    return node
  }
}
