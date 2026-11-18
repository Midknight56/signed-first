import Foundation
import HybridKit
import HybridKitTesting
import SignedLogic
import Testing
@testable import Signed_First

@MainActor
struct AppModelTests {
  let e1 = fixtureJSON("asks.json")["asks"] as! [[String: Any]]

  func draft(_ app: AppModel, approve: Bool = true) -> OrderRecord {
    let job = app.jobs[0]
    var d = app.makeDraft(job: job, ask: "add two pot lights in the hall, client supplies fixtures, adds one day")!
    let lines = try! JSONDecoder().decode([Line].self, from: JSONSerialization.data(withJSONObject: e1[0]["lines"]!))
    d.lines = lines.map { var l = $0; l.calc = nil; return l }
    d.daysAdded = 1
    d.draftSource = .ON_DEVICE
    #expect(app.saveOrder(d))
    if approve { app.approveDetails(app.order(d.id)!) }
    return app.order(d.id)!
  }

  let strokes = [Stroke(p: [100, 500, 0, 150, 420, 30, 210, 560, 60, 260, 440, 90, 300, 520, 120, 360, 470, 150, 420, 530, 180, 480, 480, 210])]

  @Test func theReadyWorkspaceStandsAtTheFixtureTotal() {
    let app = readyModel()
    let job = app.jobs[0]
    #expect(app.jobNowCents(job) == fixtureJSON("workspace.w1.json")["expectedJobNowCents"] as! Int)
    #expect(app.orders(of: job).map(\.status) == [.declined, .signed])
    #expect(app.book.count == 16 && app.book.allSatisfy(\.confirmed))
    #expect(app.verify(app.orders(of: job).first { $0.status == .signed }!))
  }

  @Test func setupNeedsANameAndOneRateAndKeepsTheStarterBookUnchecked() {
    let app = makeModel()
    var f = AppModel.SetupForm()
    #expect(app.setupError(f) != nil)
    f.businessName = "Tall Thistle"
    #expect(app.setupError(f) == T("rates.err"))
    f.tradeRatesCents = ["electrical": 9600]
    #expect(app.saveSetup(f))
    #expect(app.firstRunDone && app.book.count == 16 && app.book.allSatisfy { !$0.confirmed })
  }

  @Test func theStoreRefusesARecordTheSchemaRejects() {
    let app = readyModel()
    var bad = app.business!
    bad.taxBp = 9999
    #expect(!app.saveBusiness(bad))
    #expect(app.business?.taxBp == 1500)
  }

  @Test func theCanSignGateGivesEachMessageInTurn() {
    let app = readyModel()
    let job = app.jobs[0]
    var o = app.makeDraft(job: job, ask: "x")!
    #expect(app.signBlocker(o) == T("block.addLine"))
    o.lines = [Line(id: "l1", work: "Do a thing", source: "", trade: .electrical, qtyMilli: 1000, unit: .each, credit: false)]
    app.saveOrder(o)
    o = app.order(o.id)!
    #expect(app.signBlocker(o) == T("block.hours", ["n": 1]))
    o.lines[0].minutes = 6001
    app.saveOrder(o)
    #expect(app.lastError != nil)
    o.lines[0].minutes = 60
    o.lines[0].minutesFrom = .typed
    app.saveOrder(o)
    o = app.order(o.id)!
    #expect(app.signBlocker(o) == T("block.details"))
    app.approveDetails(o)
    #expect(app.signBlocker(app.order(o.id)!) == nil)
    var t = app.order(o.id)!
    t.lines[0].trade = .hvac // no rate
    app.saveOrder(t)
    #expect(app.signBlocker(app.order(o.id)!) == T("block.trade", ["n": 1]))
  }

  /// A greyed Get it signed points to the place that needs the person, in the same order as its words.
  @Test func eachBlockerPointsToItsPlace() {
    let app = readyModel()
    var o = app.makeDraft(job: app.jobs[0], ask: "x")!
    #expect(app.signFix(o) == .addLine)
    o.lines = [Line(id: "l1", work: "Do a thing", source: "", trade: .electrical, qtyMilli: 1000, unit: .each, credit: false)]
    app.saveOrder(o)
    o = app.order(o.id)!
    #expect(app.signFix(o) == .line(id: "l1", need: "hours"))
    o.lines[0].minutes = 60
    o.lines[0].minutesFrom = .typed
    app.saveOrder(o)
    o = app.order(o.id)!
    #expect(app.signBlocker(o) == T("block.details"))
    #expect(app.signFix(o) == .details)
    app.approveDetails(o)
    #expect(app.signFix(app.order(o.id)!) == nil)
    var t = app.order(o.id)!
    t.lines[0].trade = .hvac
    app.saveOrder(t)
    #expect(app.signFix(app.order(o.id)!) == .line(id: "l1", need: "trade"))
  }

  @Test func signingWritesTheJournalFirstAndTheRecordHashVerifies() throws {
    let app = readyModel()
    let d = draft(app)
    let session = app.beginSigning(d)!
    let signed = try app.sign(session, name: "Dana Whitfield", strokes: strokes)
    #expect(signed.status == .signed && signed.evidenceVersion == 2)
    let entry = app.journal.first { $0.target.hasSuffix(signed.id) }
    #expect(entry?.state == .local)
    #expect(signed.signature?.recordHash == Canonical.sha256Hex(signed.signedCoreJson!))
    #expect(app.verify(signed))
    #expect(app.rollup(for: app.jobs[0]).signedTotalCents == 12696 + 37260)
    #expect(app.jobNowCents(app.jobs[0]) == 4_850_000 + 12696 + 37260)
    // A change of one cent in the saved totals breaks the check.
    var tampered = signed
    tampered.totals.totalCents += 1
    #expect(!app.verify(tampered))
  }

  @Test func aDraftEditedWhileSignIsOpenIsRefused() throws {
    let app = readyModel()
    let d = draft(app)
    let session = app.beginSigning(d)!
    var edited = app.order(d.id)!
    edited.daysAdded = 2
    app.saveOrder(edited)
    #expect(throws: SigningError.edited) { try app.sign(session, name: "Dana", strokes: strokes) }
    #expect(app.order(d.id)?.status == .draft)
  }

  @Test func aSignatureThatFailsTheStrokeTestIsRefused() {
    let app = readyModel()
    let session = app.beginSigning(draft(app))!
    #expect(throws: SigningError.badStrokes) { try app.sign(session, name: "Dana", strokes: [Stroke(p: [1, 1, 0, 2, 2, 5])]) }
    #expect(throws: SigningError.badStrokes) { try app.sign(session, name: "  ", strokes: strokes) }
  }

  @Test func aReplacementVoidsTheOldExtraWhenItIsSigned() throws {
    let app = readyModel()
    let first = try app.sign(app.beginSigning(draft(app))!, name: "Dana", strokes: strokes)
    let replacement = app.replaceDraft(from: first)!
    #expect(replacement.revisionOf == first.id)
    var r = app.order(replacement.id)!
    r.daysAdded = 2
    app.saveOrder(r)
    app.approveDetails(app.order(r.id)!)
    let session = app.beginSigning(app.order(r.id)!)!
    #expect(session.replacesLabel == first.displayLabel)
    _ = try app.sign(session, name: "Dana", strokes: strokes)
    #expect(app.order(first.id)?.status == .void)
    #expect(app.order(first.id)?.voidReason == "Replaced by \(replacement.displayLabel)")
    #expect(app.rollup(for: app.jobs[0]).signedCount == 2)
  }

  @Test func clientSaidNoAndVoidKeepTheRecords() throws {
    let app = readyModel()
    let d = draft(app)
    app.decline(d)
    #expect(app.order(d.id)?.status == .declined)
    let s = try app.sign(app.beginSigning(draft(app))!, name: "Dana", strokes: strokes)
    #expect(!app.voidOrder(s, reason: "   "))
    #expect(app.voidOrder(s, reason: "Wrong room"))
    #expect(app.order(s.id)?.status == .void)
    #expect(app.rollup(for: app.jobs[0]).signedTotalCents == 12696)
  }

  @Test func numbersAreNeverReusedAndDraftsClashShowTheKey() {
    let app = readyModel()
    let a = draft(app), b = draft(app)
    #expect(a.number == 3 && b.number == 4)
    #expect(app.job(a.jobId)?.nextNumber == 5)
  }

  @Test func deleteMyDataLeavesNothing() async {
    let app = readyModel()
    await app.deleteMyData()
    #expect(app.business == nil && app.jobs.isEmpty && app.orders.isEmpty && app.book.isEmpty && app.journal.isEmpty)
    #expect(!app.firstRunDone)
  }

  @Test func theStoreSurvivesARestart() {
    let folder = FileManager.default.temporaryDirectory.appending(path: "sf-restart-\(UUID().uuidString)")
    let defaults = UserDefaults(suiteName: "sf-restart-\(UUID().uuidString)")!
    let a = AppModel(folder: folder, defaults: defaults)
    #expect(a.loadReadyWorkspace())
    let b = AppModel(folder: folder, defaults: defaults)
    #expect(b.jobs.count == 1 && b.orders.count == 2 && b.prefs.tourDone)
  }

  @Test func jobsAreDeletedLogicallyAndOnlyWhenEveryExtraIsADraft() {
    let app = readyModel()
    let job = app.jobs[0]
    #expect(!app.canDelete(job))
    let fresh = app.makeJob(name: "Garage", client: "", site: "", contact: "", contractCents: nil)!
    app.deleteJob(fresh)
    #expect(app.job(fresh.id) == nil)
    #expect(app.store.get("job", fresh.id, as: JobRecord.self)?.status == .deleted)
  }

  @Test func theLedgerCsvAndPdfComeFromTheSignedRecords() throws {
    let app = readyModel()
    let job = app.jobs[0]
    let csv = app.ledgerCsv(job)
    #expect(csv.components(separatedBy: "\r\n").filter { !$0.isEmpty }.count == 1 + 2 + 1)
    let signed = app.orders(of: job).first { $0.status == .signed }!
    let src = app.pdfSource(signed)!
    let data = try PdfRenderer.render(PdfModel.build(src), strokes: src.strokes)
    #expect(data.prefix(4) == Data("%PDF".utf8))
    let refused = app.orders(of: job).first { $0.status == .declined }!
    #expect(PdfModel.build(app.pdfSource(refused)!).texts.contains { $0.hasPrefix("Refused by the client") })
  }
}
