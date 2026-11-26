import HybridKit
import SignedLogic
import SwiftUI

// 3.12 Signed extra (read only; also refused and void)

struct SignedExtraScreen: View {
  @Environment(AppModel.self) private var app
  @Environment(Navigator.self) private var nav
  var orderId: String
  @State private var verified: Bool?
  @State private var voiding = false
  @State private var pdfBusy = Launch.pdfHeld
  @State private var pdfError = false
  @State private var shareURL: [URL] = []
  @State private var sharing = false
  @State private var contract = false
  @Environment(\.dynamicTypeSize) private var textSize

  var body: some View {
    if let o = app.order(orderId), let job = app.job(o.jobId) {
      Screen {
        // At accessibility sizes the status goes under the title, so its words stay whole.
        if textSize.isAccessibilitySize {
          VStack(alignment: .leading, spacing: Tokens.pad) {
            Text(app.title(o)).font(Tokens.title(28)).foregroundStyle(Tokens.ink)
            StatusChip(order: o)
          }
        } else {
          HStack(alignment: .center) {
            Text(app.title(o)).font(Tokens.title(28)).foregroundStyle(Tokens.ink)
            Spacer()
            StatusChip(order: o)
          }
        }
        Perforation()
        switch o.status {
        case .signed: signedBlock(o)
        case .declined:
          if let at = o.declinedAtDevice {
            let zone = TimeZone.current.secondsFromGMT() / 60
            PaperCard {
              Text(T("extra.refusedAt", ["time": Fmt.time(at, offsetMinutes: zone), "date": Fmt.date(at)])).font(Tokens.body.weight(.semibold)).foregroundStyle(Tokens.stamp)
            }.background(Tokens.refused.opacity(0.5))
          }
        case .void:
          PaperCard {
            Text(T("extra.voidReason", ["reason": o.voidReason ?? ""])).font(Tokens.body.weight(.semibold)).foregroundStyle(Tokens.stamp)
            if let by = o.replacedBy { Text(T("extra.replacedBy", ["label": by])).font(Tokens.body).foregroundStyle(Tokens.ink) }
          }
        case .draft: EmptyView()
        }
        linesAndTotals(o)
        if let note = app.withDraftNote(o).note { PaperCard { Text(note.text).font(Tokens.body).foregroundStyle(Tokens.ink).fixedSize(horizontal: false, vertical: true) } }
        if o.status == .signed || o.status == .void, let sig = o.signature {
          PaperCard { SignaturePad(model: PadModel(), live: false, strokes: sig.strokes) }
        }
        checks(o)
        Button { share(o) } label: { if pdfBusy { HStack { ProgressView().tint(Tokens.inkSoft); Text(T("signed.makingPdf")) } } else { Text(T("signed.share")) } }
          .buttonStyle(.paper(.primary, full: true)).disabled(pdfBusy)
        if pdfError { ErrorLine(T("signed.pdfFailed")) }
        if o.status == .declined {
          Button(T("extra.newDraft")) { if let d = app.startReplace(o) { nav.home.removeLast(); nav.home.append(.card(d.id)) } }.buttonStyle(.paper(.secondary, full: true))
        }
        if let r = o.secondReader, r.status == .missed, let m = r.missed?.first, o.status == .signed {
          PaperCard(wash: true) {
            Chip(text: T("reader.missed", ["item": plainAnswer(m.item).lowercasedFirst]), style: .copy)
            Button(T("reader.startNew")) { nav.home.append(.ask(jobId: job.id, prefill: m.quote)) }.buttonStyle(.paper(.secondary))
            Button(T("reader.notNeeded")) { var n = o; n.secondReader?.status = .seen; app.saveOrderRaw(n) }.buttonStyle(.paper(.text))
          }
        }
      }
      .navigationTitle(app.title(o))
      .navigationBarTitleDisplayMode(.inline)
      .toolbar {
        SyncChipItem()
        if o.status == .signed {
          ToolbarItem(placement: .topBarTrailing) {
            Menu {
              Button(T("extra.replace")) { if let d = app.startReplace(o) { nav.home.append(.card(d.id)) } }
              Button(T("extra.void"), role: .destructive) { voiding = true }
            } label: {
              // Words and an image, as the bar's Back arrow is: on iOS 26.5 the bar names the menu's inner button from
              // the label's words, and shows only the image.
              Label { Text("More") } icon: { Image(uiImage: Sym.image(Tokens.icon.more, size: 22)) }
                .frame(minWidth: Tokens.touch, minHeight: Tokens.touch)
            }
              .accessibilityLabel("More")
          }
        }
      }
      .sheet(isPresented: $voiding) { VoidSheet(order: o, voiding: $voiding) }
      .sheet(isPresented: $sharing) { ShareSheet(items: shareURL) }
      .sheet(isPresented: $contract) { ContractSheet(order: o) }
    } else {
      Screen { ErrorLine(T("extra.error")) }
    }
  }

  @ViewBuilder private func signedBlock(_ o: OrderRecord) -> some View {
    if let sig = o.signature {
      PaperCard {
        Stamp(time: Fmt.time(sig.signedAtDevice, offsetMinutes: sig.signedZoneOffsetMinutes), date: Fmt.date(sig.signedAtDevice)).rotationEffect(.degrees(-4))
        Text(T("signed.by", ["name": sig.signerName])).font(Tokens.body.weight(.semibold)).foregroundStyle(Tokens.ink)
        HStack {
          Text(T("signed.recordCode", ["code": Fmt.recordCode(sig.recordHash)])).font(.system(.body, design: .monospaced)).foregroundStyle(Tokens.ink)
          Spacer()
          Button(T("extra.verify")) { verified = app.verify(o) }.buttonStyle(.paper(.secondary))
        }
        if let verified {
          IconLabel(verified ? T("extra.matches") : T("extra.noMatch"), icon: verified ? Tokens.icon.matches : Tokens.icon.noMatch)
            .font(Tokens.body.weight(.semibold)).foregroundStyle(verified ? Tokens.pencil : Tokens.stamp)
          Hint(T("extra.verifyNote"))
        }
      }
    }
  }

  private func linesAndTotals(_ o: OrderRecord) -> some View {
    let c = o.rates.currency
    return PaperCard {
      ForEach(Array(o.lines.enumerated()), id: \.element.id) { _, l in
        HStack(alignment: .top) {
          VStack(alignment: .leading, spacing: Tokens.space.hair) {
            Text("\(l.credit ? "\(T("line.take")): " : "")\(l.work)").font(Tokens.body.weight(.semibold)).foregroundStyle(Tokens.ink)
            if l.hasBlankQuantity { Text(T("line.qty")).font(Tokens.small).foregroundStyle(Tokens.inkSoft) }
            ForEach(Array(l.materials.enumerated()), id: \.offset) { _, m in
              Text(LineCard.materialText(m, c, unknownPrice: ""))
                .font(Tokens.small).foregroundStyle(Tokens.inkSoft)
            }
          }
          Spacer(minLength: Tokens.pad)
          if !l.hasBlankQuantity, let calc = l.calc { Text(Fmt.money(calc.lineCents, c)).font(Tokens.money(17)).foregroundStyle(Tokens.ink) }
        }
      }
      Rectangle().fill(Tokens.rule).frame(height: Tokens.line.rule)
      HStack {
        Text(T("card.total")).font(Tokens.title(20)).foregroundStyle(Tokens.ink)
        Spacer()
        Text(o.hasBlankQuantity ? T("card.totalNotReady") : Fmt.delta(o.totals.totalCents, c))
          .font(Tokens.money(26)).foregroundStyle(Tokens.ink)
          .accessibilityLabel(o.hasBlankQuantity ? T("card.totalNotReady") : Spoken.money(o.totals.totalCents, c))
      }
      Text("\(T("card.days")): \(Fmt.daysPhrase(o.daysAdded))").font(Tokens.body).foregroundStyle(Tokens.inkSoft)
    }
  }

  @ViewBuilder private func checks(_ o: OrderRecord) -> some View {
    VStack(alignment: .leading, spacing: Tokens.pad) {
      if let r = o.secondReader {
        let words: String = r.status == .missed
          ? r.missed?.first.map { T("reader.missed", ["item": $0.item.lowercasedFirst]) } ?? T("reader.failed")
          : T(app.readerKey(r))
        Chip(text: words, style: r.status == .agrees ? .pencil : .outline)
      }
      let n = ContractSheet.count(o, clause: app.clause)
      if n > 0 {
        Button { contract = true } label: { Chip(text: T("clauseChip", ["n": n]), style: .outline) }
          .buttonStyle(.plain).accessibilityIdentifier("signed.contract")
      }
    }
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

/// Void this extra: a reason is required. A greyed Void it says so, and a tap on it opens the Why field.
struct VoidSheet: View {
  @Environment(AppModel.self) private var app
  var order: OrderRecord
  @Binding var voiding: Bool
  @State private var reason = ""
  @State private var pointed = false
  @State private var span: Span?
  @FocusState private var focused: Bool

  private let whyFirst = "Say why first." // words-ok: no key

  var body: some View {
    let missing = clean(reason).isEmpty
    let point = { pointed = true; focused = true }
    VStack(alignment: .leading, spacing: Tokens.gap) {
      Text(T("extra.void")).font(Tokens.title(22))
      Field(label: T("extra.why"), text: $reason, limit: 120,
            need: pointed && missing ? NeedMark(id: "void-why-needed", words: whyFirst) : nil, focus: $focused)
      Button(T("extra.voidIt")) { if app.voidOrder(order, reason: reason) { span?.end("success"); voiding = false } }
        .buttonStyle(.paper(.danger, full: true)).disabled(missing)
        .accessibilityIdentifier("void-it")
        .greyTap(missing ? point : nil)
      if missing { GreyReason(words: whyFirst, id: "void-fix", onTap: point) }
      Button(T("extra.keepIt")) { voiding = false }.buttonStyle(.paper(.secondary, full: true))
    }
    .padding(Tokens.edge).frame(maxWidth: .infinity, alignment: .leading).background(Tokens.paper).presentationDetents([.medium])
    .trackSpan("void", $span)
  }
}
