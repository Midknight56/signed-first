import Foundation

/// WCAG 2.2 colour contrast (success criterion 1.4.3): normal text needs 4.5 to 1, large text 3 to 1. The same as the
/// Android kit's `a11y.Contrast`. Colours are 0xRRGGBB; mix a see-through colour first with `over`.
/// An app's theme test lists its text and background pairs and expects `faults(pairs)` to be empty.
public enum Contrast {
  public static let normal = 4.5
  public static let large = 3.0

  /// One text colour on one background. `large`: 18 pt, or 14 pt bold, and up.
  public struct Pair: Sendable, Equatable {
    public let name: String
    public let text: UInt32
    public let background: UInt32
    public let large: Bool

    public init(_ name: String, text: UInt32, background: UInt32, large: Bool = false) {
      self.name = name
      self.text = text
      self.background = background
      self.large = large
    }
  }

  static func channel(_ v: UInt32) -> Double {
    let c = Double(v) / 255
    return c <= 0.03928 ? c / 12.92 : pow((c + 0.055) / 1.055, 2.4)
  }

  /// Relative luminance, 0 (black) to 1 (white).
  public static func luminance(_ rgb: UInt32) -> Double {
    0.2126 * channel((rgb >> 16) & 0xFF) + 0.7152 * channel((rgb >> 8) & 0xFF) + 0.0722 * channel(rgb & 0xFF)
  }

  /// The contrast ratio, 1 to 21. The order of the two colours does not matter.
  public static func ratio(_ a: UInt32, _ b: UInt32) -> Double {
    let x = luminance(a)
    let y = luminance(b)
    return (max(x, y) + 0.05) / (min(x, y) + 0.05)
  }

  /// The colour seen where `top` at `alpha` lies over `bottom`.
  public static func over(_ top: UInt32, _ bottom: UInt32, alpha: Double) -> UInt32 {
    func mix(_ shift: UInt32) -> UInt32 {
      let t = Double((top >> shift) & 0xFF)
      let b = Double((bottom >> shift) & 0xFF)
      return UInt32(min(255, max(0, (b + (t - b) * alpha).rounded())))
    }
    return (mix(16) << 16) | (mix(8) << 8) | mix(0)
  }

  /// Each pair under its floor, as "name: 4.47, needs 4.5". Empty when every pair passes. The ratio is cut, not
  /// rounded, to 2 places, so a fault never prints as its floor (2.995 shows 2.99, not 3.00).
  public static func faults(_ pairs: [Pair]) -> [String] {
    pairs.compactMap { p in
      let r = ratio(p.text, p.background)
      let need = p.large ? large : normal
      guard r < need else { return nil }
      return "\(p.name): \(String(format: "%.2f", (r * 100).rounded(.down) / 100)), needs \(need)"
    }
  }
}
