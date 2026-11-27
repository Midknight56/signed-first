import Foundation
import SignedLogic

/// Why a signing step failed, in the words the screen shows.
enum SigningError: Error, Equatable {
  case notReady(String)
  case edited
  case badStrokes
  case tooLarge
  case saveFailed
  /// A character the paper's font cannot print, or a control character (V57).
  case cantPrint
}

/// The frozen copy Sign reads. Nothing on the Sign screen reads the live records again (spec 6.8).
struct SigningSession: Equatable {
  var orderId: String
  var jobId: String
  var draftRevision: Int
  var core: SignedCore
  var note: NoteRecord
  var replacesLabel: String?
  var signedOffline = false
  /// What would not print, from the names, works and materials (V57). Sign stays off while it has any.
  var cantPrint: [String] = []
}

extension AppModel {
  // MARK: Drafts

  func makeDraft(job: JobRecord, ask: String, revisionOf: OrderRecord? = nil, copying: OrderRecord? = nil) -> OrderRecord? {
    guard let b = business else { return nil }
    let now = Dates.stamp()
    let key = Ids.make()
    var rates = b.rates
    rates.currency = job.currency
    var o = OrderRecord(
      id: Ids.make(), jobId: job.id, orderKey: key, number: job.nextNumber,
      displayLabel: Signing.draftLabel(number: job.nextNumber, orderKey: key, clash: false),
      ask: String(ask.prefix(600)), askedOn: Dates.today(clock()), rates: rates,
      totals: Totals(complete: false, labourCents: 0, materialsCents: 0, markupCents: 0, subtotalCents: 0, taxCents: 0, totalCents: 0),
      createdAt: now, updatedAt: now)
    o.askScrubbed = scrubbed(o.ask, job: job)
    if let from = copying {
      o.lines = from.lines
      o.daysAdded = from.daysAdded
      o.draftSource = .HAND
      o.note = from.note.map { NoteRecord(intro: $0.intro, introSource: $0.introSource, model: $0.model, text: $0.text) }
    }
    if let old = revisionOf { o.revisionOf = old.id }
    o = recalc(o)
    var j = job
    j.nextNumber += 1
    j.updatedAt = now
    let clash = orders(of: job).contains { $0.number == o.number }
    if clash { o.displayLabel = Signing.draftLabel(number: o.number, orderKey: key, clash: true) }
    return put([("order", "\(job.id)/\(o.id)", o), ("job", j.id, j)]) ? o : nil
  }

  func scrubContext(job: JobRecord) -> ScrubContext {
    ScrubContext(clientName: job.clientName, siteAddress: job.siteAddress, clientContact: job.clientContact, businessName: business?.businessName)
  }

  func scrubbed(_ text: String, job: JobRecord) -> String { Scrub.scrub(text, scrubContext(job: job)) }

  /// Prices every line and rebuilds the totals, the note and the clause results. Pure: nothing is saved.
  func recalc(_ o: OrderRecord) -> OrderRecord {
    var o = o
    if let priced = try? Pricing.priceOrder(o.lines, rates: o.rates, unconfirmed: unconfirmedIds) {
      o.lines = priced.lines
      o.totals = priced.totals
    }
    o = withDraftNote(o)
    if let c = clause, !c.cards.isEmpty {
      let facts = ClauseOrderFacts(status: o.status.rawValue, askedOn: o.askedOn, signedOn: nil)
      o.clauseCheck = Clause.check(c.cards, order: facts, today: Dates.today(clock())).results.map {
        ClauseCheckItem(kind: $0.card.kind, quote: String($0.card.quote.prefix(300)), days: $0.card.days, met: $0.met)
      }
    } else {
      o.clauseCheck = nil
    }
    return o
  }

  func withDraftNote(_ order: OrderRecord) -> OrderRecord {
    guard order.status == .draft || order.hasBlankQuantity else { return order }
    var order = order
    guard !order.lines.isEmpty else { order.note = nil; return order }
    let fallback = NoteRecord(intro: Signing.codeIntro, introSource: .APP, model: nil, text: "")
    var note = order.note ?? fallback
    if note.introSource == .ON_DEVICE && !ai.checks.intro(note.intro, works: order.lines.map(\.work)).ok {
      note = fallback
    }
    note.text = Signing.buildNote(intro: note.intro, totalCents: order.totals.totalCents, days: order.daysAdded,
                                  currency: order.rates.currency, complete: order.totals.complete, lines: order.lines)
    order.note = note
    return order
  }

  /// Saves a draft: limits first, then every edit recalculates by code and raises `draftRevision` (spec 3.8).
  @discardableResult
  func saveOrder(_ o: OrderRecord, bumpRevision: Bool = true) -> Bool {
    guard let job = job(o.jobId) else { return false }
    let limits = Pricing.draftLimits(lines: o.lines, days: o.daysAdded)
    if let first = limits.first {
      lastError = first
      return false
    }
    var next = recalc(o)
    if bumpRevision { next.draftRevision += 1 }
    next.updatedAt = Dates.stamp()
    var j = job
    j.rollup = rollup(for: job, replacing: next)
    return put([("order", "\(job.id)/\(next.id)", next), ("job", j.id, j)])
  }

  func rollup(for job: JobRecord, replacing o: OrderRecord) -> Rollup {
    let mine = orders(of: job).filter { $0.id != o.id } + [o]
    let signed = mine.filter { $0.status == .signed && $0.rates.currency == job.currency }
    return Rollup(signedCount: signed.count, signedTotalCents: signed.reduce(0) { $0 + $1.totals.totalCents },
                  signedDays: signed.reduce(0) { $0 + $1.daysAdded }, draftCount: mine.filter { $0.status == .draft }.count)
  }

  /// Saves a draft as it is: the revision stays, the totals and the note are rebuilt.
  func saveOrderRaw(_ o: OrderRecord) { saveOrder(o, bumpRevision: false) }

  func approveDetails(_ o: OrderRecord) {
    var next = o
    next.detailsApprovedRevision = o.draftRevision
    saveOrder(next, bumpRevision: false)
  }

  func deleteDraft(_ o: OrderRecord) {
    guard o.status == .draft, let job = job(o.jobId) else { return }
    replaceSpans.removeValue(forKey: o.id)?.end("cancelled")
    do {
      try store.remove([("order", "\(job.id)/\(o.id)")])
      reload()
      var j = job
      j.rollup = rollup(for: job)
      _ = put([("job", j.id, j)])
    } catch { lastError = "Not deleted. \(error)" }
  }

  /// "Review new rates" (spec 3.15): copies the new rates into a draft, a new revision.
  func reviewNewRates(_ o: OrderRecord) {
    guard let b = business, o.status == .draft else { return }
    var next = o
    next.rates = b.rates
    if let j = job(o.jobId) { next.rates.currency = j.currency }
    saveOrder(next)
  }

  func ratesAreStale(_ o: OrderRecord) -> Bool {
    guard let b = business, o.status == .draft else { return false }
    var rates = b.rates
    rates.currency = o.rates.currency
    return rates != o.rates
  }

  // MARK: The can sign gate (spec 6.7)

  /// The reason "Get it signed" is off, or nil when it is on. The first failure wins.
  /// Where a tap on the greyed Get it signed takes the person: the place that still needs them. Nil when the wait is
  /// the app's (the note is still being written).
  enum SignFix: Equatable { case addLine, line(id: String, need: String), details }

  func signFix(_ o: OrderRecord) -> SignFix? {
    guard o.status == .draft, job(o.jobId) != nil else { return nil }
    if o.lines.isEmpty { return .addLine }
    if let line = o.lines.first(where: { $0.hasBlankQuantity || $0.qtyMilli < 1 }) { return .line(id: line.id, need: "qty") }
    for l in o.lines {
      if l.needs.contains("hours") || (l.minutes ?? 0) > Pricing.maxLineMinutes { return .line(id: l.id, need: "hours") }
      for need in ["trade", "credit"] where l.needs.contains(need) { return .line(id: l.id, need: need) }
      if l.needs.contains(where: { $0.hasPrefix("price:") }) { return .line(id: l.id, need: "price") }
      if l.needs.contains("confirm") { return .line(id: l.id, need: "confirm") }
      let rate = o.rates.tradeRates[l.trade.rawValue] ?? 0
      let labour = (l.minutes ?? 0) >= 1 && rate >= 1 && rate <= 99_999
      let priced = l.bundledUnitCents > 0 || l.materials.contains { !$0.clientSupplies && $0.unitPriceCents != nil }
      if !labour && !priced { return .line(id: l.id, need: "hours") }
    }
    if o.totals.complete, o.detailsApprovedRevision != o.draftRevision { return .details }
    return nil
  }

  func signBlocker(_ o: OrderRecord) -> String? {
    guard o.status == .draft, let job = job(o.jobId) else { return T("block.note") }
    if o.lines.isEmpty { return T("block.addLine") }
    if let i = o.lines.firstIndex(where: { $0.hasBlankQuantity || $0.qtyMilli < 1 }) { return T("block.qty", ["n": i + 1]) }
    for (i, l) in o.lines.enumerated() {
      let n = i + 1
      if l.needs.contains("hours") || (l.minutes ?? 0) > Pricing.maxLineMinutes {
        return (l.minutes ?? 0) > Pricing.maxLineMinutes ? T("block.hoursMax") : T("block.hours", ["n": n])
      }
      if l.needs.contains("trade") { return T("block.trade", ["n": n]) }
      if l.needs.contains("credit") { return T("block.credit", ["n": n]) }
      if l.needs.contains(where: { $0.hasPrefix("price:") }) { return T("block.price", ["n": n]) }
      if l.needs.contains("confirm") { return T("block.confirm", ["n": n]) }
      let rate = o.rates.tradeRates[l.trade.rawValue] ?? 0
      let labour = (l.minutes ?? 0) >= 1 && rate >= 1 && rate <= 99_999
      let priced = l.bundledUnitCents > 0 || l.materials.contains { !$0.clientSupplies && $0.unitPriceCents != nil }
      if !labour && !priced { return T("block.hours", ["n": n]) }
    }
    if !o.totals.complete || o.rates.currency != job.currency { return T("block.note") }
    if let again = try? Pricing.priceOrder(o.lines, rates: o.rates, unconfirmed: unconfirmedIds, reprice: true),
       again.totals != o.totals || abs(o.totals.totalCents) > 99_999_999 { return T("block.note") }
    if o.detailsApprovedRevision != o.draftRevision { return T("block.details") }
    if o.note == nil { return T("block.note") }
    return nil
  }

  // MARK: Signing (spec 6.8)

  func beginSigning(_ draft: OrderRecord) -> SigningSession? {
    let o = withDraftNote(draft)
    guard signBlocker(o) == nil, let job = job(o.jobId), let b = business, let note = o.note else { return nil }
    let core = SignedCore(
      jobKey: job.jobKey, orderKey: o.orderKey, revisionKey: Ids.make(), displayLabel: o.displayLabel, businessName: b.businessName,
      jobName: job.name, clientName: job.clientName ?? "", siteAddress: job.siteAddress ?? "", currency: job.currency, askedOn: o.askedOn,
      lines: o.lines, rates: SignedCore.ratesUsed(o.rates, by: o.lines), totals: o.totals, daysAdded: o.daysAdded, noteText: note.text,
      signerName: "", signedAtDevice: "", signedZoneOffsetMinutes: 0, strokesDigest: "")
    let replaces = o.revisionOf.flatMap(order)?.displayLabel
    // V57: what the paper cannot print is named now, so Sign stays off until it is fixed.
    let texts = [core.businessName, core.jobName, core.clientName] + o.lines.flatMap { [$0.work] + $0.materials.map(\.name) }
    return SigningSession(orderId: o.id, jobId: o.jobId, draftRevision: o.draftRevision, core: core, note: note, replacesLabel: replaces, signedOffline: !online,
                          cantPrint: Glyphs.cantPrint(texts))
  }

  /// Seals the order: strokes, core, canonical text, hash; then the local journal first, then the records. Returns the
  /// signed order. A failure leaves the draft as it was.
  @discardableResult
  func sign(_ session: SigningSession, name: String, strokes: [Stroke], at date: Date? = nil, zone: TimeZone = .current) throws -> OrderRecord {
    guard let current = order(session.orderId), current.status == .draft, let job = job(session.jobId) else { throw SigningError.edited }
    guard current.draftRevision == session.draftRevision else { throw SigningError.edited }
    guard !current.hasBlankQuantity, !session.core.lines.contains(where: { $0.hasBlankQuantity || $0.qtyMilli < 1 }),
          current.lines.allSatisfy({ $0.qtyMilli > 0 }) else { throw SigningError.notReady(Signing.notReadySentence) }
    if !session.cantPrint.isEmpty || !Glyphs.cantPrint([name]).isEmpty { throw SigningError.cantPrint }
    guard Signing.strokesValid(strokes), Signing.strokesPass(strokes), Signing.signOn(name: name, declared: true, strokesOk: true) else {
      throw SigningError.badStrokes
    }
    let stamp = Dates.deviceStamp(date ?? clock(), zone: zone)
    var core = session.core
    core.signerName = clean(name)
    core.signedAtDevice = stamp.iso
    core.signedZoneOffsetMinutes = stamp.offsetMinutes
    guard let digest = try? SignedCore.strokesDigest(strokes), let text = try? { core.strokesDigest = digest; return try core.canonical() }() else {
      throw SigningError.badStrokes
    }
    if text.utf8.count > Canonical.maxBytes { throw SigningError.tooLarge }
    let hash = Canonical.sha256Hex(text)

    var signed = current
    signed.status = .signed
    signed.note = session.note
    signed.signature = SignatureRecord(signerName: core.signerName, strokes: strokes, signedAtDevice: stamp.iso,
                                       signedZoneOffsetMinutes: stamp.offsetMinutes, signal: session.signedOffline ? "offline" : "online",
                                       strokesDigest: digest, recordHash: hash)
    signed.evidenceVersion = 2
    signed.signedCoreJson = text
    signed.updatedAt = Dates.stamp()
    var voided: OrderRecord?
    if let oldId = current.revisionOf, var old = order(oldId), old.status == .signed {
      old.status = .void
      old.voidReason = "Replaced by \(signed.displayLabel)"
      old.voidedAtDevice = stamp.iso
      old.replacedBy = String(signed.displayLabel.prefix(40))
      old.updatedAt = signed.updatedAt
      voided = old
    }
    var j = job
    var all = orders(of: job).filter { $0.id != signed.id && $0.id != voided?.id } + [signed]
    if let voided { all.append(voided) }
    let live = all.filter { $0.status == .signed && $0.rates.currency == job.currency }
    j.rollup = Rollup(signedCount: live.count, signedTotalCents: live.reduce(0) { $0 + $1.totals.totalCents },
                      signedDays: live.reduce(0) { $0 + $1.daysAdded }, draftCount: all.filter { $0.status == .draft }.count)
    j.draftRevision += 1
    j.updatedAt = signed.updatedAt

    let encoder = JSONEncoder()
    encoder.outputFormatting = .sortedKeys
    guard let doc = try? encoder.encode(signed), doc.count <= 750_000 else { throw SigningError.tooLarge }
    let documentJson = String(decoding: doc, as: UTF8.self)
    let entry = JournalEntry(id: Ids.make(), uid: "local", operationId: Ids.make(), kind: .sign,
                             target: "users/local/jobs/\(job.id)/orders/\(signed.id)", documentJson: documentJson,
                             digest: Canonical.sha256Hex(documentJson), state: .local, createdAt: signed.updatedAt)
    // The journal is written first. If this fails the draft stays and the strokes are kept on screen.
    guard put([("local-journal", entry.id, entry)]) else { throw SigningError.saveFailed }
    var writes: [(kind: String, id: String, value: any Encodable)] = [("order", "\(job.id)/\(signed.id)", signed), ("job", j.id, j)]
    if let voided { writes.append(("order", "\(job.id)/\(voided.id)", voided)) }
    guard put(writes) else { throw SigningError.saveFailed }
    replaceSpans.removeValue(forKey: current.id)?.end("success")
    return signed
  }

  /// Journal entries whose order write did not finish (the app stopped between the two writes) are applied again.
  func replayJournal() {
    for e in journal where e.state == .local || e.state == .pending {
      guard let data = e.documentJson.data(using: .utf8), var o = try? JSONDecoder().decode(OrderRecord.self, from: data) else { continue }
      let parts = e.target.split(separator: "/").map(String.init)
      guard parts.count >= 6 else { continue }
      o.jobId = parts[3]
      o.id = parts[5]
      if order(o.id)?.status == .draft || order(o.id) == nil { _ = put([("order", "\(o.jobId)/\(o.id)", o)]) }
    }
  }

  func verify(_ o: OrderRecord) -> Bool {
    guard let sig = o.signature, let text = o.signedCoreJson else { return false }
    return SignedCore.verify(SignedCore.Claim(signedCoreJson: text, recordHash: sig.recordHash, strokes: sig.strokes,
                                              displayLabel: o.displayLabel, signerName: sig.signerName, lines: o.lines, totals: o.totals))
  }

  // MARK: Decline, void, replace

  @discardableResult
  func decline(_ o: OrderRecord) -> Bool {
    guard let current = order(o.id), current.status == .draft else { return false }
    guard !current.hasBlankQuantity else {
      lastError = Signing.notReadySentence
      return false
    }
    var next = withDraftNote(current)
    next.status = .declined
    next.declinedAtDevice = Dates.deviceStamp(clock()).iso
    next.updatedAt = Dates.stamp()
    guard let job = job(current.jobId) else { return false }
    var j = job
    j.rollup = rollup(for: job, replacing: next)
    return put([("order", "\(job.id)/\(next.id)", next), ("job", j.id, j)])
  }

  func voidOrder(_ o: OrderRecord, reason: String) -> Bool {
    let r = clean(reason)
    guard o.status == .signed, !r.isEmpty, r.count <= 120, let job = job(o.jobId) else { return false }
    var next = o
    next.status = .void
    next.voidReason = r
    next.voidedAtDevice = Dates.deviceStamp(clock()).iso
    next.updatedAt = Dates.stamp()
    var j = job
    j.rollup = rollup(for: job, replacing: next)
    j.draftRevision += 1
    return put([("order", "\(job.id)/\(next.id)", next), ("job", j.id, j)])
  }

  func replaceDraft(from o: OrderRecord) -> OrderRecord? {
    guard let job = job(o.jobId) else { return nil }
    return makeDraft(job: job, ask: o.ask, revisionOf: o.status == .signed ? o : nil, copying: o)
  }

  // MARK: Titles

  func title(_ o: OrderRecord) -> String {
    let others = orders(of: job(o.jobId) ?? JobRecord(jobKey: "", currency: .CAD, name: "", createdAt: "", updatedAt: "")).map {
      TitleFacts(number: $0.number, orderKey: $0.orderKey)
    }
    return Signing.orderTitle(TitleFacts(number: o.number, orderKey: o.orderKey, status: o.status.rawValue, displayLabel: o.displayLabel), others: others)
  }

  // MARK: Ledger files

  func exportOrders(_ job: JobRecord) -> [ExportOrder] {
    orders(of: job).map { o in
      // The full signedAtDevice of any order with a signature, void too (web ledgerCsvOf).
      let when = o.signature?.signedAtDevice ?? ""
      let work = o.lines.map(Fmt.workWithUncountedMaterials)
      let materialDetails = zip(o.lines, work).compactMap { line, text in line.work == text ? nil : text }
      return ExportOrder(number: o.number, displayLabel: o.displayLabel, orderKey: o.orderKey, status: o.status.rawValue, currency: o.rates.currency,
                         askedOn: o.askedOn, signedAt: when, work: work.joined(separator: "; "), totals: o.totals,
                         days: o.daysAdded, recordCode: o.signature.map { Fmt.recordCode($0.recordHash) } ?? "",
                         materialDetails: materialDetails, hasBlankQuantity: o.hasBlankQuantity)
    }
  }

  func ledgerCsv(_ job: JobRecord) -> String { LedgerCsv.build(exportOrders(job)) }

  /// "Replace this extra": the new draft, with replace_start; replace_done comes when it is signed or dropped.
  func startReplace(_ o: OrderRecord) -> OrderRecord? {
    let span = begin("replace")
    guard let d = replaceDraft(from: o) else { span.end("failed"); return nil }
    replaceSpans[d.id] = span
    return d
  }

  /// One order's PDF with pdf_start and pdf_done. Nil when it could not be made.
  func orderPdf(_ o: OrderRecord) -> URL? {
    let span = begin("pdf")
    guard let src = pdfSource(o) else { span.end("failed"); return nil }
    let folder = shareFolder.appending(path: o.id)
    let url = folder.appending(path: PdfModel.fileName(number: o.number))
    do {
      try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
      try PdfRenderer.render(PdfModel.build(src), strokes: src.strokes).write(to: url, options: .atomic)
      span.end("success")
      return url
    } catch {
      span.end("failed")
      return nil
    }
  }

  /// A file in the share folder, made if missing.
  func shareFile(_ name: String) -> URL {
    try? FileManager.default.createDirectory(at: shareFolder, withIntermediateDirectories: true)
    return shareFolder.appending(path: name)
  }

  /// Every saved record as JSON lines, for Save a copy (Account).
  func exportRecords() -> URL? {
    let url = shareFile("saved-records.json")
    do {
      try Data(journal.map(\.documentJson).joined(separator: "\n").utf8).write(to: url)
      return url
    } catch {
      return nil
    }
  }

  func ledgerPdf(_ job: JobRecord) -> PdfModel {
    let blocks = LedgerPdf.blocks(businessName: business?.businessName ?? "", jobName: job.name, clientName: job.clientName, currency: job.currency,
                                  contractCents: job.contractCents, summary: job.summary?.text, orders: exportOrders(job))
    return PdfModel(pageSize: PdfModel.letter(job.currency) ? (612, 792) : (595, 842), blocks: blocks)
  }

  /// "Ledger as PDF" or "Ledger as CSV": writes ledger-{jobKey}.pdf or .csv and logs export_start, then export_done with
  /// the format and the outcome (Android Ledger.kt exportLedger). Nil when the file could not be made.
  func exportLedger(_ job: JobRecord, pdf: Bool) -> URL? {
    let format = pdf ? "pdf" : "csv"
    log("export_start")
    let url = shareFile("ledger-\(job.jobKey).\(format)")
    do {
      if pdf { try PdfRenderer.render(ledgerPdf(job), strokes: []).write(to: url) } else { try Data(ledgerCsv(job).utf8).write(to: url) }
      log("export_done", ["format": .word(format), "outcome": .word("success")])
      return url
    } catch {
      log("export_done", ["format": .word(format), "outcome": .word("failed")])
      return nil
    }
  }

  func pdfSource(_ order: OrderRecord) -> PdfSource? {
    let o = withDraftNote(order)
    guard let job = job(o.jobId) else { return nil }
    if (o.status == .signed || o.status == .void), let text = o.signedCoreJson, let sig = o.signature,
       let core = try? JSONDecoder().decode(SignedCore.self, from: Data(text.utf8)) {
      let at = "Signed \(Fmt.time(sig.signedAtDevice, offsetMinutes: sig.signedZoneOffsetMinutes)), \(Fmt.date(sig.signedAtDevice)) (\(Fmt.offset(sig.signedZoneOffsetMinutes)))"
      return PdfSource(kind: o.status == .void ? .void(reason: o.voidReason ?? "") : .signed, core: SignedCoreLike(core),
                       strokes: sig.strokes, signedAtText: at, recordHash: sig.recordHash)
    }
    let like = SignedCoreLike(displayLabel: o.displayLabel, businessName: business?.businessName ?? "", jobName: job.name,
                              clientName: job.clientName ?? "", siteAddress: job.siteAddress ?? "", currency: job.currency, askedOn: o.askedOn,
                              lines: o.lines, rates: o.rates, totals: o.totals, daysAdded: o.daysAdded, noteText: o.note?.text ?? "")
    if o.status == .declined, let at = o.declinedAtDevice {
      let zone = TimeZone.current.secondsFromGMT() / 60
      return PdfSource(kind: .refused(at: "\(Fmt.time(at, offsetMinutes: zone)), \(Fmt.date(at))"), core: like, strokes: [], signedAtText: "", recordHash: "")
    }
    return PdfSource(kind: .draft, core: like, strokes: [], signedAtText: "", recordHash: "")
  }
}
