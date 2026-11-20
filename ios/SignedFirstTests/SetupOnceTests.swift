import Foundation
import Testing
@testable import Signed_First

/// A business is set up once (web setup-once.test.ts): Setup or the ready workspace over a saved business is refused
/// before anything is written, so Back, an old link or a second run never adds a second job or a second price book.
/// Link Google that the person closes says the sign in did not finish (account.cancelled) instead of nothing.
@MainActor
struct SetupOnceTests {
  @Test func aSecondReadyWorkspaceIsRefusedAndWritesNothing() {
    let app = readyModel()
    let jobs = app.jobs.count, book = app.book.count, orders = app.orders.count
    #expect(!app.loadReadyWorkspace())
    #expect(app.jobs.count == jobs && app.book.count == book && app.orders.count == orders)
  }

  @Test func setupOverASavedBusinessIsRefused() {
    let app = readyModel()
    let name = app.business?.businessName, book = app.book.count
    var f = AppModel.SetupForm()
    f.businessName = "Another Name"
    f.tradeRatesCents = ["electrical": 9600]
    #expect(!app.saveSetup(f))
    #expect(app.business?.businessName == name && app.book.count == book)
  }

  @Test func theReadyWorkspaceOverASavedSetupIsRefused() {
    let app = makeModel()
    var f = AppModel.SetupForm()
    f.businessName = "Tall Thistle"
    f.tradeRatesCents = ["electrical": 9600]
    #expect(app.saveSetup(f))
    #expect(!app.loadReadyWorkspace())
    #expect(app.jobs.isEmpty && app.business?.businessName == "Tall Thistle")
  }

  @Test func aClosedGooglePickerSaysTheSignInDidNotFinish() {
    #expect(LinkOutcome.cancelled.lineKey == "account.cancelled")
    #expect(LinkOutcome.failed.lineKey == "account.error")
    #expect(LinkOutcome.inUse.lineKey == nil && LinkOutcome.linked(email: nil).lineKey == nil)
    #expect(T("account.cancelled") != "account.cancelled")
  }
}
