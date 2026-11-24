import HybridKit
import SignedLogic
import SwiftUI

// The pieces every screen uses (spec 3.0): buttons that fit their margin, chips, cards, fields.

struct PaperButtonStyle: ButtonStyle {
  enum Kind { case primary, secondary, text, danger }
  var kind: Kind = .primary
  var full = false
  @Environment(\.isEnabled) private var enabled

  func makeBody(configuration: Configuration) -> some View {
    let pressed = configuration.isPressed
    configuration.label
      .font(Tokens.title(17))
      .multilineTextAlignment(.center)
      .foregroundStyle(foreground(pressed))
      .padding(.horizontal, Tokens.gap)
      .padding(.vertical, Tokens.pad)
      .frame(maxWidth: full ? .infinity : nil, minHeight: Tokens.touch)
      .background(background(pressed))
      .overlay(RoundedRectangle(cornerRadius: Tokens.corner).stroke(border, lineWidth: kind == .text ? Tokens.line.none : Tokens.line.strong))
      .overlay(alignment: .bottom) {
        if kind == .primary && enabled { Rectangle().fill(Tokens.copy).frame(height: Tokens.size.copyBar).padding(.horizontal, Tokens.space.hair).offset(y: -1) }
      }
      .clipShape(RoundedRectangle(cornerRadius: Tokens.corner))
      .opacity(enabled || kind == .primary ? 1 : 0.5)
      .contentShape(Rectangle())
  }

  /// The words and the fill of each kind (nil fill: the page shows through). Disabled kinds other than primary are
  /// faded, which WCAG does not count.
  static func colors(_ kind: Kind, enabled: Bool, pressed: Bool) -> (text: UInt32, fill: UInt32?) {
    switch kind {
    case .primary: enabled ? (Tokens.Hex.paper, pressed ? Tokens.Hex.inkSoft : Tokens.Hex.ink) : (Tokens.Hex.inkSoft, Tokens.Hex.ruleWash)
    // Pressed, red on the blue wash is 4.39 to 1: it turns solid red with white words (5.20), as web and Android.
    case .danger: pressed ? (Tokens.Hex.sheet, Tokens.Hex.stamp) : (Tokens.Hex.stamp, Tokens.Hex.sheet)
    case .secondary: (Tokens.Hex.ink, pressed ? Tokens.Hex.ruleWash : Tokens.Hex.sheet)
    case .text: (Tokens.Hex.ink, pressed ? Tokens.Hex.ruleWash : nil)
    }
  }

  private func foreground(_ pressed: Bool) -> Color { Color(hex: Self.colors(kind, enabled: enabled, pressed: pressed).text) }

  private func background(_ pressed: Bool) -> Color {
    Self.colors(kind, enabled: enabled, pressed: pressed).fill.map { Color(hex: $0) } ?? .clear
  }

  private var border: Color { kind == .danger ? Tokens.stamp : (kind == .primary && !enabled ? Tokens.rule : Tokens.ink) }
}

extension ButtonStyle where Self == PaperButtonStyle {
  static var paper: PaperButtonStyle { PaperButtonStyle() }
  static func paper(_ kind: PaperButtonStyle.Kind, full: Bool = false) -> PaperButtonStyle { PaperButtonStyle(kind: kind, full: full) }
}

struct Chip: View {
  enum Style { case solid, outline, copy, pencil, stamp, wash }
  var text: String
  var icon: String?
  var style: Style = .outline

  var body: some View {
    HStack(spacing: Tokens.space.tight) {
      if let icon { Image(systemName: icon).font(.caption2.weight(.bold)) }
      if !text.isEmpty { Text(text).font(Tokens.title(13)).lineLimit(2).fixedSize(horizontal: false, vertical: true) }
    }
    .foregroundStyle(foreground)
    .padding(.horizontal, Tokens.pad)
    .padding(.vertical, Tokens.space.chipY)
    .background(background)
    .overlay(RoundedRectangle(cornerRadius: Tokens.corner).stroke(border, lineWidth: Tokens.line.rule))
    .clipShape(RoundedRectangle(cornerRadius: Tokens.corner))
  }

  /// The words and the fill of each chip style.
  static func colors(_ style: Style) -> (text: UInt32, fill: UInt32) {
    switch style {
    case .solid: (Tokens.Hex.paper, Tokens.Hex.ink)
    case .stamp: (Tokens.Hex.stamp, Tokens.Hex.sheet)
    case .pencil: (Tokens.Hex.pencil, Tokens.Hex.pencilWash)
    case .copy: (Tokens.Hex.ink, Tokens.Hex.copyWash)
    case .wash: (Tokens.Hex.ink, Tokens.Hex.ruleWash)
    case .outline: (Tokens.Hex.ink, Tokens.Hex.sheet)
    }
  }

  private var foreground: Color { Color(hex: Self.colors(style).text) }
  private var background: Color { Color(hex: Self.colors(style).fill) }

  private var border: Color {
    switch style {
    case .stamp: Tokens.stamp
    case .pencil: Tokens.pencil
    case .copy: Tokens.copy
    case .wash: Tokens.rule
    default: Tokens.ink
    }
  }
}

/// "On this device" (solid navy), "In the cloud" (yellow outline, cloud mark), "By the app" (plain outline), and
/// "Source not reported" (plain outline) when the backend did not say which side answered (R40).
struct SourceChip: View {
  var source: AnswerSource
  var typed = false
  var unknown = false
  var facts: ChipFacts?

  /// The chip's words. Unknown never says cloud or device.
  static func label(_ source: AnswerSource, unknown: Bool) -> String {
    if unknown { return T("chip.unknown") }
    return source == .onDevice ? T("chip.onDevice") : source == .inCloud ? T("chip.inCloud") : T("chip.byApp")
  }
  struct Side: Equatable { var source: AnswerSource; var unknown: Bool }

  /// The clause cards' side, from the stored tag (web more.tsx, Android ScreensBook.kt). Nil hides the chip.
  static func clause(_ tag: SourceTag?) -> Side? {
    switch tag {
    case .IN_CLOUD: Side(source: .inCloud, unknown: false)
    case .ON_DEVICE: Side(source: .onDevice, unknown: false)
    case .UNKNOWN: Side(source: .inCloud, unknown: true)
    case .APP: Side(source: .byApp, unknown: false)
    case nil: nil
    }
  }
  @State private var open = false

  var body: some View {
    Button { open = true } label: { chip.frame(minHeight: Tokens.touch).contentShape(Rectangle()) }
      .buttonStyle(.plain)
      .accessibilityHint("Shows the model, time and checks")
      .sheet(isPresented: $open) { ChipSheet(source: source, unknown: unknown, facts: facts) }
  }

  @ViewBuilder private var chip: some View {
    if typed {
      Chip(text: T("chip.typed"), style: .outline)
    } else if unknown {
      Chip(text: T("chip.unknown"), style: .outline)
    } else {
      switch source {
      case .onDevice: Chip(text: T("chip.onDevice"), style: .solid)
      case .inCloud: Chip(text: T("chip.inCloud"), icon: Tokens.icon.cloud, style: .copy)
      case .byApp: Chip(text: T("chip.byApp"), style: .outline)
      }
    }
  }
}

struct ChipSheet: View {
  var source: AnswerSource
  var unknown = false
  var facts: ChipFacts?
  @Environment(\.dismiss) private var dismiss

  var body: some View {
    VStack(alignment: .leading, spacing: Tokens.gap) {
      Text(SourceChip.label(source, unknown: unknown)).font(Tokens.title(22))
      row(T("chipSheet.model"), facts?.model ?? (unknown ? "-" : source == .onDevice ? "Apple Intelligence" : source == .byApp ? "Code" : "Cloud"))
      row(T("chipSheet.time"), facts.map { "\($0.milliseconds) ms" } ?? "-")
      row(T("chipSheet.checks"), facts.map { $0.checksPassed ? T("common.yes") : T("common.no") } ?? "-")
      row(T("chipSheet.dropped"), facts.map { String($0.dropped) } ?? "0")
      Button(T("common.done")) { dismiss() }.buttonStyle(.paper(.primary, full: true))
    }
    .padding(Tokens.edge)
    .frame(maxWidth: .infinity, alignment: .leading)
    .background(Tokens.paper)
    .presentationDetents([.medium])
  }

  private func row(_ k: String, _ v: String) -> some View {
    HStack { Text(k).foregroundStyle(Tokens.inkSoft); Spacer(); Text(v).foregroundStyle(Tokens.ink).fontWeight(.medium) }
      .font(Tokens.body)
  }
}

/// The top bar's sync state. A tap opens What goes up (spec 3.0) as a sheet, so no screen's work is left behind;
/// inside that sheet the chip only shows.
struct SyncChip: View {
  @Environment(AppModel.self) private var app
  @Environment(\.insideWhatGoesUp) private var inside
  @State private var open = false

  var body: some View {
    Button { open = true } label: { chip.frame(minHeight: Tokens.touch).contentShape(Rectangle()) }
      .buttonStyle(.plain)
      .disabled(inside)
      .accessibilityIdentifier("sync-chip")
      .accessibilityLabel(app.syncWords)
      // The top bar caps how far its text grows, so a press and hold shows the words large (Large Content Viewer).
      .accessibilityShowsLargeContentViewer { Label(app.syncWords, systemImage: Tokens.icon.syncing) }
      .sheet(isPresented: $open) {
        NavigationStack { WhatGoesUpScreen() }
          .environment(\.insideWhatGoesUp, true)
      }
  }

  @ViewBuilder private var chip: some View {
    let words = app.syncWords
    let icon = !app.online ? Tokens.icon.offline : (app.waitingCount > 0 ? Tokens.icon.waiting : Tokens.icon.done)
    let style: Chip.Style = !app.online ? .stamp : (app.waitingCount > 0 ? .copy : .pencil)
    // On a narrow top bar the words would be cut, so the chip falls back to its icon (and the count while waiting).
    ViewThatFits(in: .horizontal) {
      Chip(text: words, icon: icon, style: style).fixedSize()
      Chip(text: app.online && app.waitingCount > 0 ? "\(app.waitingCount)" : "", icon: icon, style: style).fixedSize()
    }
  }
}

extension EnvironmentValues {
  @Entry var insideWhatGoesUp = false
}

/// A white sheet of the duplicate book: a form blue edge.
struct PaperCard<Content: View>: View {
  var wash = false
  @ViewBuilder var content: Content

  var body: some View {
    VStack(alignment: .leading, spacing: Tokens.pad) { content }
      .padding(Tokens.gap)
      .frame(maxWidth: .infinity, alignment: .leading)
      .background(wash ? Tokens.ruleWash : Tokens.sheet)
      .overlay(RoundedRectangle(cornerRadius: Tokens.corner).stroke(Tokens.rule, lineWidth: Tokens.line.rule))
  }
}

/// A row of perforation dots, the tear line of the duplicate book.
struct Perforation: View {
  var body: some View {
    GeometryReader { g in
      Path { p in
        p.move(to: CGPoint(x: 0, y: 1))
        p.addLine(to: CGPoint(x: g.size.width, y: 1))
      }
      .stroke(Tokens.rule, style: StrokeStyle(lineWidth: Tokens.line.perforation, lineCap: .round, dash: [0.1, 8]))
    }
    .frame(height: Tokens.size.perforation)
    .accessibilityHidden(true)
  }
}

struct SectionTitle: View {
  var text: String
  init(_ text: String) { self.text = text }

  var body: some View {
    Text(text).font(Tokens.title(18)).foregroundStyle(Tokens.ink).accessibilityAddTraits(.isHeader)
  }
}

struct Hint: View {
  var text: String
  init(_ text: String) { self.text = text }

  var body: some View {
    Text(text).font(Tokens.small).foregroundStyle(Tokens.inkSoft).fixedSize(horizontal: false, vertical: true)
  }
}

struct ErrorLine: View {
  var text: String
  init(_ text: String) { self.text = text }

  var body: some View {
    Label(text, systemImage: Tokens.icon.problem).font(Tokens.small).foregroundStyle(Tokens.stamp)
      .fixedSize(horizontal: false, vertical: true)
  }
}

/// A labelled text field with a form blue box and 8 points of padding inside.
struct Field: View {
  /// The hint inside an empty field, set here: the system placeholder would be 1.72 to 1 on the white box.
  static let hint: UInt32 = Tokens.Hex.hint

  var label: String
  @Binding var text: String
  var placeholder = ""
  var keyboard: UIKeyboardType = .default
  var limit: Int?
  var axis: Axis = .horizontal
  var error: String?
  /// Set when a greyed button pointed here: outlines the field until the person fills it.
  var need: NeedMark?
  var focus: FocusState<Bool>.Binding?
  @Environment(\.dynamicTypeSize) private var textSize

  /// At the accessibility text sizes a one line field would cut its words, so it grows down instead. The return key
  /// still means done there: a new line typed into it becomes a space.
  private var wraps: Bool { axis == .horizontal && keyboard == .default && textSize.isAccessibilitySize }

  var body: some View {
    VStack(alignment: .leading, spacing: Tokens.space.tight) {
      Text(label).font(Tokens.small.weight(.medium)).foregroundStyle(Tokens.inkSoft)
      TextField(placeholder, text: $text, prompt: Text(placeholder).foregroundStyle(Color(hex: Self.hint)), axis: wraps ? .vertical : axis)
        .onChange(of: text) { _, new in if wraps, new.contains("\n") { text = new.replacingOccurrences(of: "\n", with: " ") } }
        // The label above is its own text, so the field says it too (a search box has no placeholder to say).
        .accessibilityLabel(label)
        .keyboardType(keyboard)
        .font(Tokens.body)
        .foregroundStyle(Tokens.ink)
        .tint(Tokens.ink)
        .modifier(OptionalFocus(binding: focus))
        .padding(Tokens.pad)
        .frame(minHeight: Tokens.touch, alignment: .topLeading)
        .background(Tokens.sheet)
        .overlay(RoundedRectangle(cornerRadius: Tokens.corner).stroke(error == nil ? Tokens.rule : Tokens.stamp, lineWidth: Tokens.line.rule))
        .needOutline(need)
        .onChange(of: text) { _, new in if let limit, new.count > limit { text = String(new.prefix(limit)) } }
      if let error { ErrorLine(error) }
    }
  }
}

struct OptionalFocus: ViewModifier {
  var binding: FocusState<Bool>.Binding?

  func body(content: Content) -> some View {
    if let binding { content.focused(binding) } else { content }
  }
}

/// A place a greyed main button points to: the outline shows, and a screen reader hears the words.
struct NeedMark: Equatable {
  var id: String
  var words: String
}

extension View {
  /// Outlines the place in stamp red while `mark` is set. The outline is not a tap target.
  func needOutline(_ mark: NeedMark?, radius: CGFloat = Tokens.corner) -> some View {
    overlay {
      if let mark {
        RoundedRectangle(cornerRadius: radius).stroke(Tokens.stamp, lineWidth: Tokens.line.strong)
          .allowsHitTesting(false)
          .accessibilityElement(children: .ignore)
          .accessibilityLabel(mark.words)
          .accessibilityIdentifier(mark.id)
      }
    }
  }

  /// A tap on a greyed button opens the place it needs. Nil leaves the button as it is.
  func greyTap(_ action: (() -> Void)?) -> some View {
    overlay {
      if let action { Color.clear.contentShape(Rectangle()).onTapGesture(perform: action).accessibilityHidden(true) }
    }
  }
}

/// The reason a main button is greyed, right under it. With `onTap` the line opens the place the person must go to.
struct GreyReason: View {
  var words: String
  var id: String
  var onTap: (() -> Void)?

  var body: some View {
    if let onTap {
      Button(action: onTap) {
        HStack(spacing: Tokens.pad) {
          Text(words).fixedSize(horizontal: false, vertical: true)
          Image(systemName: Tokens.icon.next)
        }
        .font(Tokens.small).foregroundStyle(Tokens.stamp)
        .frame(maxWidth: .infinity, minHeight: Tokens.touch, alignment: .leading)
        .contentShape(Rectangle())
      }
      .accessibilityIdentifier(id)
    } else {
      Text(words).font(Tokens.small).foregroundStyle(Tokens.stamp).fixedSize(horizontal: false, vertical: true)
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityIdentifier(id)
    }
  }
}

/// Money as text with two decimals; the cents are read back with `Cents.parse`.
struct MoneyField: View {
  var label: String
  @Binding var cents: Int?
  var symbol = "$"
  var error: String?
  @State private var text = ""
  @State private var started = false

  var body: some View {
    Field(label: label, text: $text, placeholder: "\(symbol)0.00", keyboard: .decimalPad, limit: 12, error: error)
      .onAppear {
        if !started { text = cents.map(Cents.text) ?? ""; started = true }
      }
      .onChange(of: text) { _, new in cents = Cents.parse(new) }
  }
}

enum Cents {
  /// "12.5" is 1250. Nil for nothing or for more than two decimals.
  static func parse(_ s: String) -> Int? {
    let t = s.trimmingCharacters(in: .whitespaces).replacingOccurrences(of: ",", with: ".")
    guard let m = try? NSRegularExpression(pattern: "^([0-9]{1,8})(?:\\.([0-9]{0,2}))?$").firstMatch(in: t, range: NSRange(t.startIndex..., in: t)) else { return nil }
    let whole = Int(t[Range(m.range(at: 1), in: t)!])!
    let frac = Range(m.range(at: 2), in: t).map { String(t[$0]) } ?? ""
    return whole * 100 + Int((frac + "00").prefix(2))!
  }

  static func text(_ cents: Int) -> String { LedgerCsv.decimal(cents) }
}

enum Spoken {
  /// "adds 372 dollars 60", "reduces 63 dollars 48" (spec 3.0, accessibility).
  static func money(_ cents: Int, _ c: Currency) -> String {
    let unit: String
    switch c {
    case .GBP: unit = "pounds"
    case .EUR: unit = "euros"
    default: unit = "dollars"
    }
    let a = abs(cents)
    let verb = cents > 0 ? "adds" : cents < 0 ? "reduces" : "no change,"
    return cents == 0 ? "no change to the price" : "\(verb) \(a / 100) \(unit) \(a % 100)"
  }
}

/// Wraps its children when they do not fit one line, so nothing leaves its margin at 320 points.
struct FlowRow<Content: View>: View {
  var spacing: CGFloat = Tokens.pad
  @ViewBuilder var content: Content

  var body: some View {
    ViewThatFits(in: .horizontal) {
      HStack(spacing: spacing) { content }
      VStack(alignment: .leading, spacing: spacing) { content }
    }
  }
}

struct Screen<Content: View>: View {
  @ViewBuilder var content: Content

  var body: some View {
    ScrollView {
      VStack(alignment: .leading, spacing: Tokens.gap) { content }
        .padding(Tokens.edge)
        .frame(maxWidth: .infinity, alignment: .leading)
    }
    .scrollDismissesKeyboard(.interactively)
    .background(Tokens.paper)
  }
}

/// A line drawing of a duplicate book, for the empty Home.
struct BookDrawing: View {
  var body: some View {
    ZStack {
      RoundedRectangle(cornerRadius: Tokens.corner).stroke(Tokens.ink, lineWidth: Tokens.line.strong).frame(Tokens.size.book)
      RoundedRectangle(cornerRadius: Tokens.corner).stroke(Tokens.copy, lineWidth: Tokens.line.copy).frame(Tokens.size.book).offset(x: 6, y: 6)
      VStack(spacing: Tokens.space.drawingLines) { ForEach(0..<3, id: \.self) { _ in Rectangle().fill(Tokens.rule).frame(Tokens.size.bookLine) } }
    }
    .frame(Tokens.size.bookBox)
    .accessibilityHidden(true)
  }
}

/// A value with minus and plus buttons in the palette (the system stepper is grey).
struct Counter: View {
  var label: String
  @Binding var value: Int
  var range: ClosedRange<Int>
  var step = 1

  var body: some View {
    HStack(spacing: Tokens.pad) {
      Text(label).font(Tokens.body).foregroundStyle(Tokens.ink).frame(minWidth: Tokens.size.counterLabel, alignment: .leading)
      Button { value = max(range.lowerBound, value - step) } label: { Image(systemName: Tokens.icon.minus).frame(minWidth: Tokens.touch, minHeight: Tokens.touch) }
        .buttonStyle(.paper(.secondary)).disabled(value <= range.lowerBound).accessibilityLabel("Less")
      Button { value = min(range.upperBound, value + step) } label: { Image(systemName: Tokens.icon.plus).frame(minWidth: Tokens.touch, minHeight: Tokens.touch) }
        .buttonStyle(.paper(.secondary)).disabled(value >= range.upperBound).accessibilityLabel("More")
    }
    .accessibilityElement(children: .contain)
  }
}

extension View {
  /// Names a bar pinned over the bottom of a list, so the accessibility walk knows text scrolled under it is hidden.
  func pinnedBar() -> some View {
    accessibilityElement(children: .contain).accessibilityIdentifier("pinned-bar")
  }
}
