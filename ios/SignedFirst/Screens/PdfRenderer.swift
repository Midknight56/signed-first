import PDFKit
import SignedLogic
import SwiftUI
import UIKit

/// Draws a `PdfModel` with `UIGraphicsPDFRenderer` (spec 6.9). Text wraps by the real font metrics at 1.25 line spacing.
/// Each row is measured before it is placed; a row that does not fit starts a new page and repeats the table header; the
/// totals, the approval sentence and the signature stay together; "Page n of N" is filled in a second pass.
enum PdfRenderer {
  static let margin: CGFloat = 48

  struct Style {
    var font: UIFont
    var color: UIColor = Tokens.ui.ink
  }

  private static func font(_ size: CGFloat, bold: Bool = false) -> UIFont {
    UIFont.systemFont(ofSize: size, weight: bold ? .bold : .regular)
  }

  private static func para(_ align: NSTextAlignment = .left) -> NSParagraphStyle {
    let p = NSMutableParagraphStyle()
    p.alignment = align
    p.lineHeightMultiple = 1.25
    p.lineBreakMode = .byWordWrapping
    return p
  }

  private static func attrs(_ f: UIFont, _ align: NSTextAlignment = .left) -> [NSAttributedString.Key: Any] {
    [.font: f, .foregroundColor: Tokens.ui.ink, .paragraphStyle: para(align)]
  }

  private static func height(_ text: String, _ f: UIFont, width: CGFloat) -> CGFloat {
    ceil((text as NSString).boundingRect(with: CGSize(width: width, height: .greatestFiniteMagnitude), options: [.usesLineFragmentOrigin, .usesFontLeading],
                                         attributes: attrs(f), context: nil).height)
  }

  static func render(_ model: PdfModel, strokes: [Stroke]) throws -> Data {
    let pages = layout(model, strokes: strokes, total: 0, draw: false)
    return layoutData(model, strokes: strokes, total: pages)
  }

  /// First pass: only counts the pages.
  @discardableResult
  private static func layout(_ model: PdfModel, strokes: [Stroke], total: Int, draw: Bool) -> Int {
    var count = 0
    _ = UIGraphicsPDFRenderer(bounds: CGRect(origin: .zero, size: CGSize(width: model.pageSize.width, height: model.pageSize.height))).pdfData { ctx in
      count = place(model, strokes: strokes, total: total, ctx: ctx)
    }
    return count
  }

  private static func layoutData(_ model: PdfModel, strokes: [Stroke], total: Int) -> Data {
    UIGraphicsPDFRenderer(bounds: CGRect(origin: .zero, size: CGSize(width: model.pageSize.width, height: model.pageSize.height)),
                          format: pdfFormat(model)).pdfData { ctx in
      _ = place(model, strokes: strokes, total: total, ctx: ctx)
    }
  }

  private static func pdfFormat(_ model: PdfModel) -> UIGraphicsPDFRendererFormat {
    let f = UIGraphicsPDFRendererFormat()
    var meta: [String: Any] = [kCGPDFContextCreator as String: "Signed First", kCGPDFContextAuthor as String: "Signed First"]
    if case .title(_, let right)? = model.blocks.first(where: { if case .title = $0 { true } else { false } }) { meta[kCGPDFContextTitle as String] = right }
    f.documentInfo = meta
    return f
  }

  /// Places every block and returns the number of pages.
  private static func place(_ model: PdfModel, strokes: [Stroke], total: Int, ctx: UIGraphicsPDFRendererContext) -> Int {
    let pw = model.pageSize.width, ph = model.pageSize.height
    let w = pw - 2 * margin
    let footerH: CGFloat = 36
    let bottom = ph - margin - footerH
    var y: CGFloat = margin
    var page = 0
    var header: [String] = []
    var footer: PdfBlock?
    for b in model.blocks { if case .footer = b { footer = b } }

    func newPage() {
      ctx.beginPage()
      page += 1
      y = margin
      drawFooter()
      if !header.isEmpty && page > 1 { drawTableHeader(header); }
    }
    func drawFooter() {
      guard case .footer(let label, let key, let code, let hash)? = footer else { return }
      let f = font(7)
      let line1 = "\(label)   \(key)   \(code)"
      (line1 as NSString).draw(in: CGRect(x: margin, y: ph - margin - 24, width: w, height: Tokens.pdf.footerLine), withAttributes: attrs(f))
      (hash as NSString).draw(in: CGRect(x: margin, y: ph - margin - 14, width: w * 0.8, height: Tokens.pdf.footerLine), withAttributes: attrs(f))
      let pageText = T("pdf.page", ["n": page, "total": total == 0 ? page : total])
      (pageText as NSString).draw(in: CGRect(x: margin, y: ph - margin - 14, width: w, height: Tokens.pdf.footerLine), withAttributes: attrs(f, .right))
    }
    func columns() -> [CGFloat] { [w * 0.52, w * 0.14, w * 0.14, w * 0.20] }
    func drawTableHeader(_ cells: [String]) {
      let cols = columns()
      var x = margin
      for (i, c) in cells.enumerated() {
        (c as NSString).draw(in: CGRect(x: x, y: y, width: cols[i], height: Tokens.pdf.tableHead), withAttributes: attrs(font(10, bold: true), i == 3 ? .right : .left))
        x += cols[i]
      }
      y += 16
      rule()
    }
    func rule() {
      let p = UIBezierPath()
      p.move(to: CGPoint(x: margin, y: y))
      p.addLine(to: CGPoint(x: margin + w, y: y))
      Tokens.ui.ink.setStroke()
      p.lineWidth = 0.6
      p.stroke()
      y += 6
    }
    func need(_ h: CGFloat) { if y + h > bottom { newPage() } }
    func text(_ t: String, _ f: UIFont, _ align: NSTextAlignment = .left, color: UIColor? = nil) {
      let h = height(t, f, width: w)
      need(h)
      var a = attrs(f, align)
      if let color { a[.foregroundColor] = color }
      (t as NSString).draw(in: CGRect(x: margin, y: y, width: w, height: h), withAttributes: a)
      y += h + 2
    }

    newPage()
    var i = 0
    let blocks = model.blocks
    while i < blocks.count {
      switch blocks[i] {
      case .banner(let t): text(t, font(16, bold: true), color: Tokens.ui.stamp); y += 4
      case .title(let l, let r):
        let rw = w * 0.4
        let lh = height(l, font(18, bold: true), width: w - rw - 8)
        need(lh)
        (l as NSString).draw(in: CGRect(x: margin, y: y, width: w - rw - 8, height: lh), withAttributes: attrs(font(18, bold: true)))
        (r as NSString).draw(in: CGRect(x: margin + w - rw, y: y, width: rw, height: lh), withAttributes: attrs(font(18, bold: true), .right))
        y += max(lh, 24)
      case .small(let t): text(t, font(10))
      case .rule: y += 2; rule()
      case .tableHeader(let cells): header = cells; need(24); drawTableHeader(cells)
      case .row(let work, let qty, let hours, let amount, let indent):
        let cols = columns()
        let f = font(10)
        let indentW: CGFloat = indent ? 14 : 0
        let wh = height(work, f, width: cols[0] - 6 - indentW)
        let h = max(wh, 14)
        need(h + 4)
        (work as NSString).draw(in: CGRect(x: margin + indentW, y: y, width: cols[0] - 6 - indentW, height: wh), withAttributes: attrs(f))
        (qty as NSString).draw(in: CGRect(x: margin + cols[0], y: y, width: cols[1] - 4, height: h), withAttributes: attrs(f))
        (hours as NSString).draw(in: CGRect(x: margin + cols[0] + cols[1], y: y, width: cols[2] - 4, height: h), withAttributes: attrs(f))
        (amount as NSString).draw(in: CGRect(x: margin + cols[0] + cols[1] + cols[2], y: y, width: cols[3], height: h), withAttributes: attrs(f, .right))
        y += h + 4
      case .total:
        // The totals stay together.
        var group: [PdfBlock] = []
        var j = i
        while j < blocks.count, case .total = blocks[j] { group.append(blocks[j]); j += 1 }
        need(CGFloat(group.count) * 18 + 8)
        y += 4
        for g in group {
          guard case .total(let label, let amount, let big) = g else { continue }
          let f = font(big ? 14 : 10, bold: big)
          (label as NSString).draw(in: CGRect(x: margin + w * 0.5, y: y, width: w * 0.28, height: Tokens.pdf.totalRow), withAttributes: attrs(f))
          (amount as NSString).draw(in: CGRect(x: margin + w * 0.78, y: y, width: w * 0.22, height: Tokens.pdf.totalRow), withAttributes: attrs(f, .right))
          y += big ? 22 : 16
        }
        i = j - 1
      case .body(let t):
        if t == SignedCore.approvalText {
          // The approval sentence, the declaration, the signature and the signer block stay together.
          var k = i
          var span: CGFloat = 0
          while k < blocks.count {
            if case .footer = blocks[k] { break }
            span += (blocks[k] == .signature) ? 90 : 22
            k += 1
          }
          need(span)
        }
        text(t, font(11))
      case .heading(let t): y += 6; text(t, font(11, bold: true))
      case .signature:
        let bw: CGFloat = 240, bh: CGFloat = 80
        need(bh + 8)
        let box = CGRect(x: margin, y: y, width: bw, height: bh)
        Tokens.ui.ink.setStroke()
        let outline = UIBezierPath(rect: box)
        outline.lineWidth = 0.6
        outline.stroke()
        for s in strokes {
          let path = UIBezierPath()
          path.lineWidth = bw * 0.004
          path.lineCapStyle = .round
          path.lineJoinStyle = .round
          for k in stride(from: 0, to: s.p.count - 2, by: 3) {
            let pt = CGPoint(x: box.minX + CGFloat(s.p[k]) / 1000 * bw, y: box.minY + CGFloat(s.p[k + 1]) / 1000 * bh)
            if k == 0 { path.move(to: pt) } else { path.addLine(to: pt) }
          }
          path.stroke()
        }
        y += bh + 8
      case .footer: break
      }
      i += 1
    }
    return page
  }
}

/// The ledger PDF: the job header, one row for each order, the signed totals and the job summary (spec 6.9).
enum LedgerPdf {
  @MainActor
  static func model(_ app: AppModel, _ job: JobRecord) -> PdfModel {
    let c = job.currency
    var b: [PdfBlock] = [.title(left: app.business?.businessName ?? "", right: job.name)]
    if let client = job.clientName, !client.isEmpty { b.append(.small(client)) }
    b.append(.rule)
    b.append(.tableHeader(["Change order", "Status", "Days", "Amount"]))
    for o in app.orders(of: job).sorted(by: { $0.number < $1.number }) {
      b.append(.row(work: o.displayLabel, qty: app.statusWords(o), hours: Fmt.daysPhrase(o.daysAdded), amount: Fmt.delta(o.totals.totalCents, c), indent: false))
    }
    let r = app.rollup(for: job)
    b.append(.total(label: T("job.signedExtras"), amount: Fmt.delta(r.signedTotalCents, c), big: true))
    b.append(.body("Days added: \(r.signedDays)"))
    if let s = job.summary { b.append(.heading(T("job.jobSummary"))); b.append(.body(s.text)) }
    b.append(.footer(label: job.name, key: job.jobKey, code: "", hash: ""))
    return PdfModel(pageSize: PdfModel.letter(c) ? (612, 792) : (595, 842), blocks: b)
  }
}

struct ShareSheet: UIViewControllerRepresentable {
  var items: [Any]
  func makeUIViewController(context: Context) -> UIActivityViewController { UIActivityViewController(activityItems: items, applicationActivities: nil) }
  func updateUIViewController(_ vc: UIActivityViewController, context: Context) {}
}
