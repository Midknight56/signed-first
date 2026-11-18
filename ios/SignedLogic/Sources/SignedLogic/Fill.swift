import Foundation

/// Fills a sentence from `shared/strings/en.json`, the same way the web does. Count forms come first:
/// `{n|line|lines}` gives the middle word when n is exactly 1, else the last. Then each plain `{name}` is replaced.
/// A name with no value stays as written, so a missing value is plain to see.
public func fillWords(_ template: String, _ vars: [String: String]) -> String {
  let counted = Rx("\\{(\\w+)\\|([^|{}]*)\\|([^|{}]*)\\}").replacing(template) { parts in
    guard let v = vars[parts[1]] else { return parts[0] }
    return Double(v) == 1 ? parts[2] : parts[3]
  }
  return Rx("\\{(\\w+)\\}").replacing(counted) { parts in vars[parts[1]] ?? parts[0] }
}

extension Rx {
  /// Replaces each match with what `with` returns for its groups (group 0 is the whole match).
  func replacing(_ s: String, with: ([String]) -> String) -> String {
    let ns = s as NSString
    var out = ""
    var last = 0
    for m in matches(s) {
      out += ns.substring(with: NSRange(location: last, length: m.range.location - last))
      let groups = (0..<m.numberOfRanges).map { m.range(at: $0).location == NSNotFound ? "" : ns.substring(with: m.range(at: $0)) }
      out += with(groups)
      last = m.range.location + m.range.length
    }
    return out + ns.substring(from: last)
  }
}
