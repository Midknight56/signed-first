import Foundation

/// Pricing by code only (spec 6.2). No model sets a price or an hour.
public enum Pricing {
  public static let maxLineMinutes = 6000
  static let keptNeeds: Set<String> = ["credit"]
  static let needOrder = ["qty", "hours", "trade", "credit", "confirm"]

  public static func ratesFromBusiness(_ b: BusinessRates) -> Rates {
    Rates(currency: b.currency, taxLabel: b.taxLabel, taxBp: b.taxBp, markupBp: b.markupBp, tradeRates: b.tradeRates)
  }

  static func rank(_ n: String) -> Int { needOrder.firstIndex(of: n) ?? needOrder.count }

  static func orderNeeds(_ needs: [String]) -> [String] {
    var seen = Set<String>()
    let unique = needs.filter { seen.insert($0).inserted }
    return unique.sorted { (rank($0), $0) < (rank($1), $1) }
  }

  static func signed(_ sign: Int, _ v: Int) -> Int { v == 0 ? 0 : sign * v }

  public static func bundledCents(_ line: Line) throws -> Int {
    try Num.roundHalfAway(Num.mul(line.bundledUnitCents, line.qtyMilli), 1000)
  }

  public static func materialCents(_ material: Material) throws -> Int? {
    if material.clientSupplies { return 0 }
    guard material.priceFrom == .book || material.priceFrom == .typed,
          let cents = material.unitPriceCents else { return nil }
    return try Num.roundHalfAway(Num.mul(cents, material.qtyMilli), 1000)
  }

  public static func priceLine(_ line: Line, rates: Rates, unconfirmed: Set<String>) throws -> (calc: LineCalc, needs: [String]) {
    var needs = line.needs.filter { keptNeeds.contains($0) }
    if line.qtyMilli == 0 { needs.append("qty") }
    let sign = line.credit ? -1 : 1
    let rate = rates.tradeRates[line.trade.rawValue] ?? 0

    var labour = 0
    if let minutes = line.minutes, minutes >= 0, minutes <= maxLineMinutes {
      if minutes > 0 {
        if rate <= 0 { needs.append("trade") } else { labour = try Num.roundHalfAway(try Num.mul(minutes, rate), 60) }
      }
    } else {
      needs.append("hours")
      if rate <= 0 { needs.append("trade") }
    }

    var materials = try bundledCents(line)
    for (i, m) in line.materials.enumerated() {
      if let cents = try materialCents(m) {
        materials = try Num.add(materials, cents)
      } else {
        needs.append("price:\(i)")
      }
    }

    let markup = try Num.roundHalfAway(try Num.mul(materials, rates.markupBp), 10000)
    let usesUnconfirmed = (line.taskItemId.map(unconfirmed.contains) ?? false)
      || line.materials.contains { !$0.clientSupplies && ($0.itemId.map(unconfirmed.contains) ?? false) }
    if usesUnconfirmed { needs.append("confirm") }

    let calc = LineCalc(
      labourCents: signed(sign, labour), materialsCents: signed(sign, materials), markupCents: signed(sign, markup),
      lineCents: signed(sign, try Num.add(try Num.add(labour, materials), markup)))
    return (calc, orderNeeds(needs))
  }

  /// Prices every line (unless `reprice` is false) and sums the order.
  public static func priceOrder(_ lines: [Line], rates: Rates, unconfirmed: Set<String>, reprice: Bool = true) throws -> (lines: [Line], totals: Totals) {
    var out: [Line] = []
    for l in lines {
      if !reprice, l.calc != nil, l.qtyMilli != 0, !l.hasBlankQuantity { out.append(l); continue }
      let p = try priceLine(l, rates: rates, unconfirmed: unconfirmed)
      var priced = l
      priced.calc = p.calc
      priced.needs = p.needs
      out.append(priced)
    }
    func pick(_ k: KeyPath<LineCalc, Int>) throws -> Int { try Num.sum(out.map { $0.calc![keyPath: k] }) }
    let subtotal = try pick(\.lineCents)
    let tax = try Num.roundHalfAway(try Num.mul(subtotal, rates.taxBp), 10000)
    let totals = Totals(
      complete: !out.isEmpty && out.allSatisfy { $0.needs.isEmpty },
      labourCents: try pick(\.labourCents), materialsCents: try pick(\.materialsCents), markupCents: try pick(\.markupCents),
      subtotalCents: subtotal, taxCents: tax, totalCents: try Num.add(subtotal, tax))
    return (out, totals)
  }

  /// Draft limits, checked before every draft save (spec 6.1). Each message is for the screen.
  public static func draftLimits(lines: [Line], days: Int) -> [String] {
    var out: [String] = []
    if lines.count > 12 { out.append("A change can have 12 lines at most.") }
    if days < 0 || days > 60 { out.append("Days must be 60 or less.") }
    for (i, l) in lines.enumerated() {
      if l.qtyMilli < 0 || l.qtyMilli > 9_999_000 { out.append("How many must be above 0 on line \(i + 1).") }
      if let m = l.minutes, m < 0 || m > maxLineMinutes { out.append("Hours must be 100 or less.") }
      if l.bundledUnitCents < 0 || l.bundledUnitCents > 9_999_999 { out.append("The price cannot be below 0.") }
      for m in l.materials {
        let minimum = m.clientSupplies ? 0 : 1
        if m.qtyMilli < minimum || m.qtyMilli > 9_999_000 { out.append("How many must be above 0 on line \(i + 1).") }
        if let p = m.unitPriceCents, p < 0 || p > 9_999_999 { out.append("The price cannot be below 0.") }
      }
    }
    return out
  }
}
