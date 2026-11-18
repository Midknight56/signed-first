import Foundation
import HybridKit
import HybridKitTesting
import SignedLogic
import Testing
@testable import Signed_First

/// SF-IOS-GAPS I13 (9.5 B12, 3.20; web remove-reader.test.ts, Android Core.removeWaiting): a second reader that waits
/// shows in What goes up, and Remove there turns that order's reader off, so its chip stops saying "waiting".
@MainActor
struct RemoveReaderTests {
  @Test func removingAWaitingReaderTurnsItOff() throws {
    let app = readyModel()
    app.saveAdult(true)
    app.prefs.standingConsent.append(Feature.secondReader.rawValue)
    var o = app.makeDraft(job: app.jobs[0], ask: "add two pot lights in the hall")!
    o.lines = [Line(id: "l1", work: "Pot lights", source: "add two pot lights in the hall", trade: .electrical, qtyMilli: 2000, unit: .each, credit: false, minutes: 60)]
    app.saveOrder(o)
    app.ai.queueSecondReader(app.order(o.id)!)
    #expect(app.order(o.id)?.secondReader?.status == .waiting)
    let job = try #require(app.queued.first { $0.feature == "second_reader" && $0.orderId == o.id })
    // Queued twice, still one job.
    app.ai.queueSecondReader(app.order(o.id)!)
    #expect(app.queued.filter { $0.feature == "second_reader" && $0.state != .removed }.count == 1)
    app.removeQueued(job.id)
    let after = try #require(app.order(o.id))
    #expect(after.secondReader?.status == .off && after.secondReader?.forRevision == after.draftRevision)
    #expect(app.queued.first { $0.id == job.id }?.state == .removed)
  }
}
