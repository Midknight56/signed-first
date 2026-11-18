import Foundation
import HybridKit

/// One JSON file in `Application Support/local/`, kept out of phone backups. Every record is checked with the kit
/// `SchemaGuard` against its file in `shared/schemas` before it is written, and a save writes the whole file
/// atomically. Records are keyed `<kind>/<id>`; the kind names the schema (`job`, `order`, `price-item`).
final class LocalStore {
  enum StoreError: Error, Equatable {
    case schema(String, [String])
    case disk(String)
    /// The file is there but could not be read: nothing is written over it until it reads.
    case unreadable(String)
  }

  let url: URL
  private(set) var records: [String: JSONValue] = [:]
  private let guards: [String: SchemaGuard]
  /// Set when the file is there but could not be read or is damaged. Saves are refused until `load()` reads it, so a
  /// damaged file is never written over with an empty store (lane B, 18 Nov). Delete my data may still clear it.
  private(set) var loadError: String?

  init(file: String, folder: URL? = nil, guards: [String: SchemaGuard]) {
    let base = folder ?? FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0].appending(path: "local")
    url = base.appending(path: file)
    self.guards = guards
    load()
  }

  /// Reads the file. No file yet is an empty store; a file that cannot be read keeps `loadError`.
  func load() {
    guard FileManager.default.fileExists(atPath: url.path) else {
      loadError = nil
      return
    }
    do {
      guard let object = try JSONValue(data: Data(contentsOf: url)).objectValue else { throw StoreError.unreadable("not an object") }
      records = object
      loadError = nil
    } catch {
      loadError = String(describing: error)
      // A copy beside it first, so the damaged bytes survive whatever comes next. The first copy is kept.
      let copy = url.appendingPathExtension("damaged")
      if !FileManager.default.fileExists(atPath: copy.path) { try? FileManager.default.copyItem(at: url, to: copy) }
    }
  }

  func all<T: Record>(_ kind: String, as type: T.Type, prefix: String = "") -> [T] {
    let head = kind + "/" + prefix
    return records.filter { $0.key.hasPrefix(head) }.compactMap { key, value in
      guard var r = decode(value, as: type) else { return nil }
      r.id = String(key.dropFirst(kind.count + 1))
      return r
    }
  }

  func get<T: Decodable>(_ kind: String, _ id: String, as type: T.Type) -> T? {
    records["\(kind)/\(id)"].flatMap { decode($0, as: type) }
  }

  /// Checks every record against its schema, then writes them all in one file write.
  func put(_ items: [(kind: String, id: String, value: any Encodable)]) throws {
    if let loadError { throw StoreError.unreadable(loadError) }
    var next = records
    for item in items {
      let json = try encode(item.value)
      if let g = guards["\(item.kind).schema.json"] {
        let issues = g.validate(json)
        if !issues.isEmpty { throw StoreError.schema(item.kind, issues.map(\.description)) }
      }
      next["\(item.kind)/\(item.id)"] = json
    }
    try write(next)
    records = next
  }

  func remove(_ keys: [(kind: String, id: String)]) throws {
    if let loadError { throw StoreError.unreadable(loadError) }
    var next = records
    for k in keys { next.removeValue(forKey: "\(k.kind)/\(k.id)") }
    try write(next)
    records = next
  }

  /// Delete my data: the file and any damaged copy of it go.
  func clear() throws {
    loadError = nil
    records = [:]
    for file in [url, url.appendingPathExtension("damaged")] where FileManager.default.fileExists(atPath: file.path) {
      try FileManager.default.removeItem(at: file)
    }
  }

  private func write(_ next: [String: JSONValue]) throws {
    do {
      try FileManager.default.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
      try Data(JSONValue.object(next).serialized().utf8).write(to: url, options: [.atomic, .completeFileProtection])
      var folder = url.deletingLastPathComponent()
      var values = URLResourceValues()
      values.isExcludedFromBackup = true
      try folder.setResourceValues(values)
    } catch {
      throw StoreError.disk(String(describing: error))
    }
  }

  private func encode(_ value: any Encodable) throws -> JSONValue {
    let encoder = JSONEncoder()
    encoder.outputFormatting = .sortedKeys
    return try JSONValue(data: encoder.encode(value))
  }

  private func decode<T: Decodable>(_ value: JSONValue, as type: T.Type) -> T? {
    try? JSONDecoder().decode(type, from: Data(value.serialized().utf8))
  }
}
