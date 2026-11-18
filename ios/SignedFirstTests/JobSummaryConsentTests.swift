import Foundation
import HybridKit
import HybridKitTesting
import Testing
@testable import Signed_First

/// The job summary asks before the cloud, as web ai.ts jobSummaryRun: 18 or older, then the What goes up sheet unless
/// there is a standing yes. Before 18 Nov the iPhone sent it to the cloud from the button with no sheet.
@MainActor
struct JobSummaryConsentTests {
  func cloudModel() -> AppModel {
    let app = makeModel(availability: .deviceNotEligible)
    app.loadReadyWorkspace()
    app.remote.set("cloud_enabled", "true")
    app.config.markFetched()
    app.config.setUserCloudSwitch(true)
    return app
  }

  func cloudCalls(_ app: AppModel) -> Int { app.fake!.requests.filter { $0.route != .device }.count }

  func waitFor(_ done: () -> Bool) async {
    for _ in 0..<100 where !done() { try? await Task.sleep(for: .milliseconds(20)) }
  }

  /// Two What goes up questions at once (SF-IOS-GAPS I10, Chalk 9.1): each waits its turn and each gets its answer, so
  /// neither run hangs.
  @Test func twoSummaryAsksAtOnceBothFinish() async {
    let app = cloudModel()
    app.saveAdult(true)
    let job = app.jobs[0]
    var done = 0
    Task { await app.ai.writeJobSummary(job); done += 1 }
    Task { await app.ai.writeJobSummary(job); done += 1 }
    await waitFor { app.previewAsks.count == 2 }
    #expect(app.previewAsks.count == 2, "both questions wait")
    app.previewAsk?.answer(.cancel)
    await waitFor { app.previewAsks.count == 1 }
    app.previewAsk?.answer(.cancel)
    await waitFor { done == 2 }
    #expect(done == 2, "both runs finished; none hangs")
    #expect(app.previewAsk == nil && cloudCalls(app) == 0)
  }

  @Test func theSheetComesBeforeAnyCloudCallAndCancelSendsNothing() async {
    let app = cloudModel()
    app.saveAdult(true)
    let job = app.jobs[0]
    let run = Task { await app.ai.writeJobSummary(job) }
    await waitFor { app.previewAsk != nil }
    #expect(app.previewAsk?.feature == .jobSummary)
    #expect(cloudCalls(app) == 0)
    app.previewAsk?.answer(.cancel)
    await run.value
    #expect(cloudCalls(app) == 0)
    #expect(app.job(job.id)?.summary == nil)
  }

  @Test func byHandWritesTheAppSummaryWithNoCloudCall() async {
    let app = cloudModel()
    app.saveAdult(true)
    let job = app.jobs[0]
    let run = Task { await app.ai.writeJobSummary(job) }
    await waitFor { app.previewAsk != nil }
    app.previewAsk?.answer(.hand)
    await run.value
    #expect(cloudCalls(app) == 0)
    #expect(app.job(job.id)?.summary?.source == .APP)
  }

  @Test func noTo18OrOlderNeverReachesTheCloud() async {
    let app = cloudModel()
    let job = app.jobs[0]
    let run = Task { await app.ai.writeJobSummary(job) }
    await waitFor { app.asksAge }
    #expect(app.asksAge)
    app.answerAge(false)
    await run.value
    #expect(app.previewAsk == nil && cloudCalls(app) == 0)
    #expect(app.job(job.id)?.summary?.source == .APP)
  }

  @Test func aStandingYesSendsWithNoSheet() async {
    let app = cloudModel()
    app.saveAdult(true)
    app.prefs.standingConsent = [Feature.jobSummary.rawValue]
    let job = app.jobs[0]
    await app.ai.writeJobSummary(job)
    #expect(app.previewAsk == nil)
    #expect(cloudCalls(app) == 1)
  }
}
