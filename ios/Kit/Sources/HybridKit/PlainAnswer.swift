import Foundation

/// Removes common Markdown marks from a model's own words for display. Keep source quotes and photo text exact.
public func plainAnswer(_ text: String) -> String {
  text.components(separatedBy: "\n").compactMap { line in
    guard answerFence.firstMatch(in: line, range: NSRange(line.startIndex..., in: line)) == nil else { return nil }
    return answerReplacements.reduce(line) { line, step in
      step.pattern.stringByReplacingMatches(in: line, range: NSRange(line.startIndex..., in: line), withTemplate: step.template)
    }
  }.joined(separator: "\n")
}

private let answerFence = try! NSRegularExpression(pattern: #"^\s*```"#)

// Order matches the web and Android kits. The emphasis boundaries use the same ASCII word characters.
private let answerReplacements: [(pattern: NSRegularExpression, template: String)] = [
  (#"^\s{0,3}#{1,6}\s+"#, ""),
  (#"^\s*>\s?"#, ""),
  (#"^(\s*)[*+-]\s+"#, "$1• "),
  (#"\[([^\]]+)\]\([^)\s]+\)"#, "$1"),
  (#"`([^`]+)`"#, "$1"),
  (#"(\*\*\*|___)(\S(?:.*?\S)??)\1"#, "$2"),
  (#"(\*\*|__)(\S(?:.*?\S)??)\1"#, "$2"),
  (#"~~(\S(?:.*?\S)??)~~"#, "$1"),
  (#"(^|[^A-Za-z0-9_*])\*(\S(?:[^*]*?\S)?)\*(?![A-Za-z0-9_*])"#, "$1$2"),
  (#"(^|[^A-Za-z0-9_])_(\S(?:[^_]*?\S)?)_(?![A-Za-z0-9_])"#, "$1$2"),
].map { (try! NSRegularExpression(pattern: $0.0), $0.1) }
