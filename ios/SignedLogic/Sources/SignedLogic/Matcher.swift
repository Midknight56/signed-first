import Foundation

public struct MatchQuery: Sendable {
  public var kind: ItemKind
  public var currency: Currency
  public var trade: Trade?
  public var unit: Unit?
  /// Only for the second reader's covered test: no trade and unit filter, never a price.
  public var lookup: Bool

  public init(kind: ItemKind, currency: Currency, trade: Trade? = nil, unit: Unit? = nil, lookup: Bool = false) {
    self.kind = kind
    self.currency = currency
    self.trade = trade
    self.unit = unit
    self.lookup = lookup
  }
}

public struct MatchResult: Sendable {
  public var item: PriceItem?
  public var tied: [PriceItem]
  /// Text matches in another trade or unit: offered in the picker, never an automatic price.
  public var suggestions: [PriceItem]
}

/// Ties a line's words to the contractor's price book (spec 6.3). No model sees or sets a price.
public struct Matcher: Sendable {
  private let stop: Set<String>

  public init(rules: Rules) { stop = rules.stopwords }

  static func singular(_ w: String) -> String {
    for suffix in ["ches", "shes", "xes", "sses", "zes"] where w.hasSuffix(suffix) { return String(w.dropLast(2)) }
    if w.utf16.count > 3, w.hasSuffix("s"), !w.hasSuffix("ss") { return String(w.dropLast()) }
    return w
  }

  public func tokens(_ text: String) -> [String] {
    var plain = String.UnicodeScalarView()
    for u in text.lowercased().decomposedStringWithCompatibilityMapping.unicodeScalars where !Text.isMark(u) {
      plain.append(Text.isLetter(u) || Text.isNumber(u) ? u : " ")
    }
    return String(plain).split(separator: " ", omittingEmptySubsequences: true).map(String.init)
      .filter { !stop.contains($0) }.map(Self.singular)
  }

  private struct Score { var matched: Int; var length: Int }

  private func better(_ a: Score, than b: Score?) -> Bool {
    guard let b else { return true }
    return a.matched > b.matched || (a.matched == b.matched && a.length > b.length)
  }

  private func score(_ item: PriceItem, _ text: Set<String>) -> Score? {
    var best: Score?
    let name = tokens(item.name)
    if !name.isEmpty {
      let found = name.filter(text.contains).count
      if found * 4 >= name.count * 3 {
        let s = Score(matched: found, length: name.count)
        if better(s, than: best) { best = s }
      }
    }
    for alias in item.aliases ?? [] {
      let a = tokens(alias)
      if !a.isEmpty, a.allSatisfy(text.contains) {
        let s = Score(matched: a.count, length: a.count)
        if better(s, than: best) { best = s }
      }
    }
    return best
  }

  private func rankAll(_ text: Set<String>, _ items: [PriceItem]) -> (winner: PriceItem?, tied: [PriceItem]) {
    var top: Score?
    var leaders: [PriceItem] = []
    for item in items {
      guard let s = score(item, text) else { continue }
      if better(s, than: top) {
        top = s
        leaders = [item]
      } else if let t = top, s.matched == t.matched, s.length == t.length {
        leaders.append(item)
      }
    }
    return leaders.count == 1 ? (leaders[0], []) : (nil, leaders)
  }

  public func match(_ text: String, items: [PriceItem], query q: MatchQuery) -> MatchResult {
    let t = Set(tokens(text))
    if t.isEmpty { return MatchResult(item: nil, tied: [], suggestions: []) }
    let sameKind = items.filter { $0.kind == q.kind && ($0.currency ?? q.currency) == q.currency }
    if q.lookup {
      let r = rankAll(t, sameKind)
      return MatchResult(item: r.winner, tied: r.tied, suggestions: [])
    }
    func fits(_ i: PriceItem) -> Bool {
      (q.unit == nil || i.unit == q.unit) && (q.kind == .material || q.trade == nil || i.trade == q.trade)
    }
    let r = rankAll(t, sameKind.filter(fits))
    let elsewhere = rankAll(t, sameKind.filter { !fits($0) })
    let suggestions: [PriceItem] = r.winner != nil ? [] : (elsewhere.winner.map { [$0] } ?? elsewhere.tied)
    return MatchResult(item: r.winner, tied: r.tied, suggestions: suggestions)
  }
}
