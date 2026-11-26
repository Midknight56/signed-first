import HybridKit
import SignedLogic
import SwiftUI

// 3.9 Line edit

struct LineEditScreen: View {
  @Environment(AppModel.self) private var app
  @Environment(Navigator.self) private var nav
  @Environment(\.dismiss) private var dismiss
  var orderId: String
  var lineId: String?

  @State private var line = Line(id: "", work: "", source: "", trade: .carpentry, qtyMilli: 1000, unit: .each, credit: false)
  @State private var qtyText = "1"
  @State private var hoursPart = 0
  @State private var minutesPart = 0
  @State private var hasHours = false
  @State private var materialQtyTexts: [String] = []
  @State private var saveToBook: Set<Int> = []
  @State private var errors: [String: String] = [:]
  @State private var confirmDelete = false
  @State private var loaded = false
  @State private var span: Span?

  private var order: OrderRecord? { app.order(orderId) }
  private var rated: [Trade] {
    let r = Trade.allCases.filter { (order?.rates.tradeRates[$0.rawValue] ?? 0) > 0 }
    return r.isEmpty ? Trade.allCases : r
  }
  private var tasks: [PriceBookRecord] { app.book.filter { $0.kind == .task && $0.trade == line.trade && $0.currency == (order?.rates.currency ?? .CAD) } }

  var body: some View {
    Screen {
      Field(label: T("line.work"), text: $line.work, limit: 120, error: errors["work"])
      if !line.source.isEmpty {
        VStack(alignment: .leading, spacing: Tokens.space.hair) {
          Text(T("line.fromWords")).font(Tokens.small.weight(.medium)).foregroundStyle(Tokens.inkSoft)
          Text(line.source).font(Tokens.body).foregroundStyle(Tokens.ink).padding(Tokens.pad).frame(maxWidth: .infinity, alignment: .leading)
            .background(Tokens.copyWash).overlay(RoundedRectangle(cornerRadius: Tokens.corner).stroke(Tokens.copy, lineWidth: Tokens.line.rule))
        }
      }
      Picker("", selection: $line.credit) {
        Text(T("line.add")).tag(false)
        Text(T("line.take")).tag(true)
      }
      .pickerStyle(.segmented)
      .accessibilityLabel(T("card.details.addTake"))
      .onChange(of: line.credit) { _, _ in line.needs.removeAll { $0 == "credit" } }
      labeled(T("line.trade")) {
        Picker(T("line.trade"), selection: $line.trade) {
          ForEach(rated, id: \.self) { Text(app.rules.tradeLabel($0.rawValue)).tag($0) }
        }
        .tint(Tokens.ink)
        .frame(minHeight: Tokens.touch)
      }
      labeled(T("line.usualJob")) {
        Picker(T("line.usualJob"), selection: Binding(get: { line.taskItemId ?? "" }, set: { pickTask($0) })) {
          Text(T("line.none")).tag("")
          ForEach(tasks) { Text($0.name).tag($0.id) }
        }
        .tint(Tokens.ink)
        .fixedSize(horizontal: false, vertical: true)
        .frame(minHeight: Tokens.touch)
      }
      suggestions
      FlowRow {
        Field(label: T("line.qty"), text: $qtyText, keyboard: .decimalPad, limit: 11, error: errors["qty"])
        labeled(T("line.unit")) {
          Picker(T("line.unit"), selection: $line.unit) { ForEach(Unit.allCases, id: \.self) { Text(unitLabel($0)).tag($0) } }
            .tint(Tokens.ink).frame(minHeight: Tokens.touch)
        }
      }
      hoursEditor
      SectionTitle(T("line.materials"))
      ForEach(Array(line.materials.indices), id: \.self) { i in materialEditor(i) }
      Button(T("line.addMaterial")) {
        line.materials.append(Material(name: "", qtyMilli: 1000, unit: .each, clientSupplies: false))
        materialQtyTexts.append("")
      }.buttonStyle(.paper(.secondary, full: true))
      if lineId != nil {
        Button(T("line.delete")) { confirmDelete = true }.buttonStyle(.paper(.danger, full: true))
      }
      Button(T("common.done")) { done() }.buttonStyle(.paper(.primary, full: true))
    }
    .trackSpan("line_edit", $span)
    .navigationTitle(T("line.title"))
    .navigationBarTitleDisplayMode(.inline)
    .confirmationDialog(T("line.deleteConfirm"), isPresented: $confirmDelete, titleVisibility: .visible) {
      Button(T("common.delete"), role: .destructive) { remove() }
      Button(T("common.keep"), role: .cancel) {}
    }
    .onAppear(perform: load)
  }

  private func labeled<C: View>(_ label: String, @ViewBuilder _ content: () -> C) -> some View {
    VStack(alignment: .leading, spacing: Tokens.space.tight) {
      Text(label).font(Tokens.small.weight(.medium)).foregroundStyle(Tokens.inkSoft)
      content()
    }
  }

  private func unitLabel(_ u: Unit) -> String { app.rules.unitLabels[u.rawValue] ?? u.rawValue }

  @ViewBuilder private var suggestions: some View {
    let m = app.matcher.match(line.work, items: app.bookItems, query: MatchQuery(kind: .task, currency: order?.rates.currency ?? .CAD, trade: line.trade, unit: line.unit))
    if line.taskItemId == nil, !m.suggestions.isEmpty {
      Hint("\(T("line.suggest")): \(m.suggestions.map(\.name).joined(separator: ", "))")
    }
  }

  /// Hours and minutes of a line's time, for the two steppers.
  static func split(_ minutes: Int) -> (hours: Int, minutes: Int) { (minutes / 60, minutes % 60) }
  static let minuteRange = 0...59

  @ViewBuilder private var hoursEditor: some View {
    VStack(alignment: .leading, spacing: Tokens.space.tight) {
      Text(T("line.hours")).font(Tokens.small.weight(.medium)).foregroundStyle(Tokens.inkSoft)
      FlowRow {
        Counter(label: "\(T("line.hours")): \(hoursPart)", value: $hoursPart, range: 0...100)
          .onChange(of: hoursPart) { _, _ in typed() }
        Counter(label: "\(T("line.minutes")): \(minutesPart)", value: $minutesPart, range: Self.minuteRange)
          .onChange(of: minutesPart) { _, _ in typed() }
      }
      if let from = line.minutesFrom { Hint(T("line.from.\(from.rawValue)")) }
      if let e = errors["hours"] { ErrorLine(e) }
    }
  }

  @ViewBuilder private func materialEditor(_ i: Int) -> some View {
    if line.materials.indices.contains(i) {
      let m = line.materials[i]
      PaperCard {
        Field(label: T("line.materialName"), text: Binding(get: { line.materials[i].name }, set: { setMaterialName(i, $0) }), limit: 80)
        FlowRow {
          Field(label: T("line.qty"), text: $materialQtyTexts[i], placeholder: m.clientSupplies ? "" : "1",
                keyboard: .decimalPad, limit: 11, error: errors["materialQty\(i)"])
          labeled(T("line.unit")) {
            Picker(T("line.unit"), selection: Binding(get: { line.materials[i].unit }, set: { line.materials[i].unit = $0 })) {
              ForEach(Unit.allCases, id: \.self) { Text(unitLabel($0)).tag($0) }
            }.tint(Tokens.ink).frame(minHeight: Tokens.touch)
          }
        }
        Toggle(T("line.clientSupplies"), isOn: Binding(get: { line.materials[i].clientSupplies }, set: { setSupplies(i, $0) }))
          .tint(Tokens.pencil).frame(minHeight: Tokens.touch)
        if !m.clientSupplies {
          if m.priceFrom == .book, let cents = m.unitPriceCents {
            Hint(T("line.priceBook", ["money": Fmt.money(cents, order?.rates.currency ?? .CAD)]))
          } else {
            MoneyField(label: T("line.priceOne"), cents: Binding(get: { line.materials[i].unitPriceCents }, set: { setPrice(i, $0) }),
                       symbol: Fmt.symbol(order?.rates.currency ?? .CAD), error: errors["price\(i)"])
            Toggle(T("line.saveToBook"), isOn: Binding(get: { saveToBook.contains(i) }, set: { if $0 { saveToBook.insert(i) } else { saveToBook.remove(i) } }))
              .tint(Tokens.pencil).frame(minHeight: Tokens.touch)
          }
        }
        Button(T("common.remove")) {
          line.materials.remove(at: i)
          materialQtyTexts.remove(at: i)
          saveToBook = Set(saveToBook.subtracting([i]).map { $0 > i ? $0 - 1 : $0 })
        }.buttonStyle(.paper(.text))
      }
    }
  }

  // MARK: Acts

  private func load() {
    guard !loaded else { return }
    loaded = true
    if let id = lineId, let l = order?.lines.first(where: { $0.id == id }) {
      line = l
    } else if let first = rated.first {
      line.trade = first
    }
    qtyText = line.hasBlankQuantity ? "" : Fmt.milliText(line.qtyMilli)
    materialQtyTexts = line.materials.map { Fmt.milliText($0.qtyMilli) }
    if let m = line.minutes { (hoursPart, minutesPart) = Self.split(m); hasHours = true }
  }

  private func typed() {
    hasHours = true
    line.minutes = hoursPart * 60 + minutesPart
    line.minutesFrom = .typed
    line.needs.removeAll { $0 == "hours" }
  }

  private func pickTask(_ id: String) {
    guard !id.isEmpty, let item = app.book.first(where: { $0.id == id }) else {
      line.taskItemId = nil
      line.bundledUnitCents = 0
      return
    }
    line.taskItemId = item.id
    line.bundledUnitCents = item.unitPriceCents
    line.unit = item.unit
    if line.minutesFrom != .typed, line.minutesFrom != .stated,
       let per = item.minutesPerUnit, let qty = Num.parseQtyMilli(qtyText),
       let m = try? Num.roundHalfAway(try Num.mul(per, qty), 1000) {
      line.minutes = m
      line.minutesFrom = .book
      (hoursPart, minutesPart) = Self.split(m)
      hasHours = true
    }
    if line.work.isEmpty { line.work = item.name }
  }

  private func setMaterialName(_ i: Int, _ name: String) {
    line.materials[i].name = name
    let hit = app.matcher.match(name, items: app.bookItems, query: MatchQuery(kind: .material, currency: order?.rates.currency ?? .CAD, unit: line.materials[i].unit)).item
    line.materials[i].itemId = hit?.id
    if let hit, !line.materials[i].clientSupplies {
      line.materials[i].priceFrom = .book
      line.materials[i].unitPriceCents = hit.unitPriceCents
    } else if line.materials[i].priceFrom == .book {
      line.materials[i].priceFrom = .none
      line.materials[i].unitPriceCents = nil
    }
  }

  private func setSupplies(_ i: Int, _ on: Bool) {
    line.materials[i].clientSupplies = on
    line.materials[i].priceFrom = on ? .client : (line.materials[i].unitPriceCents == nil ? .none : .typed)
  }

  private func setPrice(_ i: Int, _ cents: Int?) {
    line.materials[i].unitPriceCents = cents
    line.materials[i].priceFrom = cents == nil ? .none : .typed
    line.materials[i].itemId = nil
  }

  private func validate() -> Bool {
    errors = [:]
    if clean(line.work).isEmpty { errors["work"] = T("line.err.work") }
    if Num.parseQtyMilli(qtyText) == nil { errors["qty"] = T("line.err.qty") }
    if hasHours, hoursPart * 60 + minutesPart > Pricing.maxLineMinutes { errors["hours"] = T("line.err.hours") }
    for (i, m) in line.materials.enumerated() {
      let qty = Num.parseMaterialQtyMilli(materialQtyTexts[i], clientSupplies: m.clientSupplies)
      if (m.clientSupplies && qty == nil) || (qty ?? 0) > 9_999_000 { errors["materialQty\(i)"] = T("line.err.qty") }
      if !m.clientSupplies, let p = m.unitPriceCents, p < 0 || p > 9_999_999 { errors["price\(i)"] = T("line.err.price") }
    }
    return errors.isEmpty
  }

  private func done() {
    guard var o = order, validate(), let qty = Num.parseQtyMilli(qtyText) else { return }
    if line.hasBlankQuantity || (line.minutesFrom == .book && line.qtyMilli != qty),
       line.minutesFrom != .typed, line.minutesFrom != .stated,
       let id = line.taskItemId, let item = app.book.first(where: { $0.id == id }),
       let per = item.minutesPerUnit, let minutes = try? Num.roundHalfAway(try Num.mul(per, qty), 1000) {
      line.minutes = minutes
      line.minutesFrom = .book
    }
    line.qtyMilli = qty
    line.work = clean(line.work)
    for i in line.materials.indices {
      var m = line.materials[i]
      m.qtyMilli = Num.parseMaterialQtyMilli(materialQtyTexts[i], clientSupplies: m.clientSupplies) ?? (m.qtyMilli == 0 ? 1000 : m.qtyMilli)
      if m.clientSupplies { m.unitPriceCents = nil }
      line.materials[i] = m
    }
    for i in saveToBook.sorted() where i < line.materials.count && line.materials[i].unitPriceCents != nil && !line.materials[i].clientSupplies {
      let m = line.materials[i]
      guard !clean(m.name).isEmpty else { continue }
      let now = Dates.stamp()
      let item = PriceBookRecord(kind: .material, currency: o.rates.currency, name: m.name, unit: m.unit, unitPriceCents: m.unitPriceCents ?? 0,
                                 clientCanSupply: false, confirmed: true, order: 0, createdAt: now, updatedAt: now)
      _ = app.savePriceItem(item)
    }
    line.materials = line.materials.filter { !clean($0.name).isEmpty }
    if line.id.isEmpty {
      line.id = "l\((o.lines.compactMap { Int($0.id.dropFirst()) }.max() ?? 0) + 1)"
      o.lines.append(line)
    } else if let idx = o.lines.firstIndex(where: { $0.id == line.id }) {
      o.lines[idx] = line
    }
    if app.saveOrder(o) {
      if let saved = app.order(o.id) { app.ai.scheduleIntro(saved); app.ai.queueSecondReader(saved) }
      span?.end("success")
      pop()
    }
  }

  private func remove() {
    guard var o = order else { return }
    o.lines.removeAll { $0.id == line.id }
    if app.saveOrder(o) {
      span?.end("success")
      pop()
    }
  }

  private func pop() {
    if case .line = nav.home.last { nav.home.removeLast() } else { dismiss() }
  }
}
