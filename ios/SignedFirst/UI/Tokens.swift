import CoreText
import SwiftUI

/// Palette A, "Duplicate book": cream paper, navy ink, a yellow copy and a red stamp, light and dark. No grey anywhere:
/// quiet text is a lighter navy, rules are form blue. One file, so a swap is one edit.
enum Tokens {
  /// The colours as numbers, light and dark, for drawing and for the contrast test (`Contrast.faults` reads these).
  /// Values from the redesign's signed-first-tokens.json (24 Nov 2026); dark mode is new there.
  struct Palette {
    var paper: UInt32, sheet: UInt32, ink: UInt32, inkSoft: UInt32, onPrimary: UInt32
    var copy: UInt32, copyWash: UInt32, stamp: UInt32, pencil: UInt32
    var rule: UInt32, ruleWash: UInt32, offFill: UInt32, refused: UInt32, field: UInt32, hint: UInt32

    static let light = Palette(
      paper: 0xFBF7EE, sheet: 0xFFFFFF, ink: 0x16324F, inkSoft: 0x3E5770, onPrimary: 0xFFFFFF,
      copy: 0xF6D55C, copyWash: 0xFCF0C2, stamp: 0xC8372D, pencil: 0x2E7D5B,
      // offFill is the board's --off-fill: rule 55% into paper.
      rule: 0x9DB7D5, ruleWash: 0xE4EDF7, offFill: 0xC7D4E0, refused: 0xF4B6C2, field: 0xFFFFFF,
      // The hint inside an empty field and the pad's "Sign here": 5.11 to 1 on white, as Android's placeholder.
      hint: 0x5C7084)
    static let dark = Palette(
      paper: 0x0F1B28, sheet: 0x182A3D, ink: 0xF4EFE1, inkSoft: 0xAFC0D1, onPrimary: 0x0F1B28,
      copy: 0xF6D55C, copyWash: 0x3A3314, stamp: 0xFF9385, pencil: 0x84D9B0,
      rule: 0x3F5D7E, ruleWash: 0x22364C, offFill: 0x293F57, refused: 0x5B2A38, field: 0x0F1B28,
      hint: 0xAFC0D1)
  }

  /// The light values by name, for the printed change order (always on white paper) and the tests.
  static let Hex = Palette.light

  private static func shade(_ k: KeyPath<Palette, UInt32>) -> Color { Color(light: Palette.light[keyPath: k], dark: Palette.dark[keyPath: k]) }
  static let paper = shade(\.paper)
  static let sheet = shade(\.sheet)
  static let ink = shade(\.ink)
  /// Secondary text. A solid navy, not an opacity (checked with `Contrast` in the tests).
  static let inkSoft = shade(\.inkSoft)
  static let onPrimary = shade(\.onPrimary)
  static let copy = shade(\.copy)
  static let copyWash = shade(\.copyWash)
  static let stamp = shade(\.stamp)
  static let pencil = shade(\.pencil)
  static let rule = shade(\.rule)
  static let ruleWash = shade(\.ruleWash)
  static let offFill = shade(\.offFill)
  static let refused = shade(\.refused)
  static let field = shade(\.field)
  static let hint = shade(\.hint)
  /// Words on the copy yellow stay navy in both modes.
  static let onCopy = Color(hex: Palette.light.ink)

  static let edge: CGFloat = 16
  static let gap: CGFloat = 12
  static let pad: CGFloat = 8
  static let touch: CGFloat = 44
  static let corner: CGFloat = 4
  static let wholeWordScale: CGFloat = 0.6

  /// The same colours for UIKit and PDF drawing.
  enum ui {
    static let ink = UIColor(Color(hex: Hex.ink))
    static let stamp = UIColor(Color(hex: Hex.stamp))
    static let copy = UIColor(Color(hex: Hex.copy))
    static let ruleWash = UIColor(Color(hex: Hex.ruleWash))
  }
  /// Backdrop around the narrow-phone debug preview.
  static let narrowBackdrop = Color.black

  /// Gaps inside a stack or around a block, by role.
  enum space {
    static let none: CGFloat = 0
    static let hair: CGFloat = 2
    static let tight: CGFloat = 4
    static let chipY: CGFloat = 5
    static let chipGap: CGFloat = 6
    static let stampX: CGFloat = 14
    static let stampY: CGFloat = 6
    static let stampInset: CGFloat = 5
    static let perforationGap: CGFloat = 4
    static let stampedTop: CGFloat = 28
    static let stampedBottom: CGFloat = 96
    static let tableColumns: CGFloat = 4
    static let drawingLines: CGFloat = 8
    static let tourDots: CGFloat = 8
    static let signLineInset: CGFloat = 12
  }

  /// Corner radii by role.
  enum radius {
    static let stampOuter: CGFloat = 6
    static let stampInner: CGFloat = 3
  }

  /// Stroke widths by role.
  enum line {
    static let none: CGFloat = 0
    static let hair: CGFloat = 1
    static let rule: CGFloat = 1.5
    static let strong: CGFloat = 2
    static let copy: CGFloat = 3
    static let perforation: CGFloat = 5
    static let stamp: CGFloat = 4
  }

  /// Fixed sizes by role.
  enum size {
    static let copyBar: CGFloat = 4
    static let perforation: CGFloat = 10
    static let button: CGFloat = 52
    static let cardTop: CGFloat = 6
    static let cardY: CGFloat = 14
    /// The board's square icon button beside a block of text (Edit on the client card).
    static let iconSquare: CGFloat = 48
    static let book = CGSize(width: 96, height: 72)
    static let bookBox = CGSize(width: 110, height: 86)
    static let bookLine = CGSize(width: 60, height: 2)
    static let tourArt = CGSize(width: 150, height: 150)
    static let tourDot = CGSize(width: 10, height: 10)
    static let copyTab = CGSize(width: 70, height: 26)
    static let settingsIcon: CGFloat = 28
    static let ledgerColumn: CGFloat = 52
    static let counterLabel: CGFloat = 56
    static let textBox: CGFloat = 120
    static let loadingBar: CGFloat = 56
    static let signedCard: CGFloat = 230
    /// The dash of the line under "Sign here".
    static let signDash: CGFloat = 8
    static let divider: CGFloat = 1
    static let daysValue: CGFloat = 32
    static let inkDot: CGFloat = 3
  }

  /// Row heights on the printed change order, in points.
  enum pdf {
    static let footerLine: CGFloat = 10
    static let tableHead: CGFloat = 14
    static let totalRow: CGFloat = 18
  }

  /// Type sizes that are not the title or money scale.
  enum font {
    /// An icon, so it keeps its size.
    static let tourIcon = Font.system(size: 64, weight: .light)
    static let ledgerHead = TypeSize(size: 10, weight: .semibold, condensed: true)
    static let noteText = TypeSize(size: 20, weight: .regular)
    static let stampWord = TypeSize(size: 34, weight: .heavy, condensed: true)
    static let stampTime = TypeSize(size: 14, weight: .semibold, condensed: true)
    static let ledgerCount = Tokens.money(17)
    static let tourTitle = Tokens.title(30)
  }

  /// A design size that grows with the reader's text size (Dynamic Type) the way the text style nearest it does, so
  /// 22 points at the default size is 22 points and larger at the accessibility sizes.
  struct TypeSize: Equatable {
    var size: CGFloat
    var weight: Font.Weight
    var condensed = false
    var digits = false

    var style: Font.TextStyle {
      let styles: [(CGFloat, Font.TextStyle)] = [(11, .caption2), (12, .caption), (13, .footnote), (15, .subheadline),
                                                 (16, .callout), (17, .body), (20, .title3), (22, .title2), (28, .title),
                                                 (34, .largeTitle)]
      return styles.min { abs($0.0 - size) < abs($1.0 - size) }!.1
    }
  }

  /// Symbol names, by what they mean.
  enum icon {
    // The board's Material Symbols Sharp names (UI/symbols.txt, drawn by SymbolIcon). A name ending in ".fill" draws
    // the filled cut.
    static let add = "add"
    static let open = "chevron_right"
    static let refused = "block"
    static let device = "smartphone"
    static let check = "fact_check"
    static let share = "ios_share"
    static let draw = "draw"
    static let minus = "remove"
    static let plus = "add"
    static let more = "more_horiz"
    static let edit = "edit"
    static let next = "chevron_right"
    static let dot = "circle.fill"
    static let done = "check"
    static let ready = "verified"
    static let model = "memory"
    static let waiting = "schedule"
    static let cloud = "cloud"
    static let offline = "wifi_off"
    static let boxOn = "check_box.fill"
    static let boxOff = "check_box_outline_blank"
    static let tourPhone = "smartphone"
    static let tourSign = "draw"
    static let tourOffline = "signal_wifi_off"
    static let rates = "tune"
    static let book = "menu_book"
    static let clause = "description"
    static let account = "account_circle"
    static let goesUp = "cloud_upload"
    static let ledger = "receipt_long"
    static let delete = "delete"
    static let about = "info"
    static let privacy = "back_hand"
    static let tabHome = "home"
    static let tabSettings = "settings"
    static let problem = "error"
    static let syncing = "sync"
    static let thisPhone = "smartphone"
    static let back = "arrow_back"
    static let matches = "check_circle"
    static let noMatch = "dangerous"
  }

  /// Icon size: 22 at normal text and 33 at 200% (11 + 11 times the text size). Chips use 80% of it.
  enum iconSize {
    static let base: CGFloat = 11
    static let chip: CGFloat = 0.8
    /// The big picture on a tour card.
    static let tour: CGFloat = 3
  }


  /// Button words: Barlow SemiBold 17 (the board's --f-btn).
  static let button = TypeSize(size: 17, weight: .semibold)
  /// Chip words: Barlow SemiBold 14 (--f-xs), the smallest size on the board.
  static let chip = TypeSize(size: 14, weight: .semibold)
  /// A row's title: Barlow SemiBold 19 (--f-h3).
  static let rowTitle = TypeSize(size: 19, weight: .semibold)
  /// The big amount on a job: Barlow Condensed 44 with even figures (--f-big).
  static let big = money(44)
  static let shadow = Color(light: 0x16324F, dark: 0x000000).opacity(0.14)
  static let shadowSoft = Color(light: 0x16324F, dark: 0x000000).opacity(0.08)

  static func title(_ size: CGFloat = 22) -> TypeSize { TypeSize(size: size, weight: .semibold, condensed: true) }
  static func money(_ size: CGFloat = 20) -> TypeSize { TypeSize(size: size, weight: .semibold, condensed: true, digits: true) }
  /// Barlow, sized with the reader's text size: body 17, small 15 (the board's --fs-body and --fs-s).
  static let body = Font.custom(Fonts.body, size: 17, relativeTo: .body)
  static let small = Font.custom(Fonts.body, size: 15, relativeTo: .subheadline)
}

extension View {
  func frame(_ size: CGSize) -> some View { frame(width: size.width, height: size.height) }
  func font(_ type: Tokens.TypeSize) -> some View { modifier(ScaledType(type)) }
}

/// Reads the reader's text size, so the type is sized again when they change it.
private struct ScaledType: ViewModifier {
  let type: Tokens.TypeSize
  @ScaledMetric private var size: CGFloat

  init(_ type: Tokens.TypeSize) {
    self.type = type
    _size = ScaledMetric(wrappedValue: type.size, relativeTo: type.style)
  }

  func body(content: Content) -> some View {
    // Barlow Condensed has the one SemiBold cut, as the board's titles and money use.
    var font = type.condensed ? Font.custom(Fonts.condensed, fixedSize: size) : Font.custom(Fonts.body, fixedSize: size).weight(type.weight)
    if type.digits { font = font.monospacedDigit() }
    return content.font(font)
  }
}

extension Color {
  init(hex: UInt32) {
    self.init(red: Double((hex >> 16) & 0xFF) / 255, green: Double((hex >> 8) & 0xFF) / 255, blue: Double(hex & 0xFF) / 255)
  }

  /// One colour that follows light and dark mode. SwiftUI resolves it on its render thread too, so the closure
  /// belongs to no actor and only picks between two colours made here.
  nonisolated init(light: UInt32, dark: UInt32) {
    let l = UIColor(rgb: light), d = UIColor(rgb: dark)
    self.init(uiColor: UIColor { @Sendable trait in trait.userInterfaceStyle == .dark ? d : l })
  }
}

extension UIColor {
  nonisolated convenience init(rgb: UInt32) {
    self.init(red: CGFloat((rgb >> 16) & 0xFF) / 255, green: CGFloat((rgb >> 8) & 0xFF) / 255, blue: CGFloat(rgb & 0xFF) / 255, alpha: 1)
  }
}

/// The bundled type, registered once at launch so `Font.custom` finds it by name.
enum Fonts {
  /// The family name: SwiftUI picks Regular, Medium or SemiBold from it by weight.
  static let body = "Barlow"
  static let condensed = "BarlowCondensed-SemiBold"
  static let files = ["Barlow-Regular", "Barlow-Medium", "Barlow-SemiBold", "BarlowCondensed-SemiBold", "AppSymbols", "AppSymbolsFill"]

  /// The files that did not register (none in a whole build).
  @discardableResult static func register() -> [String] {
    files.filter { name in
      guard let url = Bundle.main.url(forResource: name, withExtension: "ttf") else { return true }
      var error: Unmanaged<CFError>?
      if CTFontManagerRegisterFontsForURL(url as CFURL, .process, &error) { return false }
      // Already registered (a second call) is fine.
      let code = error.map { CFErrorGetCode($0.takeRetainedValue()) }
      return code != CTFontManagerError.alreadyRegistered.rawValue
    }
  }
}
