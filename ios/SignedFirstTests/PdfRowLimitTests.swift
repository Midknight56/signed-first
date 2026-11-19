import Foundation
import SignedLogic
import Testing
import UIKit
@testable import Signed_First

/// SF-IOS-GAPS I18, V55 (spec Pages, line 2427; Android PdfRowLimitTest, web pdf-row-limit.test.ts): no app splits an
/// item taller than a page, because the text limits make one impossible. The tallest possible item of each kind, at the
/// schema limits (work 120, material name 80, note 400, signer name 80, business name 80, site address 120), in the
/// widest letter, measured with the renderer's own heights and Barlow, is shorter than one page body on Letter and A4.
@MainActor
struct PdfRowLimitTests {
  /// `LIMIT_SCALE` raises every limit (the red check: 20 makes the note taller than a page).
  let scale = Int(ProcessInfo.processInfo.environment["LIMIT_SCALE"] ?? "1") ?? 1

  /// n characters of the widest letter with a space after each, so wrapping makes the most lines.
  func widest(_ n: Int) -> String { String("W ".repeated(n * scale).prefix(n * scale)) }

  @Test func theTallestRowNoteAndSignerBlockEachFitOnOnePage() throws {
    let regular = try #require(Glyphs.barlow(10))
    let w10 = ("WWWWWWWWWW" as NSString).size(withAttributes: [.font: regular]).width
    #expect(w10 > 60, "Barlow W at 10 points measures \(w10 / 10) each")

    for (pw, ph) in [(612.0, 792.0), (595.0, 842.0)] {
      let w = CGFloat(pw) - 2 * PdfRenderer.margin
      let body = PdfRenderer.bodyHeight(pageHeight: CGFloat(ph))
      let f11 = PdfRenderer.font(11)
      let cases: [(String, CGFloat)] = [
        ("work row", PdfRenderer.rowHeight("- " + widest(120), indent: false, width: w)),
        ("material row", PdfRenderer.rowHeight("\(widest(80)) x 1,000.000 each, client supplies", indent: true, width: w)),
        ("note", PdfRenderer.textHeight(widest(400), f11, width: w)),
        ("business name", max(PdfRenderer.textHeight(widest(80), PdfRenderer.font(18, bold: true), width: w * 0.6 - 8), 24)),
        ("site address", PdfRenderer.textHeight(widest(120), PdfRenderer.font(10), width: w)),
        ("signer block", PdfRenderer.textHeight(SignedCore.approvalText, f11, width: w)
          + PdfRenderer.textHeight("Declared: the work has not started.", f11, width: w) + PdfRenderer.signatureHeight
          + PdfRenderer.textHeight("Signed by \(widest(80))", f11, width: w)
          + PdfRenderer.textHeight("Signed 12:59 PM, 30 Sep 2026 (UTC -12:00)", f11, width: w)),
      ]
      for (name, height) in cases {
        #expect(height < body, "\(pw) x \(ph) \(name): \(height) points, one page body is \(body)")
      }
    }
  }
}

private extension String {
  func repeated(_ n: Int) -> String { String(repeating: self, count: n) }
}
