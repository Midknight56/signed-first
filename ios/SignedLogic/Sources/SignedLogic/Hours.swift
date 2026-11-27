import Foundation

public enum Stated: Equatable, Sendable { case stated(minutes: Int), none, ambiguous }

/// Stated hours in a line's source, and credit words (spec 6.2 rule 1). Code reads these words; no model does.
public struct HourReader: Sendable {
  private let expr: Rx
  private let bare = Rx(#"(?<![\p{L}\p{N}.])[0-9]+(?:\.[0-9]+)?\s*(?:\z|[,.;])"#)
  private let spokenPoint: Rx
  private let credit: Rx
  private let numberWords: [String: Int]

  public init(rules: Rules) {
    let w = rules.hours
    func alt(_ list: [String]) -> String {
      list.map(Text.escapeRegExp).sorted { $0.count > $1.count }.joined(separator: "|")
    }
    numberWords = w.numberWords
    let hour = "(?:\(alt(w.hourWords)))"
    let minute = "(?:\(alt(w.minuteWords)))"
    let per = "(?:\(alt(w.perUnit)))"
    let fraction = #"(?:(?<whole>[0-9]{1,3})\s+)?(?<top>[0-9]{1,3})/(?<bottom>[0-9]{1,3})"#
    let hourAmount = "\(fraction)|(?<hd>[0-9]{1,4}(?:\\.[0-9]{1,3})?)|(?<hw>\(alt(Array(w.numberWords.keys))))|(?<half>\(alt(w.half)))"
    expr = Rx(
      "(?<![\\p{L}\\p{N}./])(?:(?:\(hourAmount))\\s*\(hour)(?:\\s+(?<hm>[0-9]{1,4})\\s*\(minute))?|(?<md>[0-9]{1,4})\\s*\(minute))(?![\\p{L}\\p{N}])(?<per>\\s+\(per)(?![\\p{L}\\p{N}]))?",
      caseBlind: true)
    spokenPoint = Rx("(?<![\\p{L}\\p{N}])(?:[0-9]+|\(alt(Array(w.numberWords.keys))))\\s+point\\s", caseBlind: true)
    credit = Rx("(?<![\\p{L}\\p{N}])(?:\(alt(w.creditPhrases)))(?![\\p{L}\\p{N}])", caseBlind: true)
  }

  private func hoursMilli(_ m: NSTextCheckingResult, in s: String) -> Int {
    if Rx.group(m, "half", in: s) != nil { return 500 }
    if let hw = Rx.group(m, "hw", in: s) { return (numberWords[hw.lowercased()] ?? 0) * 1000 }
    let hd = Rx.group(m, "hd", in: s) ?? "0"
    let parts = hd.split(separator: ".", omittingEmptySubsequences: false).map(String.init)
    let frac = Int(String((((parts.count > 1 ? parts[1] : "") + "000")).prefix(3)))!
    return Int(parts[0])! * 1000 + frac
  }

  public func stated(_ source: String, qtyMilli: Int) -> Stated {
    let found = expr.matches(source)
    let rest = expr.replace(source, with: " ")
    if found.count > 1 || bare.test(rest) || spokenPoint.test(source) { return .ambiguous }
    guard let m = found.first else { return .none }
    var minutes: Int
    do {
      if let md = Rx.group(m, "md", in: source) {
        minutes = Int(md)!
      } else {
        if let top = Rx.group(m, "top", in: source).flatMap(Int.init),
           let bottom = Rx.group(m, "bottom", in: source).flatMap(Int.init) {
          guard bottom > 0, top < bottom else { return .ambiguous }
          let whole = Rx.group(m, "whole", in: source).flatMap(Int.init) ?? 0
          minutes = whole * 60 + (try Num.roundHalfAway(top * 60, bottom))
        } else {
          minutes = try Num.roundHalfAway(Num.mul(hoursMilli(m, in: source), 60), 1000)
        }
        if let hm = Rx.group(m, "hm", in: source) { minutes += Int(hm)! }
      }
      if Rx.group(m, "per", in: source) != nil { minutes = try Num.roundHalfAway(try Num.mul(minutes, qtyMilli), 1000) }
    } catch {
      return .ambiguous
    }
    return minutes <= 0 ? .ambiguous : .stated(minutes: minutes)
  }

  public func hasCreditPhrase(_ source: String) -> Bool {
    credit.test(source.replacingOccurrences(of: "\u{2019}", with: "'"))
  }
}
