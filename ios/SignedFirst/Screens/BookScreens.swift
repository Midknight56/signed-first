import HybridKit
import SignedLogic
import SwiftUI

// 3.13 Price book, 3.14 Price book item edit, 3.15 Rate card, 3.16 Contract clause

struct PriceBookScreen: View {
  @Environment(AppModel.self) private var app
  @State private var query = ""
  @State private var editing: PriceBookRecord?
  @State private var adding = false

  private func shown(_ items: [PriceBookRecord]) -> [PriceBookRecord] {
    let q = Set(app.matcher.tokens(query))
    if q.isEmpty { return items }
    return items.filter { i in
      let t = Set(app.matcher.tokens(i.name + " " + (i.aliases ?? []).joined(separator: " ")))
      return q.isSubset(of: t)
    }
  }

  var body: some View {
    let tasks = shown(app.book.filter { $0.kind == .task })
    let materials = shown(app.book.filter { $0.kind == .material })
    Screen {
      Field(label: T("book.search"), text: $query)
      if app.book.isEmpty {
        PaperCard {
          Text(T("book.empty")).font(Tokens.body).foregroundStyle(Tokens.ink)
          FlowRow {
            Button(T("book.add")) { adding = true }.buttonStyle(.paper(.primary))
            Button(T("book.loadStarter")) { app.loadStarterBook() }.buttonStyle(.paper(.secondary))
          }
        }
      } else {
        HStack { SectionTitle(T("book.usualJobs")); Spacer(); Button(T("book.add")) { adding = true }.buttonStyle(.paper(.secondary)) }
        ForEach(tasks) { i in Button { editing = i } label: { row(i) }.buttonStyle(.plain) }
        SectionTitle(T("book.materials"))
        ForEach(materials) { i in Button { editing = i } label: { row(i) }.buttonStyle(.plain) }
      }
    }
    .navigationTitle(T("book.title"))
    .toolbar { ToolbarItem(placement: .topBarTrailing) { SyncChip() } }
    .onAppear {
      #if DEBUG
      if Launch.screen == "item", editing == nil { editing = app.book.first }
      #endif
    }
    .sheet(item: $editing) { ItemEditSheet(item: $0) }
    .sheet(isPresented: $adding) { ItemEditSheet(item: nil) }
  }

  private func row(_ i: PriceBookRecord) -> some View {
    PaperCard {
      HStack(alignment: .top) {
        VStack(alignment: .leading, spacing: Tokens.space.hair) {
          Text(i.name).font(Tokens.body.weight(.semibold)).foregroundStyle(Tokens.ink).multilineTextAlignment(.leading)
          if i.kind == .task {
            Text(T("book.taskRow", ["hours": Fmt.hours(i.minutesPerUnit ?? 0), "money": Fmt.money(i.unitPriceCents, i.currency)])).font(Tokens.small).foregroundStyle(Tokens.inkSoft)
            if let t = i.trade { Text(app.rules.tradeLabel(t.rawValue)).font(Tokens.small).foregroundStyle(Tokens.inkSoft) }
          } else {
            Text(T("book.materialRow", ["money": Fmt.money(i.unitPriceCents, i.currency)])).font(Tokens.small).foregroundStyle(Tokens.inkSoft)
            if i.clientCanSupply == true { Text(T("book.clientCan")).font(Tokens.small).foregroundStyle(Tokens.inkSoft) }
          }
        }
        Spacer(minLength: Tokens.pad)
        if !i.confirmed { Chip(text: T("book.checkPrice"), icon: Tokens.icon.dot, style: .copy) }
      }
    }
  }
}

struct ItemEditSheet: View {
  @Environment(AppModel.self) private var app
  @Environment(\.dismiss) private var dismiss
  var item: PriceBookRecord?
  @State private var kind: ItemKind = .task
  @State private var name = ""
  @State private var aliases = ""
  @State private var trade: Trade = .carpentry
  @State private var unit: Unit = .each
  @State private var hours = 0
  @State private var minutes = 0
  @State private var cents: Int?
  @State private var supply = false
  @State private var confirmed = true
  @State private var errors: [String: String] = [:]
  @State private var confirmDelete = false
  @State private var loaded = false
  @State private var span: Span?

  var body: some View {
    NavigationStack {
      Screen {
        Picker(T("item.kind"), selection: $kind) {
          Text(T("item.task")).tag(ItemKind.task)
          Text(T("item.material")).tag(ItemKind.material)
        }.pickerStyle(.segmented).accessibilityLabel(T("item.kind"))
        Field(label: T("item.name"), text: $name, limit: 80, error: errors["name"])
        Field(label: T("item.aliases"), text: $aliases)
        Hint(T("item.aliasesHint"))
        if kind == .task {
          row(T("item.trade")) {
            Picker(T("item.trade"), selection: $trade) { ForEach(Trade.allCases, id: \.self) { Text(app.rules.tradeLabel($0.rawValue)).tag($0) } }.tint(Tokens.ink)
          }
          row(T("item.unit")) { unitPicker }
          VStack(alignment: .leading, spacing: Tokens.space.tight) {
            Text(T("item.timeOne")).font(Tokens.small.weight(.medium)).foregroundStyle(Tokens.inkSoft)
            FlowRow {
              Counter(label: "\(hours) h", value: $hours, range: 0...100)
              Counter(label: "\(minutes) min", value: $minutes, range: 0...55, step: 5)
            }
            if let e = errors["time"] { ErrorLine(e) }
          }
          MoneyField(label: T("item.materialsOne"), cents: $cents, symbol: Fmt.symbol(item?.currency ?? app.business?.currency ?? .CAD), error: errors["price"])
        } else {
          row(T("item.unit")) { unitPicker }
          MoneyField(label: T("item.priceOne"), cents: $cents, symbol: Fmt.symbol(item?.currency ?? app.business?.currency ?? .CAD), error: errors["price"])
          Toggle(T("item.clientCan"), isOn: $supply).tint(Tokens.pencil).frame(minHeight: Tokens.touch)
        }
        Toggle(T("item.confirmed"), isOn: $confirmed).tint(Tokens.pencil).frame(minHeight: Tokens.touch)
        Button(T("common.save")) { save() }.buttonStyle(.paper(.primary, full: true))
        if item != nil { Button(T("common.delete")) { confirmDelete = true }.buttonStyle(.paper(.danger, full: true)) }
      }
      .navigationTitle(item == nil ? T("book.add") : item?.name ?? "")
      .navigationBarTitleDisplayMode(.inline)
      .confirmationDialog(T("item.deleteConfirm"), isPresented: $confirmDelete, titleVisibility: .visible) {
        Button(T("common.delete"), role: .destructive) { if let id = item?.id { app.deletePriceItem(id) }; dismiss() }
        Button(T("common.keep"), role: .cancel) {}
      }
      .onAppear(perform: load)
    }
    .trackSpan("price_item_save", $span)
  }

  private var unitPicker: some View {
    Picker(T("item.unit"), selection: $unit) { ForEach(Unit.allCases, id: \.self) { Text(app.rules.unitLabels[$0.rawValue] ?? $0.rawValue).tag($0) } }.tint(Tokens.ink)
  }

  private func row<C: View>(_ label: String, @ViewBuilder _ content: () -> C) -> some View {
    VStack(alignment: .leading, spacing: Tokens.space.tight) {
      Text(label).font(Tokens.small.weight(.medium)).foregroundStyle(Tokens.inkSoft)
      content().frame(minHeight: Tokens.touch)
    }
  }

  private func load() {
    guard !loaded, let i = item else { loaded = true; return }
    loaded = true
    kind = i.kind; name = i.name; aliases = (i.aliases ?? []).joined(separator: ", ")
    trade = i.trade ?? .carpentry; unit = i.unit
    hours = (i.minutesPerUnit ?? 0) / 60; minutes = ((i.minutesPerUnit ?? 0) % 60) / 5 * 5
    cents = i.unitPriceCents; supply = i.clientCanSupply ?? false; confirmed = i.confirmed
  }

  private func save() {
    errors = [:]
    if clean(name).isEmpty { errors["name"] = T("item.err.name") }
    let per = hours * 60 + minutes
    if kind == .task && per < 1 { errors["time"] = T("item.err.time") }
    if let c = cents, c < 0 || c > 9_999_999 { errors["price"] = T("item.err.price") }
    guard errors.isEmpty else { return }
    let now = Dates.stamp()
    let list = aliases.split(separator: ",").map { String(clean(String($0)).prefix(40)) }.filter { !$0.isEmpty }.prefix(6)
    var r = item ?? PriceBookRecord(kind: kind, currency: app.business?.currency ?? .CAD, name: "", unit: unit, unitPriceCents: 0, confirmed: true, order: 0, createdAt: now, updatedAt: now)
    r.kind = kind
    r.name = clean(name)
    r.aliases = list.isEmpty ? nil : Array(list)
    r.trade = kind == .task ? trade : nil
    r.unit = unit
    r.minutesPerUnit = kind == .task ? per : nil
    r.unitPriceCents = cents ?? 0
    r.clientCanSupply = kind == .material ? supply : nil
    r.confirmed = confirmed
    if app.savePriceItem(r) {
      for o in app.orders where o.status == .draft { app.saveOrder(o, bumpRevision: false) }
      span?.end("success", ["kind": .word(kind == .task ? "task" : "material")])
      dismiss()
    }
  }
}

struct RatesScreen: View {
  @Environment(AppModel.self) private var app
  @Environment(\.dismiss) private var dismiss
  @State private var rates: [String: Int?] = [:]
  @State private var currency: Currency = .CAD
  @State private var markup = ""
  @State private var tax = ""
  @State private var taxLabel = "Tax"
  @State private var error: String?
  @State private var loaded = false
  @State private var span: Span?

  var body: some View {
    Screen {
      ForEach(app.rules.trades, id: \.id) { t in
        MoneyField(label: app.rules.tradeLabel(t.id), cents: Binding(get: { rates[t.id] ?? nil }, set: { rates[t.id] = $0 }), symbol: Fmt.symbol(currency))
      }
      Field(label: T("setup.markup"), text: $markup, placeholder: "0", keyboard: .decimalPad, limit: 6)
      FlowRow {
        Field(label: T("setup.taxName"), text: $taxLabel, limit: 12)
        Field(label: T("setup.tax"), text: $tax, placeholder: "0", keyboard: .decimalPad, limit: 6)
      }
      VStack(alignment: .leading, spacing: Tokens.space.tight) {
        Text(T("setup.currency")).font(Tokens.small.weight(.medium)).foregroundStyle(Tokens.inkSoft)
        Picker(T("setup.currency"), selection: $currency) { ForEach(Currency.allCases, id: \.self) { Text($0.rawValue).tag($0) } }.pickerStyle(.segmented)
          .accessibilityLabel(T("setup.currency"))
      }
      Hint(T("rates.note"))
      if let error { ErrorLine(error) }
      Button(T("common.save")) { save() }.buttonStyle(.paper(.primary, full: true))
    }
    .navigationTitle(T("rates.title"))
    .navigationBarTitleDisplayMode(.inline)
    .trackSpan("rate_card_save", $span)
    .onAppear {
      guard !loaded, let b = app.business else { return }
      loaded = true
      for (k, v) in b.tradeRates { rates[k] = v }
      currency = b.currency
      markup = b.markupBp == 0 ? "" : Cents.text(b.markupBp)
      tax = b.taxBp == 0 ? "" : Cents.text(b.taxBp)
      taxLabel = b.taxLabel
    }
  }

  private func save() {
    guard var b = app.business else { return }
    let r = rates.compactMapValues { $0 }.filter { $0.value > 0 }
    guard !r.isEmpty else { error = T("rates.err"); return }
    b.tradeRates = r
    b.currency = currency
    b.markupBp = SetupScreen.basisPoints(markup)
    b.taxBp = SetupScreen.basisPoints(tax)
    b.taxLabel = taxLabel
    if app.saveBusiness(b) {
      error = nil
      span?.end("success")
      dismiss()
    } else { error = T("rates.saveFailed") }
  }
}

struct ClauseScreen: View {
  @Environment(AppModel.self) private var app
  @State private var text = ""
  @State private var busy = false
  @State private var failed = false
  @State private var preview: RequestEnvelope?
  /// The sheet came up with no signal: Send queues the read for when signal returns.
  @State private var queueOnSend = false
  @State private var confirmClear = false
  @State private var loaded = false
  @State private var pointed = false
  @FocusState private var focused: Bool

  /// A greyed Read my clause with no text names what to paste. A busy one shows its progress words instead.
  private var needText: String? {
    clean(text).isEmpty && !busy ? "Paste your clause first." : nil // words-ok: no key
  }

  var body: some View {
    Screen {
      Hint(T("clause.hint"))
      TextField("", text: $text, axis: .vertical)
        .focused($focused)
        .lineLimit(5...12)
        .font(Tokens.body).foregroundStyle(Tokens.ink).tint(Tokens.ink)
        .padding(Tokens.pad).frame(minHeight: Tokens.size.textBox, alignment: .topLeading).background(Tokens.sheet)
        .overlay(RoundedRectangle(cornerRadius: Tokens.corner).stroke(Tokens.rule, lineWidth: Tokens.line.rule))
        .needOutline(pointed ? needText.map { NeedMark(id: "clause-text-needed", words: $0) } : nil)
        .onChange(of: text) { _, new in if new.count > 6000 { text = String(new.prefix(6000)) } }
        .onChange(of: needText == nil) { _, ok in if ok { pointed = false } }
        .accessibilityLabel(T("settings.clause"))
      HStack { Spacer(); Text(T("clause.counter", ["n": text.count])).font(Tokens.small).foregroundStyle(Tokens.inkSoft) }
      Button { read() } label: {
        if busy { HStack { ProgressView().tint(Tokens.inkSoft); Text(app.cloudOn && !standing ? T("clause.readingCloud") : T("clause.readingDevice")) } } else { Text(T("clause.read")) }
      }.buttonStyle(.paper(.primary, full: true)).disabled(clean(text).isEmpty || busy)
        .accessibilityIdentifier("clause-read")
        .greyTap(needText == nil ? nil : { pointed = true; focused = true })
      if let needText { GreyReason(words: needText, id: "clause-fix", onTap: { pointed = true; focused = true }) }
      if failed { ErrorLine(T("clause.error")) }
      if app.clause?.status == .waiting { Hint(T("clause.queued")) }
      if let c = app.clause, !c.cards.isEmpty || c.status == .read {
        HStack {
          SectionTitle(T("clause.heading"))
          Spacer()
          if let side = SourceChip.clause(c.source) { SourceChip(source: side.source, unknown: side.unknown).accessibilityIdentifier("clause-source") }
        }
        if let d = c.dropped, d > 0 { Hint(d == 1 ? T("clause.droppedOne") : T("clause.dropped", ["n": d])) }
        if (c.removed ?? 0) > 0 { Hint(T("clause.removed")) }
        ForEach(Array(c.cards.enumerated()), id: \.offset) { i, card in
          PaperCard {
            Text(label(card)).font(Tokens.body.weight(.semibold)).foregroundStyle(Tokens.ink)
            Text("\u{201C}\(card.quote)\u{201D}").font(Tokens.small).foregroundStyle(Tokens.inkSoft)
            if let d = card.days { Text("\(d)").font(Tokens.small).foregroundStyle(Tokens.inkSoft) }
            Button(T("common.remove")) { remove(i) }.buttonStyle(.paper(.text))
          }
        }
        Toggle(T("clause.match"), isOn: Binding(get: { c.reviewedRevision == c.draftRevision }, set: { on in
          var n = c; n.reviewedRevision = on ? c.draftRevision : -1; app.saveClause(n)
        })).tint(Tokens.pencil).frame(minHeight: Tokens.touch)
      }
      Button(T("clause.clear")) { confirmClear = true }.buttonStyle(.paper(.text, full: true))
    }
    .navigationTitle(T("settings.clause"))
    .navigationBarTitleDisplayMode(.inline)
    .toolbar { ToolbarItem(placement: .topBarTrailing) { SyncChip() } }
    .sheet(item: Binding(get: { preview.map { Wrapper(env: $0) } }, set: { preview = $0?.env })) { w in
      PreviewSheet(envelope: w.env, askText: text, hasDevice: app.ai.deviceReady, feature: .clauseCards,
                   onSend: { edited, always in
                     if always { app.prefs.standingConsent.append(Feature.clauseCards.rawValue); app.savePrefs() }
                     preview = nil
                     if queueOnSend { app.ai.queueClause(text: text, words: edited) } else { run(deviceOnly: false) }
                   },
                   onDevice: { preview = nil; run(deviceOnly: true) },
                   onHand: { preview = nil })
    }
    .confirmationDialog(T("clause.clearConfirm"), isPresented: $confirmClear, titleVisibility: .visible) {
      Button(T("common.delete"), role: .destructive) {
        text = ""
        app.saveClause(ClauseRecord(text: "", cards: [], draftRevision: (app.clause?.draftRevision ?? 0) + 1, updatedAt: Dates.stamp()))
      }
      Button(T("common.keep"), role: .cancel) {}
    }
    .onAppear { if !loaded { loaded = true; text = app.clause?.text ?? "" } }
  }

  struct Wrapper: Identifiable { var env: RequestEnvelope; var id: String { env.instructions.prefix(20) + String(env.bytes) } }

  private var standing: Bool { app.ai.hasStandingConsent(.clauseCards) }

  private func label(_ c: ClauseCard) -> String { T("clause.kind.\(c.kind.rawValue)", ["days": c.days ?? 0]) }

  /// The 18 or older question comes before the preview sheet (in the model); No runs on the device or not at all.
  private func read() {
    failed = false
    Task {
      switch await app.ai.clauseStep(text: text) {
      case .preview(let env): queueOnSend = false; preview = env
      case .previewQueued(let env): queueOnSend = true; preview = env
      case .queued: break
      case .run(let deviceOnly): run(deviceOnly: deviceOnly)
      case .nothing: break
      }
    }
  }

  private func run(deviceOnly: Bool) {
    busy = true
    app.ai.readClause(text: text, deviceOnly: deviceOnly) { ok in
      busy = false
      failed = !ok && app.clause?.status != .waiting
    }
  }

  private func remove(_ i: Int) {
    guard var c = app.clause else { return }
    c.cards.remove(at: i)
    c.removed = min(8, (c.removed ?? 0) + 1)
    c.reviewedRevision = -1
    app.saveClause(c)
  }
}
