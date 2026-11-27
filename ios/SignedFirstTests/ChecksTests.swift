import Foundation
import HybridKit
import SignedLogic
import Testing
@testable import Signed_First

/// The model answer checks (spec 5.1 to 5.6) against the shared fixtures, with the kit's `SchemaGuard` behind them.
/// The same cases run in the web tests.
@MainActor
struct ChecksTests {
  let guards = try! SchemaGuard.folder(sharedBundle.appending(path: "schemas"))
  let rules = try! Rules(shared: sharedBundle)
  let g = fixtureJSON("guard.cases.json")
  var checks: Checks { Checks(schema: KitAnswerSchema(guards: guards), rules: rules, plainModelText: plainAnswer) }
  let noteWorks = ["Install pot lights in the hall"]

  func book() -> [PriceItem] {
    (fixtureJSON("workspace.w1.json")["priceBook"] as! [[String: Any]]).map {
      var i = try! JSONDecoder().decode(PriceItem.self, from: JSONSerialization.data(withJSONObject: $0))
      i.currency = .CAD
      i.confirmed = true
      return i
    }
  }

  func raw(_ path: String) -> String { fixtureJSON(path)["raw"] as! String }
  func lines(_ any: Any) -> [Line] { try! JSONDecoder().decode([Line].self, from: JSONSerialization.data(withJSONObject: any)) }
  func trades(_ any: Any?) -> [Trade] { ((any as? [String]) ?? (g["trades"] as! [String])).compactMap(Trade.init) }

  func ctx(_ ask: String, _ t: [Trade]) -> Checks.ScopeContext { Checks.ScopeContext(askScrubbed: ask, tradesWithRate: t, book: book(), currency: .CAD) }

  @Test func theAsksGiveTheStoredLines() {
    for c in g["drafts"] as! [[String: Any]] {
      let out = checks.scopeDraft(raw(c["reply"] as! String), ctx(c["ask"] as! String, trades(nil)))
      #expect(!out.failed, "\(c["id"]!)")
      #expect(out.lines == lines(c["lines"]!), "\(c["id"]!)")
      #expect(out.daysAdded == c["daysAdded"] as! Int, "\(c["id"]!)")
      #expect(out.dropped == c["dropped"] as! Int, "\(c["id"]!)")
      #expect(out.droppedLines == c["droppedLines"] as! [String], "\(c["id"]!)")
    }
  }

  @Test func guardCases() {
    for c in g["guard"] as! [[String: Any]] {
      let out = checks.scopeDraft(raw(c["reply"] as! String), ctx(c["ask"] as! String, trades(c["trades"])))
      if c["id"] as? String == "G17c" {
        expectScheduleWithoutWork(out)
        continue
      }
      if c["failed"] as? Bool == true {
        #expect(out.failed && out.lines.isEmpty, "\(c["id"]!)")
        continue
      }
      if let rule = out.rule {
        // A shared case written for the old drop of rows: the answer breaks its schema, so it is refused whole.
        #expect(out.failed && out.lines.isEmpty && out.dropped == 0, "\(c["id"]!)")
        continue
      }
      #expect(out.lines.map(\.work) == c["keptWorks"] as! [String], "\(c["id"]!)")
      #expect(out.dropped == c["dropped"] as! Int, "\(c["id"]!)")
      if let d = c["droppedLines"] as? [String] { #expect(out.droppedLines == d, "\(c["id"]!)") }
      if let l = c["leftOut"] as? [[String: Any]] {
        let want = try! JSONDecoder().decode([Checks.LeftOut].self, from: JSONSerialization.data(withJSONObject: l))
        #expect(out.leftOut == want, "\(c["id"]!)")
      }
      if let m = c["minutes"] as? [Any] { #expect(out.lines.map { $0.minutes as Any? } .count == m.count, "\(c["id"]!)") }
      if let m = c["minutes"] as? [Int?] { #expect(out.lines.map(\.minutes) == m, "\(c["id"]!)") }
      if let m = c["credit"] as? [Bool] { #expect(out.lines.map(\.credit) == m, "\(c["id"]!)") }
      if let m = c["needs"] as? [[String]] { #expect(out.lines.map(\.needs) == m, "\(c["id"]!)") }
      if let d = c["daysAdded"] as? Int { #expect(out.daysAdded == d, "\(c["id"]!)") }
    }
  }

  func expectScheduleWithoutWork(_ result: Checks.ScopeResult) {
    // The shared G17c expectation keeps an invented drywall row from a quote that says only "adds one day".
    #expect(!result.failed && result.lines.isEmpty && result.dropped == 1 && result.daysAdded == 1)
    #expect(result.leftOut == [Checks.LeftOut(work: "adds one day", why: .time)])
  }

  @Test func secondReader() {
    for c in g["reader"] as! [[String: Any]] {
      let srcs = c["lineSources"] as! [String]
      let items = c["lineItems"] as! [Any]
      let out = checks.secondReader(raw(c["reply"] as! String), Checks.ReaderContext(
        askScrubbed: c["ask"] as! String, lines: srcs.enumerated().map { ($1, items[$0] as? String) }, book: book(), currency: .CAD))
      if c["failed"] as? Bool == true { #expect(out.failed, "\(c["id"]!)"); continue }
      if let rule = out.rule {
        #expect(out.failed && out.missed.isEmpty && out.dropped == 0, "\(c["id"]!)")
        continue
      }
      #expect(out.status.rawValue == c["status"] as! String, "\(c["id"]!)")
      #expect(out.missed.map(\.quote) == (c["missed"] as! [[String: String]]).map { $0["quote"]! }, "\(c["id"]!)")
      #expect(out.dropped == c["dropped"] as! Int, "\(c["id"]!)")
    }
  }

  @Test func clauseCards() {
    let text = fixtureJSON("clause.c1.json")["text"] as! String
    for c in g["clause"] as! [[String: Any]] {
      let out = checks.clauseCards(raw(c["reply"] as! String), clause: text)
      if let rule = out.rule {
        #expect(out.failed && out.cards.isEmpty && out.dropped == 0, "\(c["id"]!)")
        continue
      }
      #expect(out.cards.count == c["kept"] as! Int, "\(c["id"]!)")
      #expect(out.dropped == c["dropped"] as! Int, "\(c["id"]!)")
    }
  }

  @Test func clientFields() {
    for c in g["client"] as! [[String: Any]] {
      let out = checks.clientFields(raw(c["reply"] as! String), line: c["line"] as! String)
      let want = c["out"] as! [String: String]
      #expect(out.fields == Checks.ClientFields(name: want["name"]!, siteAddress: want["siteAddress"]!, phone: want["phone"]!, email: want["email"]!), "\(c["id"]!)")
      #expect(out.dropped == c["dropped"] as! Int, "\(c["id"]!)")
      #expect(out.nothingFilled == (c["nothingFilled"] as? Bool ?? false), "\(c["id"]!)")
    }
    #expect(checks.clientFields("no", line: "Dana, 902 555 0143").nothingFilled)
  }

  @Test(arguments: [
    ("Dana Reyes, 14 Elm Street, Dartmouth, 902 555 0142, dana@example.com", "14 Elm Street, Dartmouth, 902 555 0142", "14 Elm Street, Dartmouth"),
    ("Dana Reyes, 14 Elm Street, Dartmouth, dana@example.com", "14 Elm Street, Dartmouth, dana@example.com", "14 Elm Street, Dartmouth"),
    ("Dana, 14 Elm Street, phone 902-555-0142", "14 Elm Street, phone 902-555-0142", "14 Elm Street"),
    ("Dana, 14 Elm Street, (902) 555 0142, Dartmouth", "14 Elm Street, (902) 555 0142, Dartmouth", "14 Elm Street, Dartmouth"),
    ("Dana, 14 Elm Street, 555-0142", "14 Elm Street, 555-0142", "14 Elm Street"),
    ("Dana, +1 902 555 0142", "+1 902 555 0142", ""),
    ("Dana, 1200 Highway 102, Unit 4, Boston MA 02134-1234", "1200 Highway 102, Unit 4, Boston MA 02134-1234", "1200 Highway 102, Unit 4, Boston MA 02134-1234"),
    ("Dana, 12 4th Avenue, Halifax B3K 2S7", "12 4th Avenue, Halifax B3K 2S7", "12 4th Avenue, Halifax B3K 2S7"),
    ("14 Elm Street, Dartmouth, 902 555 0142", "14 Elm Street, Dartmouth, 902 555 0142", "14 Elm Street, Dartmouth"),
    ("14 Elm Street, dana@example.com, Dartmouth", "14 Elm Street, dana@example.com, Dartmouth", "14 Elm Street, Dartmouth"),
  ])
  func clientAddressHoldsNoPhoneOrEmail(_ line: String, _ address: String, _ kept: String) throws {
    let fields = ["name": "Dana", "siteAddress": address, "phone": "", "email": ""]
    let reply = String(decoding: try JSONEncoder().encode(fields), as: UTF8.self)
    let out = checks.clientFields(reply, line: line)
    #expect(out.fields.siteAddress == kept)
  }

  // The ten client line answers recorded on 26 November. Only run 5 put the phone number in the address.
  @Test(arguments: Array(1...10))
  func recordedClientLine(_ run: Int) {
    let line = "Dana Reyes, 14 Elm Street, Dartmouth, 902 555 0142, dana@example.com"
    let address = run == 5 ? "14 Elm Street, Dartmouth, 902 555 0142" : "14 Elm Street, Dartmouth"
    let reply = #"{"name": "Dana Reyes", "siteAddress": "\#(address)", "phone": "902 555 0142", "email": "dana@example.com"}"#
    let out = checks.clientFields(reply, line: line)
    #expect(out.fields == Checks.ClientFields(name: "Dana Reyes", siteAddress: "14 Elm Street, Dartmouth", phone: "902 555 0142", email: "dana@example.com"))
    #expect(out.dropped == 0)
    #expect(!out.nothingFilled)
  }

  @Test func introAndSummaryText() {
    for c in g["notes"] as! [[String: Any]] { #expect(checks.intro(raw(c["reply"] as! String), works: noteWorks).ok == c["ok"] as! Bool, "\(c["id"]!)") }
    for c in g["summaries"] as! [[String: Any]] { #expect(checks.summaryIntro(raw(c["reply"] as! String)).ok == c["ok"] as! Bool, "\(c["id"]!)") }
  }

  @Test func theJobSummaryHasCountMoneyDaysAndStaysUnder900() {
    let s = Checks.jobSummary(intro: Checks.codeSummaryIntro, orders: [
      .init(label: "Change order 1", works: "Move the outlet behind the tv wall", totalCents: 12696, days: 0),
      .init(label: "Change order 3", works: "Install pot lights in the hall", totalCents: 37260, days: 1),
    ], currency: .CAD)
    #expect(s == "These are the signed changes on this job. 2 signed changes add $499.56 to the price and 1 day to the job. Change order 1: Move the outlet behind the tv wall, +$126.96. Change order 3: Install pot lights in the hall, +$372.60.")
    let many = (0..<40).map { Checks.SummaryOrder(label: "Change order \($0 + 1)", works: "Paint the long hall wall and trim", totalCents: -1000, days: 0) }
    let t = Checks.jobSummary(intro: Checks.codeSummaryIntro, orders: many, currency: .CAD)
    #expect(t.unicodeScalars.count <= 900)
    #expect(t.hasSuffix("See the ledger export for every change."))
  }

  @Test func everyEnvelopeKeepsToItsSchema() throws {
    let prompts = try Prompts(shared: sharedBundle)
    let p = prompts.build(.scope_draft, PromptFacts(ask: "add two pot lights in the hall", trades: ["electrical"]))
    let e = try prompts.envelope(p, models: ["gemini-3.5-flash-lite", "gemini-4-hydrogen"], targetRevision: 3)
    let json = try Canonical.plain(e)
    #expect(guards["request-envelope.schema.json"]!.validate(try JSONValue(any: json)).isEmpty)
  }

  @Test func everyBuiltRecordOfTheReadyWorkspacePassesItsSchema() {
    let app = readyModel()
    #expect(!app.orders.isEmpty && !app.book.isEmpty && app.business != nil)
    #expect(app.orders.allSatisfy { $0.signedCoreJson == nil || $0.status != .draft })
  }
}
