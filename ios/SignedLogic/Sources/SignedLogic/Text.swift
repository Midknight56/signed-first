import Foundation

// Small helpers so the Swift port reads text the way the JavaScript one does (spec 6.3, 6.4).

/// A regular expression compiled once. ICU reads the same pattern words as JavaScript's `u` flag; `\d` is written
/// `[0-9]` in every pattern because ICU's `\d` also matches digits of other scripts.
struct Rx: @unchecked Sendable {
  let re: NSRegularExpression

  init(_ pattern: String, caseBlind: Bool = false) {
    re = try! NSRegularExpression(pattern: pattern, options: caseBlind ? [.caseInsensitive] : [])
  }

  func matches(_ s: String) -> [NSTextCheckingResult] {
    re.matches(in: s, range: NSRange(s.startIndex..., in: s))
  }

  func values(in s: String) -> [String] {
    let text = s as NSString
    return matches(s).map { text.substring(with: $0.range) }
  }

  func test(_ s: String) -> Bool { re.firstMatch(in: s, range: NSRange(s.startIndex..., in: s)) != nil }

  func replace(_ s: String, with to: String) -> String {
    re.stringByReplacingMatches(in: s, range: NSRange(s.startIndex..., in: s), withTemplate: NSRegularExpression.escapedTemplate(for: to))
  }

  func split(_ s: String) -> [String] {
    let text = s as NSString
    var start = 0
    var parts: [String] = []
    for match in matches(s) {
      parts.append(text.substring(with: NSRange(location: start, length: match.range.location - start)))
      start = NSMaxRange(match.range)
    }
    parts.append(text.substring(from: start))
    return parts
  }

  static func group(_ m: NSTextCheckingResult, _ name: String, in s: String) -> String? {
    let r = m.range(withName: name)
    guard r.location != NSNotFound, let range = Range(r, in: s) else { return nil }
    return String(s[range])
  }
}

enum Text {
  /// JavaScript's white space set, for `trim()` and `\s`.
  static func isSpace(_ u: Unicode.Scalar) -> Bool {
    switch u.value {
    case 0x09...0x0D, 0x20, 0xA0, 0x1680, 0x2000...0x200A, 0x2028, 0x2029, 0x202F, 0x205F, 0x3000, 0xFEFF: true
    default: false
    }
  }

  static func trim(_ s: String) -> String {
    var v = Substring(s).unicodeScalars
    while let f = v.first, isSpace(f) { v.removeFirst() }
    while let l = v.last, isSpace(l) { v.removeLast() }
    return String(v)
  }

  static func trimStart(_ s: String) -> String {
    var v = Substring(s).unicodeScalars
    while let f = v.first, isSpace(f) { v.removeFirst() }
    return String(v)
  }

  static func isLetter(_ u: Unicode.Scalar) -> Bool {
    switch u.properties.generalCategory {
    case .uppercaseLetter, .lowercaseLetter, .titlecaseLetter, .modifierLetter, .otherLetter: true
    default: false
    }
  }

  static func isNumber(_ u: Unicode.Scalar) -> Bool {
    switch u.properties.generalCategory {
    case .decimalNumber, .letterNumber, .otherNumber: true
    default: false
    }
  }

  static func isMark(_ u: Unicode.Scalar) -> Bool {
    switch u.properties.generalCategory {
    case .nonspacingMark, .spacingMark, .enclosingMark: true
    default: false
    }
  }

  /// Each run of white space becomes one space.
  static func collapseSpaces(_ s: String) -> String {
    var out = String.UnicodeScalarView()
    var inRun = false
    for u in s.unicodeScalars {
      if isSpace(u) {
        if !inRun { out.append(" ") }
        inRun = true
      } else {
        out.append(u)
        inRun = false
      }
    }
    return String(out)
  }

  /// Code points, the way `[...s].length` counts in JavaScript.
  static func count(_ s: String) -> Int { s.unicodeScalars.count }

  /// Exact search on the scalars, with no Unicode equivalence (JavaScript's `includes`).
  static func containsExact(_ hay: String, _ needle: String) -> Bool {
    let h = Array(hay.unicodeScalars), n = Array(needle.unicodeScalars)
    if n.isEmpty { return true }
    if n.count > h.count { return false }
    for i in 0...(h.count - n.count) where h[i] == n[0] && Array(h[i..<(i + n.count)]) == n { return true }
    return false
  }

  /// A pattern for a literal phrase (JavaScript's escapeRegExp).
  static func escapeRegExp(_ s: String) -> String {
    var out = ""
    for c in s {
      if ".*+?^${}()|[]\\/-".contains(c) { out.append("\\") }
      out.append(c)
    }
    return out
  }
}

/// Dates without a time zone: whole calendar days, never elapsed hours divided by 24 (spec 6.5).
enum Civil {
  static func daysInMonth(_ y: Int, _ m: Int) -> Int {
    switch m {
    case 2: (y % 4 == 0 && y % 100 != 0) || y % 400 == 0 ? 29 : 28
    case 4, 6, 9, 11: 30
    default: 31
    }
  }

  /// Days since 1970-01-01 for a real date, else nil.
  static func dayNumber(_ ymd: String) -> Int? {
    let p = ymd.split(separator: "-", omittingEmptySubsequences: false)
    guard p.count == 3, p[0].count == 4, p[1].count == 2, p[2].count == 2,
          p.allSatisfy({ $0.allSatisfy { $0.isASCII && $0.isNumber } }),
          let y = Int(p[0]), let m = Int(p[1]), let d = Int(p[2]),
          (1...12).contains(m), (1...daysInMonth(y, m)).contains(d) else { return nil }
    return fromCivil(y, m, d)
  }

  static func fromCivil(_ y0: Int, _ m: Int, _ d: Int) -> Int {
    let y = m <= 2 ? y0 - 1 : y0
    let era = (y >= 0 ? y : y - 399) / 400
    let yoe = y - era * 400
    let doy = (153 * (m + (m > 2 ? -3 : 9)) + 2) / 5 + d - 1
    let doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
    return era * 146_097 + doe - 719_468
  }

  static func toCivil(_ z0: Int) -> (y: Int, m: Int, d: Int) {
    let z = z0 + 719_468
    let era = (z >= 0 ? z : z - 146_096) / 146_097
    let doe = z - era * 146_097
    let yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
    let mp = (5 * doy + 2) / 153
    let d = doy - (153 * mp + 2) / 5 + 1
    let m = mp < 10 ? mp + 3 : mp - 9
    return (yoe + era * 400 + (m <= 2 ? 1 : 0), m, d)
  }
}
