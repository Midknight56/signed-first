import Foundation
import HybridKit
import HybridKitTesting
import SignedLogic
import Testing
@testable import Signed_First

/// What the client signs is what they saw: a model's "**" marks are taken off once, when the draft arrives, so the
/// stored lines, the sign screen, the signed record, its hash and the PDF all hold the same plain words.
@MainActor
struct PlainDraftTests {
  let ask = "add two pot lights in the hall, client supplies fixtures"
  let strokes = [Stroke(p: [100, 500, 0, 150, 420, 30, 210, 560, 60, 260, 440, 90, 300, 520, 120, 360, 470, 150, 420, 530, 180, 480, 480, 210])]

  func markedDraft() async -> (AppModel, String) {
    let app = makeModel(availability: .deviceNotEligible)
    app.loadReadyWorkspace()
    app.remote.set("cloud_enabled", "true")
    app.config.markFetched()
    app.config.setUserCloudSwitch(true)
    app.saveAdult(true)
    app.prefs.standingConsent = [Feature.scopeDraft.rawValue]
    let o = app.makeDraft(job: app.jobs[0], ask: ask)!
    let line: [String: Any] = ["work": "**Install** two pot lights", "source": "add two pot lights in the hall", "trade": "electrical",
                               "qty": 2, "unit": "each", "credit": false,
                               "materials": [["name": "**Pot light** fixture", "qty": 2, "unit": "each", "clientSupplies": true]]]
    let raw = String(decoding: try! JSONSerialization.data(withJSONObject: ["lines": [line]]), as: UTF8.self)
    app.fake!.push(.answer(raw, source: .inCloud))
    app.ai.draft(orderId: o.id, cloudOnce: true)
    for _ in 0..<150 where app.draftRuns[o.id].map({ if case .running = $0.phase { true } else { false } }) ?? true {
      try? await Task.sleep(for: .milliseconds(20))
    }
    return (app, o.id)
  }

  @Test func aMarkedDraftIsStoredInPlainWords() async {
    let (app, id) = await markedDraft()
    let o = app.order(id)!
    #expect(o.lines.map(\.work) == ["Install two pot lights"])
    #expect(o.lines.first?.materials.map(\.name) == ["Pot light fixture"])
    #expect(o.lines.first?.source == "add two pot lights in the hall", "source words stay exact")
  }

  @Test func theSignedRecordHashAndPdfHoldThePlainWords() async throws {
    let (app, id) = await markedDraft()
    var o = app.order(id)!
    o.lines[0].minutes = 60
    o.lines[0].minutesFrom = .stated
    o.lines[0].needs = []
    #expect(app.saveOrder(o))
    app.approveDetails(app.order(id)!)
    let session = try #require(app.beginSigning(app.order(id)!), "\(app.signBlocker(app.order(id)!) ?? "")")
    let signed = try app.sign(session, name: "Dana Whitfield", strokes: strokes)
    let core = try #require(signed.signedCoreJson)
    #expect(!core.contains("**"))
    #expect(core.contains("Install two pot lights") && core.contains("Pot light fixture"))
    #expect(signed.signature?.recordHash == Canonical.sha256Hex(core))
    let pdf = try #require(app.pdfSource(signed))
    #expect(pdf.core.lines.map(\.work) == ["Install two pot lights"])
  }
}
