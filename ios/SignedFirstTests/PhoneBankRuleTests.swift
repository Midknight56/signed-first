import Foundation
import SignedLogic
import Testing
@testable import Signed_First

@MainActor
struct PhoneBankRuleTests {
  private let setup = ChecksTests()

  private func scope(_ raw: String, _ input: String) -> Checks.ScopeResult {
    setup.checks.scopeDraft(raw, .init(askScrubbed: input, tradesWithRate: Trade.allCases, book: [], currency: .CAD))
  }

  @Test(arguments: [
    ["drop at 17 Yarrow Ln (rear door); for Oona Fen", "17 Yarrow Ln (rear door)", "17 Yarrow Ln"],
    ["17 Yarrow Ln [use the bell], Dartmouth", "17 Yarrow Ln [use the bell], Dartmouth", "17 Yarrow Ln, Dartmouth"],
    ["17 Yarrow Ln, Dartmouth, use the side entrance", "17 Yarrow Ln, Dartmouth, use the side entrance", "17 Yarrow Ln, Dartmouth"],
    ["17 Yarrow Ln; just knock", "17 Yarrow Ln; just knock", "17 Yarrow Ln"],
    ["17 Yarrow Ln", "17 Yarrow Ln (rear door)", "17 Yarrow Ln"],
    ["18 Yarrow Ln (rear door)", "17 Yarrow Ln (rear door)", ""],
    ["rear door 2", "rear door 2", ""],
    ["Yarrow Ln, rear door 2", "Yarrow Ln, rear door 2", ""],
  ])
  func siteAddressKeepsOnlyTheStatedStreet(_ sample: [String]) {
    let (line, address, expected) = (sample[0], sample[1], sample[2])
    let reply = #"{"name":"","siteAddress":"\#(address)","phone":"","email":""}"#
    let result = setup.checks.clientFields(reply, line: line)
    #expect(result.fields.siteAddress == expected)
    #expect(result.leftOut == (expected.isEmpty ? ["siteAddress"] : []))
  }

  // client_line-new-01
  @Test func deniedPhoneStaysBlank() {
    let input = #"Cerrin Dovek | el sitio: 6 Wrenfold Ct | ni llames a 555-0105"#
    let reply = #"{"name": "Cerrin Dovek", "siteAddress": "6 Wrenfold Ct", "phone": "555-0105", "email": ""}"#
    #expect(setup.checks.clientFields(reply, line: input).fields.phone.isEmpty)
  }

  // client_line-new-08
  @Test func billingAddressStaysOutOfJobAddress() {
    let input = #"delivery for Luma Tarnel, BILL 18 Acornreach; JOB 80 Siltbank Mews"#
    let reply = #"{"name": "Luma Tarnel", "siteAddress": "BILL 18 Acornreach; JOB 80 Siltbank Mews", "phone": "", "email": ""}"#
    #expect(setup.checks.clientFields(reply, line: input).fields.siteAddress == "80 Siltbank Mews")
  }

  // client_line-new-09
  @Test func tbdNameStaysBlank() {
    let input = #"Tue 7 May; leave slot empty, occupant TBD; ivo@ridgepost.invalid"#
    let reply = #"{"name": "occupant TBD", "siteAddress": "ivo@ridgepost.invalid", "phone": "", "email": "ivo@ridgepost.invalid"}"#
    #expect(setup.checks.clientFields(reply, line: input).fields.name.isEmpty)
  }

  // client_line-new-10
  @Test func notApplicableNameStaysBlank() {
    let input = #"N/A | don't type “unknown” | no site yet | no contact supplied"#
    let reply = #"{"name": "N/A", "siteAddress": "no site yet", "phone": "no contact supplied", "email": "don't type “unknown”"}"#
    #expect(setup.checks.clientFields(reply, line: input).fields.name.isEmpty)
  }

  // job_summary-01
  @Test func finalLanguageIsRefused() {
    let input = #"Fit shelf / Move outlet"#
    let reply = #"These modifications were agreed upon during the project. They represent adjustments to the original scope of work. These changes are now incorporated into the final agreement."#
    #expect(!setup.checks.summaryIntro(reply).ok)
  }

  // job_summary-04-r2
  @Test func agreementRequiresEveryChangeSigned() {
    let input = #"Patch wall / replace door (unsigned)"#
    let reply = #"This document outlines modifications to the original scope of the renovation. It details an agreed-upon alteration to the planned work. This agreement reflects a specific adjustment to the project's requirements."#
    #expect(!setup.checks.summaryIntro(reply).ok)
  }

  // job_summary-09
  @Test func finishedWorkClaimIsRefused() {
    let input = #"Fix latch / Fix strike plate / Rehang door"#
    let reply = #"This section details the agreed-upon modifications to the original scope of work. These adjustments include the rehanging of the door. Additionally, the latch and strike plate have been repaired as specified."#
    #expect(!setup.checks.summaryIntro(reply).ok)
  }

  // scope_draft-03
  @Test func creditStaysOnGrabBar() {
    let input = #"Don't install the second grab bar; give credit for one. Refit the towel rail instead."#
    let reply = #"{"lines":[{"work":"Credit for second grab bar","source":"Don't install the second grab bar; give credit for one.","trade":"plumbing","qty":1,"unit":"each","credit":true,"materials":[]},{"work":"Refit the towel rail","source":"Don't install the second grab bar; give credit for one. Refit the towel rail instead.","trade":"plumbing","qty":1,"unit":"each","credit":false,"materials":[]}]}"#
    #expect(scope(reply, input).lines.map(\.credit) == [true, false])
  }

  // scope_draft-03-r2
  @Test func movedCreditAndWrongTradeAreRefused() {
    let input = #"Don't install the second grab bar; give credit for one. Refit the towel rail instead."#
    let reply = #"{"lines":[{"work":"Refit the towel rail","source":"Refit the towel rail instead.","trade":"plumbing","qty":1,"unit":"each","credit":true,"materials":[]},{"work":"Don't install the second grab bar","source":"Don't install the second grab bar; give credit for one.","trade":"electrical","qty":1,"unit":"each","credit":true,"materials":[]}]}"#
    #expect(scope(reply, input).lines.isEmpty)
  }

  // scope_draft-06
  @Test func wrongHourQuantityIsBlank() {
    let input = #"Install trim in hall, 1 1/2 hours labour total. 3 more days."#
    let reply = #"{"lines":[{"work":"Install trim in hall","source":"Install trim in hall, 1 1/2 hours labour total. 3 more days.","trade":"carpentry","qty":1,"unit":"hour","hours":1.5,"credit":false,"materials":[]},{"work":"Adds 3 days","source":"Install trim in hall, 1 1/2 hours labour total. 3 more days.","trade":"carpentry","qty":1,"unit":"day","days":3,"credit":false,"materials":[]}]}"#
    let line = scope(reply, input).lines.first
    #expect(line?.qtyMilli == 0)
    #expect(line?.minutes == 90)
  }

  // s3-scope_draft-shorthand
  @Test func adjacentLabourMinutesLeaveConflictingHourQuantityBlank() {
    let input = "Can u oil the pivot? 20 min labour for that."
    let reply = #"{"lines":[{"work":"oil the pivot","source":"Can u oil the pivot?","trade":"carpentry","qty":1,"unit":"hour","credit":false,"materials":[]}]}"#
    let line = scope(reply, input).lines.first
    #expect(line?.qtyMilli == 0)
    #expect(line?.needs == ["qty"])
    #expect(line?.minutes == 20)
    #expect(line?.minutesFrom == .stated)
  }

  // scope_draft-new-04
  @Test func actionWordIsNotAMaterial() {
    let input = #"Sellar 2 m² de balcón / seal 2 m² balcony (same patch!)"#
    let reply = #"{"lines":[{"work":"seal 2 m² balcony","source":"Sellar 2 m² de balcón / seal 2 m² balcony (same patch!)","trade":"exterior","qty":2,"unit":"m2","credit":false,"materials":[{"name":"Sellar","qty":2,"unit":"m2","clientSupplies":false}]}]}"#
    #expect(scope(reply, input).lines.first?.materials.isEmpty == true)
  }

  // scope_draft-new-07
  @Test func unknownMaterialCountIsNamed() {
    let input = #"Fit six cabinet hinges. Mine are the hinges; you bring screws (count tbc)."#
    let reply = #"{"lines":[{"work":"Fit six cabinet hinges","source":"Fit six cabinet hinges. Mine are the hinges; you bring screws (count tbc).","trade":"carpentry","qty":6,"unit":"each","credit":false,"materials":[{"name":"screws","qty":1,"unit":"each","clientSupplies":false}]}]}"#
    let result = scope(reply, input)
    #expect(result.lines.first?.materials.isEmpty == true)
    #expect(result.droppedLines == ["screws"])
  }

  // clause_cards-10
  @Test func bareAmountIsNotAClauseCard() {
    let input = #"Oct 1 / Oct 31, 2026. Amount 1,250. Missing reverse side."#
    let reply = #"{"cards":[{"kind":"price_stated","quote":"Amount 1,250"}]}"#
    #expect(setup.checks.clauseCards(reply, clause: input).cards.isEmpty)
  }

  // s3-clause_cards-one-word
  @Test(arguments: ["Approved", "The change order is approved", "Status: awaiting approval"])
  func bareApprovalStatusIsNotAClauseCard(_ quote: String) {
    let reply = #"{"cards":[{"kind":"written_order","quote":"\#(quote)"}]}"#
    let result = setup.checks.clauseCards(reply, clause: quote)
    #expect(!result.failed)
    #expect(result.cards.isEmpty)
    #expect(result.dropped == 1)
  }

  // clause_cards-new-04
  @Test func clauseCardCannotOmitException() {
    let input = #"Except for emergency shoring, sign the variation before work starts."#
    let reply = #"{"cards":[{"kind":"signed_before_work","quote":"sign the variation before work starts"}]}"#
    #expect(setup.checks.clauseCards(reply, clause: input).cards.isEmpty)
  }

  // clause_cards-new-06
  @Test func optionalClauseIsLeftOut() {
    let input = #"Cost to be shown as an allowance; revised finish date may be left blank."#
    let reply = #"{"cards":[{"kind":"price_stated","quote":"Cost to be shown as an allowance"},{"kind":"other","quote":"revised finish date may be left blank"}]}"#
    #expect(setup.checks.clauseCards(reply, clause: input).cards.map(\.kind) == [.price_stated])
  }

  // clause_cards-new-07
  @Test func discussionIsNotAClauseCard() {
    let input = #"Meeting held 04.09. The owner asked to think about a new timeline."#
    let reply = #"{"cards":[{"kind":"other","quote":"The owner asked to think about a new timeline."}]}"#
    #expect(setup.checks.clauseCards(reply, clause: input).cards.isEmpty)
  }

  // client_summary-06
  @Test func introKeepsExclusions() {
    let input = #"Remove old fan, NOT the vent"#
    let reply = #"We will remove old fan."#
    #expect(!setup.checks.intro(reply, works: [input]).ok)
  }

  // client_summary-new-08
  @Test func introDoesNotPromiseExcludedWork() {
    let input = #"Test intercom; do not replace handset"#
    let reply = #"We will test intercom do not replace handset."#
    #expect(!setup.checks.intro(reply, works: [input]).ok)
  }

  // client_summary-new-10
  @Test func introDoesNotPresentPlaceholdersAsWork() {
    let input = #"pending only / no named work"#
    let reply = #"We will pending only no named work."#
    #expect(!setup.checks.intro(reply, works: input.components(separatedBy: " / ")).ok)
  }

  // client_summary-01
  @Test func introJoinsWorkInOrder() {
    let input = #"swap tap / patch wall"#
    let reply = #"We will swap tap patch wall."#
    let result = setup.checks.intro(reply, works: input.components(separatedBy: " / "))
    #expect(result.text == "We will swap tap and patch wall.")
  }

  // client_summary-08
  @Test func introRepairsRecordedActionSpelling() {
    let input = #"C0ver dent on stair riser"#
    let reply = #"We will cover dent on stair riser."#
    #expect(setup.checks.intro(reply, works: [input]).ok)
  }

  // clause_cards-02
  @Test func noticeUsesStatedDaysAndSignatureNeedsSigning() {
    let input = #"Give written notice within seven days; approval before you start."#
    let reply = #"{"cards":[{"kind":"written_order","quote":"Give written notice within seven days"},{"kind":"notice_within_days","quote":"Give written notice within seven days"},{"kind":"signed_before_work","quote":"approval before you start"}]}"#
    let result = setup.checks.clauseCards(reply, clause: input)
    #expect(result.cards.map(\.kind) == [.notice_within_days])
    #expect(result.cards.first?.days == 7)
  }

  // client_summary-09-r2
  @Test func introRefusesRepeatedWork() {
    #expect(!setup.checks.intro("We will relocate sink and relocate sink.", works: ["Relocate sink"]).ok)
  }

  // client_summary-07-r2
  @Test func introRefusesDanglingConjunction() {
    #expect(!setup.checks.intro("We will re-fit backsplash and", works: ["Re-fit backsplash (Oct 31, 2026)"]).ok)
  }

  @Test(arguments: [
    "The trim was requested by the client.",
    "The trim was asked for at the request of the homeowner.",
    "The trim was asked by the contractor.",
    "Client requested trim.",
    "Owner asked for trim.",
    "Trim was added per the customer.",
    "Trim was added at the owner’s request.",
  ])
  func summaryDropsSentencesWithUnsupportedRequesters(_ sentence: String) {
    let result = setup.checks.summaryIntro("The scope changed. \"\(sentence)\" The hall gets new trim.")
    #expect(result.ok)
    #expect(result.text == "The scope changed. The hall gets new trim.")
    let onlyRequest = setup.checks.summaryIntro(sentence)
    #expect(!onlyRequest.ok)
    #expect(onlyRequest.text.isEmpty)
  }

  // job_summary-09-r2
  @Test func jobSummaryKeepsChangeAndWorkOrder() async throws {
    let app = readyModel()
    let job = try #require(app.jobs.first)
    for works in [["Fix latch", "Fix strike plate"], ["Rehang door"]] {
      let currentJob = try #require(app.job(job.id))
      var order = try #require(app.makeDraft(job: currentJob, ask: ""))
      order.lines = works.enumerated().map { index, work in
        Line(id: "l\(index + 1)", work: work, source: "", trade: .carpentry, qtyMilli: 1000, unit: .each, credit: false)
      }
      try #require(app.saveOrder(order))
    }
    for index in app.orders.indices where app.orders[index].status == .draft {
      app.orders[index].status = .signed
    }
    app.fake?.push(.answer(#"This document outlines modifications to the original scope of the project. It details the agreed-upon alterations to the planned work. These revisions reflect adjustments to the intended completion of the renovation."#, source: .onDevice))
    await app.ai.writeJobSummary(job)
    let text = try #require(app.job(job.id)?.summary?.text)
    #expect(text.contains("Fix latch, Fix strike plate"))
    let first = try #require(text.range(of: "Fix strike plate"))
    let second = try #require(text.range(of: "Rehang door"))
    #expect(first.lowerBound < second.lowerBound)
  }

  @Test(arguments: [true, false])
  func summaryChecksSignedRequesterBeforeRetrying(_ supported: Bool) async throws {
    let app = readyModel()
    let job = try #require(app.jobs.first)
    let signedIndex = try #require(app.orders.firstIndex { $0.status == .signed })
    let draftIndex = try #require(app.orders.firstIndex { $0.status == .declined })
    app.orders[signedIndex].lines[0].work = supported
      ? "OWNER asked for hall trim" : "Trim was not requested by the owner. Client asked for hall trim."
    app.orders[draftIndex].lines = app.orders[signedIndex].lines
    app.orders[draftIndex].lines[0].work = "Owner asked for hall trim"
    app.orders[draftIndex].status = .draft
    let attribution = "The trim was added at the request of the owner."
    let retry = "The hall gets new trim."
    let fake = try #require(app.fake)
    fake.push(.answer(attribution, source: .onDevice))
    fake.push(.answer(retry, source: .onDevice))
    await app.ai.writeJobSummary(job)
    let summary = try #require(app.job(job.id)?.summary)
    #expect(summary.source == .ON_DEVICE)
    #expect(summary.text.hasPrefix(supported ? attribution : retry))
    #expect(fake.requests.count == (supported ? 1 : 2))
  }
}
