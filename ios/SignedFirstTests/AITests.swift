import Foundation
import FoundationModels
import HybridKit
import HybridKitTesting
import SignedLogic
import Testing
@testable import Signed_First

/// The six calls on the kit's `FakeBackend`.
@MainActor
struct AITests {
  func wait(_ app: AppModel, until done: () -> Bool) async {
    for _ in 0..<100 where !done() { try? await Task.sleep(for: .milliseconds(50)) }
  }

  func newDraft(_ app: AppModel, ask: String) -> OrderRecord { app.makeDraft(job: app.jobs[0], ask: ask)! }

  @Test func theDeviceDraftOfE1PricesToTheFixtureTotal() async {
    let app = readyModel()
    let o = newDraft(app, ask: "add two pot lights in the hall, client supplies fixtures, adds one day")
    app.ai.draft(orderId: o.id)
    await wait(app) { app.order(o.id)?.lines.isEmpty == false && app.draftRuns[o.id] == nil }
    let got = app.order(o.id)!
    #expect(got.totals.totalCents == 37260 && got.daysAdded == 1 && got.draftSource == .ON_DEVICE)
    #expect(got.note?.text.hasSuffix("This change adds $372.60 to the price. Days added: 1 day.") == true)
    // The cloud is never touched without consent: every request was an on device one.
    #expect(app.fake!.requests.allSatisfy { $0.route == .device })
  }

  @Test func withNoDeviceModelAndNoConsentTheCloudPreviewShowsFirst() async {
    let app = makeModel(availability: .deviceNotEligible)
    app.loadReadyWorkspace()
    app.remote.set("cloud_enabled", "true")
    app.config.markFetched()
    app.config.setUserCloudSwitch(true)
    let o = newDraft(app, ask: "add two pot lights in the hall, client supplies fixtures, adds one day")
    app.saveAdult(true)
    app.ai.draft(orderId: o.id)
    #expect(app.draftRuns[o.id]?.phase == .needsPreview || app.draftRuns[o.id]?.phase == .noSignalNoModel)
    #expect(app.fake!.requests.isEmpty)
  }

  @Test func noSignalAndNoModelOffersByHandOrLater() {
    let app = makeModel(availability: .deviceNotEligible)
    app.loadReadyWorkspace()
    app.setOffline(true)
    let o = newDraft(app, ask: "add two pot lights in the hall")
    app.ai.draft(orderId: o.id)
    #expect(app.draftRuns[o.id]?.phase == .noSignalNoModel)
    #expect(app.fake!.requests.isEmpty)
  }

  @Test func aLateAnswerAfterAHandEditIsDropped() async {
    let app = readyModel()
    let o = newDraft(app, ask: "add two pot lights in the hall, client supplies fixtures, adds one day")
    app.ai.draft(orderId: o.id)
    var edited = app.order(o.id)!
    edited.daysAdded = 5
    app.saveOrder(edited)
    await wait(app) { app.draftRuns[o.id] == nil }
    try? await Task.sleep(for: .milliseconds(300))
    #expect(app.order(o.id)?.lines.isEmpty == true)
    #expect(app.order(o.id)?.daysAdded == 5)
  }

  /// The reader runs on its own only with a Yes to 18 or older and a standing yes (spec B 3.11).
  func readerYes(_ app: AppModel) {
    app.saveAdult(true)
    app.prefs.standingConsent.append(Feature.secondReader.rawValue)
  }

  @Test func theSecondReaderFindsTheMissedOutletAndAddItAppendsIt() async {
    let app = readyModel()
    app.remote.set("cloud_enabled", "true")
    app.config.markFetched()
    readerYes(app)
    let ask = "add two pot lights in the hall, client supplies fixtures. also move the outlet by the door"
    var o = newDraft(app, ask: ask)
    // The draft knows only the pot light line, so the second reader has something to add.
    let lines = try! JSONDecoder().decode([Line].self, from: JSONSerialization.data(withJSONObject: (fixtureJSON("asks.json")["asks"] as! [[String: Any]])[0]["lines"]!))
    o.lines = lines.map { var l = $0; l.calc = nil; l.source = "add two pot lights in the hall"; return l }
    app.saveOrder(o)
    app.ai.queueSecondReader(app.order(o.id)!)
    await wait(app) { app.order(o.id)?.secondReader?.status == .missed }
    #expect(app.order(o.id)?.secondReader?.status == .missed)
    #expect(app.order(o.id)?.secondReader?.missed?.first?.quote == "also move the outlet by the door")
    #expect(app.ai.spec(.secondReader).mode == .onlyInCloud)
  }

  /// A line the person typed can hold the client's name. The second reader sends each line scrubbed, as web
  /// (ai.ts scrubFor on each line) and Android (scrubbed on each PromptLineRow) do: in the preview and in the send.
  @Test func theSecondReaderSendsEachLineScrubbed() async throws {
    let app = readyModel()
    app.remote.set("cloud_enabled", "true")
    app.config.markFetched()
    readerYes(app)
    let job = app.jobs[0]
    let name = try #require(job.clientName)
    var o = newDraft(app, ask: "add two pot lights in the hall")
    o.lines = [Line(id: "l1", work: "Pot lights, ask \(name) where", source: "add two pot lights in the hall", trade: .electrical,
                    qtyMilli: 2000, unit: .each, credit: false, minutes: 60)]
    app.saveOrder(o)
    let words = name.split(separator: " ").map(String.init).filter { $0.count >= 3 }
    let preview = try #require(app.ai.readerEnvelope(app.order(o.id)!))
    for word in words { #expect(!preview.input.localizedCaseInsensitiveContains(word), "preview holds \(word)") }
    #expect(preview.input.contains("Pot lights, ask the client where"))
    app.ai.queueSecondReader(app.order(o.id)!)
    await wait(app) { app.fake?.requests.isEmpty == false }
    let sent = try #require(app.fake?.requests.first?.prompt)
    for word in words { #expect(!sent.localizedCaseInsensitiveContains(word), "send holds \(word)") }
    #expect(sent.contains("Pot lights, ask the client where"))
  }

  /// The reader's model has its own free daily limit (receipt: gemini-3.8-flash 429 while gemini-3.5-flash-lite answered,
  /// 17 Nov). A reader 429 marks only the reader as waiting for the cloud; drafts are not blocked (web reader-quota.test.ts).
  @Test func aReader429MarksOnlyTheReaderAsWaitingForTheCloud() async {
    let app = readyModel()
    app.remote.set("cloud_enabled", "true")
    app.config.markFetched()
    readerYes(app)
    var o = newDraft(app, ask: "add two pot lights in the hall")
    o.lines = [Line(id: "l1", work: "Pot lights", source: "add two pot lights in the hall", trade: .electrical, qtyMilli: 2000, unit: .each, credit: false, minutes: 60)]
    app.saveOrder(o)
    for _ in app.ai.spec(.secondReader).cloudModels { app.fake?.push(.http(429, "Resource exhausted")) }
    app.ai.queueSecondReader(app.order(o.id)!)
    await wait(app) { app.order(o.id)?.secondReader?.status == .unavailable }
    #expect(app.order(o.id)?.secondReader?.status == .unavailable)
    #expect(app.readerQuotaSpent)
    #expect(!app.cloudQuotaSpent)
    #expect(app.readerKey(app.order(o.id)?.secondReader) == "cloud.quota")
  }

  @Test func theSecondReaderWaitsForSignalWhenTheCloudIsOff() {
    let app = readyModel()
    readerYes(app)
    let o = newDraft(app, ask: "add two pot lights in the hall")
    var d = o
    d.lines = [Line(id: "l1", work: "Pot lights", source: "add two pot lights in the hall", trade: .electrical, qtyMilli: 2000, unit: .each, credit: false, minutes: 60)]
    app.saveOrder(d)
    app.ai.queueSecondReader(app.order(o.id)!)
    #expect(app.order(o.id)?.secondReader?.status == .waiting)
  }

  @Test func theFeatureModesMatchTheSpecTable() {
    let ai = readyModel().ai!
    #expect(ai.spec(.clientLine).mode == .onlyOnDevice)
    #expect(ai.spec(.scopeDraft).mode == .preferOnDevice)
    #expect(ai.spec(.clientSummary).mode == .onlyOnDevice)
    #expect(ai.spec(.secondReader).mode == .onlyInCloud)
    #expect(ai.spec(.clauseCards).mode == .preferInCloud)
    #expect(ai.spec(.jobSummary).mode == .preferInCloud)
    #expect(ai.spec(.clientLine).allowedModes == [.onlyOnDevice])
  }

  @Test func theClientDetailsAreSplitOnTheDeviceAndNeverSentUp() async {
    let app = readyModel()
    let r = await app.ai.splitClientLine("Dana Whitfield, 14 Birch Lane, 902 555 0143, dana@example.com")
    #expect(r?.fields.name == "Dana Whitfield" && r?.fields.phone == "902 555 0143")
    #expect(app.fake!.requests.allSatisfy { $0.route == .device })
    let off = makeModel(availability: .deviceNotEligible)
    #expect(await off.ai.splitClientLine("Dana, 902 555 0143") == nil)
  }

  @Test func thePriceLineToolKeepsOnlyQuotedUniqueLinesAndAnswersWithNoMoney() async throws {
    let rec = ToolRecorder(askScrubbed: "add two pot lights in the hall. also move the outlet by the door")
    let tool = PriceLineTool(recorder: rec, counter: nil)
    func call(_ source: String, _ work: String) async throws -> String {
      try await tool.call(arguments: .init(GeneratedContent(json: "{\"work\":\"\(work)\",\"source\":\"\(source)\",\"trade\":\"electrical\",\"qty\":2,\"unit\":\"each\",\"credit\":false,\"materials\":[]}")))
    }
    #expect(try await call("add two pot lights in the hall", "Pot lights") == "Line 1 saved. The app will price it.")
    #expect(try await call("add two pot lights in the hall", "Pot lights") == "Already saved.")
    #expect(try await call("paint the moon", "Paint") == "Not saved. The source was not found in the note.")
    #expect(rec.accepted.count == 1)
    let answers = ["Line 1 saved. The app will price it.", "Already saved.", "Not saved. The source was not found in the note."]
    #expect(answers.allSatisfy { $0.rangeOfCharacter(from: .decimalDigits.subtracting(CharacterSet(charactersIn: "1"))) == nil && !$0.contains("$") })
    rec.cancel()
    #expect(try await call("also move the outlet by the door", "Outlet") == "Not saved.")
  }

  @Test func theDeviceDraftThroughTheToolPathUsesTheFakesToolCall() async {
    let app = readyModel()
    app.ai.useTools = true
    let o = newDraft(app, ask: "move the outlet by the door")
    app.fake!.push(.callTools("{\"work\":\"Move the outlet\",\"source\":\"move the outlet by the door\",\"trade\":\"electrical\",\"qty\":1,\"unit\":\"each\",\"credit\":false,\"materials\":[]}", then: "Finished.", source: .onDevice))
    app.ai.draft(orderId: o.id)
    await wait(app) { app.order(o.id)?.lines.isEmpty == false }
    let got = app.order(o.id)!
    #expect(got.lines.count == 1 && got.lines[0].taskItemId == "t-outlet-move" && got.lines[0].minutes == 60)
    #expect(app.ai.toolCounter.value == 1)
  }

  @Test func thePriceLineToolKeepsAnUncountedClientPart() async throws {
    let app = readyModel()
    app.ai.useTools = true
    let ask = "add two pot lights in the hall, client supplies fixtures"
    let raw = """
    {"work":"Install pot lights in the hall","source":"add two pot lights in the hall","trade":"electrical","qty":2,"unit":"each","credit":false,
    "materials":[{"name":"Pot light fixture","qty":0,"unit":"each","clientSupplies":true}]}
    """
    app.fake!.push(.callTools(raw, then: "Finished.", source: .onDevice))
    let draft = newDraft(app, ask: ask)
    app.ai.draft(orderId: draft.id)
    await wait(app) { app.order(draft.id)?.lines.isEmpty == false }
    let order = try #require(app.order(draft.id))
    #expect(order.lines.first?.materials.first?.qtyMilli == 0)
    #expect(order.note?.text.contains("You supply: Pot light fixture.") == true)
  }

  @Test(arguments: [true, false])
  func clientSummaryChecksTheReplyAgainstTheWorkLabels(_ valid: Bool) async throws {
    let app = readyModel()
    let works = "Install pot lights in the hall"
    let material = Material(name: "Fixtures", qtyMilli: 0, unit: .each, clientSupplies: true, priceFrom: .client)
    var order = newDraft(app, ask: "add two pot lights in the hall, client supplies fixtures")
    order.lines = [Line(id: "l1", work: works, source: "add two pot lights in the hall", trade: .electrical,
                        qtyMilli: 2000, unit: .each, credit: false, minutes: 60, materials: [material])]
    try #require(app.saveOrder(order))
    order = try #require(app.order(order.id))
    let accepted = "We will fit pot lights in the hall."
    let raw = valid ? " **We will** fit pot lights in the hall. " : "We will install fixtures in the hall."
    app.fake!.push(.answer(raw, source: .onDevice))
    app.ai.scheduleIntro(order)
    await wait(app) { app.telemetry.ring.contains { $0.name == "note_done" } }

    let request = try #require(app.fake!.requests.first)
    #expect(app.fake!.requests.count == 1)
    #expect(request.route == .device)
    #expect(request.prompt.contains("Use only the words in the work list."))
    #expect(request.prompt.contains("- Install pot lights in the hall, Fixtures"))
    let saved = try #require(app.order(order.id))
    #expect(saved.draftRevision == order.draftRevision + (valid ? 1 : 0))
    #expect(saved.note?.introSource == (valid ? .ON_DEVICE : .APP))
    #expect(saved.note?.intro == (valid ? accepted : Signing.codeIntro))
    #expect(saved.note?.text.contains("You supply: Fixtures.") == true)
    let ledger = await app.ai.ledger.store.entries()
    #expect(ledger.first?.ok == valid)
  }

  @Test func aDraftWithOneBadRowIsRefusedWholeThenTheRetryAnswerIsUsed() async throws {
    let app = readyModel()
    let ask = "add two pot lights in the hall, client supplies fixtures, adds one day"
    let drafts = fixtureJSON("guard.cases.json")["drafts"] as! [[String: Any]]
    let good = fixtureJSON(drafts.first { $0["ask"] as? String == ask }!["reply"] as! String)["raw"] as! String
    var answer = try #require(Checks.parse(good) as? [String: Any])
    var rows = try #require(answer["lines"] as? [[String: Any]])
    rows[0]["qty"] = -1
    answer["lines"] = rows
    let bad = String(decoding: try JSONSerialization.data(withJSONObject: answer), as: UTF8.self)
    app.fake!.push(.answer(bad, source: .onDevice), .answer(good, source: .onDevice))
    let o = newDraft(app, ask: ask)
    app.ai.draft(orderId: o.id)
    await wait(app) { app.order(o.id)?.lines.isEmpty == false && app.draftRuns[o.id] == nil }
    // The bad answer kept no rows: the totals are the second answer's.
    #expect(app.order(o.id)?.totals.totalCents == 37260)
    // The draft's own two calls come first; the note and the second reader ask more after it.
    let prompts = app.fake!.requests.map(\.prompt)
    #expect(prompts.count >= 2 && !prompts[0].hasPrefix("Your last answer"))
    #expect(prompts[1].hasPrefix("Your last answer broke this rule: keep to the limits: lines[0].qty"))
    // The run is marked retried: the ledger holds the rule of the refused first answer on the good run.
    let entry = try #require(await app.ledgerStore.entries().last { $0.feature == "scope_draft" })
    #expect(entry.ok && entry.rejectReason?.hasPrefix("keep to the limits: lines[0].qty") == true)
  }
}
