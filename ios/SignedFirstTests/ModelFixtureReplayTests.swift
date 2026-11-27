import Foundation
import SignedLogic
import Testing
@testable import Signed_First

/// The same inputs and expectations as web/tests/unit/checks.test.ts and Android's ChecksTest.
@MainActor
struct ModelFixtureReplayTests {
  struct GuardCase: Codable, Sendable, CustomTestStringConvertible {
    let group: Group
    let id: String
    let path: String

    var testDescription: String { "\(id) (\(path))" }
  }

  enum Group: String, Codable, CaseIterable, Sendable {
    case drafts, guardCases = "guard", reader, clause, client, notes, summaries
  }

  nonisolated static let guardCases: [GuardCase] = {
    let index = fixtureJSON("guard.cases.json")
    // These two replies already have iPhone tests that name them directly.
    let alreadyNamed: Set<String> = ["model/clause_cards/c1.json", "model/scope_draft/e1.json"]
    return Group.allCases.flatMap { group in
      (index[group.rawValue] as! [[String: Any]]).map {
        GuardCase(group: group, id: $0["id"] as! String, path: $0["reply"] as! String)
      }
    }.filter { !alreadyNamed.contains($0.path) }
  }()

  private let setup = ChecksTests()

  @Test(arguments: guardCases)
  func sharedGuardCase(_ test: GuardCase) throws {
    let rows = try #require(setup.g[test.group.rawValue] as? [[String: Any]])
    let row = try #require(rows.first { $0["id"] as? String == test.id && $0["reply"] as? String == test.path })
    let raw = setup.raw(test.path)
    switch test.group {
    case .drafts, .guardCases:
      try replayScope(raw, row)
    case .reader:
      try replayReader(raw, row)
    case .clause:
      let text = fixtureJSON("clause.c1.json")["text"] as! String
      let result = setup.checks.clauseCards(raw, clause: text)
      let failed = row["failed"] as? Bool ?? false
      #expect(result.failed == failed, "Schema rule: \(result.rule ?? "none")")
      #expect(result.cards.count == (row["kept"] as? Int ?? 0))
      if let dropped = row["dropped"] as? Int { #expect(result.dropped == dropped) }
    case .client:
      let result = setup.checks.clientFields(raw, line: row["line"] as! String)
      let fields = row["out"] as! [String: String]
      #expect(result.fields == Checks.ClientFields(
        name: fields["name"]!, siteAddress: fields["siteAddress"]!, phone: fields["phone"]!, email: fields["email"]!))
      #expect(result.dropped == row["dropped"] as! Int)
      #expect(result.nothingFilled == (row["nothingFilled"] as? Bool ?? false))
    case .notes:
      #expect(setup.checks.intro(raw, works: setup.noteWorks).ok == row["ok"] as! Bool)
    case .summaries:
      #expect(setup.checks.summaryIntro(raw).ok == row["ok"] as! Bool)
    }
  }

  private func replayScope(_ raw: String, _ row: [String: Any]) throws {
    let result = setup.checks.scopeDraft(raw, setup.ctx(row["ask"] as! String, setup.trades(row["trades"])))
    if row["id"] as? String == "G17c" {
      setup.expectScheduleWithoutWork(result)
      return
    }
    let failed = row["failed"] as? Bool ?? false
    #expect(result.failed == failed, "Schema rule: \(result.rule ?? "none")")
    if failed {
      #expect(result.lines.isEmpty)
      return
    }
    if let lines = row["lines"] { #expect(result.lines == setup.lines(lines)) }
    if let works = row["keptWorks"] as? [String] { #expect(result.lines.map(\.work) == works) }
    #expect(result.dropped == row["dropped"] as! Int)
    if let droppedLines = row["droppedLines"] as? [String] { #expect(result.droppedLines == droppedLines) }
    if let leftOut = row["leftOut"] {
      let expected = try JSONDecoder().decode([Checks.LeftOut].self, from: JSONSerialization.data(withJSONObject: leftOut))
      #expect(result.leftOut == expected)
    }
    if let minutes = row["minutes"] {
      let expected = try JSONDecoder().decode([Int?].self, from: JSONSerialization.data(withJSONObject: minutes))
      #expect(result.lines.map(\.minutes) == expected)
    }
    if let minutesFrom = row["minutesFrom"] {
      let expected = try JSONDecoder().decode([String?].self, from: JSONSerialization.data(withJSONObject: minutesFrom))
      #expect(result.lines.map { $0.minutesFrom?.rawValue } == expected)
    }
    if let credit = row["credit"] as? [Bool] { #expect(result.lines.map(\.credit) == credit) }
    if let needs = row["needs"] as? [[String]] { #expect(result.lines.map(\.needs) == needs) }
    if let pricedNeeds = row["pricedNeeds"] as? [[String]] {
      let business = fixtureJSON("workspace.w1.json")["business"]!
      let rates = try JSONDecoder().decode(Rates.self, from: JSONSerialization.data(withJSONObject: business))
      let priced = try Pricing.priceOrder(result.lines, rates: rates, unconfirmed: [])
      #expect(priced.lines.map(\.needs) == pricedNeeds)
    }
    if let days = row["daysAdded"] as? Int { #expect(result.daysAdded == days) }
  }

  private func replayReader(_ raw: String, _ row: [String: Any]) throws {
    let sources = row["lineSources"] as! [String]
    let items = row["lineItems"] as! [Any]
    try #require(sources.count == items.count)
    let ctx = Checks.ReaderContext(askScrubbed: row["ask"] as! String,
      lines: zip(sources, items).map { ($0, $1 as? String) }, book: setup.book(), currency: .CAD)
    let result = setup.checks.secondReader(raw, ctx)
    let failed = row["failed"] as? Bool ?? false
    #expect(result.failed == failed, "Schema rule: \(result.rule ?? "none")")
    if failed { return }
    #expect(result.status.rawValue == row["status"] as! String)
    #expect(result.missed.map { ["item": $0.item, "quote": $0.quote] } == row["missed"] as! [[String: String]])
    #expect(result.dropped == row["dropped"] as! Int)
  }

  @Test func aPhoneReplyWithOnlyEmptyClientFieldsFillsNothing() throws {
    let file = sharedBundle.appending(path: "fixtures/messy-reads.json")
    guard FileManager.default.fileExists(atPath: file.path) else { return }
    let rows = try #require(JSONSerialization.jsonObject(with: Data(contentsOf: file)) as? [[String: Any]])
    let row = try #require(rows.first { $0["id"] as? String == "client_line-10" })
    let input = try #require(row["input"] as? String)
    let raw = try #require(row["raw"] as? String)
    let result = setup.checks.clientFields(raw, line: input)
    #expect(result.nothingFilled)
    #expect(result.dropped == 0)
  }

  // Android PromptsTest replays these captured cloud answers with an empty price book.
  enum CloudReply: String, CaseIterable, Sendable, CustomTestStringConvertible {
    case ownShape = "cloud-own-shape"
    case promptedShape = "cloud-shaped"

    var path: String { "model/scope_draft/\(rawValue).json" }
    var testDescription: String { rawValue }
  }

  @Test(arguments: CloudReply.allCases)
  func capturedCloudReply(_ reply: CloudReply) throws {
    let ask = "add two pot lights in the hall, client supplies fixtures, adds one day"
    let ctx = Checks.ScopeContext(askScrubbed: ask, tradesWithRate: setup.trades(nil), book: [], currency: .CAD)
    let result = setup.checks.scopeDraft(setup.raw(reply.path), ctx)
    switch reply {
    case .ownShape:
      #expect(result.failed)
    case .promptedShape:
      #expect(!result.failed, "Schema rule: \(result.rule ?? "none")")
      #expect(result.lines.count == 1)
      let line = try #require(result.lines.first)
      #expect(line.qtyMilli == 2000)
      #expect(line.materials.map(\.clientSupplies) == [true])
      #expect(result.daysAdded == 1)
    }
  }

  static let overLimitPath = "model/scope_draft/g5.json"

  @Test func eightScopeRowsRefuseTheWholeReply() {
    // G5b is the indexed eight-row case. This reply exceeds the same six-row schema limit.
    let ask = "shelf a, shelf b, shelf c, shelf d, shelf e, shelf f, shelf g, shelf h"
    let result = setup.checks.scopeDraft(setup.raw(Self.overLimitPath), setup.ctx(ask, setup.trades(nil)))
    #expect(result.failed)
    #expect(result.lines.isEmpty)
  }

  @Test func readerKeepsMissedOutletWhenSourceSpansTheAsk() {
    // V15 in web's review.test.ts and Android's ReviewCasesTest.
    let ask = "add two pot lights in the hall, client supplies fixtures. also move the outlet by the door"
    let result = setup.checks.secondReader(setup.raw("model/second_reader/g13.json"),
      Checks.ReaderContext(askScrubbed: ask, lines: [(ask, nil)], book: setup.book(), currency: .CAD))
    #expect(result.missed.map(\.quote) == ["also move the outlet by the door"])
  }

  static let starterBookPath = "starter-book.json"

  @Test func starterBookLoadsAllSixteenItemsUnchecked() throws {
    // Web's shared.test.ts checks the fixture, and Android exercises the setup import and checks the shipped copy.
    let rows = try #require(fixtureJSON(Self.starterBookPath)["items"] as? [[String: Any]])
    #expect(rows.count == 16)
    #expect(rows.allSatisfy { $0["confirmed"] as? Bool == false })

    let app = makeModel()
    var form = AppModel.SetupForm()
    form.businessName = "Tall Thistle"
    form.tradeRatesCents = ["electrical": 9600]
    form.starter = true
    try #require(app.saveSetup(form))
    let ids = try rows.map { try #require($0["id"] as? String) }
    #expect(app.book.count == 16)
    #expect(Set(app.book.map(\.id)) == Set(ids))
    #expect(app.book.allSatisfy { !$0.confirmed })
  }

  static var replayedPaths: Set<String> {
    Set(guardCases.map(\.path) + CloudReply.allCases.map(\.path) + [overLimitPath, starterBookPath])
  }
}
