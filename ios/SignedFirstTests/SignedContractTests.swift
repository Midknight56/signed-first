import Foundation
import HybridKit
import SignedLogic
import Testing
@testable import Signed_First

/// SF-IOS-GAPS I15 (3.12, 3.8, 9.5 H15): the contract chip on a signed extra opens the contract sheet with each card's
/// result for that signed order: the cards kept on the order when it was signed, not today's clause.
@MainActor
struct SignedContractTests {
  @Test func aSignedOrderShowsItsOwnCardsFromSigning() throws {
    let app = readyModel()
    var o = app.makeDraft(job: app.jobs[0], ask: "add two pot lights in the hall")!
    o.status = .signed
    o.clauseCheck = [ClauseCheckItem(kind: .other, quote: "All changes need the owner's okay.", days: nil, met: .check),
                     ClauseCheckItem(kind: .other, quote: "Extra work is billed at cost.", days: nil, met: .check)]
    // Today's clause on the device says something else; the signed order keeps its own two cards.
    app.saveClause(ClauseRecord(text: "x", cards: [ClauseCard(kind: .written_order, quote: "x")], updatedAt: Dates.stamp()))
    #expect(ContractSheet.count(o, clause: app.clause) == 2)
    let r = try #require(ContractSheet.check(o, clause: app.clause, today: "2026-11-18"))
    #expect(r.results.map(\.label) == ["Check this yourself", "Check this yourself"])
    #expect(r.results.map(\.card.quote) == ["All changes need the owner's okay.", "Extra work is billed at cost."])
  }

  @Test func aDraftStillReadsTodaysClause() throws {
    let app = readyModel()
    let o = app.makeDraft(job: app.jobs[0], ask: "add two pot lights in the hall")!
    app.saveClause(ClauseRecord(text: "x", cards: [ClauseCard(kind: .written_order, quote: "x")], updatedAt: Dates.stamp()))
    #expect(ContractSheet.count(o, clause: app.clause) == 1)
    #expect(try #require(ContractSheet.check(o, clause: app.clause, today: "2026-11-18")).results.map(\.card.kind) == [.written_order])
  }
}
