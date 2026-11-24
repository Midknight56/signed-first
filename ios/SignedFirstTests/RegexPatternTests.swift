import Foundation
import Testing

/// Every regular expression written as a literal in the iPhone code compiles at run time. NSRegularExpression,
/// `.regularExpression` and `Regex(_:)` take the pattern as a string, so a flag or group the engine rejects shows only
/// when that line runs. A pattern built at run time is counted, not compiled.
struct RegexPatternTests {
  static let iosRoot = URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent()

  /// A call whose first argument is a pattern. `range(of:)` and `replacingOccurrences(of:)` count only with
  /// `.regularExpression` on the same call.
  nonisolated(unsafe) static let call = #/NSRegularExpression\(pattern:\s*|try!? Regex\(\s*|\bregex\(\s*|(?:range|replacingOccurrences)\(of:\s*/#

  struct Found {
    var compiled = 0
    var built = 0
    var failed: [String] = []
  }

  /// The app, its logic package and the kit: tests, tools and build output are left out.
  static func sources() -> [URL] {
    let files = FileManager.default.enumerator(at: iosRoot, includingPropertiesForKeys: nil)?.compactMap { $0 as? URL } ?? []
    return files.filter { url in
      let path = url.path
      return url.pathExtension == "swift" && !path.contains("Tests/") && !path.contains("/.build/") && !path.contains("/tools/")
    }
  }

  /// The literal at the start of `text`: its pattern, or nil when it is not a one line literal or holds an
  /// interpolation (a pattern built at run time).
  static func literal(_ text: Substring) -> (pattern: String?, isLiteral: Bool) {
    if text.hasPrefix("#\"") {
      guard let end = text.dropFirst(2).range(of: "\"#") else { return (nil, false) }
      let body = String(text[text.index(text.startIndex, offsetBy: 2)..<end.lowerBound])
      return body.contains("\\#(") || joined(text[end.upperBound...]) ? (nil, true) : (body, true)
    }
    guard text.hasPrefix("\""), !text.hasPrefix("\"\"\"") else { return (nil, false) }
    var out = ""
    var i = text.index(after: text.startIndex)
    while i < text.endIndex {
      let c = text[i]
      if c == "\"" { return joined(text[text.index(after: i)...]) ? (nil, true) : (out, true) }
      if c == "\\" {
        let n = text.index(after: i)
        guard n < text.endIndex else { break }
        switch text[n] {
        case "(": return (nil, true)
        case "n": out.append("\n")
        case "t": out.append("\t")
        case "r": out.append("\r")
        case "0": out.append("\0")
        case "u":
          guard let close = text[n...].firstIndex(of: "}"),
                let value = UInt32(text[text.index(n, offsetBy: 2)..<close], radix: 16),
                let scalar = Unicode.Scalar(value) else { return (nil, false) }
          out.unicodeScalars.append(scalar)
          i = text.index(after: close)
          continue
        default: out.append(text[n])
        }
        i = text.index(after: n)
        continue
      }
      out.append(c)
      i = text.index(after: i)
    }
    return (nil, false)
  }

  /// A literal joined to more text with `+` is part of a pattern built at run time.
  static func joined(_ rest: Substring) -> Bool { rest.drop { $0 == " " }.hasPrefix("+") }

  static func scan() throws -> Found {
    var found = Found()
    for url in sources() {
      let lines = try String(contentsOf: url, encoding: .utf8).components(separatedBy: "\n")
      for (number, line) in lines.enumerated() {
        let call = lines[number..<min(number + 3, lines.count)].joined(separator: " ")
        for match in line.matches(of: Self.call) {
          let name = String(match.output)
          if name.hasPrefix("range") || name.hasPrefix("replacing") {
            guard call[match.range.lowerBound...].prefix(240).contains(".regularExpression") else { continue }
          }
          let (pattern, isLiteral) = literal(line[match.range.upperBound...])
          guard isLiteral, let pattern else { found.built += 1; continue }
          let place = "\(url.path.replacingOccurrences(of: iosRoot.path + "/", with: "")):\(number + 1)"
          do {
            if name.contains("Regex(") { _ = try Regex(pattern) } else { _ = try NSRegularExpression(pattern: pattern) }
            found.compiled += 1
          } catch {
            found.failed.append("\(place) \(pattern)")
          }
        }
      }
    }
    return found
  }

  @Test func everyLiteralPatternCompiles() throws {
    let found = try Self.scan()
    #expect(found.compiled > 0)
    #expect(found.failed == [], "\(found.failed.count) of \(found.compiled + found.failed.count) patterns do not compile")
  }
}
