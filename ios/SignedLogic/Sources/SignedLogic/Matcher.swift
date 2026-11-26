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
  private let materialNumbers: [String: Int]
  private let supplyVerbs: Set<String>

  public init(rules: Rules) {
    stop = rules.stopwords
    materialNumbers = rules.hours.numberWords.merging([
      "thirteen": 13, "fourteen": 14, "fifteen": 15, "sixteen": 16, "seventeen": 17, "eighteen": 18, "nineteen": 19,
      "twenty": 20, "thirty": 30, "forty": 40, "fifty": 50, "sixty": 60, "seventy": 70, "eighty": 80, "ninety": 90,
    ]) { _, extra in extra }
    supplyVerbs = rules.supplyWords.union(["have", "has", "own", "owns", "got"])
  }

  private static let quantityToken = Rx(#"\r?\n|[0-9]+(?:\.[0-9]+)?|[\p{L}\p{M}\p{N}]+|[^\t-\r\uFEFF\p{Z}]"#)
  private static let quantityPart = Rx(#"[,;!?\r\n]|(?<![0-9])\.|\.(?![0-9])"#)
  private static let afterCount = Set(["and", "or", "for", "from"])

  private static func quantityTokens(_ text: String) -> [String] {
    quantityToken.values(in: text.lowercased())
  }

  private func smallNumber(at index: Int, in words: [String]) -> (value: Int, end: Int) {
    guard words.indices.contains(index), let value = materialNumbers[words[index]], value != 0 else { return (0, index) }
    let next = words.indices.contains(index + 1) && words[index + 1] == "-" ? index + 2 : index + 1
    if value >= 20, words.indices.contains(next), let ones = materialNumbers[words[next]], (1...9).contains(ones) {
      return (value + ones, next + 1)
    }
    return (value, index + 1)
  }

  private func count(at index: Int, in words: [String]) -> (qty: Int?, end: Int) {
    var (value, end) = smallNumber(at: index, in: words)
    if value == 0 { return (Num.parseQtyMilli(words[index]), index + 1) }
    var total = 0
    for (unit, scale) in [("thousand", 1000), ("hundred", 100)] {
      guard (1...9).contains(value), words.indices.contains(end), words[end] == unit else { continue }
      total += value * scale
      end += 1
      let afterAnd = words.indices.contains(end) && words[end] == "and" ? end + 1 : end
      let next = smallNumber(at: afterAnd, in: words)
      if next.value == 0 { return (total * 1000, end) }
      (value, end) = next
    }
    return ((total + value) * 1000, end)
  }

  private static func names(_ name: [String], at index: Int, in words: [String]) -> Bool {
    guard index >= 0, index + name.count <= words.count else { return false }
    return zip(name, words[index..<(index + name.count)]).allSatisfy {
      $0.utf16.elementsEqual(singular($1).utf16)
    }
  }

  /// A client material count comes from the note. A count attached to the work itself does not supply a material count.
  func materialQuantity(in ask: String, source: String, workQty: Int?, names: [String], modelQty: Int) -> Int {
    let candidates = names.map { Self.quantityTokens($0).map(Self.singular) }.filter { !$0.isEmpty }
    let sourceWords = Self.quantityTokens(source)
    let askText = ask as NSString
    var endOfLastPart = 0
    var stated: Set<Int> = [], supplied: Set<Int> = [], adjacent: Set<Int> = []
    let separators = Self.quantityPart.matches(ask).map(\.range) + [NSRange(location: askText.length, length: 0)]
    for separator in separators {
      let part = askText.substring(with: NSRange(location: endOfLastPart, length: separator.location - endOfLastPart))
      endOfLastPart = NSMaxRange(separator)
      let words = Self.quantityTokens(part)
      var at = 0
      while at < words.count {
        let (quantity, end) = count(at: at, in: words)
        guard let qty = quantity, qty <= 9_999_000 else { at += 1; continue }
        for name in candidates {
          let beforeName = Self.names(name, at: end, in: words)
          // A trailing number can confirm the answer. Keep it with the next item if one follows.
          let afterName = qty == modelQty && (end == words.count || Self.afterCount.contains(words[end])) &&
            Self.names(name, at: at - name.count, in: words)
          guard beforeName || afterName else { continue }
          let prefix = words.prefix(beforeName ? at : at - name.count)
          let since = prefix.lastIndex { $0 == "and" || $0 == "then" }.map { $0 + 1 } ?? 0
          let before = prefix.dropFirst(since)
          let supply = before.contains { supplyVerbs.contains($0) }
          let workCount = !supply && qty == workQty && !before.contains { $0 == "with" || $0 == "using" } &&
            sourceWords.indices.contains { index in
              let sourceCount = count(at: index, in: sourceWords)
              return sourceCount.qty == qty &&
                Self.names(name, at: beforeName ? sourceCount.end : index - name.count, in: sourceWords)
            }
          if workCount { continue }
          if supply { supplied.insert(qty) }
          else if beforeName { stated.insert(qty) }
          else { adjacent.insert(qty) }
        }
        at = end
      }
    }
    let counts = supplied.isEmpty ? (stated.isEmpty ? adjacent : stated) : supplied
    return counts.count == 1 ? (counts.first ?? 0) : 0
  }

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
