import SwiftUI

/// Palette A, "Duplicate book": cream paper, navy ink, a yellow copy and a red stamp. No grey anywhere:
/// quiet text is a lighter navy, rules are form blue. One file, so a swap is one edit.
enum Tokens {
  /// The colours as numbers, for drawing and for the contrast test (`Contrast.faults` reads these).
  enum Hex {
    static let paper: UInt32 = 0xFBF7EE
    static let sheet: UInt32 = 0xFFFFFF
    static let ink: UInt32 = 0x16324F
    static let inkSoft: UInt32 = 0x3E5873
    static let copy: UInt32 = 0xF6D55C
    static let copyWash: UInt32 = 0xFCF1BF
    static let stamp: UInt32 = 0xC8372D
    /// 4.75 to 1 on pencilWash, as Android's pencil.
    static let pencil: UInt32 = 0x2A7454
    static let pencilWash: UInt32 = 0xDDF0E6
    static let rule: UInt32 = 0x9DB7D5
    static let ruleWash: UInt32 = 0xE4EDF7
    static let refused: UInt32 = 0xF4B6C2
    /// The hint inside an empty field and the pad's "Sign here": 5.11 to 1 on white, as Android's placeholder.
    static let hint: UInt32 = 0x5C7084
  }

  static let paper = Color(hex: Hex.paper)
  static let sheet = Color(hex: Hex.sheet)
  static let ink = Color(hex: Hex.ink)
  /// Secondary text. A solid navy, not an opacity: 6.9 to 1 on paper (checked with `Contrast` in the tests).
  static let inkSoft = Color(hex: Hex.inkSoft)
  static let copy = Color(hex: Hex.copy)
  static let copyWash = Color(hex: Hex.copyWash)
  static let stamp = Color(hex: Hex.stamp)
  static let pencil = Color(hex: Hex.pencil)
  static let pencilWash = Color(hex: Hex.pencilWash)
  static let rule = Color(hex: Hex.rule)
  static let ruleWash = Color(hex: Hex.ruleWash)
  static let refused = Color(hex: Hex.refused)
  static let hint = Color(hex: Hex.hint)

  static let edge: CGFloat = 16
  static let gap: CGFloat = 12
  static let pad: CGFloat = 8
  static let touch: CGFloat = 44
  static let corner: CGFloat = 4

  /// The same colours for UIKit and PDF drawing.
  enum ui {
    static let ink = UIColor(Tokens.ink)
    static let stamp = UIColor(Tokens.stamp)
    static let copy = UIColor(Tokens.copy)
    static let ruleWash = UIColor(Tokens.ruleWash)
  }
  /// Backdrop around the narrow-phone debug preview.
  static let narrowBackdrop = Color.black

  /// Gaps inside a stack or around a block, by role.
  enum space {
    static let none: CGFloat = 0
    static let hair: CGFloat = 2
    static let tight: CGFloat = 4
    static let chipY: CGFloat = 4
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
    static let perforation: CGFloat = 3
    static let stamp: CGFloat = 4
  }

  /// Fixed sizes by role.
  enum size {
    static let copyBar: CGFloat = 3
    static let perforation: CGFloat = 3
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
    static let minus = "minus"
    static let plus = "plus"
    static let more = "ellipsis.circle"
    static let edit = "pencil"
    static let next = "chevron.right"
    static let dot = "circle.fill"
    static let done = "checkmark"
    static let ready = "checkmark.seal"
    static let model = "cpu"
    static let waiting = "clock"
    static let cloud = "cloud"
    static let offline = "wifi.slash"
    static let boxOn = "checkmark.square.fill"
    static let boxOff = "square"
    static let tourPhone = "iphone.gen3"
    static let tourSign = "signature"
    static let tourOffline = "antenna.radiowaves.left.and.right.slash"
    static let rates = "slider.horizontal.3"
    static let book = "list.bullet.rectangle"
    static let clause = "doc.text"
    static let account = "person.crop.circle"
    static let goesUp = "arrow.up.circle"
    static let ledger = "chart.bar.doc.horizontal"
    static let delete = "trash"
    static let about = "info.circle"
    static let privacy = "hand.raised"
    static let tabHome = "house"
    static let tabSettings = "gearshape"
    static let problem = "exclamationmark.circle"
    static let syncing = "arrow.triangle.2.circlepath"
    static let thisPhone = "iphone"
    static let back = "chevron.left"
    static let matches = "checkmark.circle"
    static let noMatch = "xmark.octagon"
  }

  static func title(_ size: CGFloat = 22) -> TypeSize { TypeSize(size: size, weight: .semibold, condensed: true) }
  static func money(_ size: CGFloat = 20) -> TypeSize { TypeSize(size: size, weight: .semibold, condensed: true, digits: true) }
  static let body = Font.system(.body)
  static let small = Font.system(.footnote)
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
    var font = Font.system(size: size, weight: type.weight)
    if type.condensed { font = font.width(.condensed) }
    if type.digits { font = font.monospacedDigit() }
    return content.font(font)
  }
}

extension Color {
  init(hex: UInt32) {
    self.init(red: Double((hex >> 16) & 0xFF) / 255, green: Double((hex >> 8) & 0xFF) / 255, blue: Double(hex & 0xFF) / 255)
  }
}
