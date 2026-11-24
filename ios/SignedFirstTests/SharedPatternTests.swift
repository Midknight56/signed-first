import Foundation
import Testing

/// The patterns RegexPatternTests does not reach: a call whose pattern starts on the next line, and every "pattern" and
/// "allow" in the shared tables and schemas.
struct SharedPatternTests {
  /// A pattern call broken across lines: `NSRegularExpression(` then `pattern:` on a later line.
  nonisolated(unsafe) static let split = #/NSRegularExpression\(\s*\n\s*pattern:\s*/#

  @Test func patternsThatStartOnTheNextLineCompile() throws {
    var compiled = 0
    var failed: [String] = []
    for url in RegexPatternTests.sources() {
      let text = try String(contentsOf: url, encoding: .utf8)
      for match in text.matches(of: Self.split) {
        let (pattern, isLiteral) = RegexPatternTests.literal(text[match.range.upperBound...])
        guard isLiteral, let pattern else { continue }
        do {
          _ = try NSRegularExpression(pattern: pattern)
          compiled += 1
        } catch {
          failed.append("\(url.lastPathComponent) \(pattern)")
        }
      }
    }
    #expect(failed == [], "\(failed.count) of \(compiled + failed.count) patterns do not compile")
  }

  @Test func everySharedPatternCompiles() throws {
    let shared = RegexPatternTests.iosRoot.deletingLastPathComponent().appending(path: "shared")
    let files = (FileManager.default.enumerator(at: shared, includingPropertiesForKeys: nil)?.compactMap { $0 as? URL } ?? [])
      .filter { $0.pathExtension == "json" }
    var compiled = 0
    var failed: [String] = []
    for file in files {
      for (key, pattern) in Self.patterns(in: try JSONSerialization.jsonObject(with: Data(contentsOf: file))) {
        do {
          _ = try NSRegularExpression(pattern: pattern)
          compiled += 1
        } catch {
          failed.append("\(file.lastPathComponent) \(key) \(pattern)")
        }
      }
    }
    #expect(compiled > 0)
    #expect(failed == [], "\(failed.count) of \(compiled + failed.count) shared patterns do not compile")
  }

  /// Every "pattern" and "allow" string in a JSON value, with its key.
  static func patterns(in json: Any) -> [(String, String)] {
    var out: [(String, String)] = []
    func walk(_ value: Any, _ key: String?) {
      if let object = value as? [String: Any] {
        for (k, v) in object { walk(v, k) }
      } else if let array = value as? [Any] {
        for v in array { walk(v, key) }
      } else if let text = value as? String, let key, key == "pattern" || key == "allow" {
        out.append((key, text))
      }
    }
    walk(json, nil)
    return out
  }
}
