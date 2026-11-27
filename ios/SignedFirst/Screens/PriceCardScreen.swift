import HybridKit
import SignedLogic
import SwiftUI

// 3.8 Price card (a draft)

enum CardSheet: Identifiable, Equatable {
  case details, dropped, reader, readerPreview, contract, preview, noSignal, quota, price(lineId: String), leftOut(group: Int)

  var id: String {
    switch self {
    case .price(let l): "price-\(l)"
    case .leftOut(let g): "leftOut-\(g)"
    default: "\(self)"
    }
  }
}

/// One chip of lines a content check left out: its words and the lines it holds. Time and supplies lines each make one
/// group; a repeat makes its own group because it names the line it repeats.
struct LeftOutGroup: Equatable {
  var title: String
  var works: [String]

  static func groups(_ o: OrderRecord) -> [LeftOutGroup] {
    let left = o.leftOut ?? []
    var out: [LeftOutGroup] = []
    let time = left.filter { $0.why == .time }.map(\.work)
    let supplies = left.filter { $0.why == .supplies }.map(\.work)
    if !time.isEmpty { out.append(LeftOutGroup(title: T("card.droppedTime", ["n": time.count]), works: time)) }
    if !supplies.isEmpty { out.append(LeftOutGroup(title: T("card.droppedSupplies", ["n": supplies.count]), works: supplies)) }
    for x in left where x.why == .repeat { out.append(LeftOutGroup(title: T("card.droppedRepeat", ["line": x.line ?? 1]), works: [x.work])) }
    return out
  }
}

struct PriceCardScreen: View {
  @Environment(AppModel.self) private var app
  @Environment(Navigator.self) private var nav
  @Environment(\.dismiss) private var dismiss
  var orderId: String
  @State private var sheet: CardSheet?
  @State private var editingIntro = false
  @State private var introText = ""
  @State private var confirmDecline = false
  @State private var declineSpan: Span?
  @State private var confirmDelete = false

  var body: some View {
    if let order = app.order(orderId), let job = app.job(order.jobId) {
      let o = app.withDraftNote(order)
      let run = app.draftRuns[orderId]
      Screen {
        header(o, job)
        if let run, let busyText = run.busyText { loading(run, busyText: busyText) } else {
          if let run { runNotice(run, o) }
          if run == nil, app.ai.waitsForSignal(o.id) {
            PaperCard(wash: true) { Text(T("card.waitingSignal")).font(Tokens.body.weight(.semibold)).foregroundStyle(Tokens.ink) }
              .accessibilityIdentifier("card-waiting")
          }
          page(o, job)
          ForEach(Array(LeftOutGroup.groups(o).enumerated()), id: \.offset) { i, g in
            Button { sheet = .leftOut(group: i) } label: {
              Text(g.title).multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
            }.buttonStyle(.paper(.secondary, full: true))
          }
          if let dropped = o.droppedLines, !dropped.isEmpty {
            Button { sheet = .dropped } label: {
              Text(T(dropped.count == 1 ? "card.dropped" : "card.droppedMany", ["n": dropped.count])).multilineTextAlignment(.leading)
                .frame(maxWidth: .infinity, alignment: .leading)
            }.buttonStyle(.paper(.secondary, full: true))
          }
          if !o.lines.isEmpty {
            forClient(o, job)
            checksStrip(o)
          }
          if app.ratesAreStale(o) {
            Button(T("card.reviewRates")) { app.reviewNewRates(o) }.buttonStyle(.paper(.secondary))
          }
        }
      }
      .safeAreaInset(edge: .bottom) {
        // The main action stays in view on every phone, so nobody has to scroll to find it.
        if !isRunning(run) { signBar(o).accessibilityElement(children: .contain).accessibilityIdentifier("pinned-bar") }
      }
      .navigationTitle(app.title(o))
      .navigationBarTitleDisplayMode(.inline)
      // A task screen: no tab bar, the next step is pinned at the bottom.
      .toolbar(.hidden, for: .tabBar)
      .toolbar {
        SyncChipItem()
      }
      .sheet(item: $sheet) { s in sheetView(s, o, job) }
      .confirmationDialog(T("card.declineConfirm"), isPresented: $confirmDecline, titleVisibility: .visible) {
        Button(T("card.declineYes"), role: .destructive) {
          guard app.decline(o) else { declineSpan?.end("failed"); return }
          declineSpan?.end("success")
          nav.home.removeLast()
          nav.home.append(.extra(o.id))
        }
        Button(T("card.goBack"), role: .cancel) {}
      }
      .onChange(of: confirmDecline) { _, open in if !open { declineSpan?.end("cancelled") } }
      .confirmationDialog(T("card.deleteConfirm"), isPresented: $confirmDelete, titleVisibility: .visible) {
        Button(T("common.delete"), role: .destructive) { app.deleteDraft(o); nav.home.removeLast() }
        Button(T("common.keep"), role: .cancel) {}
      }
      .onChange(of: app.draftRuns[orderId]) { _, new in
        guard let new else { return }
        switch new.phase {
        case .needsPreview: sheet = .preview
        case .noSignalNoModel: sheet = .noSignal
        case .quota: sheet = .quota
        default: break
        }
      }
      .onAppear {
        if let phase = run?.phase {
          if phase == .needsPreview { sheet = .preview } else if phase == .noSignalNoModel { sheet = .noSignal } else if phase == .quota { sheet = .quota }
        }
      }
    } else {
      Screen { ErrorLine(T("job.error")) }
    }
  }

  // MARK: Parts

  private func header(_ o: OrderRecord, _ job: JobRecord) -> some View {
    Text(app.title(o)).font(Tokens.title(32)).foregroundStyle(Tokens.ink).accessibilityAddTraits(.isHeader)
  }

  /// The change order page, as the board draws it: where it came from and the menu, the lines, Add a line, the
  /// totals between perforations, the total and the days.
  private func page(_ o: OrderRecord, _ job: JobRecord) -> some View {
    PaperCard(top: true) {
      HStack(alignment: .top, spacing: Tokens.gap) {
        VStack(alignment: .leading, spacing: Tokens.space.tight) {
          if let src = o.draftSource, src != .HAND, src != .WAITING {
            SourceChip(source: src == .ON_DEVICE ? .onDevice : .inCloud, unknown: src == .UNKNOWN, facts: app.lastChip[o.id])
          } else if o.draftSource == .HAND {
            SourceChip(source: .byApp, typed: true)
          }
          Text(job.name).font(Tokens.small).foregroundStyle(Tokens.inkSoft)
        }
        Spacer(minLength: 0)
        Menu {
          Button(T("card.deleteDraft"), role: .destructive) { confirmDelete = true }
          Button(T("card.startAgain")) { startAgain(o, job) }
        } label: { IconSquare(icon: Tokens.icon.more) }
          .accessibilityLabel("More")
      }
      lines(o)
      if !o.lines.isEmpty {
        Perforation().padding(.horizontal, -Tokens.edge)
        totals(o)
        daysStepper(o)
      }
    }
  }

  private func loading(_ run: DraftRun, busyText: String) -> some View {
    VStack(alignment: .leading, spacing: Tokens.gap) {
      ForEach(0..<3, id: \.self) { _ in
        RoundedRectangle(cornerRadius: Tokens.corner).fill(Tokens.ruleWash).frame(height: Tokens.size.loadingBar)
      }
      TimelineView(.periodic(from: run.startedAt, by: 1)) { ctx in
        let s = max(0, Int(ctx.date.timeIntervalSince(run.startedAt)))
        HStack(spacing: Tokens.pad) {
          ProgressView()
          Text(busyText).font(Tokens.body).foregroundStyle(Tokens.ink)
          Text(T("card.seconds", ["n": s])).font(Tokens.small).foregroundStyle(Tokens.inkSoft)
        }
      }
      Button(T("common.cancel")) { app.ai.cancelDraft(orderId) }.buttonStyle(.paper(.secondary))
    }
    .accessibilityElement(children: .combine)
  }

  @ViewBuilder private func runNotice(_ run: DraftRun, _ o: OrderRecord) -> some View {
    switch run.phase {
    case .nothingFound(let canAskCloud):
      PaperCard(wash: true) {
        Text(T("card.nothingFound")).font(Tokens.body).foregroundStyle(Tokens.ink)
        FlowRow {
          Button(T("card.changeAsk")) { changeAsk(o) }.buttonStyle(.paper(.secondary))
          if canAskCloud { Button(T("card.askCloud")) { sheet = .preview }.buttonStyle(.paper(.secondary)) }
        }
      }
    case .failed:
      PaperCard(wash: true) {
        ErrorLine(T("card.failed"))
        FlowRow {
          Button(T("common.tryAgain")) { app.ai.draft(orderId: o.id) }.buttonStyle(.paper(.secondary))
          Button(T("ask.byHand")) { app.draftRuns[o.id] = nil; nav.home.append(.line(orderId: o.id, lineId: nil)) }.buttonStyle(.paper(.secondary))
        }
      }
    case .noAccess, .cloudOff:
      let key = run.phase == .noAccess ? "cloud.access" : app.cloudOffKey
      PaperCard(wash: true) {
        ErrorLine(T(key))
        FlowRow {
          if key != "cloud.region" {
            Button(T("settings.models")) {
              nav.settings = [.models]
              nav.tab = .settings
            }.buttonStyle(.paper(.secondary))
          }
          Button(T("ask.byHand")) { app.draftRuns[o.id] = nil; nav.home.append(.line(orderId: o.id, lineId: nil)) }.buttonStyle(.paper(.secondary))
        }
      }
    default: EmptyView()
    }
  }

  @ViewBuilder private func lines(_ o: OrderRecord) -> some View {
    if o.lines.isEmpty && app.draftRuns[o.id] == nil && !app.ai.waitsForSignal(o.id) {
      Text(T("card.empty")).font(Tokens.body).foregroundStyle(Tokens.inkSoft)
    }
    ForEach(Array(o.lines.enumerated()), id: \.element.id) { _, l in
      Rectangle().fill(Tokens.rule).frame(height: Tokens.line.hair)
      LineCard(order: o, line: l, onNeed: { need in
        if need == "confirm" { sheet = .price(lineId: l.id) } else { nav.home.append(.line(orderId: o.id, lineId: l.id)) }
      }, onOpen: { nav.home.append(.line(orderId: o.id, lineId: l.id)) })
    }
    Button { nav.home.append(.line(orderId: o.id, lineId: nil)) } label: { IconLabel(T("card.addLine"), icon: Tokens.icon.add) }
      .buttonStyle(.paper(.text)).frame(maxWidth: .infinity)
  }

  private func totals(_ o: OrderRecord) -> some View {
    let c = o.rates.currency
    let t = o.totals
    let hasBlankQuantity = o.hasBlankQuantity
    let complete = t.complete && !hasBlankQuantity
    return VStack(alignment: .leading, spacing: Tokens.pad) {
      if !hasBlankQuantity {
        totalRow(T("card.labour"), Fmt.money(t.labourCents, c))
        totalRow(T("card.materials"), Fmt.money(t.materialsCents, c))
        totalRow(T("card.markup", ["pct": Fmt.percent(o.rates.markupBp)]), Fmt.money(t.markupCents, c))
        totalRow(T("card.subtotal"), Fmt.money(t.subtotalCents, c))
        totalRow(T("card.taxLine", ["label": o.rates.taxLabel, "pct": Fmt.percent(o.rates.taxBp)]), Fmt.money(t.taxCents, c), last: true)
      }
      Perforation().padding(.horizontal, -Tokens.edge)
      HStack {
        Text(T("card.total")).font(Tokens.title(22)).foregroundStyle(Tokens.ink)
        Spacer()
        Text(complete ? Fmt.delta(t.totalCents, c) : T("card.totalNotReady")).font(Tokens.money(complete ? 30 : 20)).foregroundStyle(Tokens.ink)
          .accessibilityLabel(complete ? Spoken.money(t.totalCents, c) : T("card.totalNotReady"))
      }
    }
  }

  /// A total's words at the left and the money at the right, a rule under each but the last.
  private func totalRow(_ k: String, _ v: String, last: Bool = false) -> some View {
    VStack(spacing: Tokens.pad) {
      HStack { Text(k).font(Tokens.body).foregroundStyle(Tokens.inkSoft); Spacer(); Text(v).font(Tokens.money(17)).foregroundStyle(Tokens.ink) }
      if !last { Rectangle().fill(Tokens.rule).frame(height: Tokens.line.hair) }
    }
  }

  private func daysStepper(_ o: OrderRecord) -> some View {
    HStack {
      Text(T("card.days")).font(Tokens.body).foregroundStyle(Tokens.ink)
      Spacer()
      Button { setDays(o, o.daysAdded - 1) } label: { IconSquare(icon: Tokens.icon.minus) }
        .buttonStyle(.plain).disabled(o.daysAdded <= 0).accessibilityLabel("Fewer days")
      Text("\(o.daysAdded)").font(Tokens.money(22)).foregroundStyle(Tokens.ink).frame(minWidth: Tokens.size.daysValue)
      Button { setDays(o, o.daysAdded + 1) } label: { IconSquare(icon: Tokens.icon.plus) }
        .buttonStyle(.plain).disabled(o.daysAdded >= 60).accessibilityLabel("More days")
    }
  }

  private func setDays(_ o: OrderRecord, _ n: Int) {
    var next = o
    next.daysAdded = max(0, min(60, n))
    app.saveOrder(next)
  }

  private func forClient(_ o: OrderRecord, _ job: JobRecord) -> some View {
    PaperCard {
      HStack(alignment: .center) {
        SectionTitle(T("card.forClient"))
        Spacer(minLength: Tokens.pad)
        if let note = o.note {
          SourceChip(source: note.introSource == .ON_DEVICE ? .onDevice : .byApp, typed: note.introSource == .TYPED, facts: app.lastChip[o.id + ".intro"])
        }
      }
      if let note = o.note {
        if editingIntro {
          Field(label: T("card.forClient"), text: $introText, limit: 240, axis: .vertical)
          FlowRow {
            Button(T("common.save")) { saveIntro(o) }.buttonStyle(.paper(.primary))
              .disabled(clean(introText).isEmpty || introText.unicodeScalars.count > 240)
            Button(T("common.cancel")) { editingIntro = false }.buttonStyle(.paper(.secondary))
          }
        } else {
          Text(note.intro).font(Tokens.body).foregroundStyle(Tokens.ink).fixedSize(horizontal: false, vertical: true)
          FlowRow {
            Button(T("job.writeAgain")) { app.ai.scheduleIntro(o, force: true) }.buttonStyle(.paper(.secondary))
              .disabled(!app.ai.deviceReady || note.introSource == .TYPED)
            Button { introText = note.intro; editingIntro = true } label: { IconSquare(icon: Tokens.icon.edit, size: Tokens.size.iconSquare) }
              .buttonStyle(.plain).accessibilityLabel("Edit the introduction")
          }
        }
        let parts = Signing.noteParts(intro: note.intro, totalCents: o.totals.totalCents, days: o.daysAdded,
                                      currency: o.rates.currency, complete: o.totals.complete, lines: o.lines)
        VStack(alignment: .leading, spacing: Tokens.space.tight) {
          if !parts.supplies.isEmpty {
            Text(parts.supplies).font(Tokens.body.weight(.semibold)).foregroundStyle(Tokens.ink)
          }
          Text(parts.price).font(Tokens.body.weight(.semibold)).foregroundStyle(Tokens.ink)
          Text(parts.timing).font(Tokens.body.weight(.semibold)).foregroundStyle(Tokens.ink)
        }
        .padding(Tokens.pad)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Tokens.copyWash)
        .accessibilityElement(children: .combine)
      }
    }
  }

  private func saveIntro(_ o: OrderRecord) {
    guard var next = app.order(o.id), next.status == .draft else { return }
    next.note = NoteRecord(intro: introText, introSource: .TYPED, model: nil, text: "")
    if app.saveOrder(next) { editingIntro = false }
  }

  @ViewBuilder private func checksStrip(_ o: OrderRecord) -> some View {
    FlowRow {
      let approved = o.detailsApprovedRevision == o.draftRevision
      Button { sheet = .details } label: { Chip(text: approved ? T("card.detailsChecked") : T("card.checkDetails"), icon: approved ? Tokens.icon.done : Tokens.icon.check, style: approved ? .pencil : .outline) }
        .buttonStyle(.plain)
        .frame(minHeight: Tokens.touch, alignment: .leading)
      readerChip(o)
      if let c = app.clause, !c.cards.isEmpty {
        Button { sheet = .contract } label: { Chip(text: T("clauseChip", ["n": c.cards.count]), style: .outline) }
          .buttonStyle(.plain).frame(minHeight: Tokens.touch, alignment: .leading)
      }
    }
  }

  @ViewBuilder private func readerChip(_ o: OrderRecord) -> some View {
    let r = o.secondReader
    let words: String = if r?.status == .missed {
      r?.missed?.first.map { T("reader.missed", ["item": plainAnswer($0.item).lowercasedFirst]) } ?? T("reader.failed")
    } else {
      T(app.readerKey(r))
    }
    let style: Chip.Style = r?.status == .agrees ? .pencil : (r?.status == .missed ? .copy : .outline)
    Button { tapReader(o) } label: { Chip(text: words, icon: app.readerRuns.contains(o.id) ? Tokens.icon.waiting : nil, style: style) }
      .buttonStyle(.plain).frame(minHeight: Tokens.touch, alignment: .leading)
  }

  /// A missed item opens the list. An off reader asks 18 or older, then shows what goes up (spec B 3.11).
  private func tapReader(_ o: OrderRecord) {
    if o.secondReader?.status == .missed { sheet = .reader; return }
    guard o.secondReader?.status == .off else { return }
    Task {
      if await app.adult(), app.cloudOn { sheet = .readerPreview }
    }
  }

  /// Opens the place a blocked Get it signed needs.
  private func go(_ fix: AppModel.SignFix, _ o: OrderRecord) {
    switch fix {
    case .addLine: nav.home.append(.line(orderId: o.id, lineId: nil))
    case .details: sheet = .details
    case let .line(id, need): if need == "confirm" { sheet = .price(lineId: id) } else { nav.home.append(.line(orderId: o.id, lineId: id)) }
    }
  }

  private func isRunning(_ run: DraftRun?) -> Bool {
    if let run, case .running = run.phase { return true }
    return false
  }

  /// Get it signed, pinned above the tab bar, with the reason when it cannot be used yet. The reason names the place,
  /// and a tap on the greyed button or on the reason opens that place.
  private func signBar(_ o: OrderRecord) -> some View {
    let blocker = app.signBlocker(o)
    let fix = blocker == nil ? nil : app.signFix(o)
    return VStack(alignment: .leading, spacing: Tokens.pad) {
      Button(T("card.getSigned")) {
        if let s = app.beginSigning(o) { nav.cover = .sign(s) }
      }
      .buttonStyle(.paper(.primary, full: true))
      .disabled(blocker != nil)
      .accessibilityIdentifier("get-signed")
      .overlay {
        if let fix {
          Color.clear.contentShape(Rectangle()).onTapGesture { go(fix, o) }.accessibilityHidden(true)
        }
      }
      if let blocker {
        if let fix {
          Button { go(fix, o) } label: {
            HStack(spacing: Tokens.pad) {
              Text(blocker).fixedSize(horizontal: false, vertical: true)
              SymbolIcon(Tokens.icon.next)
            }
            .font(Tokens.small).foregroundStyle(Tokens.stamp)
            .frame(maxWidth: .infinity, minHeight: Tokens.touch, alignment: .leading)
            .contentShape(Rectangle())
          }
          .accessibilityIdentifier("sign-fix")
        } else {
          Text(blocker).font(Tokens.small).foregroundStyle(Tokens.stamp).fixedSize(horizontal: false, vertical: true)
        }
      }
      Button(T("card.clientNo")) { declineSpan = app.begin("decline"); confirmDecline = true }
        .buttonStyle(.paper(.text, full: true))
        .disabled(o.hasBlankQuantity)
    }
    // The board's task bar: padding 12 16, the surface colour, a rule on top.
    .padding(.horizontal, Tokens.edge)
    .padding(.top, Tokens.gap)
    .background(Tokens.sheet)
    .overlay(alignment: .top) { Rectangle().fill(Tokens.rule).frame(height: Tokens.line.hair) }
  }

  private func changeAsk(_ o: OrderRecord) {
    app.draftRuns[o.id] = nil
    app.deleteDraft(o)
    nav.home.removeLast()
    nav.home.append(.ask(jobId: o.jobId, prefill: o.ask))
  }

  private func startAgain(_ o: OrderRecord, _ job: JobRecord) {
    app.deleteDraft(o)
    nav.home.removeLast()
    nav.home.append(.ask(jobId: job.id, prefill: o.ask))
  }

  // MARK: Sheets

  @ViewBuilder private func sheetView(_ s: CardSheet, _ o: OrderRecord, _ job: JobRecord) -> some View {
    switch s {
    case .details: DetailsSheet(order: o, job: job)
    case .dropped: DroppedSheet(order: o)
    case .leftOut(let g): LeftOutSheet(group: LeftOutGroup.groups(o).indices.contains(g) ? LeftOutGroup.groups(o)[g] : nil)
    case .reader: ReaderSheet(order: o)
    case .contract: ContractSheet(order: o)
    case .preview:
      if let env = app.ai.scopeEnvelope(o) {
        PreviewSheet(envelope: env, askText: o.askScrubbed ?? o.ask, hasDevice: app.ai.deviceReady, feature: .scopeDraft,
                     onSend: { edited, always in
                       if always { setStanding(.scopeDraft) }
                       sheet = nil
                       app.ai.draft(orderId: o.id, cloudOnce: true, editedAsk: edited)
                     },
                     onDevice: { sheet = nil; app.draftRuns[o.id] = nil; if app.ai.deviceReady { app.ai.draft(orderId: o.id) } },
                     onHand: { sheet = nil; app.draftRuns[o.id] = nil })
      }
    case .readerPreview:
      if let env = app.ai.readerEnvelope(o) {
        PreviewSheet(envelope: env, askText: o.askScrubbed ?? o.ask, hasDevice: false, feature: .secondReader,
                     onSend: { _, always in
                       if always { setStanding(.secondReader) }
                       sheet = nil
                       app.ai.readOnce(o.id)
                     },
                     onDevice: { sheet = nil },
                     onHand: { sheet = nil })
      }
    case .noSignal:
      NoModelSheet(wordsKey: "ask.noSignalNoModel", laterKey: "ask.draftLater", onHand: { sheet = nil; app.draftRuns[o.id] = nil },
                   onLater: { queueLater(o, state: .signal) })
    case .quota:
      NoModelSheet(wordsKey: "cloud.quota", laterKey: "ask.draftCloudBack", onHand: { sheet = nil; app.draftRuns[o.id] = nil },
                   onLater: { queueLater(o, state: .cloud) })
    case .price(let lineId): PriceCheckSheet(order: o, lineId: lineId, onChange: { itemId in sheet = nil; if let item = app.book.first(where: { $0.id == itemId }) { editing = item } })
    }
  }

  @State private var editing: PriceBookRecord?

  private func setStanding(_ f: Feature) {
    if !app.prefs.standingConsent.contains(f.rawValue) {
      app.prefs.standingConsent.append(f.rawValue)
      app.savePrefs()
    }
  }

  /// Later asks 18 or older first (in the model); No queues nothing.
  private func queueLater(_ o: OrderRecord, state: QueuedRequest.State) {
    sheet = nil
    Task { _ = await app.ai.queueDraft(o, state: state) }
  }
}

extension String {
  var lowercasedFirst: String { prefix(1).lowercased() + dropFirst() }
}

struct LineCard: View {
  @Environment(AppModel.self) private var app
  var order: OrderRecord
  var line: Line
  var onNeed: (String) -> Void
  var onOpen: () -> Void

  var body: some View {
    let c = order.rates.currency
    Button(action: onOpen) {
      VStack(alignment: .leading, spacing: Tokens.space.tight) {
        // The kit ListRow rule: the price sits beside the name only when the name fits on one line; else it drops
        // under it, so a narrow screen never breaks the name after each word.
        ViewThatFits(in: .horizontal) {
          HStack(alignment: .top, spacing: Tokens.pad) { words; Spacer(minLength: Tokens.pad); trailing(c).fixedSize() }
          VStack(alignment: .leading, spacing: Tokens.space.tight) { words; trailing(c) }
        }
        ForEach(Array(line.materials.enumerated()), id: \.offset) { _, m in
          Text(Self.materialText(m, c)).font(Tokens.small).foregroundStyle(Tokens.inkSoft).padding(.leading, Tokens.gap)
        }
        if line.bundledUnitCents > 0, !line.hasBlankQuantity {
          let bundled = (try? Pricing.bundledCents(line)) ?? 0
          Text(T("card.bundled", ["money": Fmt.money(bundled, c)])).font(Tokens.small).foregroundStyle(Tokens.inkSoft).padding(.leading, Tokens.gap)
        }
        if !line.hasBlankQuantity, line.needs.contains("confirm") {
          Button { onNeed("confirm") } label: { Text(T("card.needs.confirm")) }.buttonStyle(.paper(.secondary))
        }
      }
      // A plain button takes taps only on its words; the whole row opens the line, gaps included.
      .contentShape(Rectangle())
    }
    .buttonStyle(.plain)
    .accessibilityIdentifier("scope-line-\(line.id)")
  }

  private var words: some View {
    VStack(alignment: .leading, spacing: Tokens.space.tight) {
      Text("\(line.credit ? "\(T("line.take")): " : "")\(line.work)").font(Tokens.body.weight(.semibold)).foregroundStyle(Tokens.ink)
        .multilineTextAlignment(.leading)
      Text(sub).font(Tokens.small).foregroundStyle(Tokens.inkSoft)
    }
  }

  @ViewBuilder private func trailing(_ c: Currency) -> some View {
    if let need = line.hasBlankQuantity ? "qty" : line.needs.first {
      Chip(text: needWords(need), style: .copy)
    } else if let calc = line.calc {
      Text(Fmt.money(calc.lineCents, c)).font(Tokens.money(18)).foregroundStyle(Tokens.ink)
        .accessibilityLabel(Spoken.money(calc.lineCents, c))
    }
  }

  private var sub: String { Self.sub(line, app) }

  /// "2 x 3 h, Electrical": the count, the hours and the trade, as the card and the sign screen show it.
  static func sub(_ line: Line, _ app: AppModel) -> String {
    let hours = line.minutes.map(Fmt.hours)
    let trade = app.rules.tradeLabel(line.trade.rawValue)
    let qty = Fmt.qty(line.qtyMilli, line.unit)
    if qty.isEmpty || line.hasBlankQuantity { return "\(hours ?? "?"), \(trade)" }
    if let hours { return T("card.lineSub", ["qty": qty, "hours": hours, "trade": trade]) }
    return "\(qty), \(trade)"
  }

  static func materialText(_ m: Material, _ c: Currency, unknownPrice: String = "?") -> String {
    if m.clientSupplies && m.qtyMilli == 0 { return T("card.materialClientUncounted", ["name": m.name]) }
    let qty = Fmt.qty(m.qtyMilli, m.unit)
    if m.clientSupplies { return T("card.materialClient", ["name": m.name, "qty": qty]) }
    return T("card.materialPriced", ["name": m.name, "qty": qty, "money": m.unitPriceCents.map { Fmt.money($0, c) } ?? unknownPrice])
  }

  private func needWords(_ n: String) -> String {
    if n == "qty" { return T("line.qty") }
    if n.hasPrefix("price:") { return T("card.needs.price") }
    return T("card.needs.\(n)")
  }
}

struct DetailsSheet: View {
  @Environment(AppModel.self) private var app
  @Environment(\.dismiss) private var dismiss
  var order: OrderRecord
  var job: JobRecord
  @State private var span: Span?

  var body: some View {
    NavigationStack {
      Screen {
        ForEach(Array(order.lines.enumerated()), id: \.element.id) { i, l in
          PaperCard {
            Text("\(i + 1). \(l.work)").font(Tokens.body.weight(.semibold)).foregroundStyle(Tokens.ink)
            detail(T("card.details.qty"), l.hasBlankQuantity ? "" : Fmt.milliText(l.qtyMilli))
            detail(T("card.details.unit"), app.rules.unitLabels[l.unit.rawValue] ?? l.unit.rawValue)
            detail(T("card.details.addTake"), l.credit ? T("card.details.take") : T("card.details.add"))
            detail(T("card.details.hoursFrom"), l.minutesFrom.map { T("line.from.\($0.rawValue)") } ?? "-")
            ForEach(Array(l.materials.enumerated()), id: \.offset) { _, m in
              detail(m.name, T("card.details.supplies") + ": " + (m.clientSupplies ? T("card.details.client") : T("card.details.contractor")))
            }
          }
        }
        detail(T("card.days"), Fmt.daysPhrase(order.daysAdded))
        Button(T("card.detailsRight")) { app.approveDetails(order); span?.end("success"); dismiss() }.buttonStyle(.paper(.primary, full: true))
      }
      .navigationTitle(T("card.checkDetails"))
      .navigationBarTitleDisplayMode(.inline)
    }
    .trackSpan("details_check", $span)
    .presentationDetents([.large])
  }

  private func detail(_ k: String, _ v: String) -> some View {
    HStack(alignment: .top) {
      Text(k).font(Tokens.small).foregroundStyle(Tokens.inkSoft)
      Spacer(minLength: Tokens.pad)
      Text(v).font(Tokens.small.weight(.semibold)).foregroundStyle(Tokens.ink).multilineTextAlignment(.trailing)
    }
  }
}

struct DroppedSheet: View {
  @Environment(AppModel.self) private var app
  @Environment(\.dismiss) private var dismiss
  @Environment(Navigator.self) private var nav
  var order: OrderRecord

  var body: some View {
    VStack(alignment: .leading, spacing: Tokens.gap) {
      Text(T("card.droppedMany", ["n": order.droppedLines?.count ?? 0])).font(Tokens.title(20))
      ForEach(order.droppedLines ?? [], id: \.self) { t in
        PaperCard { Text(t).font(Tokens.body).foregroundStyle(Tokens.ink) }
      }
      Button(T("card.addAnyway")) {
        var next = order
        for t in order.droppedLines ?? [] where next.lines.count < 12 {
          next.lines.append(Line(id: "l\(next.lines.count + 1)", work: t, source: "", trade: Trade.allCases.first { (order.rates.tradeRates[$0.rawValue] ?? 0) > 0 } ?? .carpentry,
                                 qtyMilli: 1000, unit: .each, credit: false))
        }
        next.droppedLines = nil
        app.saveOrder(next)
        dismiss()
      }.buttonStyle(.paper(.primary, full: true))
      Button(T("card.leaveOut")) {
        var next = order
        next.droppedLines = nil
        app.saveOrderRaw(next)
        dismiss()
      }.buttonStyle(.paper(.secondary, full: true))
    }
    .padding(Tokens.edge)
    .frame(maxWidth: .infinity, alignment: .leading)
    .background(Tokens.paper)
    .presentationDetents([.medium, .large])
  }
}

/// The lines of one left out group, in their own words. They are shown, not added: each is a time or a repeat or a
/// client supply, which the price card already holds.
struct LeftOutSheet: View {
  @Environment(\.dismiss) private var dismiss
  var group: LeftOutGroup?

  var body: some View {
    VStack(alignment: .leading, spacing: Tokens.gap) {
      if let group {
        Text(group.title).font(Tokens.title(20)).fixedSize(horizontal: false, vertical: true)
        ForEach(group.works, id: \.self) { w in
          PaperCard { Text(w).font(Tokens.body).foregroundStyle(Tokens.ink) }
        }
      }
      Button(T("common.ok")) { dismiss() }.buttonStyle(.paper(.primary, full: true))
    }
    .padding(Tokens.edge)
    .frame(maxWidth: .infinity, alignment: .leading)
    .background(Tokens.paper)
    .presentationDetents([.medium, .large])
  }
}

struct ReaderSheet: View {
  @Environment(AppModel.self) private var app
  @Environment(\.dismiss) private var dismiss
  var order: OrderRecord

  var body: some View {
    VStack(alignment: .leading, spacing: Tokens.gap) {
      ForEach(order.secondReader?.missed ?? [], id: \.quote) { m in
        PaperCard {
          Text(T("reader.missed", ["item": plainAnswer(m.item).lowercasedFirst])).font(Tokens.body.weight(.semibold)).foregroundStyle(Tokens.ink)
          Text("\u{201C}\(m.quote)\u{201D}").font(Tokens.body).foregroundStyle(Tokens.inkSoft)
        }
      }
      Button(T("reader.addIt")) {
        if let q = order.secondReader?.missed?.first?.quote { app.ai.draft(orderId: order.id, appendQuote: q) }
        dismiss()
      }.buttonStyle(.paper(.primary, full: true))
      Button(T("reader.notNeeded")) {
        var next = order
        next.secondReader?.status = .seen
        app.saveOrderRaw(next)
        dismiss()
      }.buttonStyle(.paper(.secondary, full: true))
    }
    .padding(Tokens.edge)
    .frame(maxWidth: .infinity, alignment: .leading)
    .background(Tokens.paper)
    .presentationDetents([.medium])
  }
}

extension ContractSheet {
  /// A signed order shows the cards it kept when it was signed (I15); any other order reads today's clause.
  static func check(_ order: OrderRecord, clause: ClauseRecord?, today: String) -> (results: [ClauseResult], noticeDaysApart: Int?)? {
    if order.status == .signed, let kept = order.clauseCheck, !kept.isEmpty {
      let facts = ClauseOrderFacts(status: order.status.rawValue, askedOn: order.askedOn,
                                   signedOn: order.signature.map { String($0.signedAtDevice.prefix(10)) })
      return Clause.check(kept.map { ClauseCard(kind: $0.kind, quote: $0.quote, days: $0.days) }, order: facts, today: today)
    }
    guard let c = clause, !c.cards.isEmpty else { return nil }
    return Clause.check(c.cards, order: ClauseOrderFacts(status: order.status.rawValue, askedOn: order.askedOn, signedOn: nil), today: today)
  }

  /// The number on the contract chip.
  static func count(_ order: OrderRecord, clause: ClauseRecord?) -> Int {
    if order.status == .signed, let kept = order.clauseCheck, !kept.isEmpty { return kept.count }
    return clause?.cards.count ?? 0
  }
}

struct ContractSheet: View {
  @Environment(AppModel.self) private var app
  @Environment(\.dismiss) private var dismiss
  var order: OrderRecord
  @State private var askedOn = Date()

  var body: some View {
    NavigationStack {
      Screen {
        if let out = Self.check(order, clause: app.clause, today: Dates.today()) {
          ForEach(Array(out.results.enumerated()), id: \.offset) { _, r in
            PaperCard {
              HStack { Text(r.label).font(Tokens.body.weight(.semibold)).foregroundStyle(Tokens.ink); Spacer(); Chip(text: r.shownAs, style: r.met == .yes ? .pencil : .copy) }
              Text("\u{201C}\(r.card.quote)\u{201D}").font(Tokens.small).foregroundStyle(Tokens.inkSoft)
            }
          }
          if out.results.contains(where: { $0.card.kind == .notice_within_days }) {
            PaperCard(wash: true) {
              Text(T("card.askedOn", ["date": Fmt.date(order.askedOn)])).font(Tokens.body).foregroundStyle(Tokens.ink)
              // A signed order is read only.
              if order.status != .signed {
              DatePicker(T("common.change"), selection: $askedOn, in: ...Date(), displayedComponents: .date).tint(Tokens.ink)
                .onChange(of: askedOn) { _, d in
                  var next = order
                  next.askedOn = Dates.today(d)
                  app.saveOrder(next)
                }
              }
              if let n = out.noticeDaysApart { Text(T("card.daysApart", ["n": n])).font(Tokens.small).foregroundStyle(Tokens.inkSoft) }
            }
          }
        }
      }
      .navigationTitle(T("settings.clause"))
      .navigationBarTitleDisplayMode(.inline)
    }
    .presentationDetents([.large])
  }
}

struct PriceCheckSheet: View {
  @Environment(AppModel.self) private var app
  @Environment(\.dismiss) private var dismiss
  var order: OrderRecord
  var lineId: String
  var onChange: (String) -> Void

  private var item: PriceBookRecord? {
    guard let l = order.lines.first(where: { $0.id == lineId }) else { return nil }
    let un = app.unconfirmedIds
    if let t = l.taskItemId, un.contains(t) { return app.book.first { $0.id == t } }
    return l.materials.compactMap(\.itemId).first { un.contains($0) }.flatMap { id in app.book.first { $0.id == id } }
  }

  var body: some View {
    VStack(alignment: .leading, spacing: Tokens.gap) {
      if let item {
        Text(T("card.confirmPrice", ["money": Fmt.money(item.unitPriceCents, item.currency)])).font(Tokens.title(22)).foregroundStyle(Tokens.ink)
        Text(item.name).font(Tokens.body).foregroundStyle(Tokens.inkSoft)
        Button(T("common.yes")) { app.confirmPrice(item.id); dismiss() }.buttonStyle(.paper(.primary, full: true))
        Button(T("card.changeIt")) { onChange(item.id) }.buttonStyle(.paper(.secondary, full: true))
      }
    }
    .padding(Tokens.edge)
    .frame(maxWidth: .infinity, alignment: .leading)
    .background(Tokens.paper)
    .presentationDetents([.height(280)])
  }
}

/// The cloud preview sheet (spec 16 C2): the exact words, before they go up.
struct PreviewSheet: View {
  @Environment(AppModel.self) private var app
  @Environment(\.dismiss) private var dismiss
  var envelope: RequestEnvelope
  var askText: String
  var hasDevice: Bool
  var feature: Feature
  var onSend: (_ edited: String?, _ always: Bool) -> Void
  var onDevice: () -> Void
  var onHand: () -> Void
  @State private var editing = false
  @State private var edited = ""
  @State private var always = false
  @State private var editSpan: Span?

  var body: some View {
    NavigationStack {
      Screen {
        Text(T("preview.title")).font(Tokens.title(24)).foregroundStyle(Tokens.ink)
        group(T("preview.instructions"), envelope.instructions)
        if editing {
          Field(label: T("preview.words"), text: $edited, limit: 700, axis: .vertical)
        } else {
          group(T("preview.words"), envelope.input)
        }
        Text(T("preview.bytes", ["n": envelope.bytes])).font(Tokens.small).foregroundStyle(Tokens.inkSoft)
        Toggle(T("preview.always"), isOn: $always).tint(Tokens.pencil).frame(minHeight: Tokens.touch)
        if feature == .scopeDraft {
          Button(T("preview.edit")) {
            edited = askText
            editing = true
            editSpan = app.begin("payload_edit")
          }.buttonStyle(.paper(.secondary, full: true)).disabled(editing)
        }
      }
      .safeAreaInset(edge: .bottom, spacing: 0) { actionBar }
      .navigationBarTitleDisplayMode(.inline)
    }
    .presentationDetents([.large])
    .onDisappear { editSpan?.end("cancelled", ["feature": .word("draft")]) }
  }

  private var actionBar: some View {
    VStack(spacing: Tokens.pad) {
      Button(T("preview.send")) {
        editSpan?.end("success", ["feature": .word("draft")])
        onSend(editing ? edited : nil, always)
      }.buttonStyle(.paper(.primary, full: true))
      Button(hasDevice ? T("preview.useDevice") : T("preview.byHand")) {
        hasDevice ? onDevice() : onHand()
      }.buttonStyle(.paper(.secondary, full: true))
    }
    .padding(.horizontal, Tokens.edge)
    .padding(.vertical, Tokens.pad)
    .background(Tokens.paper)
    .overlay(alignment: .top) { Rectangle().fill(Tokens.rule).frame(height: Tokens.line.hair) }
  }

  private func group(_ title: String, _ text: String) -> some View {
    VStack(alignment: .leading, spacing: Tokens.space.tight) {
      Text(title).font(Tokens.small.weight(.medium)).foregroundStyle(Tokens.inkSoft)
      Text(text).font(.system(.footnote, design: .monospaced)).foregroundStyle(Tokens.ink)
        .padding(Tokens.pad).frame(maxWidth: .infinity, alignment: .leading).background(Tokens.sheet)
        .overlay(RoundedRectangle(cornerRadius: Tokens.corner).stroke(Tokens.rule, lineWidth: Tokens.line.rule))
    }
  }
}

struct NoModelSheet: View {
  var wordsKey: String
  var laterKey: String
  var onHand: () -> Void
  var onLater: () -> Void

  var body: some View {
    VStack(alignment: .leading, spacing: Tokens.gap) {
      Text(T(wordsKey)).font(Tokens.title(22)).foregroundStyle(Tokens.ink).fixedSize(horizontal: false, vertical: true)
      Button(T("ask.byHand")) { onHand() }.buttonStyle(.paper(.primary, full: true))
      Button(T(laterKey)) { onLater() }.buttonStyle(.paper(.secondary, full: true))
    }
    .padding(Tokens.edge)
    .frame(maxWidth: .infinity, alignment: .leading)
    .background(Tokens.paper)
    .presentationDetents([.height(300)])
  }
}
