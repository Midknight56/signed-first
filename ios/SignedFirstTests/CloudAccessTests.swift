import Foundation
import HybridKit
import HybridKitTesting
import Testing
@testable import Signed_First

/// SF-IOS-GAPS I2 (spec 3.0 cloud states, web draft.tsx cloudWords "access"): a sign in or App Check fault that is
/// still there after one token refresh says "Cloud access could not be checked." on the price card, not the plain
/// failed line.
@MainActor
struct CloudAccessTests {
  func cloudDraft(_ steps: FakeBackend.Step...) async -> (AppModel, String) {
    let app = makeModel(availability: .deviceNotEligible)
    app.loadReadyWorkspace()
    app.remote.set("cloud_enabled", "true")
    app.config.markFetched()
    app.config.setUserCloudSwitch(true)
    app.saveAdult(true)
    app.prefs.standingConsent = [Feature.scopeDraft.rawValue]
    let o = app.makeDraft(job: app.jobs[0], ask: "add two pot lights in the hall")!
    for s in steps { app.fake!.push(s) }
    app.ai.draft(orderId: o.id, cloudOnce: true)
    for _ in 0..<150 where app.draftRuns[o.id].map({ if case .running = $0.phase { true } else { false } }) ?? true {
      try? await Task.sleep(for: .milliseconds(20))
    }
    return (app, o.id)
  }

  @Test func anAppCheckFaultAfterTheRefreshSaysCloudAccess() async {
    let s = FakeBackend.Step.http(401, "App Check token is invalid")
    let (a, id) = await cloudDraft(s, s, s, s, s, s, s, s)
    #expect(a.draftRuns[id]?.phase == .noAccess)
    #expect(a.fake!.refreshCount >= 1, "one token refresh first")
    #expect(T("cloud.access") == "Cloud access could not be checked.")
  }

  @Test func aSignInFaultSaysCloudAccessToo() async {
    let (a, id) = await cloudDraft(.http(401), .http(401), .http(401), .http(401), .http(401), .http(401), .http(401), .http(401))
    #expect(a.draftRuns[id]?.phase == .noAccess)
  }

  @Test func aBadRequestIsStillThePlainFailedLine() async {
    let (a, id) = await cloudDraft(.http(400), .http(400), .http(400), .http(400), .http(400), .http(400), .http(400), .http(400))
    #expect(a.draftRuns[id]?.phase == .failed)
  }
}

/// SF-IOS-GAPS I7, spec 3.8 (web W3, Android dd5e393): while the router steps down the model list after a 429 the
/// running card says "Trying another cloud model."
@MainActor
struct StepDownWordsTests {
  @Test func a429StepDownShowsTryingAnother() async {
    let app = makeModel(availability: .deviceNotEligible)
    app.loadReadyWorkspace()
    app.remote.set("cloud_enabled", "true")
    app.config.markFetched()
    app.config.setUserCloudSwitch(true)
    app.saveAdult(true)
    app.prefs.standingConsent = [Feature.scopeDraft.rawValue]
    let o = app.makeDraft(job: app.jobs[0], ask: "add two pot lights in the hall")!
    #expect(app.ai.spec(.scopeDraft).cloudModels.count >= 2)
    app.fake!.push(.http(429, "Resource exhausted"), .slow(.seconds(2), .http(400)))
    app.ai.draft(orderId: o.id, cloudOnce: true)
    #expect(app.draftRuns[o.id]?.steppedDown == false)
    for _ in 0..<40 where app.draftRuns[o.id]?.steppedDown != true { try? await Task.sleep(for: .milliseconds(20)) }
    #expect(app.draftRuns[o.id]?.steppedDown == true)
    #expect(app.draftRuns[o.id].map { if case .running = $0.phase { true } else { false } } == true)
    #expect(T("card.tryingAnother") == "Trying another cloud model.")
  }
}
