import Foundation
import HybridKit
import HybridKitTesting
import Testing
@testable import Signed_First

/// A FakeBackend .fail(kind) comes from the test bundle's own copy of the kit. The app must still read its kind:
/// a planted reader 429 takes the quota path, not .other.
@MainActor
struct PlantedKindTests {
  @Test func aPlantedRateLimitOnTheReaderTakesTheQuotaPath() async {
    let app = makeModel(availability: .deviceNotEligible)
    app.loadReadyWorkspace()
    app.remote.set("cloud_enabled", "true")
    app.config.markFetched()
    app.config.setUserCloudSwitch(true)
    app.saveAdult(true)
    app.prefs.standingConsent = [Feature.secondReader.rawValue]
    var o = app.makeDraft(job: app.jobs[0], ask: "add two pot lights in the hall")!
    o.lines = app.orders.first { !$0.lines.isEmpty }!.lines
    app.saveOrderRaw(o)
    app.fake!.push(.fail(.rateLimited))
    app.ai.runSecondReader(app.order(o.id)!, revision: app.order(o.id)!.draftRevision)
    for _ in 0..<100 where app.readerRuns.contains(o.id) { try? await Task.sleep(for: .milliseconds(20)) }
    #expect(app.readerQuotaSpent, "the planted 429 reached the app as rateLimited")
  }
}
