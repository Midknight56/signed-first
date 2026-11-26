import Foundation
import HybridKit
import HybridKitTesting
import SignedLogic
import Testing
@testable import Signed_First

@MainActor
struct BlankQuantityTests {
  private func syncedOrder(_ app: AppModel, needs: [String]) throws -> OrderRecord {
    var order = try #require(app.makeDraft(job: app.jobs[0], ask: "Install two outlets"))
    order.detailsApprovedRevision = order.draftRevision
    order.totals.complete = true
    var document = try #require(JSONSerialization.jsonObject(with: JSONEncoder().encode(order)) as? [String: Any])
    document["lines"] = [[
      "id": "l1", "work": "Install outlets", "source": "Install two outlets", "trade": "electrical",
      "qtyMilli": 0, "unit": "each", "credit": false, "minutes": 0, "minutesFrom": "typed",
      "bundledUnitCents": 1500, "materials": [], "needs": needs,
      "calc": ["labourCents": 0, "materialsCents": 0, "markupCents": 0, "lineCents": 0],
    ] as [String: Any]]
    var decoded = try JSONDecoder().decode(OrderRecord.self, from: JSONSerialization.data(withJSONObject: document))
    decoded.id = order.id
    decoded.jobId = order.jobId
    return decoded
  }

  @Test func orderSchemaAllowsOnlyDraftZeroWithQuantityNeed() throws {
    let app = readyModel()
    let guardrail = try #require(app.guards["order.schema.json"])
    let signed = try #require(app.orders(of: app.jobs[0]).first { $0.status == .signed })
    let declined = try #require(app.orders(of: app.jobs[0]).first { $0.status == .declined })
    var voided = signed
    voided.status = .void
    voided.voidReason = "Replaced"
    voided.voidedAtDevice = signed.signature?.signedAtDevice
    let draft = try syncedOrder(app, needs: ["qty"])
    let legacy = ["hours", "trade", "confirm", "credit"] + (0..<8).map { "price:\($0)" }
    var waiting = draft
    waiting.draftSource = .WAITING
    for order in [draft, waiting, signed, declined, voided] {
      var document = try #require(JSONValue(data: JSONEncoder().encode(order)).objectValue)
      var line = try #require(document["lines"]?.arrayValue?.first?.objectValue)
      for (quantity, needs) in [
        (0.0, []), (0, ["qty"]), (0, ["hours", "qty"]), (0, ["qty", "qty"]),
        (0, ["qty", "invalid"]), (0, ["qty"] + legacy), (1, ["qty"]), (1000, legacy),
        (1, []), (9_999_000, []), (9_999_001, []), (-1, []), (0.1, []),
      ] {
        line["qtyMilli"] = .number(quantity)
        line["needs"] = .array(needs.map(JSONValue.string))
        document["lines"] = .array([.object(line)])
        let validQuantity = quantity.rounded() == quantity && (1...9_999_000).contains(quantity)
        let validBlank = order.status == .draft && quantity == 0 && (needs == ["qty"] || needs == ["hours", "qty"])
        let issues = guardrail.validate(.object(document))
        #expect(issues.isEmpty == (validBlank || (validQuantity && !needs.contains("qty"))),
                "\(order.status) \(quantity) \(needs): \(issues)")
      }
    }
  }

  @Test func signedCoreRejectsBlankLines() throws {
    let app = readyModel()
    let signed = try #require(app.orders(of: app.jobs[0]).first { $0.status == .signed })
    let guardrail = try #require(app.guards["signed-core.schema.json"])
    let text = try #require(signed.signedCoreJson)
    var core = try #require(JSONValue(json: text).objectValue)
    #expect(guardrail.isValid(.object(core)))
    var line = try #require(core["lines"]?.arrayValue?.first?.objectValue)
    line["qtyMilli"] = .number(0)
    line["needs"] = .array([.string("qty")])
    core["lines"] = .array([.object(line)])
    #expect(!guardrail.isValid(.object(core)))
  }

  @Test func blankDraftCannotBeDeclined() throws {
    let app = readyModel()
    let order = try syncedOrder(app, needs: ["qty"])
    try #require(app.saveOrder(order))
    app.decline(try #require(app.order(order.id)))
    #expect(app.order(order.id)?.status == .draft)
    #expect(app.lastError == Signing.notReadySentence)
  }

  @Test func signingRechecksQuantityInTheFrozenLines() throws {
    let app = readyModel()
    let fixture = AppModelTests()
    let order = fixture.draft(app)
    var session = try #require(app.beginSigning(order))
    session.core.lines[0].qtyMilli = 0
    session.core.lines[0].needs = ["qty"]
    #expect(throws: SigningError.notReady(Signing.notReadySentence)) {
      try app.sign(session, name: "Dana", strokes: fixture.strokes)
    }
    #expect(app.order(order.id)?.status == .draft)
  }

  @Test func secondReaderPreviewAndRequestSayThePriceIsPending() async throws {
    let app = readyModel()
    let order = try syncedOrder(app, needs: ["qty"])
    let request = try #require(app.ai.readerEnvelope(order))
    #expect(request.input.contains(Signing.notReadySentence))
    #expect(!request.input.contains("qtyMilli"))
    #expect(!request.input.contains("1500"))
    try #require(app.saveOrder(order))
    app.remote.set("cloud_enabled", "true")
    app.config.markFetched()
    app.config.setUserCloudSwitch(true)
    app.saveAdult(true)
    app.ai.readOnce(order.id)
    await AITests().wait(app) { app.fake?.requests.isEmpty == false }
    let sent = try #require(app.fake?.requests.first?.prompt)
    #expect(sent == request.instructions + request.input)
    #expect(sent.contains(Signing.notReadySentence))
  }

  @Test func phoneReplyKeepsTheOutletCountAndDropsAnInvalidTimeRow() throws {
    let app = readyModel()
    let fixture = sharedBundle.appending(path: "fixtures/client-scope-phone-replies.json")
    let input: String
    let raw: String
    if FileManager.default.fileExists(atPath: fixture.path) {
      let rows = try #require(fixtureJSON("client-scope-phone-replies.json")["scope"] as? [[String: Any]])
      let row = try #require(rows.first { $0["id"] as? String == "scope_draft-01" })
      input = try #require(row["input"] as? String)
      raw = try #require(row["raw"] as? String)
    } else {
      input = "swap two outlets + move one light swtch. Adds two days."
      raw = """
      {"lines":[
        {"work":"swap two outlets","source":"swap two outlets","trade":"electrical","qty":1,"unit":"each","credit":false,"materials":[]},
        {"work":"move one light swtch","source":"move one light swtch","trade":"electrical","qty":1,"unit":"each","credit":false,"materials":[]},
        {"work":"adds two days","source":"Adds two days.","trade":"labor","qty":2,"unit":"days","credit":false,"materials":[]}
      ]}
      """
    }
    let context = Checks.ScopeContext(askScrubbed: input, tradesWithRate: [.electrical], book: [], currency: .CAD)
    let result = app.ai.checks.scopeDraft(raw, context)
    #expect(!result.failed)
    #expect(result.lines.map(\.qtyMilli) == [0, 1000])
    #expect(result.lines.first?.needs == ["qty"])
    #expect(result.leftOut.map(\.work) == ["adds two days"])
    #expect(result.daysAdded == 2)
  }

  @Test func sharedScopeSweepDistinguishesCountsFromDimensionsAndDates() throws {
    let filename = "scope-clause-intro-phone-sweep.json"
    guard FileManager.default.fileExists(atPath: sharedBundle.appending(path: "fixtures/\(filename)").path) else { return }
    let rows = try #require(fixtureJSON(filename)["scope"] as? [[String: Any]])
    for row in rows {
      guard let expected = (row["check"] as? [String: Any])?["qty"] as? [Int] else { continue }
      let input = try #require(row["input"] as? String)
      let raw = try #require(row["raw"] as? String)
      let context = Checks.ScopeContext(askScrubbed: input, tradesWithRate: [], book: [], currency: .CAD)
      let result = readyModel().ai.checks.scopeDraft(raw, context)
      #expect(!result.failed)
      #expect(result.lines.map(\.qtyMilli) == expected)
      #expect(result.lines.map(\.hasBlankQuantity) == expected.map { $0 == 0 })
    }
  }

  @Test func syncedBlankQuantityStaysIncompleteAfterRecalc() throws {
    let app = readyModel()
    let order = app.recalc(try syncedOrder(app, needs: ["qty"]))
    #expect(!order.totals.complete)
    #expect(order.lines.first?.needs == ["qty"])
    #expect(app.signBlocker(order) == "Enter a quantity on line 1.")
  }

  @Test func signFixOpensTheLineWithTheBlankQuantity() throws {
    let app = readyModel()
    var order = try syncedOrder(app, needs: ["qty"])
    var priced = order.lines[0]
    priced.id = "priced"
    priced.qtyMilli = 1000
    priced.needs = []
    order.lines.insert(priced, at: 0)
    #expect(app.signFix(order) == .line(id: "l1", need: "qty"))
    #expect(app.signBlocker(order) == "Enter a quantity on line 2.")
  }

  @Test func zeroQuantityWithoutANeedStillBlocksSigning() throws {
    let app = readyModel()
    let order = app.recalc(try syncedOrder(app, needs: []))
    // Test the gate against an otherwise ready record, including clients that omitted the flag.
    var ready = order
    ready.lines[0].needs = []
    ready.totals.complete = true
    #expect(app.signBlocker(ready) == "Enter a quantity on line 1.")
    #expect(app.beginSigning(ready) == nil)
  }

  @Test func blankQuantityCanBeSavedAndFilled() throws {
    let app = readyModel()
    let blank = try syncedOrder(app, needs: ["qty"])
    try #require(app.saveOrder(blank))
    var edited = try #require(app.order(blank.id))
    #expect(edited.lines.first?.needs == ["qty"])
    let key = "order/\(blank.jobId)/\(blank.id)"
    guard case .ok? = app.cloudRecord(uid: "user", key: key) else {
      Issue.record("The blank quantity must pass the app's sync validation.")
      return
    }
    let csvRow = try #require(app.ledgerCsv(app.jobs[0]).components(separatedBy: "\r\n").first { $0.contains(blank.orderKey) })
    let columns = csvRow.components(separatedBy: ",")
    #expect(Array(columns.dropFirst(8).prefix(6)) == ["", "", "", "", "", Signing.notReadySentence])
    edited.lines[0].qtyMilli = try #require(Num.parseQtyMilli("2"))
    try #require(app.saveOrder(edited))
    let saved = try #require(app.order(blank.id))
    #expect(saved.lines.first?.needs.isEmpty == true)
    #expect(saved.totals.complete)
    #expect(saved.totals.totalCents > 0)
  }

  @Test func aBlankQuantityShowsNoPriceInShares() throws {
    let app = readyModel()
    var blank = try syncedOrder(app, needs: ["qty"])
    blank.lines[0].materials = [
      Material(name: "Cover plates", qtyMilli: 1000, unit: .each, clientSupplies: false, unitPriceCents: 2500, priceFrom: .typed),
    ]
    let order = app.recalc(blank)
    #expect(LineCard.sub(order.lines[0], app) == "No labour, Electrical")
    let pdf = PdfModel.build(try #require(app.pdfSource(order)))
    #expect(pdf.blocks.contains(.row(work: "Install outlets", qty: "", hours: "No labour", amount: "", indent: false)))
    #expect(!pdf.texts.contains("$0.00"))
    #expect(!pdf.texts.joined(separator: " ").contains("$"))
    #expect(pdf.blocks.contains(.text(Signing.notReadySentence, size: 14, bold: true, right: true)))
    #expect(order.note?.text.contains("We supply: Cover plates; other materials.") == true)
    try #require(app.saveOrder(blank))
    let ledger = app.ledgerPdf(app.jobs[0])
    #expect(ledger.blocks.contains(.row(work: blank.displayLabel, qty: "Draft", hours: "0", amount: Signing.notReadySentence, indent: false)))
    #expect(order.note?.text.contains("The price is not ready yet.") == true)
  }

  @Test(arguments: [false, true])
  func phoneAndCloudSaveTheCountDisagreement(_ cloud: Bool) async throws {
    let app = readyModel()
    app.remote.set("cloud_enabled", "true")
    app.config.markFetched()
    app.config.setUserCloudSwitch(true)
    app.saveAdult(true)
    let order = try #require(app.makeDraft(job: app.jobs[0], ask: "Install two outlets"))
    let raw = """
    {"work":"Install outlets","source":"Install two outlets","trade":"electrical",
    "qty":3,"unit":"each","credit":false,"materials":[]}
    """
    app.ai.useTools = !cloud
    if cloud {
      app.fake!.push(.answer("{\"lines\":[\(raw)]}", source: .inCloud))
    } else {
      app.fake!.push(.callTools(raw, then: "Finished.", source: .onDevice))
    }
    app.ai.draft(orderId: order.id, cloudOnce: cloud)
    await AITests().wait(app) { app.order(order.id)?.lines.isEmpty == false }
    let saved = try #require(app.order(order.id))
    #expect(saved.draftSource == (cloud ? .IN_CLOUD : .ON_DEVICE))
    #expect(saved.lines.first?.qtyMilli == 0)
    #expect(saved.lines.first?.needs.first == "qty")
  }

  @Test(arguments: [
    ("Install 2 outlets", "Install 2 outlets", 3, 3000),
    ("Install twenty-one outlets", "Install twenty-one outlets", 20, 0),
    ("Install two outlets", "outlets", 3, 3000),
    ("Install two waterproof outlets", "Install two waterproof outlets", 3, 0),
    ("Install outlets with two spare outlets", "Install outlets with two spare outlets", 1, 1000),
    ("Install outlets October two", "Install outlets October two", 1, 1000),
    ("Install outlets October two outlets", "Install outlets October two outlets", 1, 1000),
    ("Install two m of outlets", "Install two m of outlets", 1, 1000),
    ("Install two outlets", "Install two outlets", 2, 2000),
    ("Install outlets for two hours", "Install outlets for two hours", 1, 1000),
    ("Install outlets with two screws", "Install outlets with two screws", 1, 1000),
    ("Install two outlets and three switches", "Install two outlets", 2, 2000),
  ])
  func checksUseTheWorkCountFromTheNote(_ input: (ask: String, source: String, qty: Int, expected: Int)) throws {
    let app = readyModel()
    let line: [String: Any] = ["work": "Install outlets", "source": input.source, "trade": "electrical",
                               "qty": input.qty, "unit": "each", "credit": false, "materials": []]
    let raw = String(decoding: try JSONSerialization.data(withJSONObject: ["lines": [line]]), as: UTF8.self)
    let context = Checks.ScopeContext(askScrubbed: input.ask, tradesWithRate: [.electrical], book: app.bookItems, currency: .CAD)
    let result = app.ai.checks.scopeDraft(raw, context)
    let checked = try #require(result.lines.first)
    #expect(checked.qtyMilli == input.expected)
    #expect(checked.needs.contains("qty") == (input.expected == 0))
  }
}
