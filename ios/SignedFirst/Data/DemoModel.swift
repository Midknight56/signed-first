#if DEBUG
import Foundation
import HybridKit
import HybridKitTesting
import SignedLogic

/// Scripts the kit's `FakeBackend` for screen runs and tests: each call gets the model reply of the shared fixtures that
/// fits it, or a plain stand in. This file is in debug builds only. The release build has no fake model.
enum Demo {
  static func fixtureRaw(_ app: AppModel, _ path: String) -> String? {
    guard let data = try? Data(contentsOf: app.sharedURL.appending(path: "fixtures/\(path)")),
          let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return nil }
    return obj["raw"] as? String
  }

  static func cases(_ app: AppModel, _ key: String) -> [[String: Any]] {
    guard let data = try? Data(contentsOf: app.sharedURL.appending(path: "fixtures/guard.cases.json")),
          let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return [] }
    return obj[key] as? [[String: Any]] ?? []
  }

  static func source(_ plan: Result<HybridKit.Route, HybridError>?) -> AnswerSource {
    if case .success(let route)? = plan { return route.startsOnDevice ? .onDevice : .inCloud }
    return .onDevice
  }

  static func script(_ app: AppModel, _ feature: Feature, ask: String, plan: Result<HybridKit.Route, HybridError>? = nil, tool: Bool = false) {
    guard let fake = app.fake else { return }
    let side = source(plan)
    let want = Scrub.normQuote(ask)
    switch feature {
    case .clientLine:
      if let raw = fixtureRaw(app, "model/client_line/ok.json") { fake.push(.answer(raw, source: .onDevice)) }
    case .scopeDraft:
      let named = Launch.value("-draftCase").flatMap { id in cases(app, "guard").first { $0["id"] as? String == id } }
      let hit = named ?? cases(app, "drafts").first { Scrub.normQuote($0["ask"] as? String ?? "") == want }
      if Launch.has("-markedAnswer") {
        fake.push(.answer(generic(ask, trades: ["carpentry"], work: "**Paint the door**"), source: side))
      } else if tool, let reply = hit?["reply"] as? String, let raw = fixtureRaw(app, reply) {
        fake.push(.callTools(firstLine(raw), then: "Finished.", source: .onDevice))
      } else if let reply = hit?["reply"] as? String, let raw = fixtureRaw(app, reply) {
        fake.push(.answer(raw, source: side))
      } else {
        fake.push(.answer(generic(ask, trades: app.business?.tradeRates.filter { $0.value > 0 }.keys.sorted() ?? []), source: side))
      }
    case .clientSummary:
      if let raw = fixtureRaw(app, "model/client_summary/ok.json") { fake.push(.answer(raw, source: .onDevice)) }
    case .secondReader:
      // Several cases share the E2 ask; the one that finds the missed outlet is the demo answer.
      let hits = cases(app, "reader").filter { Scrub.normQuote($0["ask"] as? String ?? "") == want }
      let hit = hits.first { !(($0["missed"] as? [Any]) ?? []).isEmpty } ?? hits.first
      if let reply = hit?["reply"] as? String, let raw = fixtureRaw(app, reply) { fake.push(.answer(raw, source: .inCloud)) }
      else { fake.push(.answer("{\"missed\": []}", source: .inCloud)) }
    case .clauseCards:
      if let raw = fixtureRaw(app, "model/clause_cards/c1.json") { fake.push(.answer(raw, source: side)) }
    case .jobSummary:
      if let raw = fixtureRaw(app, "model/job_summary/ok.json") { fake.push(.answer(raw, source: side)) }
    }
  }

  /// A plain stand in for an ask the fixtures do not know: one line that quotes the whole ask.
  static func generic(_ ask: String, trades: [String], work: String? = nil) -> String {
    let words = String(ask.prefix(120))
    let line: [String: Any] = ["work": work ?? words, "source": String(ask.prefix(200)), "trade": trades.first ?? "carpentry", "qty": 1, "unit": "each", "credit": false, "materials": []]
    return String(decoding: (try? JSONSerialization.data(withJSONObject: ["lines": [line]])) ?? Data(), as: UTF8.self)
  }

  static func firstLine(_ raw: String) -> String {
    guard let obj = try? JSONSerialization.jsonObject(with: Data(raw.utf8)) as? [String: Any], let l = (obj["lines"] as? [[String: Any]])?.first,
          let d = try? JSONSerialization.data(withJSONObject: l) else { return "{}" }
    return String(decoding: d, as: UTF8.self)
  }
}
#endif
