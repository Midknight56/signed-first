import Foundation

/// The send scan's match rules, the same on web and Android: app code patterns and the person's own values.
public enum PersonalMatch {
  private static let escapedBoundary = try! NSRegularExpression(pattern: #"\\(\\|b)"#)
  private static let word = "(?-i:[A-Za-z0-9_])"
  private static let boundary = "(?:(?<!\(word))(?=\(word))|(?<=\(word))(?!\(word)))"
  private static let nonWord = try! NSRegularExpression(pattern: #"[^\p{L}\p{N}]+"#)
  private static let digitRun = try! NSRegularExpression(pattern: #"[0-9](?:[ ./-]?[0-9])*"#)

  /// An app code pattern: matched in any case, with ASCII word boundaries for `\b` on every iOS version.
  public static func code(_ pattern: String) throws -> NSRegularExpression {
    var out = ""
    var last = pattern.startIndex
    for match in escapedBoundary.matches(in: pattern, range: NSRange(pattern.startIndex..., in: pattern)) {
      let range = Range(match.range, in: pattern)!
      out += pattern[last..<range.lowerBound]
      out += pattern[range] == "\\b" ? boundary : String(pattern[range])
      last = range.upperBound
    }
    out += pattern[last...]
    return try NSRegularExpression(pattern: out, options: [.caseInsensitive])
  }

  /// An allow pattern: it must match the whole candidate, not part of it.
  public static func allow(_ pattern: String) throws -> NSRegularExpression {
    try code("\\A(?:\(pattern))\\z")
  }

  /// True when the code finds a candidate in the text that no allow pattern takes whole.
  public static func finds(_ code: NSRegularExpression, allow: [NSRegularExpression] = [], in text: String) -> Bool {
    code.matches(in: text, range: NSRange(text.startIndex..., in: text)).contains { match in
      let found = (text as NSString).substring(with: match.range)
      return !allow.contains { $0.firstMatch(in: found, range: NSRange(found.startIndex..., in: found)) != nil }
    }
  }

  /// A value counts as whole words, as a compact run of at least 5 UTF-16 units with gaps removed, or as digits: 4 or
  /// more against a whole run, 7 or more against part of a run (a single space, dot, hyphen or slash may sit between).
  public static func contains(_ value: String, in text: String) -> Bool {
    let lower = text.lowercased()
    let lowerValue = value.lowercased()
    let compact = replace(nonWord, in: lowerValue, with: "")
    guard !compact.isEmpty else { return false }
    if words(lower).contains(words(lowerValue)) { return true }
    if compact.utf16.count >= 5, replace(nonWord, in: lower, with: "").contains(compact) { return true }
    let number = digits(value)
    guard number.count >= 4 else { return false }
    return digitRun.matches(in: text, range: NSRange(text.startIndex..., in: text)).contains { match in
      let run = digits((text as NSString).substring(with: match.range))
      return run == number || (number.count >= 7 && run.contains(number))
    }
  }

  private static func replace(_ regex: NSRegularExpression, in text: String, with value: String) -> String {
    regex.stringByReplacingMatches(in: text, range: NSRange(text.startIndex..., in: text), withTemplate: value)
  }

  private static func words(_ lower: String) -> String {
    " " + replace(nonWord, in: lower, with: " ").trimmingCharacters(in: .whitespaces) + " "
  }

  private static func digits(_ text: String) -> String {
    String(text.unicodeScalars.filter { ("0"..."9").contains($0) })
  }
}
