import Foundation

public struct Stroke: Codable, Equatable, Sendable {
  public var p: [Int]
  public init(p: [Int]) { self.p = p }
}

public struct TitleFacts: Sendable {
  public var number: Int
  public var orderKey: String
  public var status: String?
  public var displayLabel: String?

  public init(number: Int, orderKey: String, status: String? = nil, displayLabel: String? = nil) {
    self.number = number
    self.orderKey = orderKey
    self.status = status
    self.displayLabel = displayLabel
  }
}

/// The can sign gate, the stroke test, titles, the note and ledger cells (spec 6.7, 6.6, 5.3, 6.9).
public enum Signing {
  public static let caps = (strokes: 100, pointsPerStroke: 1000, pointsTotal: 10_000, maxT: 600_000)

  public static func strokesValid(_ strokes: [Stroke]) -> Bool {
    if strokes.count < 1 || strokes.count > caps.strokes { return false }
    var lastT = -1
    var total = 0
    for s in strokes {
      let p = s.p
      if p.count < 3 || p.count % 3 != 0 || p.count / 3 > caps.pointsPerStroke { return false }
      total += p.count / 3
      for i in stride(from: 0, to: p.count, by: 3) {
        let (x, y, t) = (p[i], p[i + 1], p[i + 2])
        if x < 0 || x > 1000 || y < 0 || y > 1000 || t < 0 || t > caps.maxT || t < lastT { return false }
        lastT = t
      }
    }
    return total <= caps.pointsTotal
  }

  public static func strokesPass(_ strokes: [Stroke]) -> Bool {
    if strokes.isEmpty { return false }
    var n = 0
    var minX = Int.max, maxX = Int.min
    for s in strokes {
      for i in stride(from: 0, to: s.p.count - 2, by: 3) {
        n += 1
        minX = min(minX, s.p[i])
        maxX = max(maxX, s.p[i])
      }
    }
    return n >= 8 && maxX - minX >= 100
  }

  public static func signOn(name: String, declared: Bool, strokesOk: Bool) -> Bool {
    !Text.trim(name).isEmpty && declared && strokesOk
  }

  /// What a greyed Sign still needs from the person, first in the order the screen shows them: the box, the name, the
  /// signature. Nil when `signOn` is true.
  public enum SignNeed: Hashable, Sendable { case declared, name, signature }

  public static func signNeed(name: String, declared: Bool, strokesOk: Bool) -> SignNeed? {
    if !declared { return .declared }
    if Text.trim(name).isEmpty { return .name }
    if !strokesOk { return .signature }
    return nil
  }

  public static func draftLabel(number: Int, orderKey: String, clash: Bool) -> String {
    clash ? "Change order \(number) (\(String(orderKey.suffix(6)).uppercased()))" : "Change order \(number)"
  }

  public static func orderTitle(_ o: TitleFacts, others: [TitleFacts]) -> String {
    if let status = o.status, status != "draft", let label = o.displayLabel, !label.isEmpty { return label }
    let clash = others.contains { $0.number == o.number && $0.orderKey != o.orderKey }
    return draftLabel(number: o.number, orderKey: o.orderKey, clash: clash)
  }

  public static let codeIntro = "The work below is the agreed change."

  /// While any line still needs something, the note says this instead of a price (spec 5.3).
  public static let notReadySentence = "The price is not ready yet."

  public static func moneySentence(_ cents: Int, _ currency: Currency, complete: Bool = true) -> String {
    if !complete { return notReadySentence }
    if cents > 0 { return "This change adds \(Fmt.money(cents, currency)) to the price." }
    if cents < 0 { return "This change reduces the price by \(Fmt.money(-cents, currency))." }
    return "This change does not change the price."
  }

  private struct SupplyGroup {
    var entries: [(name: String, cents: Int?)] = []
    var indices: [[UInt16]: Int] = [:]

    mutating func include(_ name: String, cents: Int?) throws {
      let key = Array(name.lowercased().utf16)
      if let index = indices[key] {
        if let previous = entries[index].cents, let cents {
          entries[index].cents = try Num.add(previous, cents)
        } else {
          entries[index].cents = nil
        }
      } else {
        indices[key] = entries.count
        entries.append((name, cents))
      }
    }
  }

  private static func supplyText(_ lines: [Line], currency: Currency, showPrices: Bool) throws -> String {
    let labels = ["You supply", "We supply", "You no longer supply", "We no longer supply"]
    var groups = labels.map { _ in SupplyGroup() }
    for line in lines {
      let group = line.credit ? 2 : 0
      for var material in line.materials {
        material.name = Text.collapseSpaces(Text.trim(material.name))
        let name = material.clientSupplies ? Fmt.materialName(material) : material.name
        try groups[group + (material.clientSupplies ? 0 : 1)].include(name, cents: showPrices ? Pricing.materialCents(material) : nil)
      }
      if line.bundledUnitCents > 0 {
        try groups[group + 1].include("other materials", cents: showPrices ? Pricing.bundledCents(line) : nil)
      }
    }
    return groups.enumerated().compactMap { index, group in
      guard !group.entries.isEmpty else { return nil }
      let entries = group.entries.map { entry in
        if index % 2 == 0 || !showPrices { return entry.name }
        let price = entry.cents.map { Fmt.money($0, currency) } ?? "price pending"
        return "\(entry.name), \(price)"
      }
      return "\(labels[index]): \(entries.joined(separator: "; "))."
    }.joined(separator: " ")
  }

  public static func noteParts(intro: String, totalCents: Int, days: Int, currency: Currency, complete: Bool, lines: [Line])
    -> (supplies: String, price: String, timing: String) {
    let showPrices = !lines.contains(where: \.hasBlankQuantity)
    let price = moneySentence(totalCents, currency, complete: complete && showPrices)
    let timing = "Days added: \(Fmt.daysPhrase(days))."
    let fallback = "See the work lines for who supplies each item."
    var supplies = (try? supplyText(lines, currency: currency, showPrices: showPrices)) ?? fallback
    if !supplies.isEmpty && Text.count("\(intro) \(supplies) \(price) \(timing)") > 400 {
      supplies = fallback
    }
    return (supplies, price, timing)
  }

  public static func buildNote(intro: String, totalCents: Int, days: Int, currency: Currency, complete: Bool = true, lines: [Line] = []) -> String {
    let work = Text.trim(intro).isEmpty ? codeIntro : intro
    let parts = noteParts(intro: work, totalCents: totalCents, days: days, currency: currency, complete: complete, lines: lines)
    return [work, parts.supplies, parts.price, parts.timing].filter { !$0.isEmpty }.joined(separator: " ")
  }

  private static let introBad = Rx(#"[0-9$£€<>*#_`\r\n]|\[phone\]|\[email\]|\[address\]|\p{Cc}"#)

  /// The introduction a model or the contractor writes: no digits, no money, 1 to 240 characters.
  public static func introOk(_ text: String) -> Bool {
    let t = Text.trim(text)
    let n = Text.count(t)
    return n >= 1 && n <= 240 && !introBad.test(t)
  }

  /// RFC 4180 quoting with a guard against formula cells.
  public static func csvCell(_ value: String) -> String {
    var v = value
    if let first = Text.trimStart(v).first, "=+-@".contains(first) { v = "'" + v }
    let needsQuotes = v.unicodeScalars.contains { $0 == "\"" || $0 == "," || $0 == "\r" || $0 == "\n" }
    return needsQuotes ? "\"" + v.replacingOccurrences(of: "\"", with: "\"\"") + "\"" : v
  }
}
