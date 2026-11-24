import SwiftUI
import UIKit

/// A Material Symbols icon from the app's bundled subset font (as the kit's SymbolIcon). It grows with the text size
/// and is hidden from VoiceOver: the words next to it carry the meaning.
struct SymbolIcon: View {
  var name: String
  /// The filled cut (the active tab), on top of a name's own ".fill".
  var filled = false
  /// A share of the icon size: 1 for a row or tab, `Tokens.iconSize.chip` in a chip; larger for a tour picture.
  var scale: CGFloat = 1
  @ScaledMetric(relativeTo: .body) private var grow: CGFloat = Tokens.iconSize.base

  init(_ name: String, filled: Bool = false, scale: CGFloat = 1) {
    self.name = name
    self.filled = filled
    self.scale = scale
  }

  var body: some View {
    let (code, font) = Sym.glyph(name, filled: filled)
    Text(code).font(.custom(font, fixedSize: (Tokens.iconSize.base + grow) * scale)).accessibilityHidden(true)
  }
}

/// An icon then words, in one line, as a `Label` with the app's icon font.
struct IconLabel: View {
  var title: String
  var icon: String

  init(_ title: String, icon: String) {
    self.title = title
    self.icon = icon
  }

  var body: some View {
    HStack(spacing: Tokens.space.chipGap) {
      SymbolIcon(icon)
      Text(title)
    }
    .accessibilityElement(children: .combine)
  }
}

extension Sym {
  /// The character and the font for a name; a name ending in ".fill" (or `filled`) uses the filled font.
  static func glyph(_ name: String, filled: Bool = false) -> (String, String) {
    let fill = filled || name.hasSuffix(".fill")
    let key = name.hasSuffix(".fill") ? String(name.dropLast(5)) : name
    let code = codes[key]
    #if DEBUG
    if code == nil { assertionFailure("icon \(key) is not in symbols.txt") }
    #endif
    return (code ?? "", fill ? filledFont : plainFont)
  }

  /// The icon as a template image, for the places UIKit draws (the tab bar items, the bar's back arrow).
  @MainActor static func image(_ name: String, filled: Bool = false, size: CGFloat = 24) -> UIImage {
    let (code, fontName) = glyph(name, filled: filled)
    let font = UIFont(name: fontName, size: size) ?? .systemFont(ofSize: size)
    let text = NSAttributedString(string: code, attributes: [.font: font])
    let box = CGSize(width: size, height: size)
    let image = UIGraphicsImageRenderer(size: box).image { _ in
      let b = text.size()
      text.draw(at: CGPoint(x: (box.width - b.width) / 2, y: (box.height - b.height) / 2))
    }
    return image.withRenderingMode(.alwaysTemplate)
  }
}

#if DEBUG
/// Renders the bundled app icon: the app's AppMark image (its icon SVG) at 1024, opaque, for the home screen icon.
/// Build the debug app and launch it once with `-renderIcon <path>/AppIcon.appiconset/icon-1024.png`.
@MainActor
enum Icon {
  static func render(to path: String) {
    guard let image = UIImage(named: "AppMark") else { return }
    let r = ImageRenderer(content: Image(uiImage: image).resizable().interpolation(.high).frame(width: 1024, height: 1024))
    r.scale = 1
    r.isOpaque = true
    if let data = r.uiImage?.pngData() { try? data.write(to: URL(fileURLWithPath: path)) }
  }
}
#endif
