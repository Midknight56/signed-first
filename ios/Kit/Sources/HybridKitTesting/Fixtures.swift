#if DEBUG
// Test code only: a release build compiles this module empty, so the scripted model never ships.
import Foundation
import HybridKit

/// Loads the shared golden fixtures (`shared/fixtures/` in each app repo) so every platform runs the same cases.
public enum Fixtures {
  /// Every `*.json` file under a folder, by its path relative to that folder.
  public static func load(_ folder: URL) throws -> [String: JSONValue] {
    var result: [String: JSONValue] = [:]
    let base = folder.standardizedFileURL.path
    guard let walker = FileManager.default.enumerator(at: folder, includingPropertiesForKeys: nil) else { return [:] }
    for case let url as URL in walker where url.pathExtension == "json" {
      let path = url.standardizedFileURL.path
      let relative = path.hasPrefix(base) ? String(path.dropFirst(base.count + 1)) : url.lastPathComponent
      result[relative] = try JSONValue(data: Data(contentsOf: url))
    }
    return result
  }

  /// A golden case: `{"input": ..., "expected": ...}`. `run` turns an input into an output; the case passes when
  /// the output's sorted JSON equals the expected value's.
  public static func golden(_ cases: [String: JSONValue], run: (JSONValue) throws -> JSONValue) -> [String] {
    var failures: [String] = []
    for (name, value) in cases.sorted(by: { $0.key < $1.key }) {
      guard let input = value["input"], let expected = value["expected"] else {
        failures.append("\(name): needs input and expected")
        continue
      }
      do {
        let got = try run(input)
        if got.serialized() != expected.serialized() {
          failures.append("\(name): expected \(expected.serialized()) got \(got.serialized())")
        }
      } catch {
        failures.append("\(name): threw \(error)")
      }
    }
    return failures
  }
}
#endif
