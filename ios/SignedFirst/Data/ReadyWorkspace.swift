import Foundation
import SignedLogic

extension AppModel {
  private func fixtureObject(_ name: String) -> [String: Any]? {
    (try? JSONSerialization.jsonObject(with: Data(contentsOf: sharedURL.appending(path: "fixtures/\(name)")))) as? [String: Any]
  }

  private func decodeFixture<T: Decodable>(_ any: Any, as: T.Type = T.self) -> T? {
    guard let data = try? JSONSerialization.data(withJSONObject: any, options: [.fragmentsAllowed]) else { return nil }
    return try? JSONDecoder().decode(T.self, from: data)
  }

  /// "Use a ready workspace" (spec 3.2): fixture W1, the business, its rates, 16 confirmed items, and one job with two
  /// extras (one signed, one the client said no to). The signed one goes through the same signing code as a real one.
  @discardableResult
  func loadReadyWorkspace() -> Bool {
    // First run only: over a saved business it would add a second job and a second price book.
    guard business == nil else { return false }
    guard let w1 = fixtureObject("workspace.w1.json"), let businessRaw = w1["business"] as? [String: Any],
          let rates: BusinessRates = decodeFixture(businessRaw), let items = w1["priceBook"] as? [[String: Any]],
          let jobRaw = w1["job"] as? [String: Any], let ordersRaw = w1["orders"] as? [[String: Any]] else { return false }
    let now = Dates.stamp()
    let b = BusinessRecord(businessName: businessRaw["businessName"] as? String ?? "", currency: rates.currency, taxLabel: rates.taxLabel,
                           taxBp: rates.taxBp, markupBp: rates.markupBp, tradeRates: rates.tradeRates.filter { $0.value > 0 },
                           usedReadyWorkspace: true, createdAt: now, updatedAt: now)
    var writes: [(kind: String, id: String, value: any Encodable)] = [("business", "business", b)]
    for (i, raw) in items.enumerated() {
      guard let item: PriceItem = decodeFixture(raw) else { continue }
      let r = PriceBookRecord(kind: item.kind, currency: b.currency, name: item.name, aliases: item.aliases, trade: item.trade, unit: item.unit,
                              minutesPerUnit: item.minutesPerUnit, unitPriceCents: item.unitPriceCents, clientCanSupply: item.clientCanSupply,
                              confirmed: true, order: i, createdAt: now, updatedAt: now)
      writes.append(("price-item", item.id, r))
    }
    let job = JobRecord(id: Ids.make(), jobKey: jobRaw["jobKey"] as? String ?? Ids.make(), currency: b.currency, name: jobRaw["name"] as? String ?? "Job",
                        clientName: jobRaw["clientName"] as? String, siteAddress: jobRaw["siteAddress"] as? String,
                        clientContact: jobRaw["clientContact"] as? String, contractCents: jobRaw["contractCents"] as? Int,
                        nextNumber: 1, rollup: Rollup(signedCount: 0, signedTotalCents: 0, signedDays: 0, draftCount: 0), createdAt: now, updatedAt: now)
    writes.append(("job", job.id, job))
    guard put(writes) else { return false }

    let iso = ISO8601DateFormatter()
    for raw in ordersRaw {
      guard var j = self.job(job.id), let lines: [Line] = decodeFixture(raw["lines"] ?? []) else { continue }
      let ask = raw["ask"] as? String ?? ""
      let when = iso.date(from: (raw["signedAtDevice"] ?? raw["declinedAtDevice"]) as? String ?? "") ?? Date()
      j.nextNumber = raw["number"] as? Int ?? j.nextNumber
      saveJob(j)
      let saved = clock
      clock = { when }
      defer { clock = saved }
      guard var draft = makeDraft(job: j, ask: ask) else { continue }
      draft.askedOn = raw["askedOn"] as? String ?? draft.askedOn
      draft.orderKey = raw["orderKey"] as? String ?? draft.orderKey
      draft.displayLabel = Signing.draftLabel(number: draft.number, orderKey: draft.orderKey, clash: false)
      draft.lines = lines.map { var l = $0; l.calc = nil; return l }
      draft.draftSource = .HAND
      draft.note = NoteRecord(intro: raw["noteIntro"] as? String ?? Signing.codeIntro, introSource: .APP, model: nil, text: "")
      guard saveOrder(draft), var ready = order(draft.id) else { continue }
      ready.detailsApprovedRevision = ready.draftRevision
      saveOrderRaw(ready)
      guard let current = order(draft.id) else { continue }
      if raw["status"] as? String == "signed" {
        guard let session = beginSigning(current), let strokes: [Stroke] = decodeFixture(raw["strokes"] ?? []) else { continue }
        let zone = TimeZone(secondsFromGMT: (raw["signedZoneOffsetMinutes"] as? Int ?? 0) * 60) ?? .current
        _ = try? sign(session, name: raw["signerName"] as? String ?? "", strokes: strokes, at: when, zone: zone)
      } else {
        decline(current)
      }
    }
    prefs.tourDone = true
    savePrefs()
    return true
  }
}
