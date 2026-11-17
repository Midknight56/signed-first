import SwiftUI

/// Palette A, "Duplicate book" (spec 11): cream paper, navy ink, a yellow copy and a red stamp. No grey anywhere:
/// quiet text is a lighter navy, rules are form blue. One file, so a swap is one edit.
enum Tokens {
  static let paper = Color(hex: 0xFBF7EE)
  static let sheet = Color(hex: 0xFFFFFF)
  static let ink = Color(hex: 0x16324F)
  /// Secondary text. A solid navy, not an opacity: 6.9 to 1 on paper (checked with `Contrast` in the tests).
  static let inkSoft = Color(hex: 0x3E5873)
  static let copy = Color(hex: 0xF6D55C)
  static let copyWash = Color(hex: 0xFCF1BF)
  static let stamp = Color(hex: 0xC8372D)
  static let pencil = Color(hex: 0x2E7D5B)
  static let pencilWash = Color(hex: 0xDDF0E6)
  static let rule = Color(hex: 0x9DB7D5)
  static let ruleWash = Color(hex: 0xE4EDF7)
  static let refused = Color(hex: 0xF4B6C2)

  static let edge: CGFloat = 16
  static let gap: CGFloat = 12
  static let pad: CGFloat = 8
  static let touch: CGFloat = 44
  static let corner: CGFloat = 4

  static func title(_ size: CGFloat = 22) -> Font { .system(size: size, weight: .semibold).width(.condensed) }
  static func money(_ size: CGFloat = 20) -> Font { .system(size: size, weight: .semibold).width(.condensed).monospacedDigit() }
  static let body = Font.system(.body)
  static let small = Font.system(.footnote)
}

extension Color {
  init(hex: UInt32) {
    self.init(red: Double((hex >> 16) & 0xFF) / 255, green: Double((hex >> 8) & 0xFF) / 255, blue: Double(hex & 0xFF) / 255)
  }
}
