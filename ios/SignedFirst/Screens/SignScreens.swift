import SignedLogic
import SwiftUI

// 3.10 Sign, 3.11 Signed

/// The signature as the client draws it: points 0 to 1000 across the box, time in milliseconds since the first touch
/// (spec 6.7). Caps: 100 strokes, 1,000 points in a stroke, 10,000 points in all.
@MainActor @Observable
final class PadModel {
  struct Pt: Equatable { var x: Int; var y: Int; var t: Int }
  private(set) var strokes: [[Pt]] = []
  private var started: Date?
  private var lastT = 0
  private var open = false

  var pointCount: Int { strokes.reduce(0) { $0 + $1.count } }
  var capped: Bool { strokes.count >= Signing.caps.strokes && !open || pointCount >= Signing.caps.pointsTotal }

  var logic: [Stroke] {
    strokes.map { s in Stroke(p: s.flatMap { [$0.x, $0.y, $0.t] }) }
  }

  var passes: Bool { Signing.strokesValid(logic) && Signing.strokesPass(logic) }

  func clear() {
    strokes = []
    started = nil
    lastT = 0
    open = false
  }

  func begin(_ x: Int, _ y: Int, now: Date = Date()) {
    guard strokes.count < Signing.caps.strokes, pointCount < Signing.caps.pointsTotal else { return }
    if started == nil { started = now }
    strokes.append([])
    open = true
    add(x, y, now: now)
  }

  func add(_ x: Int, _ y: Int, now: Date = Date()) {
    guard open, !strokes.isEmpty, pointCount < Signing.caps.pointsTotal, strokes[strokes.count - 1].count < Signing.caps.pointsPerStroke else { return }
    let cx = max(0, min(1000, x)), cy = max(0, min(1000, y))
    if let last = strokes[strokes.count - 1].last {
      let dx = Double(cx - last.x), dy = Double(cy - last.y)
      if (dx * dx + dy * dy).squareRoot() < 2 { return } // a point closer than 2 units to the last kept point is skipped
    }
    let t = max(lastT, min(Signing.caps.maxT, Int((now.timeIntervalSince(started ?? now) * 1000).rounded())))
    lastT = t
    strokes[strokes.count - 1].append(Pt(x: cx, y: cy, t: t))
  }

  func end() { open = false }
}

struct SignaturePad: View {
  /// "Sign here" on the white pad (large text).
  static let hereColor: UInt32 = Tokens.Hex.hint

  var model: PadModel
  var live = true
  var strokes: [Stroke]?
  var lineWidth: CGFloat = 2.5

  var body: some View {
    GeometryReader { g in
      let w = g.size.width, h = g.size.height
      ZStack {
        Rectangle().fill(Tokens.sheet)
        Path { p in
          p.move(to: CGPoint(x: Tokens.space.signLineInset, y: h * 0.72))
          p.addLine(to: CGPoint(x: w - Tokens.space.signLineInset, y: h * 0.72))
        }.stroke(Tokens.rule, lineWidth: Tokens.line.rule)
        if live && model.pointCount == 0 {
          Text(T("sign.here")).font(Tokens.title(20)).foregroundStyle(Color(hex: Self.hereColor))
        }
        Canvas { ctx, size in
          let all: [[(Double, Double)]] = strokes.map { $0.map { s in stride(from: 0, to: s.p.count - 2, by: 3).map { (Double(s.p[$0]), Double(s.p[$0 + 1])) } } }
            ?? model.strokes.map { $0.map { (Double($0.x), Double($0.y)) } }
          for s in all {
            var path = Path()
            for (i, p) in s.enumerated() {
              let pt = CGPoint(x: p.0 / 1000 * size.width, y: p.1 / 1000 * size.height)
              if i == 0 { path.move(to: pt) } else { path.addLine(to: pt) }
            }
            if s.count == 1, let p = s.first { path.addEllipse(in: CGRect(x: p.0 / 1000 * size.width - 1.5, y: p.1 / 1000 * size.height - 1.5, width: Tokens.size.inkDot, height: Tokens.size.inkDot)) }
            ctx.stroke(path, with: .color(Tokens.ink), style: StrokeStyle(lineWidth: lineWidth, lineCap: .round, lineJoin: .round))
          }
        }
      }
      .contentShape(Rectangle())
      .gesture(live ? DragGesture(minimumDistance: 0).onChanged { v in
        let x = Int((v.location.x / w * 1000).rounded()), y = Int((v.location.y / h * 1000).rounded())
        if abs(v.translation.width) < 0.5 && abs(v.translation.height) < 0.5 && v.startLocation == v.location { model.begin(x, y) } else { model.add(x, y) }
      }.onEnded { _ in model.end() } : nil)
    }
    .aspectRatio(3, contentMode: .fit)
    .overlay(Rectangle().stroke(Tokens.ink, lineWidth: Tokens.line.strong))
    .accessibilityElement(children: .ignore)
    .accessibilityLabel(T("sign.boxLabel"))
    .accessibilityAddTraits(.allowsDirectInteraction)
  }
}

struct SignFlow: View {
  var session: SigningSession
  var body: some View { SignScreen(session: session) }
}

struct SignScreen: View {
  @Environment(AppModel.self) private var app
  @Environment(Navigator.self) private var nav
  var session: SigningSession
  @State private var pad = PadModel()
  @State private var name = ""
  @State private var declared = false
  @State private var error: String?
  @State private var busy = false
  @State private var edited = false
  @State private var pointed: Signing.SignNeed?
  @State private var span: Span?
  @FocusState private var nameFocused: Bool

  private var core: SignedCore { session.core }

  /// The line under Sign that names each character that would not print; a control character shows as U+0007.
  static func cantPrintWords(_ chars: [String]) -> String {
    let shown = chars.map { c in
      guard let s = c.unicodeScalars.first, s.properties.generalCategory == .control else { return c }
      return String(format: "U+%04X", s.value)
    }
    return ([T("pdf.cantPrint")] + shown).joined(separator: " ")
  }

  /// The session's list plus anything in the typed name.
  private var cantPrint: [String] {
    var all = session.cantPrint
    for c in Glyphs.cantPrint([name]) where !all.contains(c) { all.append(c) }
    return all
  }
  private var canSign: Bool { Signing.signOn(name: name, declared: declared, strokesOk: pad.passes) && cantPrint.isEmpty }
  private var need: Signing.SignNeed? { Signing.signNeed(name: name, declared: declared, strokesOk: pad.passes) }

  private func needWords(_ n: Signing.SignNeed) -> String {
    switch n {
    case .declared: "Tick the box first." // words-ok: no key
    case .name: "Type your name first." // words-ok: no key
    case .signature: "Draw your signature first." // words-ok: no key
    }
  }

  /// The mark on a place, while a tap on the greyed Sign has pointed there and the place is still empty.
  private func mark(_ n: Signing.SignNeed) -> NeedMark? {
    pointed == n && need == n ? NeedMark(id: "sign-needed-\(n)", words: needWords(n)) : nil
  }

  /// Scrolls to the place the greyed Sign needs and outlines it. The name also takes the keyboard.
  private func point(_ n: Signing.SignNeed, _ proxy: ScrollViewProxy) {
    pointed = n
    withAnimation { proxy.scrollTo(n, anchor: .center) }
    if n == .name { nameFocused = true }
  }

  var body: some View {
    ScrollViewReader { proxy in
    ScrollView {
      VStack(alignment: .leading, spacing: Tokens.gap) {
        HStack {
          Button { nav.cover = nil } label: { Label(T("common.back"), systemImage: Tokens.icon.back) }.buttonStyle(.paper(.text))
          Spacer()
        }
        if let label = session.replacesLabel { Text(T("sign.replaces", ["label": label])).font(Tokens.body.weight(.semibold)).foregroundStyle(Tokens.stamp) }
        Text(core.businessName).font(Tokens.small).foregroundStyle(Tokens.inkSoft)
        Text(core.displayLabel).font(Tokens.title(28)).foregroundStyle(Tokens.ink)
        Perforation()
        Text(core.noteText).font(Tokens.font.noteText).foregroundStyle(Tokens.ink).fixedSize(horizontal: false, vertical: true)
        Text(Fmt.delta(core.totals.totalCents, core.currency)).font(Tokens.money(46)).foregroundStyle(Tokens.ink)
          .minimumScaleFactor(0.6).lineLimit(1)
          .accessibilityLabel(Spoken.money(core.totals.totalCents, core.currency))
        Text(Fmt.daysDelta(core.daysAdded)).font(Tokens.money(24)).foregroundStyle(Tokens.ink)
        ForEach(Array(core.lines.enumerated()), id: \.element.id) { _, l in
          PaperCard {
            Text("\(l.credit ? "\(T("line.take")): " : "")\(l.work)").font(Tokens.body.weight(.semibold)).foregroundStyle(Tokens.ink)
            ForEach(Array(l.materials.enumerated()), id: \.offset) { _, m in
              Text(m.clientSupplies ? T("card.materialClient", ["name": m.name, "qty": Fmt.milliText(m.qtyMilli)]) : "\(m.name) x \(Fmt.milliText(m.qtyMilli))")
                .font(Tokens.small).foregroundStyle(Tokens.inkSoft)
            }
          }
        }
        Text(T("sign.approval")).font(Tokens.body.weight(.semibold)).foregroundStyle(Tokens.ink).fixedSize(horizontal: false, vertical: true)
        Button { declared.toggle() } label: {
          HStack(alignment: .top, spacing: Tokens.pad) {
            Image(systemName: declared ? Tokens.icon.boxOn : Tokens.icon.boxOff).font(.title2).foregroundStyle(Tokens.ink)
            Text(T("sign.notStarted")).font(Tokens.body).foregroundStyle(Tokens.ink).multilineTextAlignment(.leading)
            Spacer()
          }.frame(minHeight: Tokens.touch)
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(declared ? [.isButton, .isSelected] : .isButton)
        .accessibilityIdentifier("sign-declared")
        .needOutline(mark(.declared))
        .id(Signing.SignNeed.declared)
        Field(label: T("sign.name"), text: $name, limit: 80, need: mark(.name), focus: $nameFocused)
          .id(Signing.SignNeed.name)
        SignaturePad(model: pad)
          .needOutline(mark(.signature), radius: 0)
          .id(Signing.SignNeed.signature)
        HStack(spacing: Tokens.gap) {
          Button(T("sign.clear")) { pad.clear() }.buttonStyle(.paper(.secondary))
          Spacer()
          Button { sign() } label: {
            if busy { HStack { ProgressView().tint(Tokens.inkSoft); Text("Signing") /* words-ok: no key */ } } else { Text(T("sign.sign")) }
          }
          .buttonStyle(.paper(.primary)).disabled(!canSign || busy)
          .accessibilityIdentifier("sign-go")
          .greyTap(need.map { n in { point(n, proxy) } })
        }
        if let need { GreyReason(words: needWords(need), id: "sign-fix", onTap: { point(need, proxy) }) }
        if !cantPrint.isEmpty { ErrorLine(Self.cantPrintWords(cantPrint)).accessibilityIdentifier("sign-cantPrint") }
        if !app.online { Text(T("sign.noSignal")).font(Tokens.small).foregroundStyle(Tokens.inkSoft) }
        if let error { ErrorLine(error) }
      }
      .padding(Tokens.edge)
      .frame(maxWidth: .infinity, alignment: .leading)
    }
    .scrollDismissesKeyboard(.interactively)
    .background(Tokens.paper)
    .onAppear { if name.isEmpty { name = core.clientName } }
    .trackSpan("sign", $span)
    .onChange(of: app.order(session.orderId)?.draftRevision) { _, new in
      if let new, new != session.draftRevision { pad.clear(); edited = true }
    }
    .alert(T("sign.edited"), isPresented: $edited) { Button(T("common.ok")) { nav.cover = nil } }
    }
  }

  private func sign() {
    guard !busy else { return }
    busy = true
    defer { busy = false }
    do {
      let o = try app.sign(session, name: name, strokes: pad.logic)
      span?.end("success", ["signal": .word(app.online ? "online" : "offline")])
      nav.cover = .signed(o.id)
    } catch SigningError.edited {
      pad.clear()
      edited = true
    } catch {
      self.error = T("sign.saveFailed")
    }
  }
}

struct SignedScreen: View {
  @Environment(AppModel.self) private var app
  @Environment(Navigator.self) private var nav
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  var orderId: String
  @State private var stamped = false
  @State private var torn = false
  @State private var pdfBusy = Launch.pdfHeld
  @State private var pdfError = false
  @State private var shareURL: [URL] = []
  @State private var sharing = false
  @Environment(\.dynamicTypeSize) private var textSize
  private var big: Bool { textSize.isAccessibilitySize }

  private func stamp(_ sig: SignatureRecord) -> some View {
    Stamp(time: Fmt.time(sig.signedAtDevice, offsetMinutes: sig.signedZoneOffsetMinutes), date: Fmt.date(sig.signedAtDevice))
      .rotationEffect(.degrees(big ? 0 : (stamped ? -8 : -30)))
      .scaleEffect(stamped ? 1 : 1.8)
      .opacity(stamped ? 1 : 0)
  }

  var body: some View {
    if let o = app.order(orderId), let job = app.job(o.jobId), let sig = o.signature {
      ScrollView {
        VStack(spacing: Tokens.edge) {
          ZStack {
            RoundedRectangle(cornerRadius: Tokens.corner).fill(Tokens.sheet)
              .overlay(RoundedRectangle(cornerRadius: Tokens.corner).stroke(Tokens.rule, lineWidth: Tokens.line.rule))
            VStack(spacing: Tokens.pad) {
              Text(o.displayLabel).font(Tokens.title(22)).foregroundStyle(Tokens.ink)
              Text("\(Fmt.delta(o.totals.totalCents, o.rates.currency)), \(Fmt.daysDelta(o.daysAdded))").font(Tokens.money(34)).foregroundStyle(Tokens.ink)
                .minimumScaleFactor(0.6).lineLimit(1)
                .accessibilityLabel("\(Spoken.money(o.totals.totalCents, o.rates.currency)), \(Fmt.daysDelta(o.daysAdded))")
            }.padding(.top, Tokens.space.stampedTop).padding(.bottom, big ? Tokens.space.stampedTop : Tokens.space.stampedBottom)
            if !big { stamp(sig).offset(y: 62) }
          }
          .overlay(alignment: .bottomTrailing) {
            // The yellow copy tears off along the perforation.
            Rectangle().fill(Tokens.copy).frame(Tokens.size.copyTab)
              .rotationEffect(.degrees(torn ? 14 : 0), anchor: .topLeading)
              .offset(x: torn ? 26 : 0, y: torn ? 44 : 8)
              .opacity(torn ? 0.0 : 1)
              .accessibilityHidden(true)
          }
          .frame(height: big ? nil : Tokens.size.signedCard)
          // At the accessibility text sizes the stamp would cover the amount, so it lands under the card, straight.
          if big { stamp(sig) }
          Text(T("signed.by", ["name": sig.signerName])).font(Tokens.body.weight(.semibold)).foregroundStyle(Tokens.ink)
          Text(saveLine(o)).font(Tokens.body).foregroundStyle(Tokens.inkSoft).multilineTextAlignment(.center)
          Text(T("signed.jobNow", ["money": Fmt.money(app.jobNowCents(job), job.currency)])).font(Tokens.money(22)).foregroundStyle(Tokens.ink)
          Text(T("signed.recordCode", ["code": Fmt.recordCode(sig.recordHash)])).font(.system(.body, design: .monospaced)).foregroundStyle(Tokens.ink)
          Button { share(o) } label: { if pdfBusy { HStack { ProgressView().tint(Tokens.inkSoft); Text(T("signed.makingPdf")) } } else { Text(T("signed.share")) } }
            .buttonStyle(.paper(.primary, full: true)).disabled(pdfBusy)
          if pdfError { ErrorLine(T("signed.pdfFailed")) }
          Button(T("signed.backToJob")) { nav.cover = nil; nav.home = [.job(job.id)] }.buttonStyle(.paper(.text, full: true))
          Button(T("signed.newExtra")) { nav.cover = nil; nav.home = [.job(job.id), .ask(jobId: job.id, prefill: "")] }.buttonStyle(.paper(.text, full: true))
        }
        .padding(Tokens.edge)
      }
      .background(Tokens.paper)
      .sheet(isPresented: $sharing) { ShareSheet(items: shareURL) }
      .onAppear {
        if reduceMotion { stamped = true; torn = true } else {
          withAnimation(.spring(response: 0.45, dampingFraction: 0.55).delay(0.2)) { stamped = true }
          withAnimation(.easeIn(duration: 0.6).delay(0.9)) { torn = true }
        }
      }
    }
  }

  private func saveLine(_ o: OrderRecord) -> String {
    let state = app.journal.last { $0.target.hasSuffix(o.id) }?.state
    if state == .conflict { return T("signed.conflict") }
    if state == .synced { return T("signed.synced") }
    return app.online ? T("signed.syncing") : T("signed.offline")
  }

  private func share(_ o: OrderRecord) {
    pdfBusy = true
    pdfError = false
    if let url = app.orderPdf(o) {
      shareURL = [url]
      sharing = true
      app.log("pdf_share")
    } else { pdfError = true }
    pdfBusy = false
  }
}

/// The red ink stamp that turns onto the card with the time.
struct Stamp: View {
  var time: String
  var date: String

  var body: some View {
    VStack(spacing: Tokens.space.none) {
      Text(T("signed.stamp")).font(Tokens.font.stampWord).tracking(3)
      Text("\(time), \(date)").font(Tokens.font.stampTime)
    }
    .foregroundStyle(Tokens.stamp)
    .padding(.horizontal, Tokens.space.stampX)
    .padding(.vertical, Tokens.space.stampY)
    .overlay(RoundedRectangle(cornerRadius: Tokens.radius.stampOuter).stroke(Tokens.stamp, lineWidth: Tokens.line.stamp))
    .overlay(RoundedRectangle(cornerRadius: Tokens.radius.stampInner).stroke(Tokens.stamp, lineWidth: Tokens.line.hair).padding(Tokens.space.stampInset))
    .background(Tokens.sheet.opacity(0.5))
    .accessibilityElement(children: .ignore)
    .accessibilityLabel("\(T("signed.stamp")) \(time), \(date)")
  }
}
