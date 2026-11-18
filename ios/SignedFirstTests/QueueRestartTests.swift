import Foundation
import HybridKit
import HybridKitTesting
import SignedLogic
import Testing
@testable import Signed_First

/// A queued clause read survives a restart with its own yes (web and Android keep the job and its "approved" on disk):
/// queued with Send, the app starts again from disk, signal comes back, and it sends. With no Send it still never sends.
@MainActor
struct QueueRestartTests {
  let clause = fixtureJSON("clause.c1.json")["text"] as! String
  let folder = FileManager.default.temporaryDirectory.appending(path: "sf-tests-\(UUID().uuidString)")
  let defaults = UserDefaults(suiteName: "sf-tests-\(UUID().uuidString)")!

  /// A model on this test's folder and defaults: the ready workspace, the cloud open, 18 or older, no signal.
  func start(first: Bool) -> AppModel {
    let app = AppModel(folder: folder, defaults: defaults, backend: FakeBackend([], availability: .deviceNotEligible))
    if first { app.loadReadyWorkspace() }
    app.remote.set("cloud_enabled", "true")
    app.config.markFetched()
    app.config.setUserCloudSwitch(true)
    app.saveAdult(true)
    app.setOffline(true)
    return app
  }

  func signalBack(_ app: AppModel) async {
    let reply = fixtureJSON("model/clause_cards/c1.json")["raw"] as! String
    app.fake!.push(.answer(reply, source: .inCloud, model: "gemini-2.5-flash"))
    app.setOffline(false)
    await app.ai.runQueue()
    for _ in 0..<50 where app.fake!.requests.isEmpty { try? await Task.sleep(for: .milliseconds(20)) }
  }

  @Test func aQueuedReadWithItsSendStillSendsAfterARestart() async {
    let first = start(first: true)
    first.saveClause(ClauseRecord(text: clause, cards: [], updatedAt: Dates.stamp()))
    first.ai.queueClause(text: clause, words: nil)
    let again = start(first: false)
    let jobs = again.queued.filter { $0.feature == Feature.clauseCards.rawValue }
    #expect(jobs.count == 1 && jobs.first?.approved == true && jobs.first?.state == .signal)
    await signalBack(again)
    #expect(again.fake!.requests.count == 1)
  }

  @Test func aQueuedReadWithNoSendNeverSendsAfterARestart() async {
    let first = start(first: true)
    first.saveClause(ClauseRecord(text: clause, cards: [], updatedAt: Dates.stamp()))
    first.ai.enqueue(feature: .clauseCards, envelope: first.ai.clauseEnvelope(text: clause)!, orderId: nil, jobId: nil, state: .signal)
    let again = start(first: false)
    #expect(again.queued.count == 1 && again.queued.first?.approved == false)
    await signalBack(again)
    #expect(again.fake!.requests.isEmpty)
  }
}
