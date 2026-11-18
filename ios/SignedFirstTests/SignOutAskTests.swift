import Foundation
import SignedLogic
import Testing
@testable import Signed_First

/// SF-IOS-GAPS I7, spec 3.19 Sign out (web domain/account.ts signOutAsk): signed records that have not synced block an
/// ordinary sign out; other changes that wait (queued cloud jobs) only ask first, "N changes have not synced. Sign out
/// anyway?"; with nothing waiting there is no question.
@MainActor
struct SignOutAskTests {
  @Test func nothingWaitingAsksNothing() {
    let app = makeModel()
    #expect(app.signOutAsk() == AppModel.SignOutAsk.none)
  }

  @Test func aQueuedCloudJobAsksFirstWithItsCount() {
    let app = makeModel(availability: .deviceNotEligible)
    app.ai.enqueue(feature: .clauseCards, envelope: app.ai.clauseEnvelope(text: "The Owner pays within 30 days of each invoice.")!, orderId: nil, jobId: nil, state: .signal)
    #expect(app.signOutAsk() == .changes(1))
    #expect(T("account.unsynced", ["n": 1]) == "1 change has not synced. Sign out anyway?")
  }

  @Test func unsyncedSignedRecordsBlockFirst() {
    let app = makeModel()
    app.loadReadyWorkspace()
    #expect(app.unsyncedSigned > 0)
    #expect(app.signOutAsk() == .signed(app.unsyncedSigned))
  }

  @Test func aFinishedJobDoesNotCount() {
    let app = makeModel(availability: .deviceNotEligible)
    app.ai.enqueue(feature: .clauseCards, envelope: app.ai.clauseEnvelope(text: "The Owner pays within 30 days of each invoice.")!, orderId: nil, jobId: nil, state: .done)
    #expect(app.signOutAsk() == AppModel.SignOutAsk.none)
  }
}
