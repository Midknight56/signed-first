import Foundation
import SignedLogic
import Testing

struct NumbersTests {
  @Test func roundHalfAway() throws {
    for c in rows("pricing.cases.json", "rounding") {
      #expect(try Num.roundHalfAway(c["n"] as! Int, c["d"] as! Int) == c["out"] as! Int, "\(c)")
    }
  }

  @Test func refusesADivisorOfZeroOrBelow() {
    #expect(throws: (any Error).self) { try Num.roundHalfAway(1, 0) }
    #expect(throws: (any Error).self) { try Num.roundHalfAway(1, -5) }
  }

  @Test func refusesAnUnsafeProductOrSum() throws {
    #expect(try Num.mul(9_999_999, 9_999_000) == 99_989_990_001_000)
    #expect(throws: (any Error).self) { try Num.mul(1 << 40, 1 << 20) }
    #expect(throws: (any Error).self) { try Num.add(9_007_199_254_740_991, 1) }
  }

  @Test func parsesQuantitiesToThousandthsWithoutFloatingPoint() {
    #expect(Num.parseQtyMilli("2") == 2000)
    #expect(Num.parseQtyMilli("1.5") == 1500)
    #expect(Num.parseQtyMilli("0.001") == 1)
    #expect(Num.parseQtyMilli(2.5) == 2500)
    #expect(Num.parseQtyMilli("1.2345") == nil)
    #expect(Num.parseQtyMilli(0.0004) == nil)
    #expect(Num.parseQtyMilli("0") == nil)
    #expect(Num.parseQtyMilli("-1") == nil)
    #expect(Num.parseQtyMilli("abc") == nil)
  }
}
