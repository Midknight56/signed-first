import Foundation
import HybridKit
import HybridKitTesting
import Testing
@testable import Signed_First

/// The second reader uses only its own model list, second_reader_model (web world.ts modelListKey, lead 18 Nov). A
/// reader 429 on gemini-4-hydrogen stops there and never reaches the draft models.
@MainActor
struct ReaderModelListTests {
  func readerModel() -> AppModel {
    let app = makeModel(availability: .deviceNotEligible)
    app.loadReadyWorkspace()
    app.remote.set("cloud_enabled", "true")
    app.config.markFetched()
    app.config.setUserCloudSwitch(true)
    app.saveAdult(true)
    app.prefs.standingConsent = [Feature.secondReader.rawValue]
    return app
  }

  @Test func theReaderSpecHoldsOnlyTheReaderModel() {
    let app = readerModel()
    #expect(app.ai.spec(.secondReader).cloudModels == ["gemini-4-hydrogen"])
  }

  @Test func aReader429OnHydrogenDoesNotReachTheDraftModels() async {
    let app = readerModel()
    var o = app.makeDraft(job: app.jobs[0], ask: "add two pot lights in the hall")!
    o.lines = app.orders.first { !$0.lines.isEmpty }!.lines
    app.saveOrderRaw(o)
    app.fake!.push(.http(429, "Resource exhausted"), .http(429, "Resource exhausted"), .http(429, "Resource exhausted"))
    app.ai.runSecondReader(app.order(o.id)!, revision: app.order(o.id)!.draftRevision)
    for _ in 0..<100 where app.readerRuns.contains(o.id) { try? await Task.sleep(for: .milliseconds(20)) }
    let models = app.fake!.requests.compactMap(\.route.cloudModel)
    #expect(models == ["gemini-4-hydrogen"], "the reader asked: \(models)")
    #expect(app.readerQuotaSpent)
  }
}
