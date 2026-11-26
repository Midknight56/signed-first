import Foundation

public enum NumberError: Error, Equatable { case unsafe(String), divisor }

/// Whole number arithmetic for money, minutes and thousandths (spec 6.1). An overflow is an error, never a wrap.
/// The limit is JavaScript's safe integer, so the web, Android and iPhone refuse the same values.
public enum Num {
  static let maxSafe = 9_007_199_254_740_991

  static func safe(_ n: Int, _ what: String) throws -> Int {
    guard n >= -maxSafe, n <= maxSafe else { throw NumberError.unsafe(what) }
    return n
  }

  public static func mul(_ a: Int, _ b: Int) throws -> Int {
    _ = try safe(a, "factor")
    _ = try safe(b, "factor")
    let (p, overflow) = a.multipliedReportingOverflow(by: b)
    if overflow { throw NumberError.unsafe("product") }
    return try safe(p, "product")
  }

  public static func add(_ a: Int, _ b: Int) throws -> Int {
    _ = try safe(a, "term")
    _ = try safe(b, "term")
    let (s, overflow) = a.addingReportingOverflow(b)
    if overflow { throw NumberError.unsafe("sum") }
    return try safe(s, "sum")
  }

  public static func sum(_ values: [Int]) throws -> Int { try values.reduce(0) { try add($0, $1) } }

  /// n / d rounded to the nearest whole number, halves away from zero.
  public static func roundHalfAway(_ n: Int, _ d: Int) throws -> Int {
    _ = try safe(n, "numerator")
    _ = try safe(d, "divisor")
    if d <= 0 { throw NumberError.divisor }
    let out = try add(try mul(2, abs(n)), d) / (try mul(2, d))
    return n < 0 && out != 0 ? -out : out
  }

  /// A quantity to thousandths from its decimal digits; nil when it is not exact or not above 0.
  public static func parseQtyMilli(_ v: String) -> Int? {
    let s = Text.trim(v)
    guard let m = Rx(#"^([0-9]{1,7})(?:\.([0-9]{1,3}))?$"#).matches(s).first else { return nil }
    let whole = Int(String(s[Range(m.range(at: 1), in: s)!]))!
    let fracText = Range(m.range(at: 2), in: s).map { String(s[$0]) } ?? ""
    let frac = Int(String((fracText + "000").prefix(3)))!
    let out = whole * 1000 + frac
    return out > 0 ? out : nil
  }

  public static func parseQtyMilli(_ v: Double) -> Int? {
    guard v.isFinite, v > 0 else { return nil }
    let s = String(describing: v)
    return s.lowercased().contains("e") ? nil : parseQtyMilli(s)
  }

  public static func parseMaterialQtyMilli(_ v: String, clientSupplies: Bool) -> Int? {
    clientSupplies && Text.trim(v).isEmpty ? 0 : parseQtyMilli(v)
  }
}
