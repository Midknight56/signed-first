import Foundation

// The record shapes of spec 4.3 that the logic reads. Whole numbers only: cents, minutes, basis points, thousandths.

public enum Currency: String, Codable, CaseIterable, Sendable { case CAD, USD, GBP, AUD, NZD, EUR }

public enum Unit: String, Codable, CaseIterable, Sendable { case each, m, m2, hour, lot }

public enum Trade: String, Codable, CaseIterable, Sendable {
  case carpentry, electrical, plumbing, drywall, flooring, demolition, hvac, exterior
}

public struct Rates: Codable, Equatable, Sendable {
  public var currency: Currency
  public var taxLabel: String
  public var taxBp: Int
  public var markupBp: Int
  public var tradeRates: [String: Int]

  public init(currency: Currency, taxLabel: String, taxBp: Int, markupBp: Int, tradeRates: [String: Int]) {
    self.currency = currency
    self.taxLabel = taxLabel
    self.taxBp = taxBp
    self.markupBp = markupBp
    self.tradeRates = tradeRates
  }
}

public enum PriceFrom: String, Codable, Sendable { case book, typed, client, none }

public struct Material: Codable, Equatable, Sendable {
  public var name: String
  /// Zero means the count is unstated and is valid only for a client supplied material.
  public var qtyMilli: Int
  public var unit: Unit
  public var clientSupplies: Bool
  public var itemId: String?
  public var unitPriceCents: Int?
  public var priceFrom: PriceFrom

  public init(name: String, qtyMilli: Int, unit: Unit, clientSupplies: Bool, itemId: String? = nil,
              unitPriceCents: Int? = nil, priceFrom: PriceFrom = .none) {
    self.name = name
    self.qtyMilli = qtyMilli
    self.unit = unit
    self.clientSupplies = clientSupplies
    self.itemId = itemId
    self.unitPriceCents = unitPriceCents
    self.priceFrom = priceFrom
  }
}

public struct LineCalc: Codable, Equatable, Sendable {
  public var labourCents: Int
  public var materialsCents: Int
  public var markupCents: Int
  public var lineCents: Int

  public init(labourCents: Int, materialsCents: Int, markupCents: Int, lineCents: Int) {
    self.labourCents = labourCents
    self.materialsCents = materialsCents
    self.markupCents = markupCents
    self.lineCents = lineCents
  }
}

public enum MinutesFrom: String, Codable, Sendable { case stated, book, typed }

public struct Line: Codable, Equatable, Sendable {
  public var id: String
  public var work: String
  public var source: String
  public var trade: Trade
  /// Zero is a blank draft quantity and carries the "qty" need.
  public var qtyMilli: Int
  public var unit: Unit
  public var credit: Bool
  public var taskItemId: String?
  public var minutes: Int?
  public var minutesFrom: MinutesFrom?
  public var bundledUnitCents: Int
  public var materials: [Material]
  public var calc: LineCalc?
  public var needs: [String]

  public var hasBlankQuantity: Bool { needs.contains("qty") }

  public init(id: String, work: String, source: String, trade: Trade, qtyMilli: Int, unit: Unit, credit: Bool,
              taskItemId: String? = nil, minutes: Int? = nil, minutesFrom: MinutesFrom? = nil,
              bundledUnitCents: Int = 0, materials: [Material] = [], calc: LineCalc? = nil, needs: [String] = []) {
    self.id = id
    self.work = work
    self.source = source
    self.trade = trade
    self.qtyMilli = qtyMilli
    self.unit = unit
    self.credit = credit
    self.taskItemId = taskItemId
    self.minutes = minutes
    self.minutesFrom = minutesFrom
    self.bundledUnitCents = bundledUnitCents
    self.materials = materials
    self.calc = calc
    self.needs = needs
  }
}

public struct Totals: Codable, Equatable, Sendable {
  public var complete: Bool
  public var labourCents: Int
  public var materialsCents: Int
  public var markupCents: Int
  public var subtotalCents: Int
  public var taxCents: Int
  public var totalCents: Int

  public init(complete: Bool, labourCents: Int, materialsCents: Int, markupCents: Int, subtotalCents: Int,
              taxCents: Int, totalCents: Int) {
    self.complete = complete
    self.labourCents = labourCents
    self.materialsCents = materialsCents
    self.markupCents = markupCents
    self.subtotalCents = subtotalCents
    self.taxCents = taxCents
    self.totalCents = totalCents
  }
}

public enum ItemKind: String, Codable, Sendable { case task, material }

public struct PriceItem: Codable, Equatable, Sendable, Identifiable {
  public var id: String
  public var kind: ItemKind
  public var name: String
  public var aliases: [String]?
  public var trade: Trade?
  public var unit: Unit
  public var minutesPerUnit: Int?
  public var unitPriceCents: Int
  public var currency: Currency?
  public var clientCanSupply: Bool?
  public var confirmed: Bool?

  public init(id: String, kind: ItemKind, name: String, aliases: [String]? = nil, trade: Trade? = nil, unit: Unit,
              minutesPerUnit: Int? = nil, unitPriceCents: Int, currency: Currency? = nil,
              clientCanSupply: Bool? = nil, confirmed: Bool? = nil) {
    self.id = id
    self.kind = kind
    self.name = name
    self.aliases = aliases
    self.trade = trade
    self.unit = unit
    self.minutesPerUnit = minutesPerUnit
    self.unitPriceCents = unitPriceCents
    self.currency = currency
    self.clientCanSupply = clientCanSupply
    self.confirmed = confirmed
  }
}

/// The rate fields of `config/business`; the other fields of that record are not the logic's business.
public struct BusinessRates: Codable, Equatable, Sendable {
  public var currency: Currency
  public var taxLabel: String
  public var taxBp: Int
  public var markupBp: Int
  public var tradeRates: [String: Int]

  public init(currency: Currency, taxLabel: String, taxBp: Int, markupBp: Int, tradeRates: [String: Int]) {
    self.currency = currency
    self.taxLabel = taxLabel
    self.taxBp = taxBp
    self.markupBp = markupBp
    self.tradeRates = tradeRates
  }
}
