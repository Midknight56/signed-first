import Foundation
import HybridKit
import HybridKitTesting
import SignedLogic
import Testing
@testable import Signed_First

/// A clause read with no signal and no device model (spec 3.18, SF-IOS-GAPS I9; web ai.ts readClauseRun, Android
/// CoreActs.kt): the preview sheet comes now, while the person is here; Send queues one clause_cards job holding the
/// words that were shown; Cancel queues nothing; when signal returns the queue runs the read and saves the cards.
@MainActor
struct ClauseQueueTests {
  let clause = fixtureJSON("clause.c1.json")["text"] as! String

  func offlineModel() -> AppModel {
    let app = makeModel(availability: .deviceNotEligible)
    app.loadReadyWorkspace()
    app.remote.set("cloud_enabled", "true")
    app.config.markFetched()
    app.config.setUserCloudSwitch(true)
    app.saveAdult(true)
    app.setOffline(true)
    return app
  }

  var clauseJobs: (AppModel) -> [QueuedRequest] { { $0.queued.filter { $0.feature == Feature.clauseCards.rawValue } } }

  @Test func offlineWithNoDeviceAsksNowAndSendQueuesTheShownWords() async {
    let app = offlineModel()
    guard case let .previewQueued(env) = await app.ai.clauseStep(text: clause) else { Issue.record("no preview before the wait"); return }
    #expect(env.input.contains("written change order"))
    #expect(clauseJobs(app).isEmpty, "nothing waits before Send")
    app.ai.queueClause(text: clause, words: "The Owner pays within 30 days.")
    let jobs = clauseJobs(app)
    #expect(jobs.count == 1 && jobs.first?.state == .signal)
    #expect(jobs.first?.envelope.input.contains("pays within 30 days") == true, "the job holds the words that were shown")
    #expect(app.clause?.status == .waiting)
  }

  @Test func cancelQueuesNothing() async {
    let app = offlineModel()
    guard case .previewQueued = await app.ai.clauseStep(text: clause) else { Issue.record("no preview"); return }
    #expect(clauseJobs(app).isEmpty)
    #expect(app.clause?.status != .waiting)
  }

  @Test func aStandingYesQueuesWithNoSheet() async {
    let app = offlineModel()
    app.prefs.standingConsent = [Feature.clauseCards.rawValue]
    #expect(await app.ai.clauseStep(text: clause) == .queued)
    #expect(clauseJobs(app).count == 1)
  }

  @Test func signalBackRunsTheReadAndSavesTheCards() async {
    let app = offlineModel()
    app.saveClause(ClauseRecord(text: clause, cards: [], updatedAt: Dates.stamp()))
    app.ai.queueClause(text: clause, words: nil)
    let reply = fixtureJSON("model/clause_cards/c1.json")["raw"] as! String
    app.fake!.push(.answer(reply, source: .inCloud, model: "gemini-2.5-flash"))
    app.setOffline(false)
    await app.ai.runQueue()
    for _ in 0..<100 where app.clause?.status != .read { try? await Task.sleep(for: .milliseconds(20)) }
    #expect(app.clause?.status == .read && app.clause?.cards.isEmpty == false)
    #expect(clauseJobs(app).allSatisfy { $0.state == .done })
    #expect(app.fake!.requests.count == 1)
  }

  @Test func aClauseJobWithNoYesNeverSends() async {
    let app = offlineModel()
    app.saveClause(ClauseRecord(text: clause, cards: [], updatedAt: Dates.stamp()))
    app.ai.enqueue(feature: .clauseCards, envelope: app.ai.clauseEnvelope(text: clause)!, orderId: nil, jobId: nil, state: .signal)
    app.setOffline(false)
    await app.ai.runQueue()
    try? await Task.sleep(for: .milliseconds(100))
    #expect(app.fake!.requests.isEmpty)
  }
}
