#if DEBUG
// Test code only: a release build compiles this module empty, so the scripted model never ships.
import Foundation
import FoundationModels
import HybridKit

/// Compares a native `@Generable` type with the shared JSON Schema for the same shape. The Swift type is what the
/// model is guided by; the shared file is what the web and Android check. Both must agree on the fields, which are
/// required, their types, the allowed values and the number ranges.
public enum SchemaParity {
  /// The words compared. Text rules such as `pattern` and `maxLength` cannot be put on a Swift guide, so the shared
  /// schema may add them; the schema guard checks them after the answer comes back.
  static let compared: Set<String> = ["type", "properties", "required", "enum", "items", "minimum", "maximum", "minItems", "maxItems"]

  /// The differences, each with its JSON path. Empty means the two agree.
  public static func differences<T: Generable>(
    _ type: T.Type, shared: JSONValue, resolve: @escaping @Sendable (String) -> JSONValue? = { _ in nil }
  ) throws -> [String] {
    let native = try JSONValue(data: JSONEncoder().encode(T.generationSchema))
    var found: [String] = []
    compare(normalize(native, root: native, resolve: { _ in nil }), normalize(shared, root: shared, resolve: resolve), path: "", into: &found)
    return found
  }

  /// Words that become a bound in the schema the cloud model gets. The cloud model refused a bounded schema with HTTP
  /// 400 "The specified schema produces a constraint that has too many states for serving" (17 Nov 2026), so a type
  /// that can reach the cloud carries none; the app checks each bound after the answer against its shared schema, and
  /// may write a bound into the guide's description ("at most 8 items") so the model still knows it.
  public static let bounds: Set<String> = ["minimum", "maximum", "exclusiveMinimum", "exclusiveMaximum", "minItems", "maxItems", "minLength", "maxLength"]

  /// Every bound in a `@Generable` type's schema, each with its path. Empty means the type is safe to send to the cloud.
  public static func boundsInGuide<T: Generable>(_ type: T.Type) throws -> [String] {
    let native = try JSONValue(data: JSONEncoder().encode(T.generationSchema))
    var found: [String] = []
    func walk(_ v: JSONValue, _ path: String) {
      switch v {
      case let .object(o):
        for (k, sub) in o.sorted(by: { $0.key < $1.key }) {
          if bounds.contains(k) { found.append("\(path.isEmpty ? "(root)" : path): \(k)") } else { walk(sub, path.isEmpty ? k : "\(path)/\(k)") }
        }
      case let .array(a):
        for (i, sub) in a.enumerated() { walk(sub, "\(path)/\(i)") }
      default: break
      }
    }
    walk(native, "")
    return found
  }

  static func normalize(_ schema: JSONValue, root: JSONValue, resolve: (String) -> JSONValue?, depth: Int = 0) -> JSONValue {
    guard depth < 32, case var .object(s) = schema else { return schema }
    if let ref = s["$ref"]?.stringValue {
      let target: (JSONValue, JSONValue)?
      if ref.hasPrefix("#") {
        target = pointer(String(ref.dropFirst()), in: root).map { ($0, root) }
      } else {
        let parts = ref.split(separator: "#", maxSplits: 1).map(String.init)
        target = resolve(parts[0]).flatMap { file in
          parts.count == 2 ? pointer(parts[1], in: file).map { ($0, file) } : (file, file)
        }
      }
      if let (node, newRoot) = target {
        s.removeValue(forKey: "$ref")
        if case let .object(t) = normalize(node, root: newRoot, resolve: resolve, depth: depth + 1) {
          s.merge(t) { here, _ in here }
        }
        return normalize(.object(s), root: root, resolve: resolve, depth: depth + 1)
      }
    }
    // A nullable field is written as ["x", "null"] in the shared files and as a missing `required` entry in Swift.
    if let names = s["type"]?.arrayValue?.compactMap(\.stringValue) {
      let real = names.filter { $0 != "null" }
      if real.count == 1 { s["type"] = .string(real[0]) }
    }
    var out: [String: JSONValue] = [:]
    for (key, value) in s where compared.contains(key) {
      switch key {
      case "properties":
        out[key] = .object((value.objectValue ?? [:]).mapValues { normalize($0, root: root, resolve: resolve, depth: depth + 1) })
      case "items":
        out[key] = normalize(value, root: root, resolve: resolve, depth: depth + 1)
      case "required", "enum":
        out[key] = .array((value.arrayValue ?? []).sorted { $0.serialized() < $1.serialized() })
      default:
        out[key] = value
      }
    }
    return .object(out)
  }

  static func compare(_ a: JSONValue, _ b: JSONValue, path: String, into found: inout [String]) {
    guard case let .object(x) = a, case let .object(y) = b else {
      if a.serialized() != b.serialized() { found.append("\(path.isEmpty ? "(root)" : path): Swift \(a.serialized()) shared \(b.serialized())") }
      return
    }
    for key in Set(x.keys).union(y.keys).sorted() {
      let here = path.isEmpty ? key : "\(path)/\(key)"
      switch (x[key], y[key]) {
      case let (l?, r?):
        if key == "properties", case let .object(lp) = l, case let .object(rp) = r {
          for name in Set(lp.keys).union(rp.keys).sorted() {
            switch (lp[name], rp[name]) {
            case let (pl?, pr?): compare(pl, pr, path: "\(path).\(name)", into: &found)
            case (_?, nil): found.append("\(path).\(name): only in Swift")
            case (nil, _?): found.append("\(path).\(name): only in the shared schema")
            default: break
            }
          }
        } else if key == "items" {
          compare(l, r, path: "\(path)[]", into: &found)
        } else if l.serialized() != r.serialized() {
          found.append("\(here): Swift \(l.serialized()) shared \(r.serialized())")
        }
      case let (l?, nil): found.append("\(here): Swift has \(l.serialized()), shared has none")
      case let (nil, r?): found.append("\(here): shared has \(r.serialized()), Swift has none")
      default: break
      }
    }
  }

  static func pointer(_ pointer: String, in root: JSONValue) -> JSONValue? {
    var node = root
    for token in pointer.split(separator: "/") {
      guard let next = node[token.replacingOccurrences(of: "~1", with: "/").replacingOccurrences(of: "~0", with: "~")] else { return nil }
      node = next
    }
    return node
  }
}
#endif
