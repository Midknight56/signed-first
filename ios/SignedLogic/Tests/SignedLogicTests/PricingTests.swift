import Foundation
import SignedLogic
import Testing

struct PricingTests {
  @Test func linePricing() throws {
    for c in rows("pricing.cases.json", "lines") {
      let out = try Pricing.priceLine(fullLine(c["line"] as! Row), rates: ratesOf(c["rates"] as! Row), unconfirmed: [])
      let want: LineCalc = decode(c["calc"]!)
      #expect(out.calc == want, "\(c["name"]!)")
      #expect(out.needs == c["needs"] as! [String], "\(c["name"]!)")
    }
  }

  @Test func anUnconfirmedItemNeedsConfirm() throws {
    let line = fullLine(["trade": "carpentry", "qtyMilli": 1000, "minutes": 40, "credit": false, "bundledUnitCents": 600,
                         "materials": [], "taskItemId": "t-shelf"])
    let r = ratesOf(["taxBp": 0, "markupBp": 0, "tradeRates": ["carpentry": 7200]])
    #expect(try Pricing.priceLine(line, rates: r, unconfirmed: ["t-shelf"]).needs == ["confirm"])
  }

  @Test func orderTotals() throws {
    for c in rows("pricing.cases.json", "orders") {
      let lines = (c["lineCents"] as! [Int]).enumerated().map { i, cents in
        var l = fullLine(["id": "l\(i)", "trade": "carpentry", "qtyMilli": 1000, "credit": false, "bundledUnitCents": 0,
                          "materials": []])
        l.calc = LineCalc(labourCents: cents, materialsCents: 0, markupCents: 0, lineCents: cents)
        return l
      }
      let r = ratesOf(["taxBp": c["taxBp"]!, "markupBp": 0, "tradeRates": ["carpentry": 7200]])
      let t = try Pricing.priceOrder(lines, rates: r, unconfirmed: [], reprice: false).totals
      let got: [Int] = [t.subtotalCents, t.taxCents, t.totalCents]
      let want: [Int] = [c["subtotal"] as! Int, c["tax"] as! Int, c["total"] as! Int]
      #expect(got == want, "\(c["name"]!)")
    }
  }

  @Test func w1OrdersPriceToTheStoredTotals() throws {
    let w1 = fixture("workspace.w1.json")
    let rates = Pricing.ratesFromBusiness(decode(w1["business"]!, as: BusinessRates.self))
    for o in w1["orders"] as! [Row] {
      let lines: [Line] = decode(o["lines"]!)
      let want: Totals = decode(o["expectedTotals"]!)
      #expect(try Pricing.priceOrder(lines, rates: rates, unconfirmed: []).totals == want, "order \(o["number"]!)")
    }
  }

  @Test func theAsksPriceToTheStoredTotalsAndNeeds() throws {
    let w1 = fixture("workspace.w1.json")
    let rates = Pricing.ratesFromBusiness(decode(w1["business"]!, as: BusinessRates.self))
    for a in rows("asks.json", "asks") {
      let lines: [Line] = decode(a["lines"]!)
      let out = try Pricing.priceOrder(lines, rates: rates, unconfirmed: [])
      let want: Totals = decode(a["totals"]!)
      #expect(out.totals == want, "ask \(a["id"]!)")
      if let needs = a["lineNeeds"] as? [[String]] { #expect(out.lines.map(\.needs) == needs, "ask \(a["id"]!)") }
    }
  }

  @Test func theJobStandsAtTheFixtureTotalAfterW1() throws {
    let w1 = fixture("workspace.w1.json")
    let rates = Pricing.ratesFromBusiness(decode(w1["business"]!, as: BusinessRates.self))
    var sum = 0
    for o in (w1["orders"] as! [Row]) where o["status"] as! String == "signed" {
      let lines: [Line] = decode(o["lines"]!)
      sum += try Pricing.priceOrder(lines, rates: rates, unconfirmed: []).totals.totalCents
    }
    let job = w1["job"] as! Row
    #expect((job["contractCents"] as! Int) + sum == w1["expectedJobNowCents"] as! Int)
  }

  @Test func draftLimitsAreEnforced() {
    var line = fullLine(["trade": "carpentry", "qtyMilli": 9_999_001, "credit": false, "bundledUnitCents": 0, "materials": []])
    #expect(!Pricing.draftLimits(lines: [line], days: 0).isEmpty)
    line.qtyMilli = 2000
    #expect(Pricing.draftLimits(lines: [line], days: 0).isEmpty)
    #expect(!Pricing.draftLimits(lines: Array(repeating: line, count: 13), days: 0).isEmpty)
    #expect(!Pricing.draftLimits(lines: [line], days: 61).isEmpty)
  }
}
