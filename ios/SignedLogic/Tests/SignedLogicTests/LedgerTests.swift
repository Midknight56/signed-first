import Foundation
import Testing
@testable import SignedLogic

/// The ledger export (spec 6.9) against `shared/fixtures/ledger.cases.json`: web's exact CSV bytes and PDF text. Android
/// ExportTest reads the same cases.
struct LedgerTests {
  nonisolated(unsafe) static let cases = rows("ledger.cases.json", "cases")

  static func orders(_ c: Row) -> [ExportOrder] {
    let job = c["job"] as! Row
    return (c["orders"] as! [Row]).map { o in
      let sig = o["signature"] as? Row
      return ExportOrder(number: o["number"] as! Int, displayLabel: o["displayLabel"] as! String, orderKey: o["orderKey"] as! String,
                         status: o["status"] as! String, currency: Currency(rawValue: (o["rates"] as! Row)["currency"] as? String ?? job["currency"] as! String)!,
                         askedOn: o["askedOn"] as! String, signedAt: sig?["signedAtDevice"] as? String ?? "",
                         work: (o["lines"] as! [Row]).map { $0["work"] as! String }.joined(separator: "; "),
                         totals: decode(o["totals"]!), days: o["daysAdded"] as! Int,
                         recordCode: (sig?["recordHash"] as? String).map(Fmt.recordCode) ?? "")
    }
  }

  static func pdf(_ c: Row) -> [PdfBlock] {
    let job = c["job"] as! Row
    return LedgerPdf.blocks(businessName: c["businessName"] as! String, jobName: job["name"] as! String,
                            clientName: job["clientName"] as? String, currency: Currency(rawValue: job["currency"] as! String)!,
                            contractCents: job["contractCents"] as? Int, summary: (job["summary"] as? Row)?["text"] as? String,
                            orders: orders(c))
  }

  @Test(arguments: cases.indices) func theCsvIsWebsBytes(_ i: Int) {
    let c = Self.cases[i]
    #expect(LedgerCsv.build(Self.orders(c)) == c["expectedCsv"] as! String, "\(c["name"]!)")
  }

  @Test(arguments: cases.indices) func thePdfIsWebsText(_ i: Int) {
    let c = Self.cases[i]
    #expect(PdfModel(pageSize: (612, 792), blocks: Self.pdf(c)).texts == c["expectedPdfText"] as! [String], "\(c["name"]!)")
  }
}
