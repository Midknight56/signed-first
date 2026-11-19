import Foundation
import HybridKit
import HybridKitTesting
import SignedLogic
import Testing
@testable import Signed_First

/// SF-IOS-GAPS I16 (9.8 V25; web reader-waits.test.ts, Android CloudQueueTest.v25AQueuedReaderWaitsForTheQueuedDraftOfItsOrder):
/// a second reader that waits on old lines never goes up while a queued draft for the same order is still to run. The
/// draft goes first; the accepted draft starts one reader, on the new lines.
@MainActor
struct ReaderWaitsForDraftTests {
  static let oldWork = "Old hall work words"

  func isDraft(_ r: ModelRequest) -> Bool { r.prompt.hasPrefix("You turn a renovation contractor's note") }
  func isReader(_ r: ModelRequest) -> Bool { r.prompt.hasPrefix("You check a contractor's change order") }

  @Test func theQueuedDraftGoesFirstAndTheReaderReadsOnlyTheNewLines() async throws {
    let app = readyModel()
    app.remote.set("cloud_enabled", "true")
    app.config.markFetched()
    app.config.setUserCloudSwitch(true)
    app.saveAdult(true)
    app.prefs.standingConsent.append(Feature.secondReader.rawValue)
    app.setOffline(true)
    var o = app.makeDraft(job: app.jobs[0], ask: "add two pot lights in the hall")!
    o.lines = [Line(id: "l1", work: Self.oldWork, source: "add two pot lights in the hall", trade: .electrical, qtyMilli: 2000, unit: .each, credit: false, minutes: 60)]
    app.saveOrder(o)
    // The reader waits on the old lines, and a draft for the same order waits for signal.
    app.ai.queueSecondReader(app.order(o.id)!)
    #expect(app.order(o.id)?.secondReader?.status == .waiting)
    let env = try #require(app.ai.scopeEnvelope(app.order(o.id)!))
    app.ai.enqueue(feature: .scopeDraft, envelope: env, orderId: o.id, jobId: o.jobId, state: .signal)

    let draft = fixtureJSON("model/scope_draft/e1.json")["raw"] as! String
    app.fake!.push(.answer(draft, source: .inCloud, model: "gemini-3.8-flash"))
    app.fake!.push(.answer("{\"missed\": []}", source: .inCloud, model: "gemini-3.8-flash"))
    app.fake!.push(.answer("{\"missed\": []}", source: .inCloud, model: "gemini-3.8-flash"))
    app.setOffline(false)
    await app.ai.runQueue()
    for _ in 0..<100 where app.draftRuns[o.id] != nil || app.fake!.requests.count < 2 { try? await Task.sleep(for: .milliseconds(20)) }
    try? await Task.sleep(for: .milliseconds(300))

    let asked = app.fake!.requests.filter { isDraft($0) || isReader($0) }
    #expect(asked.first.map(isDraft) == true, "the reader went up before the draft")
    let readers = asked.filter(isReader)
    #expect(readers.count == 1)
    #expect(readers.allSatisfy { $0.prompt.contains("Install pot lights in the hall") && !$0.prompt.contains(Self.oldWork) })
    #expect(app.order(o.id)?.lines.first?.work == "Install pot lights in the hall")
  }
}
