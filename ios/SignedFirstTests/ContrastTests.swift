import HybridKit
import SwiftUI
import UIKit
import Testing
@testable import Signed_First

/// WCAG 1.4.3 on every text and fill pair the screens draw (kit `Contrast`, as web and Android): body text needs 4.5
/// to 1, large text 3 to 1, in light and in dark mode. A pressed red button is solid red with sheet words, and the
/// field hint is 5C7084 in light mode.
@MainActor
struct ContrastTests {
  /// Every pair in one mode, named with the mode.
  func pairs(_ H: Tokens.Palette, _ mode: String) -> [Contrast.Pair] {
    var all: [Contrast.Pair] = []
    for (name, text) in [("ink", H.ink), ("inkSoft", H.inkSoft)] {
      for (place, fill) in [("paper", H.paper), ("sheet", H.sheet), ("ruleWash", H.ruleWash), ("copyWash", H.copyWash),
                            ("field", H.field)] {
        all.append(.init("\(mode): \(name) on \(place)", text: text, background: fill))
      }
    }
    // Red words (the error line, the danger button) sit on paper or a card, never on a wash (4.39 to 1).
    all.append(.init("\(mode): stamp on paper", text: H.stamp, background: H.paper))
    all.append(.init("\(mode): stamp on sheet", text: H.stamp, background: H.sheet))
    all.append(.init("\(mode): ink on refused", text: H.ink, background: H.refused))
    all.append(.init("\(mode): pencil on sheet", text: H.pencil, background: H.sheet))
    // Words on the copy yellow stay navy in both modes.
    all.append(.init("\(mode): navy on copy", text: Tokens.Palette.light.ink, background: H.copy))
    for kind in [PaperButtonStyle.Kind.primary, .secondary, .text, .danger] {
      for pressed in [false, true] {
        let c = PaperButtonStyle.colors(kind, enabled: true, pressed: pressed, H)
        all.append(.init("\(mode): button \(kind)\(pressed ? " pressed" : "")", text: c.text, background: c.fill ?? H.paper))
      }
    }
    let off = PaperButtonStyle.colors(.primary, enabled: false, pressed: false, H)
    all.append(.init("\(mode): button primary off", text: off.text, background: off.fill ?? H.paper))
    for style in [Chip.Style.solid, .outline, .copy, .pencil, .stamp, .wash] {
      let c = Chip.colors(style, H)
      all.append(.init("\(mode): chip \(style)", text: c.text, background: c.fill))
    }
    all.append(.init("\(mode): field hint", text: H.hint, background: H.field))
    all.append(.init("\(mode): sign here", text: H.hint, background: H.field, large: true))
    return all
  }

  var pairs: [Contrast.Pair] { pairs(.light, "light") + pairs(.dark, "dark") }

  @Test func everyPairPasses() {
    let faults = Contrast.faults(pairs)
    #expect(faults == [], "\(faults)")
  }

  /// The redesign's tokens (signed-first-tokens.json, 24 Nov 2026), as web and Android carry them.
  @Test func theValuesMatchTheRedesign() {
    let l = Tokens.Palette.light, d = Tokens.Palette.dark
    #expect([l.paper, l.sheet, l.ink, l.inkSoft, l.copy, l.copyWash, l.stamp, l.pencil, l.rule, l.refused, l.field]
      == [0xFBF7EE, 0xFFFFFF, 0x16324F, 0x3E5770, 0xF6D55C, 0xFCF0C2, 0xC8372D, 0x2E7D5B, 0x9DB7D5, 0xF4B6C2, 0xFFFFFF])
    #expect([d.paper, d.sheet, d.ink, d.inkSoft, d.copy, d.copyWash, d.stamp, d.pencil, d.rule, d.refused, d.field]
      == [0x0F1B28, 0x182A3D, 0xF4EFE1, 0xAFC0D1, 0xF6D55C, 0x3A3314, 0xFF9385, 0x84D9B0, 0x3F5D7E, 0x5B2A38, 0x0F1B28])
    let pressed = PaperButtonStyle.colors(.danger, enabled: true, pressed: true)
    #expect(pressed.text == l.sheet && pressed.fill == l.stamp)
    #expect(String(format: "%.2f", Contrast.ratio(pressed.text, pressed.fill!)) == "5.20")
    #expect(l.hint == 0x5C7084 && String(format: "%.2f", Contrast.ratio(l.hint, l.field)) == "5.11")
  }
}

/// SwiftUI resolves a colour on its render thread, not only the main one. A light and dark colour whose closure
/// belonged to the main actor stopped the app there (EXC_BREAKPOINT in Color.init(light:dark:), the UI tests' crashes).
struct DynamicColorThreadTests {
  @MainActor @Test func aLightAndDarkColourResolvesOffTheMainThread() async {
    let color = UIColor(Color(light: 0x112233, dark: 0x445566))
    let hex = await Task.detached { () -> UInt32 in
      let c = color.resolvedColor(with: UITraitCollection(userInterfaceStyle: .dark))
      var r: CGFloat = 0, g: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 0
      c.getRed(&r, green: &g, blue: &b, alpha: &a)
      return (UInt32((r * 255).rounded()) << 16) | (UInt32((g * 255).rounded()) << 8) | UInt32((b * 255).rounded())
    }.value
    #expect(hex == 0x445566)
  }
}
