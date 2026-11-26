import Foundation
import SignedLogic
import Testing
@testable import Signed_First

@MainActor
struct ClientNoteTests {
  nonisolated private static let path = "client-note.cases.json"
  private let setup = ChecksTests()

  struct Replay: Sendable, CustomTestStringConvertible {
    let group: String
    let id: String

    var testDescription: String { id }
  }

  nonisolated static let cases: [Replay] = {
    let fixture = fixtureJSON(path)
    return ["intros", "notes", "quantities"].flatMap { group in
      (fixture[group] as! [[String: Any]]).map { Replay(group: group, id: $0["id"] as! String) }
    }
  }()

  @Test(arguments: cases)
  func sharedCase(_ test: Replay) throws {
    let rows = try #require(fixtureJSON(Self.path)[test.group] as? [[String: Any]])
    let row = try #require(rows.first { $0["id"] as? String == test.id })
    switch test.group {
    case "intros":
      let raw = row["text"] as? String ?? ""
      let checked = setup.checks.intro(raw, works: row["works"] as! [String])
      let ok = try #require(row["ok"] as? Bool)
      #expect(checked.ok == ok)
      #expect((checked.ok ? checked.text : Signing.codeIntro) == (ok ? raw.trimmingCharacters(in: .whitespacesAndNewlines) : Signing.codeIntro))
    case "notes":
      let currency = try #require(Currency(rawValue: row["currency"] as! String))
      let note = Signing.buildNote(intro: row["intro"] as! String, totalCents: row["totalCents"] as! Int,
                                   days: 1, currency: currency, complete: row["complete"] as! Bool,
                                   lines: setup.lines(row["lines"]!))
      #expect(note == row["expected"] as! String)
      #expect(note.unicodeScalars.count <= 400)
    case "quantities":
      let raw = try #require((row["reply"] as? String).map(setup.raw) ?? row["text"] as? String)
      let result = setup.checks.scopeDraft(raw, setup.ctx(row["ask"] as! String, [.electrical]))
      #expect(!result.failed, "Schema rule: \(result.rule ?? "none")")
      try #require(result.lines.count == 1)
      var line = try #require(result.lines.first)
      try #require(line.materials.count == 1)
      let original = try #require(line.materials.first)
      var material = original
      if let edit = row["edit"] as? String {
        #expect(original.qtyMilli == 0)
        material.qtyMilli = try #require(Num.parseMaterialQtyMilli(edit, clientSupplies: material.clientSupplies))
      }
      #expect(try Pricing.bundledCents(line) == row["bundledCents"] as! Int)
      #expect(material.qtyMilli == row["expected"] as! Int)
      let name = row["materialText"] as! String
      #expect(Fmt.materialName(material) == name)
      #expect(try Pricing.materialCents(material) == row["materialCents"] as! Int)
      if material.clientSupplies {
        line.materials = [material]
        let note = Signing.buildNote(intro: Signing.codeIntro, totalCents: 0, days: result.daysAdded, currency: .CAD, lines: [line])
        let label = line.credit ? "You no longer supply" : "You supply"
        #expect(note.contains("\(label): \(name)."))
      }
    default:
      Issue.record("Unknown client note group \(test.group)")
    }
  }

  @Test func draftNoteSaysWhoSuppliesThePricedMaterials() throws {
    let app = readyModel()
    var draft = try #require(app.makeDraft(job: app.jobs[0], ask: "Install two pot lights"))
    draft.lines = [lightWithFixtures(count: 2000)]
    let note = try #require(app.recalc(draft).note)
    #expect(note.text.contains("You supply: fixtures x 2. We supply: other materials, $30.00."))
  }

  @Test func uncountedClientPartSavesAndPrintsWithoutACount() throws {
    let app = readyModel()
    var draft = try #require(app.makeDraft(job: app.jobs[0], ask: "Install two pot lights, client supplies fixtures"))
    draft.lines = [lightWithFixtures(count: 0)]
    try #require(app.saveOrder(draft))
    let saved = try #require(app.order(draft.id))
    app.approveDetails(saved)
    let ready = try #require(app.order(draft.id))
    let session = try #require(app.beginSigning(ready))
    #expect(session.core.lines.first?.materials.first?.qtyMilli == 0)
    #expect(session.core.noteText.contains("You supply: fixtures."))
    let strokes = [Stroke(p: (0..<8).flatMap { [100 + $0 * 30, 450, $0 * 30] })]
    let signed = try app.sign(session, name: "Dana Whitfield", strokes: strokes)
    #expect(signed.note?.text == session.core.noteText)
    #expect(app.verify(signed))
    let pdf = PdfModel.build(try #require(app.pdfSource(signed)))
    #expect(pdf.texts.contains("fixtures, client supplies"))
    #expect(!pdf.texts.contains { $0.hasPrefix("fixtures x ") })
    #expect(app.ledgerCsv(app.jobs[0]).contains("Install pot lights, fixtures"))
    #expect(app.ledgerPdf(app.jobs[0]).texts.contains("Install pot lights, fixtures"))
  }

  private func lightWithFixtures(count: Int) -> Line {
    Line(id: "l1", work: "Install pot lights", source: "Install two pot lights", trade: .electrical,
         qtyMilli: 2000, unit: .each, credit: false, minutes: 0, bundledUnitCents: 1500,
         materials: [Material(name: "fixtures", qtyMilli: count, unit: .each, clientSupplies: true, priceFrom: .client)])
  }
}
