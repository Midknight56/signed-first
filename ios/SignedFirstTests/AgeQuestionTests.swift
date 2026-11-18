import Foundation
import HybridKit
import HybridKitTesting
import Testing
@testable import Signed_First

/// The 18 or older question (spec B 3.18, 4.7 "Cloud off", R G13; Android AgeQuestionTest, web age-question.test.ts):
/// asked once, before the first cloud send, on every path, the ready workspace too. No keeps the cloud off and is not
/// asked again. The second reader (spec B 3.11, 16 C2) runs only with a standing yes; else only a tap on its chip asks.
@MainActor
struct AgeQuestionTests {
  func cloudModel(online: Bool = true) -> AppModel {
    let app = makeModel(availability: .deviceNotEligible)
    app.loadReadyWorkspace()
    app.remote.set("cloud_enabled", "true")
    app.config.markFetched()
    app.config.setUserCloudSwitch(true)
    app.setOffline(!online)
    return app
  }

  func draft(_ app: AppModel) -> OrderRecord { app.makeDraft(job: app.jobs[0], ask: "add two pot lights in the hall")! }

  func waitFor(_ done: () -> Bool) async {
    for _ in 0..<100 where !done() { try? await Task.sleep(for: .milliseconds(20)) }
  }

  @Test func theReadyWorkspaceAsksBeforeThePreviewSheetAndYesIsKept() async {
    let app = cloudModel()
    let o = draft(app)
    app.ai.draft(orderId: o.id)
    await waitFor { app.asksAge }
    #expect(app.asksAge, "the age question is up before anything else")
    #expect(app.draftRuns[o.id]?.phase != .needsPreview, "the preview sheet waits for the answer")
    app.answerAge(true)
    await waitFor { app.draftRuns[o.id]?.phase == .needsPreview }
    #expect(app.draftRuns[o.id]?.phase == .needsPreview)
    #expect(app.prefs.adultConfirmed == true)
    #expect(app.fake!.requests.isEmpty)
  }

  @Test func noSendsNothingTurnsTheCloudOffAndIsNotAskedAgain() async {
    let app = cloudModel()
    let o = draft(app)
    app.ai.draft(orderId: o.id)
    await waitFor { app.asksAge }
    app.answerAge(false)
    await waitFor { app.draftRuns[o.id] != nil }
    #expect(app.draftRuns[o.id]?.phase == .cloudOff, "no preview sheet after No")
    #expect(app.fake!.requests.isEmpty && app.sent.isEmpty)
    #expect(app.prefs.adultConfirmed == false && app.prefs.useCloud == false && !app.cloudOn)
    app.ai.draft(orderId: o.id)
    try? await Task.sleep(for: .milliseconds(100))
    #expect(!app.asksAge, "not asked again")
  }

  @Test func aStandingYesFromBeforeTheQuestionStillAsks() async {
    let app = cloudModel()
    app.prefs.standingConsent = [Feature.scopeDraft.rawValue]
    let o = draft(app)
    #expect(!app.ai.hasStandingConsent(.scopeDraft), "a standing yes is not an answer to 18 or older")
    app.ai.draft(orderId: o.id)
    await waitFor { app.asksAge }
    #expect(app.asksAge)
    #expect(app.fake!.requests.isEmpty)
  }

  @Test func aDraftQueuedForLaterAsksFirstAndNoQueuesNothing() async {
    let app = cloudModel(online: false)
    let o = draft(app)
    let queued = Task { await app.ai.queueDraft(o, state: .signal) }
    await waitFor { app.asksAge }
    #expect(app.asksAge)
    app.answerAge(false)
    #expect(await queued.value == false)
    #expect(app.queued.isEmpty, "nothing is queued")
  }

  @Test func aQueuedJobSendsOnlyWithAYesNobodyIsThereToAsk() async {
    let app = cloudModel()
    let o = draft(app)
    app.ai.enqueue(feature: .scopeDraft, envelope: app.ai.scopeEnvelope(o)!, orderId: o.id, jobId: o.jobId, state: .signal)
    await app.ai.runQueue()
    #expect(!app.asksAge)
    #expect(app.fake!.requests.isEmpty)
    #expect(app.queued.allSatisfy { $0.state == .signal })
  }

  @Test func theClauseReadAsksBeforeThePreviewAndNoSendsNothing() async {
    let app = cloudModel()
    let step = Task { await app.ai.clauseStep(text: "Payment is due 30 days after the invoice.") }
    await waitFor { app.asksAge }
    #expect(app.asksAge)
    app.answerAge(false)
    #expect(await step.value == .nothing)
    #expect(app.fake!.requests.isEmpty)
  }

  @Test func theSettingsAnswerSavesNoToo() {
    let app = cloudModel()
    app.saveAdult(false)
    #expect(app.prefs.adultConfirmed == false && app.prefs.useCloud == false && !app.cloudOn)
    app.saveAdult(true)
    #expect(app.prefs.adultConfirmed == true && app.prefs.useCloud == true)
  }

  // MARK: The second reader

  @Test func aDraftWithNoStandingYesLeavesTheReaderOffAndMakesNoCloudCall() async {
    let app = cloudModel()
    app.saveAdult(true)
    var o = draft(app)
    o.lines = app.orders.first { !$0.lines.isEmpty }!.lines
    app.saveOrderRaw(o)
    app.ai.queueSecondReader(app.order(o.id)!)
    #expect(app.order(o.id)?.secondReader?.status == .off)
    try? await Task.sleep(for: .milliseconds(100))
    #expect(!app.fake!.requests.contains { $0.prompt.contains("second") || $0.route != .device })
    #expect(app.readerRuns.isEmpty)
  }

  @Test func aStandingYesForTheReaderRunsIt() async {
    let app = cloudModel()
    app.saveAdult(true)
    app.prefs.standingConsent = [Feature.secondReader.rawValue]
    var o = draft(app)
    o.lines = app.orders.first { !$0.lines.isEmpty }!.lines
    app.saveOrderRaw(o)
    app.ai.queueSecondReader(app.order(o.id)!)
    #expect(app.order(o.id)?.secondReader?.status != .off)
  }
}

/// A draft queued with no signal (spec 3.7, 3.8; Android ScreensOrder.kt DraftRun.Phase.Waiting): the card says
/// "Waiting for signal" until the queue sends it or it is taken out.
@MainActor
struct WaitingForSignalTests {
  @Test func aDraftQueuedForSignalSaysWaitingUntilItLeavesTheQueue() async {
    let app = makeModel(availability: .deviceNotEligible)
    app.loadReadyWorkspace()
    app.saveAdult(true)
    app.setOffline(true)
    let o = app.makeDraft(job: app.jobs[0], ask: "add two pot lights in the hall")!
    #expect(!app.ai.waitsForSignal(o.id))
    #expect(await app.ai.queueDraft(o, state: .signal))
    #expect(app.ai.waitsForSignal(o.id), "the queued draft waits for signal")
    app.queued.removeAll()
    #expect(!app.ai.waitsForSignal(o.id))
  }
}
