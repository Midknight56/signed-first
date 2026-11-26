import Foundation

/// One order as the ledger files and the PDF read it.
public struct ExportOrder: Sendable {
  public var number: Int
  public var displayLabel: String
  public var orderKey: String
  public var status: String
  public var currency: Currency
  public var askedOn: String
  /// The full signedAtDevice of any order with a signature, void too; empty with none.
  public var signedAt: String
  public var work: String
  public var totals: Totals
  public var days: Int
  public var recordCode: String
  public var materialDetails: [String]
  public var hasBlankQuantity: Bool

  public init(number: Int, displayLabel: String, orderKey: String, status: String, currency: Currency, askedOn: String,
              signedAt: String, work: String, totals: Totals, days: Int, recordCode: String, materialDetails: [String] = [],
              hasBlankQuantity: Bool = false) {
    self.number = number
    self.displayLabel = displayLabel
    self.orderKey = orderKey
    self.status = status
    self.currency = currency
    self.askedOn = askedOn
    self.signedAt = signedAt
    self.work = work
    self.totals = totals
    self.days = days
    self.recordCode = recordCode
    self.materialDetails = materialDetails
    self.hasBlankQuantity = hasBlankQuantity
  }
}

public enum LedgerCsv {
  public static let header = ["number", "display_label", "order_key", "status", "currency", "asked_on", "signed_at", "work",
                              "labour", "materials", "markup", "subtotal", "tax", "total", "days", "record_code"]

  /// A plain decimal such as "372.60", made only from whole cents.
  public static func decimal(_ cents: Int) -> String {
    let a = abs(cents)
    return "\(cents < 0 ? "-" : "")\(a / 100).\(a % 100 < 10 ? "0" : "")\(a % 100)"
  }

  /// UTF-8 text with a header row, one row per order, and a last row of signed totals. Void and refused rows are
  /// kept but left out of the signed total (spec 6.9).
  public static func build(_ orders: [ExportOrder]) -> String {
    func row(_ cells: [String]) -> String { cells.map(Signing.csvCell).joined(separator: ",") }
    var out = [row(header)]
    var total = 0
    var days = 0
    for o in orders.sorted(by: { $0.number < $1.number }) {
      let t = o.totals
      let amounts = [t.labourCents, t.materialsCents, t.markupCents, t.subtotalCents, t.taxCents, t.totalCents]
      let details = [String(o.number), o.displayLabel, o.orderKey, o.status, o.currency.rawValue, o.askedOn, o.signedAt, o.work]
      let priceCells = o.hasBlankQuantity ? ["", "", "", "", "", Signing.notReadySentence] : amounts.map(decimal)
      out.append(row(details + priceCells + [String(o.days), o.recordCode]))
      if o.status == "signed" {
        total += t.totalCents
        days += o.days
      }
    }
    // The signed total row fills only the total and the days, as web ledgerCsvOf.
    let currency = orders.min { $0.number < $1.number }?.currency.rawValue ?? ""
    out.append(row(["", "Signed total", "", "signed", currency, "", "", "", "", "", "", "", "", decimal(total), String(days), ""]))
    return out.joined(separator: "\r\n") + "\r\n"
  }
}

/// What the PDF prints. A signed or void order reads only its signed core, so renaming anything later leaves old
/// PDFs unchanged. A draft reads the draft; a refused order has no signature block (spec 6.9).
public struct PdfSource: Sendable {
  public enum Kind: Sendable { case signed, void(reason: String), draft, refused(at: String) }

  public var kind: Kind
  public var core: SignedCoreLike
  public var strokes: [Stroke]
  public var signedAtText: String
  public var recordHash: String

  public init(kind: Kind, core: SignedCoreLike, strokes: [Stroke], signedAtText: String, recordHash: String) {
    self.kind = kind
    self.core = core
    self.strokes = strokes
    self.signedAtText = signedAtText
    self.recordHash = recordHash
  }
}

/// The fields of a core that a PDF needs; a draft fills them from the order, a signed order from its core.
public struct SignedCoreLike: Sendable {
  public var displayLabel: String
  public var orderKey: String
  public var businessName: String
  public var jobName: String
  public var clientName: String
  public var siteAddress: String
  public var currency: Currency
  public var askedOn: String
  public var lines: [Line]
  public var rates: Rates
  public var totals: Totals
  public var daysAdded: Int
  public var noteText: String
  public var signerName: String

  public init(_ c: SignedCore) {
    displayLabel = c.displayLabel
    orderKey = c.orderKey
    businessName = c.businessName
    jobName = c.jobName
    clientName = c.clientName
    siteAddress = c.siteAddress
    currency = c.currency
    askedOn = c.askedOn
    lines = c.lines
    rates = c.rates
    totals = c.totals
    daysAdded = c.daysAdded
    noteText = c.noteText
    signerName = c.signerName
  }

  public init(displayLabel: String, orderKey: String, businessName: String, jobName: String, clientName: String, siteAddress: String,
              currency: Currency, askedOn: String, lines: [Line], rates: Rates, totals: Totals, daysAdded: Int, noteText: String,
              signerName: String = "") {
    self.displayLabel = displayLabel
    self.orderKey = orderKey
    self.businessName = businessName
    self.jobName = jobName
    self.clientName = clientName
    self.siteAddress = siteAddress
    self.currency = currency
    self.askedOn = askedOn
    self.lines = lines
    self.rates = rates
    self.totals = totals
    self.daysAdded = daysAdded
    self.noteText = noteText
    self.signerName = signerName
  }
}

public enum PdfBlock: Equatable, Sendable {
  case banner(String)
  /// The business name at the left and the label at the right, both large.
  case title(left: String, right: String)
  case small(String)
  case rule
  case tableHeader([String])
  /// A table row: work, how many, hours, amount. `indent` rows are materials.
  case row(work: String, qty: String, hours: String, amount: String, indent: Bool)
  case total(label: String, amount: String, big: Bool)
  case body(String)
  case heading(String)
  case signature
  case footer(label: String, key: String, code: String, hash: String)
  /// One line of text in its own size, bold or not, at the left or the right.
  case text(String, size: Double, bold: Bool, right: Bool)
  case gap(Double)
}

public struct PdfModel: Equatable, Sendable {
  public var pageSize: (width: Double, height: Double)
  public var blocks: [PdfBlock]

  public init(pageSize: (width: Double, height: Double), blocks: [PdfBlock]) {
    self.pageSize = pageSize
    self.blocks = blocks
  }

  public static func == (a: PdfModel, b: PdfModel) -> Bool { a.blocks == b.blocks && a.pageSize == b.pageSize }

  /// Every text the page prints, top to bottom, for the parity test across platforms.
  public var texts: [String] {
    blocks.flatMap { b -> [String] in
      switch b {
      case .banner(let t), .small(let t), .body(let t), .heading(let t): [t]
      case .title(let l, let r): [l, r]
      case .tableHeader(let c): c
      case .row(let w, let q, let h, let a, _): [w, q, h, a]
      case .total(let l, let a, _): [l, a]
      case .footer(let l, let k, let c, let h): [l, k, c, h]
      case .text(let t, _, _, _): [t]
      case .rule, .signature, .gap: []
      }
    }
  }

  public static func letter(_ c: Currency) -> Bool { c == .CAD || c == .USD }

  public static func build(_ s: PdfSource) -> PdfModel {
    let c = s.core
    let money = { (n: Int) in Fmt.money(n, c.currency) }
    let hasBlankQuantity = c.lines.contains(where: \.hasBlankQuantity)
    var b: [PdfBlock] = []
    switch s.kind {
    case .void(let reason): b.append(.banner("VOID: \(reason)"))
    case .draft: b.append(.banner("DRAFT, not signed"))
    default: break
    }
    b.append(.title(left: c.businessName, right: c.displayLabel))
    var head = [c.jobName]
    if !c.clientName.isEmpty { head.append(c.clientName) }
    if !c.siteAddress.isEmpty { head.append(c.siteAddress) }
    head.forEach { b.append(.small($0)) }
    b.append(.small("Asked \(Fmt.date(c.askedOn))"))
    b.append(.rule)
    b.append(.tableHeader(["Work", "How many", "Hours", "Amount"]))
    for l in c.lines {
      let calc = l.calc
      let amount = l.hasBlankQuantity ? "" : (calc.map { money($0.lineCents) } ?? "")
      let sign = l.credit ? "Take off: " : ""
      b.append(.row(work: sign + l.work, qty: l.hasBlankQuantity ? "" : Fmt.qty(l.qtyMilli, l.unit), hours: l.minutes.map(Fmt.hours) ?? "", amount: amount, indent: false))
      for m in l.materials {
        let tail = m.clientSupplies ? "client supplies" : ((l.hasBlankQuantity ? nil : m.unitPriceCents).map { "\(Fmt.money($0, c.currency)) each" } ?? "")
        b.append(.row(work: Fmt.materialName(m) + (tail.isEmpty ? "" : ", \(tail)"), qty: "", hours: "", amount: "", indent: true))
      }
      if l.bundledUnitCents > 0 { b.append(.row(work: "Other materials supplied by contractor", qty: "", hours: "", amount: "", indent: true)) }
    }
    let t = c.totals
    if hasBlankQuantity {
      b.append(.text(Signing.notReadySentence, size: 14, bold: true, right: true))
    } else {
      b.append(.total(label: "Labour", amount: money(t.labourCents), big: false))
      b.append(.total(label: "Materials", amount: money(t.materialsCents), big: false))
      b.append(.total(label: "Markup \(Fmt.percent(c.rates.markupBp))", amount: money(t.markupCents), big: false))
      b.append(.total(label: "Subtotal", amount: money(t.subtotalCents), big: false))
      b.append(.total(label: "\(c.rates.taxLabel) \(Fmt.percent(c.rates.taxBp))", amount: money(t.taxCents), big: false))
      b.append(.total(label: "Total", amount: Fmt.delta(t.totalCents, c.currency), big: true))
    }
    b.append(.body("Days added: \(c.daysAdded)"))
    b.append(.heading("For the client"))
    b.append(.body(c.noteText))
    switch s.kind {
    case .refused(let at):
      b.append(.body("Refused by the client, \(at)"))
    case .draft:
      break
    default:
      b.append(.body(SignedCore.approvalText))
      b.append(.body("Declared: the work has not started."))
      b.append(.signature)
      b.append(.body("Signed by \(c.signerName)"))
      b.append(.body(s.signedAtText))
    }
    b.append(.footer(label: c.displayLabel, key: c.orderKey, code: "Record code \(Fmt.recordCode(s.recordHash))", hash: s.recordHash))
    let size = letter(c.currency) ? (612.0, 792.0) : (595.0, 842.0)
    return PdfModel(pageSize: size, blocks: b)
  }

  /// `change-order-{number}-{orderKey}.pdf`. The job name is not used in the path.
  public static func fileName(number: Int, orderKey: String) -> String { "change-order-\(number)-\(orderKey).pdf" }
}

/// The ledger PDF (spec 6.9), the same text as web ledgerPdfModel and Android Ledger.kt.
public enum LedgerPdf {
  public static func blocks(businessName: String, jobName: String, clientName: String?, currency c: Currency, contractCents: Int?,
                            summary: String?, orders: [ExportOrder]) -> [PdfBlock] {
    let sorted = orders.sorted { $0.number < $1.number }
    let signed = sorted.filter { $0.status == "signed" }
    let cents = signed.reduce(0) { $0 + $1.totals.totalCents }
    let days = signed.reduce(0) { $0 + $1.days }
    var b: [PdfBlock] = [.text(businessName, size: 18, bold: true, right: false), .text(jobName, size: 14, bold: true, right: false)]
    if let clientName, !clientName.isEmpty { b.append(.text(clientName, size: 10, bold: false, right: false)) }
    b.append(.rule)
    b.append(.tableHeader(["Change order", "Status", "Days", "Total"]))
    for o in sorted {
      let status = o.status == "declined" ? "Client said no" : o.status.prefix(1).uppercased() + o.status.dropFirst()
      let amount = o.hasBlankQuantity ? Signing.notReadySentence : o.totals.complete ? Fmt.delta(o.totals.totalCents, c) : ""
      b.append(.row(work: o.displayLabel, qty: status, hours: String(o.days), amount: amount, indent: false))
      for detail in o.materialDetails {
        b.append(.text(detail, size: 10, bold: false, right: false))
      }
    }
    b.append(.gap(8))
    b.append(.text("Signed extras \(Fmt.delta(cents, c)), +\(Fmt.daysPhrase(days))", size: 12, bold: true, right: true))
    if let contractCents { b.append(.text("Now \(Fmt.money(contractCents + cents, c))", size: 12, bold: true, right: true)) }
    if let summary {
      b.append(.gap(8))
      b.append(.text(summary, size: 11, bold: false, right: false))
    }
    return b
  }
}
