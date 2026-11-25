import Foundation

/// The app's own collections, read from `shared/tables/collections.domain.json` and `device_only.json`, the same rules
/// web (`shared/logic/collections.ts`, `schemas.ts`) and Android (`DomainSync.kt`) use. A collection sits under the
/// workspace, or one level down under a record of a `parent` collection. `derived` fields go up as null and a cloud
/// record must hold null there. Device only field names never leave the phone, and a cloud record holding one is refused.
public struct SyncTable: Sendable, Equatable {
  public struct Collection: Sendable, Equatable {
    public var schema: String
    public var parent: [String]
    public var derived: [String]

    public init(schema: String, parent: [String] = [], derived: [String] = []) {
      self.schema = schema
      self.parent = parent
      self.derived = derived
    }
  }

  public struct TableError: LocalizedError, Equatable {
    public let reason: String
    public var errorDescription: String? { reason }
  }

  /// Where a path under `users/{uid}/` points.
  public enum Target: Sendable, Equatable {
    case workspace(id: String)
    case job(id: String)
    case app(collection: String, id: String)

    public var id: String {
      switch self {
      case let .workspace(id), let .job(id), let .app(_, id): id
      }
    }
  }

  public let collections: [String: Collection]
  public let deviceOnly: Set<String>

  public static let empty = SyncTable(checked: [:], deviceOnly: [])

  private init(checked: [String: Collection], deviceOnly: Set<String>) {
    collections = checked
    self.deviceOnly = deviceOnly
  }

  static func matches(_ text: String, _ pattern: String) -> Bool {
    text.range(of: "^" + pattern + "$", options: .regularExpression) != nil && !text.contains("\n")
  }

  public static func isRecordId(_ id: String) -> Bool { matches(id, "[A-Za-z0-9_-]{1,64}") }
  static func isCollectionName(_ name: String) -> Bool { matches(name, "[a-z][a-z_]{0,31}") }

  /// Checks the table as `checkCollectionsTable` does: names, schema file names, parents one level deep, no derived
  /// field that is also device only.
  public init(table: JSONValue, deviceOnly: JSONValue) throws {
    guard case let .object(entries) = table, case let .array(names) = deviceOnly,
          names.allSatisfy({ ($0.stringValue ?? "").isEmpty == false }),
          Set(names).count == names.count else { throw TableError(reason: "Invalid collections or device-only table") }
    let privateNames = Set(names.compactMap(\.stringValue))
    func list(_ value: JSONValue?) -> [String]?? {
      guard let value else { return .some(nil) }
      guard case let .array(items) = value else { return nil }
      let words = items.compactMap(\.stringValue)
      guard words.count == items.count, words.allSatisfy({ !$0.isEmpty }), Set(words).count == words.count else { return nil }
      return .some(words)
    }
    var out: [String: Collection] = [:]
    for (name, entry) in entries {
      guard Self.isCollectionName(name), name != "jobs", name != "workspace" else {
        throw TableError(reason: "Invalid app collection: \(name)")
      }
      guard let schema = entry["schema"]?.stringValue, Self.matches(schema, #"(?:[\w-]+/)*[\w.-]+\.schema\.json"#),
            let parent = list(entry["parent"]), let derived = list(entry["derived"]),
            parent.map({ !$0.isEmpty }) ?? true else {
        throw TableError(reason: "Invalid collection config: \(name)")
      }
      if (derived ?? []).contains(where: privateNames.contains) {
        throw TableError(reason: "Derived field is device-only: \(name)")
      }
      out[name] = Collection(schema: schema, parent: parent ?? [], derived: derived ?? [])
    }
    for name in out.keys.sorted() {
      for parent in out[name]!.parent where out[parent] == nil || !(out[parent]!.parent.isEmpty) {
        throw TableError(reason: "Invalid parent \(parent) for \(name)")
      }
    }
    self.init(checked: out, deviceOnly: privateNames)
  }

  /// Collections that sit right under the workspace.
  public var top: [String] { collections.keys.filter { collections[$0]!.parent.isEmpty }.sorted() }

  /// Collections that sit under a record of `parent`.
  public func children(of parent: String) -> [String] {
    collections.keys.filter { collections[$0]!.parent.contains(parent) }.sorted()
  }

  /// The walk for the pull and for Delete my data: the workspaces, with jobs and the top collections under each, and
  /// the nested collections under each top record.
  public var syncCollections: [SyncCollection] {
    var nested: [String: [String]] = [:]
    for name in top where !children(of: name).isEmpty { nested[name] = children(of: name) }
    return [SyncCollection("workspaces", children: ["jobs"] + top, nested: nested)]
  }

  /// `workspaces/<id>`, `workspaces/<id>/jobs/<id>`, `workspaces/<id>/<top>/<id>` or
  /// `workspaces/<id>/<top>/<id>/<child>/<id>`. Nil for anything else, a collection not in the table among them.
  public func target(_ path: String) -> Target? {
    let parts = path.split(separator: "/", omittingEmptySubsequences: false).map(String.init)
    guard parts.count >= 2, parts.count % 2 == 0, parts.count <= 6, parts[0] == "workspaces" else { return nil }
    let ids = stride(from: 1, to: parts.count, by: 2).map { parts[$0] }
    guard ids.allSatisfy(Self.isRecordId) else { return nil }
    if parts.count == 2 { return .workspace(id: parts[1]) }
    let top = parts[2]
    if parts.count == 4, top == "jobs" { return .job(id: parts[3]) }
    guard let entry = collections[top], entry.parent.isEmpty else { return nil }
    if parts.count == 4 { return .app(collection: top, id: parts[3]) }
    let child = parts[4]
    guard let nested = collections[child], nested.parent.contains(top) else { return nil }
    return .app(collection: child, id: parts[5])
  }

  /// The record as it goes up: no device only field at any depth, every derived field null.
  public func cloudBody(_ path: String, _ record: JSONValue?) -> JSONValue? {
    guard let record else { return nil }
    var clean = deviceOnly.isEmpty ? record : strip(record)
    if case let .app(collection, _)? = target(path), case var .object(o) = clean {
      for field in collections[collection]!.derived { o[field] = .null }
      clean = .object(o)
    }
    return clean
  }

  /// Why a cloud body for `path` is refused, or nil when it may go up or come down. The schema is checked by the caller.
  public func refusal(_ path: String, _ record: JSONValue?) -> String? {
    guard let target = target(path) else { return "path" }
    guard let record else { return nil }
    guard record["id"]?.stringValue == target.id else { return "id" }
    if !deviceOnly.isEmpty, holdsPrivate(record) { return "device_only" }
    if case let .app(collection, _) = target,
       collections[collection]!.derived.contains(where: { record[$0] != .null }) { return "derived" }
    return nil
  }

  /// The device only fields of a record kept on the phone, to put back over a pulled copy.
  public func localFields(_ record: JSONValue?) -> [String: JSONValue] {
    guard case let .object(o)? = record else { return [:] }
    return o.filter { deviceOnly.contains($0.key) }
  }

  /// The values to check before a send, from device only fields at any depth in the saved app rows.
  public func storedPersonalValues(_ records: some Sequence<JSONValue>) -> [String] {
    guard !deviceOnly.isEmpty else { return [] }
    var values: Set<String> = []
    func addString(_ value: JSONValue) {
      guard let string = value.stringValue else { return }
      let text = string.trimmingCharacters(in: .whitespacesAndNewlines)
      if text.utf16.count >= 2 { values.insert(text) }
    }
    func collect(_ value: JSONValue) {
      switch value {
      case let .object(fields):
        for (name, field) in fields {
          if deviceOnly.contains(name) {
            if case let .array(items) = field { items.forEach(addString) } else { addString(field) }
          }
          collect(field)
        }
      case let .array(items): items.forEach(collect)
      default: break
      }
    }
    records.forEach(collect)
    return Array(values)
  }

  private func strip(_ value: JSONValue) -> JSONValue {
    switch value {
    case let .array(items): .array(items.map(strip))
    case let .object(o): .object(o.filter { !deviceOnly.contains($0.key) }.mapValues(strip))
    default: value
    }
  }

  private func holdsPrivate(_ value: JSONValue) -> Bool {
    switch value {
    case let .array(items): items.contains(where: holdsPrivate)
    case let .object(o): o.contains { deviceOnly.contains($0.key) || holdsPrivate($0.value) }
    default: false
    }
  }
}
