import Foundation
import SignedLogic
import Testing
@testable import Signed_First

/// SF-IOS-GAPS I21 (spec 3.19 Sign out, SF-PARITY W4; Android SignOutChangesTest, web sf-a-w4-drafts): records written
/// with no signal that the account has not taken yet (a job, a draft order) ask "N changes have not synced. Sign out
/// anyway?" even with no queued cloud job. Signed and void orders are not counted here: the journal counts them.
@MainActor
struct SignOutChangesTests {
  @Test func draftsWrittenWithNoSignalAskFirst() async throws {
    let acc = MemoryAccount()
    let app = syncedModel(acc)
    app.setOffline(false)
    #expect(app.loadReadyWorkspace())
    await app.syncNow()
    #expect(app.unsynced.isEmpty && app.unsyncedSigned == 0)
    #expect(app.signOutAsk() == AppModel.SignOutAsk.none)

    app.setOffline(true)
    var job = try #require(app.jobs.first)
    job.siteAddress = "12 Harbour Rd, east wall"
    #expect(app.saveJob(job))
    let draft = try #require(app.orders.first { $0.status != .signed && $0.status != .void })
    app.saveOrderRaw(draft)
    // A signed order marked again is the journal's to count, not a change here.
    app.saveOrderRaw(try #require(app.orders.first { $0.status == .signed }))
    #expect(app.queued.filter { $0.state != .done && $0.state != .removed }.isEmpty, "no cloud job waits")
    #expect(app.signOutAsk() == .changes(2), "\(app.unsynced.sorted())")
  }
}
