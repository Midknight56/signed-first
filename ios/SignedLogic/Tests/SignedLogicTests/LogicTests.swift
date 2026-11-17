import Foundation
import SignedLogic
import Testing

struct MatcherTests {
  let matcher = Matcher(rules: rules)
  let m = fixture("matcher.cases.json")

  @Test func tokens() {
    for c in m["tokens"] as! [Row] { #expect(matcher.tokens(c["text"] as! String) == c["out"] as! [String], "\(c)") }
  }

  @Test func cases() {
    for c in m["cases"] as! [Row] {
      var items = w1Book()
      for extra in (c["extraItems"] as? [Row]) ?? [] {
        var item: PriceItem = decode(extra)
        item.currency = .CAD
        items.append(item)
      }
      let q = MatchQuery(kind: ItemKind(rawValue: c["kind"] as! String)!, currency: .CAD,
                         trade: (c["trade"] as? String).flatMap(Trade.init), unit: (c["unit"] as? String).flatMap(Unit.init))
      let r = matcher.match(c["text"] as! String, items: items, query: q)
      #expect(r.item?.id == c["expect"] as? String, "\(c["id"]!)")
      if let tied = c["tied"] as? [String] { #expect(r.tied.map(\.id).sorted() == tied, "\(c["id"]!)") }
      if let s = c["suggestions"] as? [String] { #expect(r.suggestions.map(\.id) == s, "\(c["id"]!)") }
    }
  }

  @Test func lookupIgnoresTradeAndUnit() {
    let r = matcher.match("move the outlet by the door", items: w1Book(), query: MatchQuery(kind: .task, currency: .CAD, lookup: true))
    #expect(r.item?.id == "t-outlet-move")
  }

  @Test func neverMatchesAnItemInAnotherCurrency() {
    let usd = w1Book().map { var i = $0; i.currency = .USD; return i }
    let q = MatchQuery(kind: .task, currency: .CAD, trade: .electrical, unit: .each)
    #expect(matcher.match("pot lights", items: usd, query: q).item == nil)
  }
}

struct ScrubTests {
  let s = fixture("scrub.cases.json")

  func ctx(_ r: Row) -> ScrubContext {
    ScrubContext(clientName: r["clientName"] as? String, siteAddress: r["siteAddress"] as? String,
                 clientContact: r["clientContact"] as? String, businessName: r["businessName"] as? String)
  }

  @Test func cases() {
    for c in s["cases"] as! [Row] {
      #expect(Scrub.scrub(c["text"] as! String, ctx(c["ctx"] as! Row)) == c["out"] as! String, "\(c["id"]!)")
    }
  }

  @Test func scrubbingTwiceEqualsOnce() {
    for c in s["cases"] as! [Row] {
      let once = Scrub.scrub(c["text"] as! String, ctx(c["ctx"] as! Row))
      #expect(Scrub.scrub(once, ctx(c["ctx"] as! Row)) == once, "\(c["id"]!)")
    }
  }

  @Test func quoteTest() {
    for c in s["normQuote"] as! [Row] {
      #expect(Scrub.quotePasses(c["haystack"] as! String, c["quote"] as! String) == c["pass"] as! Bool, "\(c)")
    }
    #expect(Scrub.normQuote("  The\u{2019}s \n A  ") == "the's a")
  }
}

struct HoursTests {
  let reader = HourReader(rules: rules)
  let h = fixture("hours.cases.json")

  @Test func statedHours() {
    for c in h["cases"] as! [Row] {
      let out = c["out"] as! Row
      let want: Stated = switch out["kind"] as! String {
      case "stated": .stated(minutes: out["minutes"] as! Int)
      case "none": .none
      default: .ambiguous
      }
      #expect(reader.stated(c["source"] as! String, qtyMilli: c["qtyMilli"] as! Int) == want, "\(c["source"]!)")
    }
  }

  @Test func creditWords() {
    for c in h["credit"] as! [Row] { #expect(reader.hasCreditPhrase(c["source"] as! String) == c["credit"] as! Bool, "\(c)") }
  }
}

struct ClauseTests {
  let c = fixture("clause.cases.json")
  let c1: [ClauseCard] = decode(fixture("clause.c1.json")["cards"]!)

  @Test func cases() {
    for row in c["cases"] as! [Row] {
      let out = Clause.check(c1, order: ClauseOrderFacts(status: row["status"] as! String, askedOn: row["askedOn"] as! String,
                                                         signedOn: row["signedOn"] as? String), today: row["today"] as! String)
      #expect(out.results.map(\.met.rawValue) == row["met"] as! [String], "\(row["id"]!)")
      if let shown = row["shownAs"] as? [String] { #expect(out.results.map(\.shownAs) == shown, "\(row["id"]!)") }
      #expect(out.noticeDaysApart == row["daysApart"] as? Int, "\(row["id"]!)")
      #expect(!"\(out)".contains(" of 5"))
    }
  }

  @Test func dateWordsDecideTheCompletionCheck() {
    for row in c["timeDateWords"] as! [Row] {
      let card = ClauseCard(kind: ClauseKind(rawValue: row["kind"] as! String)!, quote: row["quote"] as! String)
      let r = Clause.check([card], order: ClauseOrderFacts(status: row["status"] as! String, askedOn: "2026-11-17", signedOn: "2026-11-17"),
                           today: "2026-11-17").results[0]
      #expect([r.met.rawValue, r.shownAs] == [row["met"] as! String, row["shownAs"] as! String], "\(row)")
    }
  }

  @Test func noticeCardCarriesItsDays() {
    let out = Clause.check(c1, order: ClauseOrderFacts(status: "draft", askedOn: "2026-11-17"), today: "2026-11-17")
    #expect(out.results[4].label == "Notice within 5 days")
  }

  @Test func daysApart() throws {
    for row in c["daysApart"] as! [Row] { #expect(try Clause.daysApart(row["from"] as! String, row["to"] as! String) == row["n"] as! Int) }
    for row in c["askedOnRefused"] as! [Row] {
      #expect(!Clause.validAskedOn(row["askedOn"] as! String, today: row["today"] as! String), "\(row)")
    }
    #expect(Clause.validAskedOn("2026-11-17", today: "2026-11-17"))
  }
}

struct CanonicalTests {
  let x = fixture("hash.cases.json")

  @Test func vectors() throws {
    for v in x["vectors"] as! [Row] {
      #expect(try Canonical.canonicalJson(v["value"]!) == v["canonical"] as! String, "\(v["name"]!)")
      #expect(Canonical.sha256Hex(v["canonical"] as! String) == v["sha256"] as! String, "\(v["name"]!)")
    }
  }

  /// Swift strings cannot hold an unpaired surrogate, so that vector is refused when the text is read back: the
  /// canonical writer never writes `\ud800`, so the text is not canonical.
  @Test func refusesWhatIsNotAllowed() {
    for v in x["refused"] as! [Row] {
      #expect(throws: (any Error).self, "\(v["name"]!)") { try Canonical.parseCanonical(v["json"] as! String) }
    }
  }

  @Test func e1GivesTheStoredTextAndHash() throws {
    let e1 = x["e1"] as! Row
    let strokes = e1["strokes"]!
    #expect(Canonical.sha256Hex(try Canonical.canonicalJson(strokes)) == e1["strokesDigest"] as! String)
    let text = try Canonical.canonicalJson(e1["core"]!)
    #expect(text == e1["canonical"] as! String)
    #expect(Canonical.sha256Hex(text) == e1["recordHash"] as! String)
  }

  @Test func parseCanonicalRejectsTextThatIsNotCanonical() throws {
    _ = try Canonical.parseCanonical("{\"a\":\"x\",\"b\":1}")
    #expect(throws: (any Error).self) { try Canonical.parseCanonical("{\"b\":1,\"a\":\"x\"}") }
    #expect(throws: (any Error).self) { try Canonical.parseCanonical("{\"a\": \"x\"}") }
  }
}

struct SigningTests {
  let g = fixture("gate.cases.json")

  func strokes(points: Int, width: Int) -> [Stroke] {
    if points == 0 { return [] }
    return [Stroke(p: (0..<points).flatMap { i in [i == points - 1 ? width : 0, 500, i * 10] })]
  }

  @Test func strokeBoundaries() {
    for c in g["strokes"] as! [Row] {
      #expect(Signing.strokesPass(strokes(points: c["points"] as! Int, width: c["width"] as! Int)) == c["pass"] as! Bool, "\(c["id"]!)")
    }
  }

  @Test func signButton() {
    for c in g["signOn"] as! [Row] {
      #expect(Signing.signOn(name: c["name"] as! String, declared: c["declared"] as! Bool, strokesOk: c["strokesPass"] as! Bool) == c["on"] as! Bool, "\(c)")
    }
  }

  @Test func strokeListsAreChecked() {
    for c in g["strokeChecks"] as! [Row] {
      let s: [Stroke] = decode(c["strokes"]!)
      #expect(Signing.strokesValid(s) == c["ok"] as! Bool, "\(c["why"] ?? "")")
    }
  }

  @Test func titlesUseTheKeyOnlyOnAClash() {
    for c in g["titles"] as! [Row] {
      let others = (c["others"] as! [Row]).map { TitleFacts(number: $0["number"] as! Int, orderKey: $0["orderKey"] as! String) }
      let me = TitleFacts(number: c["number"] as! Int, orderKey: c["orderKey"] as! String, status: c["status"] as? String,
                          displayLabel: c["displayLabel"] as? String)
      #expect(Signing.orderTitle(me, others: others) == c["out"] as! String, "\(c)")
    }
  }

  @Test func theNoteIsBuiltByCode() {
    for c in g["notes"] as! [Row] {
      let out = Signing.buildNote(intro: c["intro"] as! String, totalCents: c["totalCents"] as! Int, days: c["days"] as! Int,
                                  currency: Currency(rawValue: c["currency"] as! String)!)
      #expect(out == c["out"] as! String)
    }
  }

  @Test func introChecks() {
    for c in g["introCheck"] as! [Row] { #expect(Signing.introOk(c["text"] as! String) == c["ok"] as! Bool, "\(c)") }
  }

  @Test func csvCellsGuardFormulas() {
    for c in g["csvCells"] as! [Row] { #expect(Signing.csvCell(c["in"] as! String) == c["out"] as! String, "\(c)") }
  }
}
