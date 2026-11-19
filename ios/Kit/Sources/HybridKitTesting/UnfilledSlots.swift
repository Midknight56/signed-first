import Foundation

/// Unfilled string slots: a "{language}" that reaches a screen means a string was shown before its value was put in.
/// The same rule as web (`unfilledSlots`, layout_gate) and Android (`a11y.UnfilledSlots`).
///
/// A UI test calls it on each screen it opens, with every label and value it can read:
/// ```
/// let all = app.descendants(matching: .any).allElementsBoundByIndex
/// let texts = all.flatMap { [$0.label, ($0.value as? String) ?? "", $0.placeholderValue ?? ""] }
/// XCTAssertEqual(UnfilledSlots.faults(texts, screen: "S18 copy"), [])
/// ```
public enum UnfilledSlots {
  /// A slot: a name of letters and underscores in braces. "{a: 1}", "{}" and "{1}" are not slots.
  public static let pattern = try! NSRegularExpression(pattern: #"\{[a-zA-Z_]+\}"#)

  /// Each distinct slot in the text, in order.
  public static func find(_ text: String) -> [String] {
    var seen: [String] = []
    for m in pattern.matches(in: text, range: NSRange(text.startIndex..., in: text)) {
      if let r = Range(m.range, in: text), !seen.contains(String(text[r])) { seen.append(String(text[r])) }
    }
    return seen
  }

  /// One line per slot found in the screen's texts: `<screen>: shows the unfilled slot "{x}"`. Empty when clean.
  public static func faults(_ texts: [String], screen: String) -> [String] {
    find(texts.joined(separator: "\n")).map { "\(screen): shows the unfilled slot \"\($0)\"" }
  }
}
