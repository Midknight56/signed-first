import HybridKit
import Testing
@testable import Signed_First

/// WCAG 1.4.3 on every text and fill pair the screens draw (kit `Contrast`, as web and Android): body text needs 4.5
/// to 1, large text 3 to 1. The values match web and Android: a pressed red button is solid red with white words, the
/// field hint is 5C7084, the green chip text is 2A7454.
@MainActor
struct ContrastTests {
  typealias H = Tokens.Hex

  var pairs: [Contrast.Pair] {
    var all: [Contrast.Pair] = []
    for (name, text) in [("ink", H.ink), ("inkSoft", H.inkSoft)] {
      for (place, fill) in [("paper", H.paper), ("sheet", H.sheet), ("ruleWash", H.ruleWash), ("copyWash", H.copyWash)] {
        all.append(.init("\(name) on \(place)", text: text, background: fill))
      }
    }
    // Red words (the error line, the danger button) sit on paper or a white card, never on a wash (4.39 to 1).
    all.append(.init("stamp on paper", text: H.stamp, background: H.paper))
    all.append(.init("stamp on sheet", text: H.stamp, background: H.sheet))
    all.append(.init("ink on refused", text: H.ink, background: H.refused))
    for kind in [PaperButtonStyle.Kind.primary, .secondary, .text, .danger] {
      for pressed in [false, true] {
        let c = PaperButtonStyle.colors(kind, enabled: true, pressed: pressed)
        all.append(.init("button \(kind)\(pressed ? " pressed" : "")", text: c.text, background: c.fill ?? H.paper))
      }
    }
    let off = PaperButtonStyle.colors(.primary, enabled: false, pressed: false)
    all.append(.init("button primary off", text: off.text, background: off.fill ?? H.paper))
    for style in [Chip.Style.solid, .outline, .copy, .pencil, .stamp, .wash] {
      let c = Chip.colors(style)
      all.append(.init("chip \(style)", text: c.text, background: c.fill))
    }
    all.append(.init("field hint", text: Field.hint, background: H.sheet))
    all.append(.init("sign here", text: SignaturePad.hereColor, background: H.sheet, large: true))
    return all
  }

  @Test func everyPairPasses() {
    let faults = Contrast.faults(pairs)
    #expect(faults == [], "\(faults)")
  }

  @Test func theValuesMatchWebAndAndroid() {
    let pressed = PaperButtonStyle.colors(.danger, enabled: true, pressed: true)
    #expect(pressed.text == H.sheet && pressed.fill == H.stamp)
    #expect(String(format: "%.2f", Contrast.ratio(pressed.text, pressed.fill!)) == "5.20")
    #expect(Field.hint == 0x5C7084 && String(format: "%.2f", Contrast.ratio(Field.hint, H.sheet)) == "5.11")
    #expect(Chip.colors(.pencil).text == 0x2A7454 && String(format: "%.2f", Contrast.ratio(0x2A7454, H.pencilWash)) == "4.75")
  }
}
