import Foundation
import HybridKit
import SignedLogic
import Testing
import UIKit
@testable import Signed_First

/// SF-IOS-GAPS I17 (9.8 V57, spec Fonts line 2432; web glyphs.test.ts, Android GlyphsTest, GlyphSignTest,
/// GlyphScreenTest): the paper draws with the embedded Barlow, and a character Barlow lacks or a control character is
/// named when signing starts and refused by sign.
@MainActor
struct GlyphTests {
  let strokes = [Stroke(p: [100, 500, 0, 150, 420, 30, 210, 560, 60, 260, 440, 90, 300, 520, 120, 360, 470, 150, 420, 530, 180, 480, 480, 210])]

  @Test func accentsAndMoneySignsPrint() {
    #expect(Glyphs.cantPrint(["Renée Côté", "12 m²", "£40", "€35"]) == [])
  }

  @Test func controlCharactersAndCharactersBarlowLacksAreNamedOnce() {
    #expect(Glyphs.cantPrint(["Dana\u{07} Whitfield"]) == ["\u{07}"])
    #expect(Glyphs.cantPrint(["a\u{0}b"]) == ["\u{0}"])
    #expect(Glyphs.cantPrint(["Snow ☃ guard", "more ☃"]) == ["☃"])
    #expect(Glyphs.cantPrint(["🔧 fix the tap"]) == ["🔧"])
  }

  @Test func thePaperDrawsWithBarlow() {
    #expect(PdfRenderer.font(10).fontName == "Barlow-Regular")
    #expect(PdfRenderer.font(10, bold: true).fontName == "Barlow-SemiBold")
    // The signed paper itself names Barlow as its font, and no system font.
    let app = readyModel()
    let signed = app.orders(of: app.jobs[0]).first { $0.status == .signed }!
    let src = app.pdfSource(signed)!
    let pdf = String(decoding: try! PdfRenderer.render(PdfModel.build(src), strokes: src.strokes), as: Unicode.ASCII.self)
    #expect(pdf.contains("Barlow-Regular") && pdf.contains("Barlow-SemiBold"))
    #expect(!pdf.contains("SFPro") && !pdf.contains("SFUI"))
  }

  @Test func theSignLineNamesEachCharacter() {
    #expect(SignScreen.cantPrintWords(["☃", "\u{07}"]) == "This character cannot be printed: ☃ U+0007")
  }

  func session(_ app: AppModel, work: String) -> SigningSession? {
    var d = app.makeDraft(job: app.jobs[0], ask: "add closet shelf")!
    d.lines = [Line(id: "l1", work: work, source: "", trade: .carpentry, qtyMilli: 1000, unit: .each, credit: false, minutes: 40, minutesFrom: .typed)]
    #expect(app.saveOrder(d))
    app.approveDetails(app.order(d.id)!)
    return app.beginSigning(app.order(d.id)!)
  }

  @Test func aWorkWithACharacterBarlowLacksIsNamedAndSignRefusesIt() throws {
    let app = readyModel()
    let s = try #require(session(app, work: "Snow ☃ guard, 2 m²"))
    #expect(s.cantPrint == ["☃"])
    #expect(throws: SigningError.cantPrint) { try app.sign(s, name: "Dana Whitfield", strokes: strokes) }
    #expect(app.order(s.orderId)?.status == .draft)
  }

  @Test func aSignerNameWithAControlCharacterIsRefused() throws {
    let app = readyModel()
    let s = try #require(session(app, work: "Patch 12 m² for Renée, £40"))
    #expect(s.cantPrint == [])
    #expect(throws: SigningError.cantPrint) { try app.sign(s, name: "Dana\u{07} Whitfield", strokes: strokes) }
    #expect(try app.sign(s, name: "Renée Côté", strokes: strokes).status == .signed)
  }
}
