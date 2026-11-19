import Foundation
import HybridKit
import HybridKitTesting
import SignedLogic
import Testing
@testable import Signed_First

/// SF-IOS-GAPS I22, R40 (web source-not-reported.test.ts, Android SourceNotReportedTest): an answer with no reported
/// side stores UNKNOWN on the draft, the clause and the job summary, and the chip says "Source not reported", never
/// cloud or device. A synced row that web or Android wrote with UNKNOWN reads on the iPhone.
@MainActor
struct SourceNotReportedTests {
  let clause = fixtureJSON("clause.c1.json")["text"] as! String

  func reencode<T: Codable>(_ value: T, _ change: (inout [String: Any]) -> Void) throws -> T {
    var obj = try #require(JSONSerialization.jsonObject(with: JSONEncoder().encode(value)) as? [String: Any])
    change(&obj)
    return try JSONDecoder().decode(T.self, from: JSONSerialization.data(withJSONObject: obj))
  }

  @Test func aSyncedRowWithUnknownDecodes() throws {
    let app = readyModel()
    let o = try #require(app.orders.first)
    let order = try reencode(o) { $0["draftSource"] = "UNKNOWN" }
    #expect(order.draftSource?.rawValue == "UNKNOWN")
    let c = try reencode(ClauseRecord(text: clause, cards: [], updatedAt: Dates.stamp())) { $0["source"] = "UNKNOWN" }
    #expect(c.source?.rawValue == "UNKNOWN")
    let s = try reencode(JobSummaryRecord(text: "Hall work", source: .APP, model: nil, at: Dates.stamp())) { $0["source"] = "UNKNOWN" }
    #expect(s.source.rawValue == "UNKNOWN")
  }

  @Test func theStoredWordIsUnknownWhenTheSideIsNotReported() {
    #expect(sourceWord(.inCloud, reported: false) == "UNKNOWN")
    #expect(sourceWord(.onDevice, reported: false) == "UNKNOWN")
    #expect(sourceWord(.inCloud, reported: true) == "IN_CLOUD")
    #expect(sourceWord(.onDevice, reported: true) == "ON_DEVICE")
  }

  @Test func theChipSaysSourceNotReported() {
    #expect(SourceChip.label(.inCloud, unknown: true) == "Source not reported")
    #expect(SourceChip.label(.inCloud, unknown: false) == T("chip.inCloud"))
  }

  @Test func aClauseReadWithNoReportedSideStoresUnknown() async {
    let app = makeModel(availability: .deviceNotEligible)
    app.loadReadyWorkspace()
    app.remote.set("cloud_enabled", "true")
    app.config.markFetched()
    app.config.setUserCloudSwitch(true)
    app.saveAdult(true)
    app.setOffline(true)
    app.saveClause(ClauseRecord(text: clause, cards: [], updatedAt: Dates.stamp()))
    app.ai.queueClause(text: clause, words: nil)
    // The backend gives no modelVersion, so the kit reports cloud with sourceReported false.
    app.fake!.push(.answer(fixtureJSON("model/clause_cards/c1.json")["raw"] as! String, source: .inCloud, model: ""))
    app.setOffline(false)
    await app.ai.runQueue()
    for _ in 0..<100 where app.clause?.status != .read { try? await Task.sleep(for: .milliseconds(20)) }
    #expect(app.clause?.status == .read)
    #expect(app.clause?.source?.rawValue == "UNKNOWN")
  }

  @Test func aDraftWithNoReportedSideStoresUnknown() async throws {
    let app = readyModel()
    app.remote.set("cloud_enabled", "true")
    app.config.markFetched()
    app.config.setUserCloudSwitch(true)
    app.saveAdult(true)
    app.setOffline(true)
    let o = try #require(app.makeDraft(job: app.jobs[0], ask: "add two pot lights in the hall"))
    let env = try #require(app.ai.scopeEnvelope(app.order(o.id)!))
    app.ai.enqueue(feature: .scopeDraft, envelope: env, orderId: o.id, jobId: o.jobId, state: .signal)
    app.fake!.push(.answer(fixtureJSON("model/scope_draft/e1.json")["raw"] as! String, source: .inCloud, model: ""))
    app.fake!.push(.answer("{\"missed\": []}", source: .inCloud, model: ""))
    app.setOffline(false)
    await app.ai.runQueue()
    for _ in 0..<100 where app.order(o.id)?.lines.isEmpty != false { try? await Task.sleep(for: .milliseconds(20)) }
    #expect(app.order(o.id)?.draftSource?.rawValue == "UNKNOWN")
  }
}
