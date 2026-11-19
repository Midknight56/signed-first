import CoreText
import Foundation
import UIKit

/// V57 (spec Fonts, line 2432): the paper draws with the embedded Barlow (the files web embeds), and a character Barlow
/// has no glyph for, or a control character, is named before signing (web files.ts missingGlyphs, Android Glyphs.kt).
enum Glyphs {
  /// Barlow at this size, read from the app's own files. Nil only when the file is missing from the build.
  static func barlow(_ size: CGFloat, semiBold: Bool = false) -> UIFont? {
    guard let font = (semiBold ? semiBoldFont : regularFont) else { return nil }
    return CTFontCreateCopyWithAttributes(font, size, nil, nil) as UIFont
  }

  private static let regularFont = load("Barlow-Regular")
  private static let semiBoldFont = load("Barlow-SemiBold")

  private static func load(_ name: String) -> CTFont? {
    guard let url = Bundle.main.url(forResource: name, withExtension: "ttf"),
          let provider = CGDataProvider(url: url as CFURL), let cg = CGFont(provider) else { return nil }
    return CTFontCreateWithGraphicsFont(cg, 12, nil, nil)
  }

  /// Each character in the texts that would not print, once, in the order first met.
  static func cantPrint(_ texts: [String]) -> [String] {
    var bad: [String] = []
    for text in texts {
      for scalar in text.unicodeScalars {
        let ch = String(scalar)
        guard !bad.contains(ch), scalar.properties.generalCategory == .control || !printable(scalar) else { continue }
        bad.append(ch)
      }
    }
    return bad
  }

  /// Barlow maps the character to a real glyph (glyph 0 is the empty box).
  private static func printable(_ scalar: Unicode.Scalar) -> Bool {
    guard let font = regularFont else { return true }
    let units = Array(String(scalar).utf16)
    var glyphs = [CGGlyph](repeating: 0, count: units.count)
    return CTFontGetGlyphsForCharacters(font, units, &glyphs, units.count) && glyphs[0] != 0
  }
}
