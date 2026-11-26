import Foundation
import FoundationModels

/// One reason a value broke its schema, with the JSON path to it.
public struct SchemaIssue: Sendable, Equatable, CustomStringConvertible {
  public var path: String
  public var message: String

  public var description: String { "\(path.isEmpty ? "(root)" : path): \(message)" }
}

public struct DeviceRepairFailure: Error {
  public let issues: [SchemaIssue]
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

  /// Repairs a parsed device answer and validates the result against the full schema.
  public func salvageDeviceAnswer(_ raw: JSONValue, retype: DeviceValueReader? = nil)
    -> Result<(value: JSONValue, leftOut: [LeftOut]), DeviceRepairFailure> {
    let typed = retype.map { retypeStrings(raw, at: "", using: $0) } ?? raw
    if let repaired = repair([rootNode], value: typed, raw: raw, at: "") {
      return .success(repaired)
    }
    return .failure(DeviceRepairFailure(issues: validate(typed)))
  }

  /// Reads eligible top-level text fields from lines. Returns nil when no eligible label was found.
  public func salvageDeviceLines(_ text: String, labels: [String: [String]], retype: DeviceValueReader? = nil)
    -> Result<(value: JSONValue, leftOut: [LeftOut]), DeviceRepairFailure>? {
    let fields = lineFields()
    var names: [String: Set<String>] = [:]
    func normalized(_ label: String) -> String { label.filter { $0 != " " && $0 != "\t" }.lowercased() }
    func addLabel(_ label: String, for key: String) {
      let name = normalized(label)
      if !name.isEmpty { names[name, default: []].insert(key) }
    }
    for (key, field) in fields {
      addLabel(key, for: key)
      if field.eligible {
        for label in labels[key] ?? [] { addLabel(label, for: key) }
      }
    }

    var values: [String: [String]] = [:]
    for line in text.split(whereSeparator: { $0 == "\n" || $0 == "\r" || $0 == "\r\n" }) {
      guard let colon = line.firstIndex(of: ":"),
            let keys = names[normalized(String(line[..<colon]))], keys.count == 1,
            let key = keys.first, fields[key]?.eligible == true else { continue }
      let value = line[line.index(after: colon)...].trimmingCharacters(in: .whitespacesAndNewlines)
      if values[key]?.contains(value) != true { values[key, default: []].append(value) }
    }
    guard !values.isEmpty else { return nil }

    var answer: [String: JSONValue] = [:]
    var conflicts: [String: JSONValue] = [:]
    for (key, values) in values {
      let nullable = fields[key]?.nullable == true
      if values.count == 1, let value = values.first {
        answer[key] = nullable && value == "null" ? .null : .string(value)
      } else {
        answer[key] = nullable ? .null : .string("")
        conflicts[Self.childPath("", key)] = .array(values.map(JSONValue.string))
      }
    }
    let originals = conflicts
    let reader: DeviceValueReader? = retype.map { read in
      { @Sendable path, text in originals[path] == nil ? read(path, text) : nil }
    }
    return salvageDeviceAnswer(.object(answer), retype: reader).map { value, leftOut in
      let entries = originals.sorted(by: { $0.key < $1.key }).map { LeftOut(path: $0.key, raw: $0.value) }
      return (value, leftOut.filter { originals[$0.path] == nil } + entries)
    }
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

  // MARK: Device answer repair

  private struct Node: Hashable {
    let schema: JSONValue
    let root: JSONValue

    func child(_ schema: JSONValue) -> Node { Node(schema: schema, root: root) }
  }

  private typealias Repair = (value: JSONValue, leftOut: [LeftOut])
  private var rootNode: Node { Node(schema: schema, root: schema) }

  private static func childPath(_ path: String, _ key: String) -> String {
    path + "/" + key.replacingOccurrences(of: "~", with: "~0").replacingOccurrences(of: "/", with: "~1")
  }

  private func retypeStrings(_ value: JSONValue, at path: String, using read: DeviceValueReader) -> JSONValue {
    switch value {
    case let .string(text):
      switch read(path, text) {
      case let .string(typed): return .string(typed)
      case let .number(typed) where typed.isFinite: return .number(typed)
      default: return value
      }
    case let .array(items):
      return .array(items.enumerated().map { retypeStrings($0.element, at: "\(path)/\($0.offset)", using: read) })
    case let .object(fields):
      return .object(Dictionary(uniqueKeysWithValues: fields.map { key, item in
        (key, key == "quote" ? item : retypeStrings(item, at: Self.childPath(path, key), using: read))
      }))
    default:
      return value
    }
  }

  private func fits(_ nodes: [Node], _ value: JSONValue) -> Bool {
    nodes.allSatisfy { passes(value, $0.schema, $0.root, "") }
  }

  private func repair(_ nodes: [Node], value: JSONValue, raw: JSONValue, at path: String, field: Bool = false) -> Repair? {
    if fits(nodes, value) { return (value, []) }
    var best: Repair?
    var ambiguous = false
    if value.objectValue != nil || value.arrayValue != nil {
      visitShapes(nodes, for: value) { shape in
        guard let candidate = repairStructure(shape, value: value, raw: raw, at: path),
              fits(shape, candidate.value) else { return false }
        if let previous = best, previous.leftOut.count <= candidate.leftOut.count {
          if previous.leftOut.count == candidate.leftOut.count && previous.value != candidate.value { ambiguous = true }
        } else {
          best = candidate
          ambiguous = false
        }
        return false
      }
    }
    if let best, !ambiguous { return best }
    if field && fits(nodes, .null) { return (.null, [LeftOut(path: path, raw: raw)]) }
    return nil
  }

  private func repairStructure(_ nodes: [Node], value: JSONValue, raw: JSONValue, at path: String) -> Repair? {
    var leftOut: [LeftOut] = []
    if let items = value.arrayValue, let originals = raw.arrayValue {
      let itemNodes = nodes.compactMap { node in node.schema["items"].map(node.child) }
      var kept: [JSONValue] = []
      for (index, item) in items.enumerated() {
        let at = "\(path)/\(index)"
        if let candidate = repair(itemNodes, value: item, raw: originals[index], at: at) {
          kept.append(candidate.value)
          leftOut += candidate.leftOut
        } else {
          leftOut.append(LeftOut(path: at, raw: originals[index]))
        }
      }
      return (.array(kept), leftOut)
    }

    guard let fields = value.objectValue, let originals = raw.objectValue else { return nil }
    let objects = nodes.map { node in
      (node: node, properties: node.schema["properties"]?.objectValue ?? [:], extra: node.schema["additionalProperties"])
    }
    let fact = objects.contains { $0.properties["value"] != nil } && objects.contains { $0.properties["quote"] != nil }
    var kept: [String: JSONValue] = [:]
    for (key, item) in fields.sorted(by: { $0.key < $1.key }) {
      guard let original = originals[key] else { return nil }
      let at = Self.childPath(path, key)
      if objects.contains(where: { $0.extra == .bool(false) && $0.properties[key] == nil }) {
        leftOut.append(LeftOut(path: at, raw: original))
        continue
      }
      // Keep a fact intact so its value and quote are checked together.
      if fact {
        kept[key] = item
        continue
      }
      let fieldNodes = objects.compactMap { ($0.properties[key] ?? $0.extra).map($0.node.child) }
      guard let candidate = repair(fieldNodes, value: item, raw: original, at: at, field: true) else { return nil }
      kept[key] = candidate.value
      leftOut += candidate.leftOut
    }
    return (.object(kept), leftOut)
  }

  /// Visits one shape per combination of schema alternatives. The visitor can stop on the first match.
  @discardableResult
  private func visitShapes(
    _ pending: [Node], for value: JSONValue, active: [Node] = [], matchConditions: Bool = true,
    visit: ([Node]) -> Bool
  ) -> Bool {
    guard let node = pending.first else { return visit(active) }
    var next = Array(pending.dropFirst())
    guard let fields = node.schema.objectValue else {
      return node.schema == .bool(true) &&
        visitShapes(next, for: value, active: active, matchConditions: matchConditions, visit: visit)
    }
    if let type = fields["type"], !matches(value, declaredType: type, nullable: fields["nullable"] == .bool(true)) {
      return false
    }
    if let ref = fields["$ref"]?.stringValue {
      guard let (schema, root) = lookup(ref, root: node.root) else { return false }
      next.append(Node(schema: schema, root: root))
    }
    next += (fields["allOf"]?.arrayValue ?? []).map(node.child)
    var conditions: [JSONValue] = [.bool(true)]
    if let condition = fields["if"] {
      let yes = fields["then"] ?? .bool(true)
      let no = fields["else"] ?? .bool(true)
      conditions = matchConditions ? [passes(value, condition, node.root, "") ? yes : no] : [yes, no]
    }
    let any = fields["anyOf"]?.arrayValue ?? [.bool(true)]
    let one = fields["oneOf"]?.arrayValue ?? [.bool(true)]
    for condition in conditions {
      for a in any {
        for o in one {
          let branches = [condition, a, o].filter { $0 != .bool(true) }.map(node.child)
          if visitShapes(next + branches, for: value, active: active + [node], matchConditions: matchConditions, visit: visit) {
            return true
          }
        }
      }
    }
    return false
  }

  private struct LineField {
    var text = false
    var other = false
    var nullable = false
    var eligible: Bool { text && !other }
  }

  private func lineFields() -> [String: LineField] {
    var fields: [String: LineField] = [:]
    visitShapes([rootNode], for: .object([:]), matchConditions: false) { shape in
      var properties: [String: [Node]] = [:]
      for node in shape {
        for (key, property) in node.schema["properties"]?.objectValue ?? [:] {
          properties[key, default: []].append(node.child(property))
        }
      }
      for (key, nodes) in properties {
        func hasShape(_ value: JSONValue) -> Bool {
          visitShapes(nodes, for: value, matchConditions: false) { _ in true }
        }
        var field = fields[key, default: LineField()]
        field.text = field.text || hasShape(.string(""))
        field.other = field.other || [.number(0), .bool(false), .array([]), .object([:])].contains(where: hasShape)
        field.nullable = field.nullable || fits(nodes, .null)
        fields[key] = field
      }
      return false
    }
    return fields
  }

  // MARK: JSON answer parsing

  private static let answerFence = try! NSRegularExpression(pattern: #"```[A-Za-z]*[ \t]*\r?\n?([\s\S]*?)(?:```|$)"#)

  func parseAnswer(_ text: String) -> JSONValue? {
    let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
    let value: JSONValue
    if let parsed = Self.readJSON(trimmed) {
      value = parsed.value
    } else {
      guard let fence = Self.answerFence.firstMatch(in: trimmed, range: NSRange(trimmed.startIndex..., in: trimmed)),
            let content = Range(fence.range(at: 1), in: trimmed),
            let parsed = Self.readJSON(String(trimmed[content])) else { return nil }
      value = parsed.value
    }
    if value.arrayValue != nil, let field = singleListField() { return .object([field: value]) }
    return value
  }

  static func isJSONWhitespace(_ byte: UInt8) -> Bool {
    byte == 32 || byte == 9 || byte == 13 || byte == 10
  }

  /// Foundation accepts trailing commas. Check those while tracking the delimiters eligible for closure.
  static func readJSON(_ text: String, closingObjects: Bool = false) -> (text: String, value: JSONValue)? {
    let object = UInt8(ascii: "{")
    let list = UInt8(ascii: "[")
    let comma = UInt8(ascii: ",")
    let quote = UInt8(ascii: "\"")
    var open: [UInt8] = []
    var inString = false
    var escaped = false
    var last: UInt8?
    for byte in text.utf8 {
      if inString {
        if escaped { escaped = false }
        else if byte == UInt8(ascii: "\\") { escaped = true }
        else if byte == quote { inString = false }
        continue
      }
      if isJSONWhitespace(byte) { continue }
      switch byte {
      case quote: inString = true
      case object, list: open.append(byte)
      case UInt8(ascii: "}"): guard last != comma, open.popLast() == object else { return nil }
      case UInt8(ascii: "]"): guard last != comma, open.popLast() == list else { return nil }
      default: break
      }
      last = byte
    }
    guard !inString else { return nil }
    let complete: String
    if closingObjects {
      guard let last, last == quote || last == UInt8(ascii: "}") || last == UInt8(ascii: "]")
        || (48...57).contains(last) || text.hasSuffix("true") || text.hasSuffix("false") || text.hasSuffix("null"),
        !open.isEmpty, !open.contains(list) else { return nil }
      complete = text + String(repeating: "}", count: open.count)
    } else {
      guard open.isEmpty else { return nil }
      complete = text
    }
    guard let value = try? JSONValue(json: complete) else { return nil }
    return (complete, value)
  }

  private func singleListField() -> String? {
    let rootType = keyword("type", in: rootNode)?.value
    guard rootType == nil || rootType == .string("object"),
          let (properties, root) = keyword("properties", in: rootNode), let fields = properties.objectValue else { return nil }
    let lists = fields.keys.filter { key in
      guard let field = fields[key] else { return false }
      return keyword("type", in: Node(schema: field, root: root))?.value == .string("array")
    }
    guard lists.count == 1, let list = lists.first else { return nil }
    let required = keyword("required", in: rootNode)?.value.arrayValue ?? []
    return required.allSatisfy { $0 == .string(list) } && (required.count == 1 || fields.count == 1) ? list : nil
  }

  private func keyword(_ key: String, in node: Node, seen: Set<Node> = []) -> (value: JSONValue, root: JSONValue)? {
    if let value = node.schema[key] { return (value, node.root) }
    guard !seen.contains(node), let ref = node.schema["$ref"]?.stringValue,
          let (schema, root) = lookup(ref, root: node.root) else { return nil }
    return keyword(key, in: Node(schema: schema, root: root), seen: seen.union([node]))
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
      if !matches(value, types: names, nullable: s["nullable"] == .bool(true)) {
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
          isCalendarDate(year: year, month: month, day: day) else { return false }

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

  static func isCalendarDate(year: Int, month: Int, day: Int) -> Bool {
    guard (1...12).contains(month) else { return false }
    let leap = year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)
    let days = [31, leap ? 29 : 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31]
    return (1...days[month - 1]).contains(day)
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

  private func matches(_ value: JSONValue, types: [String], nullable: Bool) -> Bool {
    (nullable && value == .null) || types.contains { matches(value, type: $0) }
  }

  private func matches(_ value: JSONValue, declaredType: JSONValue, nullable: Bool) -> Bool {
    let types = declaredType.arrayValue?.compactMap(\.stringValue) ?? [declaredType.stringValue].compactMap { $0 }
    return matches(value, types: types, nullable: nullable)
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
