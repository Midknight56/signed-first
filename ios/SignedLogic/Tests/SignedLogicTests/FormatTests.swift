import Foundation
import SignedLogic
import Testing

struct FormatTests {
  func cur(_ r: Row) -> Currency { Currency(rawValue: r["currency"] as! String)! }

  @Test func money() {
    for c in rows("format.cases.json", "fmtMoney") { #expect(Fmt.money(c["cents"] as! Int, cur(c)) == c["out"] as! String, "\(c)") }
    for c in rows("format.cases.json", "fmtDelta") { #expect(Fmt.delta(c["cents"] as! Int, cur(c)) == c["out"] as! String, "\(c)") }
  }

  @Test func daysAndHours() {
    for c in rows("format.cases.json", "daysPhrase") { #expect(Fmt.daysPhrase(c["n"] as! Int) == c["out"] as! String) }
    for c in rows("format.cases.json", "fmtDaysDelta") { #expect(Fmt.daysDelta(c["n"] as! Int) == c["out"] as! String) }
    for c in rows("format.cases.json", "fmtHours") { #expect(Fmt.hours(c["minutes"] as! Int) == c["out"] as! String) }
  }

  @Test func quantitiesAndPercents() {
    for c in rows("format.cases.json", "fmtQty") {
      #expect(Fmt.qty(c["qtyMilli"] as! Int, Unit(rawValue: c["unit"] as! String)!) == c["out"] as! String, "\(c)")
    }
    for c in rows("format.cases.json", "fmtPercent") { #expect(Fmt.percent(c["bp"] as! Int) == c["out"] as! String) }
  }

  @Test func codesTimesAndDates() {
    for c in rows("format.cases.json", "recordCode") { #expect(Fmt.recordCode(c["hash"] as! String) == c["out"] as! String) }
    for c in rows("format.cases.json", "fmtTime") {
      #expect(Fmt.time(c["iso"] as! String, offsetMinutes: c["offsetMinutes"] as! Int) == c["out"] as! String, "\(c)")
    }
    for c in rows("format.cases.json", "fmtDate") { #expect(Fmt.date(c["date"] as! String) == c["out"] as! String) }
  }
}

extension FormatTests {
  @Test func zeroQuantityFormatsAsBlank() {
    #expect(Fmt.qty(0, .each).isEmpty)
    #expect(Fmt.milliText(0).isEmpty)
  }
}
