import Foundation
import Testing
@testable import SignedLogic

/// The two content checks that leave a line out and show it (spec 5.2 steps 6b and 6c). The same cases run in the web tests.
struct LeftOutTests {
  let checks = Checks(schema: FileSchema(), rules: rules)

  @Test func timeOnlyWork() {
    let cases: [(String, Bool)] = [
      ("add one day", true), ("adds one day", true), ("1 extra day", true), ("two more hours", true), ("half a day", true),
      ("add a week to the schedule", true), ("add one day of drywall patching", false), ("2 hours of labour", false),
      ("install pot lights", false), ("day rate electrician", false), ("add pot lights", false),
    ]
    for (work, yes) in cases { #expect(checks.isTimeOnly(work) == yes, "\(work)") }
  }

  @Test func suppliesStatements() {
    let cases: [(String, Bool)] = [
      ("client supplies fixtures", true), ("homeowner provided the tile", true), ("the customer will bring the vanity", true),
      ("move the outlet by the door", false), ("supply and install a new sink", false), ("add two pot lights in the hall", false),
    ]
    for (source, yes) in cases { #expect(checks.isSuppliesStatement(source) == yes, "\(source)") }
  }

  @Test func theNoteSaysThePriceIsNotReadyWhileALineNeedsSomething() {
    let note = Signing.buildNote(intro: Signing.codeIntro, totalCents: 37260, days: 1, currency: .CAD, complete: false)
    #expect(note == "The work below is the agreed change. The price is not ready yet. Days added: 1 day.")
  }
}
