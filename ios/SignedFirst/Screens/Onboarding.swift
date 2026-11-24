import HybridKit
import SignedLogic
import SwiftUI

// 3.1 Tour, 3.2 Setup, 3.3 Model gate

struct TourScreen: View {
  @Environment(AppModel.self) private var app
  @State private var page = 0

  private let cards: [(icon: String, title: String, body: String)] = [
    (Tokens.icon.tourPhone, "tour.c1.title", "tour.c1.body"),
    (Tokens.icon.tourSign, "tour.c2.title", "tour.c2.body"),
    (Tokens.icon.tourOffline, "tour.c3.title", "tour.c3.body"),
  ]

  var body: some View {
    VStack(spacing: Tokens.gap) {
      HStack {
        Spacer()
        Button(T("tour.skip")) { app.completeTour() }.buttonStyle(.paper(.text))
      }
      TabView(selection: $page) {
        ForEach(Array(cards.enumerated()), id: \.offset) { i, c in
          VStack(spacing: Tokens.edge) {
            ZStack {
              RoundedRectangle(cornerRadius: Tokens.corner).stroke(Tokens.ink, lineWidth: Tokens.line.strong).background(Tokens.sheet)
              RoundedRectangle(cornerRadius: Tokens.corner).stroke(Tokens.copy, lineWidth: Tokens.line.copy).offset(x: 6, y: 6)
              Image(systemName: c.icon).symbolRenderingMode(.monochrome).font(Tokens.font.tourIcon).foregroundStyle(Tokens.ink)
            }
            .frame(Tokens.size.tourArt)
            .accessibilityHidden(true)
            Text(T(c.title)).font(Tokens.font.tourTitle).foregroundStyle(Tokens.ink).multilineTextAlignment(.center)
            Text(T(c.body)).font(Tokens.body).foregroundStyle(Tokens.inkSoft).multilineTextAlignment(.center)
              .fixedSize(horizontal: false, vertical: true)
          }
          .padding(.horizontal, Tokens.edge)
          .tag(i)
        }
      }
      .tabViewStyle(.page(indexDisplayMode: .never))
      HStack(spacing: Tokens.space.tourDots) {
        ForEach(0..<cards.count, id: \.self) { i in
          Circle().fill(i == page ? Tokens.ink : Tokens.rule).frame(Tokens.size.tourDot)
        }
      }
      .accessibilityElement(children: .ignore)
      .accessibilityLabel("Page \(page + 1) of \(cards.count)")
      Button(page == cards.count - 1 ? T("tour.setUp") : T("tour.next")) {
        if page == cards.count - 1 { app.completeTour() } else { withAnimation { page += 1 } }
      }
      .buttonStyle(.paper(.primary, full: true))
      .padding(.horizontal, Tokens.edge)
      .padding(.bottom, Tokens.edge)
    }
    .background(Tokens.paper)
  }
}

struct SetupScreen: View {
  @Environment(AppModel.self) private var app
  var onDone: () -> Void
  @State private var form = AppModel.SetupForm()
  @State private var rates: [String: Int?] = [:]
  @State private var markup = ""
  @State private var tax = ""
  @State private var busy = false
  @State private var showError = false
  @State private var span: Span?
  @FocusState private var focus: Bool

  private var canSave: Bool {
    !clean(form.businessName).isEmpty && rates.values.contains { ($0 ?? 0) > 0 } && app.online
  }

  var body: some View {
    NavigationStack {
      Screen {
        // A plain card: red words on the blue wash are 4.39 to 1.
        // The signal comes back by itself and setup goes on, so the card only says what to do: there is nothing to retry.
        if !app.online { PaperCard { ErrorLine(T("setup.noSignal")) } }
        Field(label: T("setup.businessName"), text: $form.businessName, limit: 80)
        VStack(alignment: .leading, spacing: Tokens.space.tight) {
          Text(T("setup.currency")).font(Tokens.small.weight(.medium)).foregroundStyle(Tokens.inkSoft)
          Picker(T("setup.currency"), selection: $form.currency) {
            ForEach(Currency.allCases, id: \.self) { Text($0.rawValue).tag($0) }
          }
          .pickerStyle(.segmented)
          .accessibilityLabel(T("setup.currency"))
        }
        SectionTitle(T("setup.rates"))
        ForEach(app.rules.trades, id: \.id) { t in
          MoneyField(label: app.rules.tradeLabel(t.id), cents: Binding(get: { rates[t.id] ?? nil }, set: { rates[t.id] = $0 }), symbol: Fmt.symbol(form.currency))
        }
        Field(label: T("setup.markup"), text: $markup, placeholder: "0", keyboard: .decimalPad, limit: 6)
        FlowRow {
          Field(label: T("setup.taxName"), text: $form.taxLabel, limit: 12)
          Field(label: T("setup.tax"), text: $tax, placeholder: "0", keyboard: .decimalPad, limit: 6)
        }
        Toggle(isOn: $form.starter) {
          VStack(alignment: .leading, spacing: Tokens.space.hair) {
            Text(T("setup.starter")).foregroundStyle(Tokens.ink)
            Hint(T("setup.starterHint"))
          }
        }
        .tint(Tokens.pencil)
        .frame(minHeight: Tokens.touch)
        if showError { ErrorLine(app.setupError(form) ?? T("setup.error")) }
        Button {
          save()
        } label: {
          if busy { HStack { ProgressView(); Text(T("setup.loading")) } } else { Text(T("setup.save")) }
        }
        .buttonStyle(.paper(.primary, full: true))
        .disabled(busy)
        Button(T("setup.ready")) { useReady() }.buttonStyle(.paper(.text, full: true)).disabled(busy || !app.online)
        Hint(T("setup.readyHint"))
      }
      .navigationTitle(T("setup.title"))
      .navigationBarTitleDisplayMode(.large)
      .toolbar { ToolbarItem(placement: .topBarTrailing) { SyncChip() } }
    }
    .trackSpan("setup", $span)
  }

  private func save() {
    form.tradeRatesCents = rates.compactMapValues { $0 }
    form.markupBp = Self.basisPoints(markup)
    form.taxBp = Self.basisPoints(tax)
    guard app.setupError(form) == nil else { showError = true; return }
    busy = true
    if app.saveSetup(form) {
      span?.end("success", ["ready_workspace": .word("false")])
      onDone()
    } else if app.business != nil {
      // Already set up (Back or a second run): nothing was written; the saved business stays.
      span?.end("cancelled")
      onDone()
    } else { showError = true }
    busy = false
  }

  private func useReady() {
    busy = true
    if app.loadReadyWorkspace() {
      span?.end("success", ["ready_workspace": .word("true")])
      onDone()
    } else if app.business != nil {
      span?.end("cancelled")
      onDone()
    } else { showError = true }
    busy = false
  }

  /// "15" is 1500, "12.5" is 1250.
  static func basisPoints(_ s: String) -> Int {
    guard let c = Cents.parse(s) else { return 0 }
    return min(c, 10_000)
  }
}

struct ModelGateScreen: View {
  @Environment(AppModel.self) private var app
  @Environment(\.dismiss) private var dismiss
  @Environment(\.openURL) private var openURL
  var inSheet: Bool
  /// Check again was pressed and there is still no model: the line under the button says so, and VoiceOver reads it.
  @State private var stillNone = false

  var body: some View {
    let state = app.gateState
    let content = Screen {
      PaperCard {
        HStack(alignment: .top, spacing: Tokens.gap) {
          Image(systemName: state == .ready ? Tokens.icon.ready : Tokens.icon.model).font(.title).foregroundStyle(state == .ready ? Tokens.pencil : Tokens.ink)
          VStack(alignment: .leading, spacing: Tokens.space.tight) {
            Text(T("gate.title")).font(Tokens.title(22)).foregroundStyle(Tokens.ink)
            Text(sentence(state)).font(Tokens.body).foregroundStyle(Tokens.ink).fixedSize(horizontal: false, vertical: true)
          }
        }
      }
      if ModelGate.canOpenSettings(state) {
        Button(T("gate.openSettings")) {
          if let u = URL(string: UIApplication.openSettingsURLString) { openURL(u) }
        }.buttonStyle(.paper(.secondary, full: true))
      }
      if state != .ready && state != .missing(.appleIntelligenceOff) {
        Button(T("common.tryAgain")) {
          stillNone = false
          app.refreshGate()
          stillNone = app.gateState != .ready
          if stillNone { UIAccessibility.post(notification: .announcement, argument: T("gate.stillNone")) }
        }.buttonStyle(.paper(.secondary, full: true))
        if stillNone && state != .ready {
          Text(T("gate.stillNone")).font(Tokens.body).foregroundStyle(Tokens.inkSoft).accessibilityIdentifier("gate.still_none")
        }
      }
      Button(T("common.continue")) { dismiss() }.buttonStyle(.paper(.primary, full: true))
    }
    Group {
      if inSheet {
        NavigationStack { content.navigationTitle(T("gate.title")).navigationBarTitleDisplayMode(.inline) }
      } else {
        content.navigationTitle(T("gate.title")).navigationBarTitleDisplayMode(.inline)
      }
    }
    .logView("model_gate_view", ["state": .word(Self.stateWord(state))])
  }

  /// The events table's word for the gate state; the iPhone has no download, so never can_download.
  static func stateWord(_ s: ModelGate.State) -> String {
    switch s {
    case .ready: "ready"
    case .missing(.modelDownloading): "downloading"
    case .missing(.appleIntelligenceOff): "off"
    default: "missing"
    }
  }

  private func sentence(_ s: ModelGate.State) -> String {
    switch s {
    case .ready: T("gate.ready")
    case .missing(.modelDownloading): T("gate.downloading.ios")
    case .missing(.appleIntelligenceOff): T("gate.off.ios")
    default: T("gate.missing.ios")
    }
  }
}
