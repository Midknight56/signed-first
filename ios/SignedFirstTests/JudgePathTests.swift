import Foundation
import HybridKit
import HybridKitTesting
import PDFKit
import SignedLogic
import Testing
@testable import Signed_First

@MainActor
struct JudgePathTests {
  private func screen(_ name: String) throws -> String {
    let ios = URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent()
    return try String(contentsOf: ios.appending(path: "SignedFirst/Screens/\(name).swift"), encoding: .utf8)
  }

  @Test func theCloudPreviewDoesNotPrintTheSchemaFilename() throws {
    let priceCard = try screen("PriceCardScreen")
    #expect(!priceCard.contains("envelope.outputSchemaId"))
  }

  @Test func theSharedClientCopyHasAnOrderNumberAndRecordCode() throws {
    let app = readyModel()
    let signed = try #require(app.orders.first { $0.signature != nil })
    let url = try #require(app.orderPdf(signed))
    let text = try #require(PDFDocument(url: url)?.string)
    #expect(text.contains(signed.displayLabel))
    #expect(text.contains("Record code"))
    #expect(!text.contains(signed.orderKey))
    #expect(url.lastPathComponent == "Change order \(signed.number).pdf")
    let hash = try #require(signed.signature?.recordHash)
    #expect(text.contains(Fmt.recordCode(hash)))
    #expect(!text.contains(hash))
  }

  @Test(arguments: ["add one day", "Add one day of demolition"])
  func theJudgeNoteTreatsADayAsScheduleOnly(_ work: String) async throws {
    let app = readyModel()
    let ask = "add two pot lights in the hall, client supplies fixtures, adds one day"
    let draft = try #require(app.makeDraft(job: app.jobs[0], ask: ask))
    let raw = fixtureJSON("model/scope_draft/e1.json")["raw"] as! String
    var answer = try #require(Checks.parse(raw) as? [String: Any])
    let rows = try #require(answer["lines"] as? [[String: Any]])
    answer["lines"] = [
      ["work": work, "source": "adds one day", "trade": "demolition", "qty": 1, "unit": "hour", "credit": false, "materials": []]
    ] + rows
    app.fake!.push(.answer(String(decoding: try JSONSerialization.data(withJSONObject: answer), as: UTF8.self), source: .onDevice, model: "apple"))
    app.ai.draft(orderId: draft.id)
    await AITests().wait(app) { app.draftRuns[draft.id]?.busyText == nil }
    let saved = try #require(app.order(draft.id))
    #expect(saved.lines.map(\.trade) == [.electrical])
    #expect(saved.daysAdded == 1)
    #expect(saved.totals.complete && saved.totals.totalCents == 37260)
  }

  @Test(arguments: [false, true])
  func aDisabledCloudWithSignalIsNotReportedAsNoSignal(_ standingConsent: Bool) throws {
    let app = makeModel(availability: .deviceNotEligible)
    app.loadReadyWorkspace()
    app.setOffline(false)
    app.saveAdult(true)
    if standingConsent { app.prefs.standingConsent = [Feature.scopeDraft.rawValue] }
    app.setCloud(false)
    let draft = try #require(app.makeDraft(job: app.jobs[0], ask: "add two pot lights"))
    app.ai.draft(orderId: draft.id)
    #expect(app.draftRuns[draft.id]?.phase == .cloudOff)
    #expect(app.fake!.requests.isEmpty)
    #expect(T(app.cloudOffKey) == "The cloud is off in your settings.")
  }

  @Test func aDayOfNamedWorkStaysInTheScope() {
    let setup = ChecksTests()
    let result = setup.checks.scopeDraft(setup.raw("model/scope_draft/g17c.json"),
      setup.ctx("adds one day of drywall patching", [.drywall]))
    #expect(result.lines.map(\.work) == ["add one day of drywall patching"])
  }

  @Test func checkNowUsesTheModelRefresh() throws {
    let settings = try screen("SettingsScreens")
    #expect(settings.contains("await app.checkModels("))
  }

  @Test func waitingDraftsHaveAnEditorThatSavesThroughTheQueue() throws {
    let settings = try screen("SettingsScreens")
    #expect(!settings.contains(#"Button(T("preview.edit")) {}"#))
    #expect(settings.contains("app.ai.editQueued("))
  }

  @Test func anUnusedLedgerFeatureHasAnEmptyState() throws {
    let settings = try screen("SettingsScreens")
    #expect(settings.contains(#"T("ledger.featureEmpty")"#))
    #expect(T("ledger.featureEmpty") == "No calls for this feature yet.")
  }

  @Test func checkingModelsReadsTheDeviceEvenWithoutSignal() async {
    let app = makeModel()
    await app.refreshGate()
    #expect(app.gateState == .ready)
    app.setOffline(true)
    app.fake!.setAvailability(.modelNotReady)
    let notice = await app.checkModels()
    #expect(app.gateState == .missing(.modelDownloading))
    #expect(notice == "models.checkNoSignal")
  }

  @Test func anEditedQueuedDraftSurvivesRestartAndSendsTheNewWords() async throws {
    let folder = FileManager.default.temporaryDirectory.appending(path: "sf-tests-\(UUID().uuidString)")
    let defaults = UserDefaults(suiteName: "sf-tests-\(UUID().uuidString)")!
    let app = AppModel(folder: folder, defaults: defaults, backend: FakeBackend([], availability: .deviceNotEligible))
    #expect(app.loadReadyWorkspace())
    app.saveAdult(true)
    app.setOffline(true)
    let draft = try #require(app.makeDraft(job: app.jobs[0], ask: "add one pot light"))
    #expect(await app.ai.queueDraft(draft, state: .signal))
    let queued = try #require(app.queued.first)
    let updated = "add two pot lights in the hall, client supplies fixtures, adds one day"
    #expect(app.ai.editQueued(queued.id, words: updated))
    #expect(app.fake!.requests.isEmpty)

    let restarted = AppModel(folder: folder, defaults: defaults, backend: FakeBackend([], availability: .deviceNotEligible))
    let saved = try #require(restarted.queued.first)
    #expect(restarted.ai.queuedWords(saved) == updated)
    #expect(saved.envelope.input.contains(updated))
    restarted.remote.set("cloud_enabled", "true")
    restarted.config.markFetched()
    let raw = fixtureJSON("model/scope_draft/e1.json")["raw"] as! String
    restarted.fake!.push(.answer(raw, source: .inCloud, model: "gemini"))
    restarted.setOffline(false)
    await restarted.ai.runQueue()
    await AITests().wait(restarted) { restarted.order(draft.id)?.totals.complete == true && restarted.draftRuns[draft.id] == nil }
    #expect(restarted.sent.first?.text == saved.envelope.instructions + saved.envelope.input)
    #expect(restarted.order(draft.id)?.totals.totalCents == 37260)
    #expect(restarted.order(draft.id)?.daysAdded == 1)
  }

  @Test func theReadyWorkspaceHasNoMadeUpReaderResult() {
    let app = readyModel()
    #expect(app.orders.count == 2)
    #expect(app.orders.allSatisfy { $0.secondReader == nil || $0.secondReader?.status == .off })
  }

  @Test func theReaderWaitsForConsentOnTheJudgeDraft() async throws {
    let app = readyModel()
    let draft = try #require(app.makeDraft(job: app.jobs[0], ask: "add two pot lights in the hall"))
    app.ai.draft(orderId: draft.id)
    await AITests().wait(app) { app.order(draft.id)?.secondReader?.status == .off }
    #expect(app.order(draft.id)?.secondReader?.status == .off)
    #expect(app.fake!.requests.allSatisfy { $0.route == .device })
  }

  @Test(arguments: [FailureKind.rateLimited, .serverBusy, .appCheck, .badRequest])
  func modelFailuresStayOutOfTheRequestHistoryAndExportsAsRawKeys(_ kind: FailureKind) async throws {
    let step = switch kind {
    case .rateLimited: (429, "Quota used up")
    case .serverBusy: (503, "Server busy")
    case .appCheck: (401, "App Check token is invalid")
    default: (400, "Bad request")
    }
    let error = FakeBackend.Step.http(step.0, step.1)
    let next = kind == .serverBusy ? FakeBackend.Step.http(400) : error
    let (app, id) = await CloudAccessTests().cloudDraft(error, next, next, next, next, next, next, next)
    await AITests().wait(app) { app.draftRuns[id]?.busyText == nil }
    #expect(app.draftRuns[id]?.busyText == nil)
    let history = try #require(app.sent.last)
    for failure in FailureKind.allCases where failure.rawValue.contains("_") {
      #expect(!history.result.contains(failure.rawValue))
      #expect(!app.ledgerCsv(app.jobs[0]).contains(failure.rawValue))
    }
    let url = try #require(app.exportLedger(app.jobs[0], pdf: true))
    let pdf = try #require(PDFDocument(url: url)?.string)
    #expect(!pdf.contains(kind.rawValue))
  }
}
