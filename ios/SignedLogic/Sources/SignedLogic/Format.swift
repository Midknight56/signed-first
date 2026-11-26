import Foundation

/// Words and numbers on screen and in the PDF (spec 6.6). One fixture file, the same on every platform.
public enum Fmt {
  static let months = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"]

  public static func symbol(_ c: Currency) -> String {
    switch c {
    case .GBP: "£"
    case .EUR: "€"
    default: "$"
    }
  }

  static func group(_ digits: String) -> String {
    var out = ""
    for (i, ch) in digits.enumerated() {
      if i > 0, (digits.count - i) % 3 == 0 { out.append(",") }
      out.append(ch)
    }
    return out
  }

  public static func money(_ cents: Int, _ currency: Currency) -> String {
    let a = abs(cents)
    let frac = String(a % 100)
    return "\(cents < 0 ? "-" : "")\(symbol(currency))\(group(String(a / 100))).\(frac.count < 2 ? "0" + frac : frac)"
  }

  public static func delta(_ cents: Int, _ currency: Currency) -> String { (cents > 0 ? "+" : "") + money(cents, currency) }

  public static func daysPhrase(_ n: Int) -> String { "\(n) \(n == 1 ? "day" : "days")" }

  public static func daysDelta(_ n: Int) -> String { "+" + daysPhrase(n) }

  public static func hours(_ minutes: Int) -> String {
    if minutes == 0 { return "No labour" }
    let h = minutes / 60, m = minutes % 60
    if h == 0 { return "\(m) min" }
    return m == 0 ? "\(h) h" : "\(h) h \(m) min"
  }

  static func trimZeros(_ s: String) -> String {
    var t = Substring(s)
    while t.last == "0" { t.removeLast() }
    return String(t)
  }

  public static func milliText(_ qtyMilli: Int) -> String {
    guard qtyMilli > 0 else { return "" }
    let frac = String(qtyMilli % 1000)
    let padded = String(repeating: "0", count: 3 - frac.count) + frac
    let f = trimZeros(padded)
    return f.isEmpty ? String(qtyMilli / 1000) : "\(qtyMilli / 1000).\(f)"
  }

  public static func qty(_ qtyMilli: Int, _ unit: Unit) -> String {
    let n = milliText(qtyMilli)
    guard !n.isEmpty else { return "" }
    let label: String
    switch unit {
    case .each: label = ""
    case .m2: label = "m²"
    default: label = unit.rawValue
    }
    return label.isEmpty ? n : "\(n) \(label)"
  }

  public static func materialName(_ material: Material) -> String {
    if material.clientSupplies && material.qtyMilli == 0 { return material.name }
    return "\(material.name) x \(qty(material.qtyMilli, material.unit))"
  }

  public static func workWithUncountedMaterials(_ line: Line) -> String {
    let names = line.materials.filter { $0.clientSupplies && $0.qtyMilli == 0 }.map(\.name)
    return ([line.work] + names).joined(separator: ", ")
  }

  public static func percent(_ bp: Int) -> String {
    let frac = String(bp % 100)
    let f = trimZeros(String(repeating: "0", count: 2 - frac.count) + frac)
    return "\(f.isEmpty ? String(bp / 100) : "\(bp / 100).\(f)")%"
  }

  public static func recordCode(_ hash: String) -> String {
    let h = String(hash.prefix(8)).uppercased()
    return "\(h.prefix(4)) \(h.dropFirst(4).prefix(4))"
  }

  /// The instant of an ISO time such as 2026-11-17T14:14:09-05:00, in whole seconds since 1970 (UTC).
  public static func epochSeconds(_ iso: String) -> Int? {
    guard let m = Rx(#"^([0-9]{4})-([0-9]{2})-([0-9]{2})T([0-9]{2}):([0-9]{2}):([0-9]{2})(?:\.[0-9]+)?(Z|[+-][0-9]{2}:[0-9]{2})$"#).matches(iso).first else {
      return nil
    }
    func g(_ i: Int) -> String { String(iso[Range(m.range(at: i), in: iso)!]) }
    guard let y = Int(g(1)), let mo = Int(g(2)), let d = Int(g(3)), let h = Int(g(4)), let mi = Int(g(5)), let s = Int(g(6)) else { return nil }
    var offset = 0
    let z = g(7)
    if z != "Z" {
      let sign = z.hasPrefix("-") ? -1 : 1
      offset = sign * (Int(z.dropFirst().prefix(2))! * 60 + Int(z.suffix(2))!)
    }
    return Civil.fromCivil(y, mo, d) * 86_400 + h * 3600 + mi * 60 + s - offset * 60
  }

  /// 12 hour time with AM and PM, read from an ISO time in the given zone.
  public static func time(_ iso: String, offsetMinutes: Int) -> String {
    guard let t = epochSeconds(iso) else { return "" }
    let local = t + offsetMinutes * 60
    let secsOfDay = ((local % 86_400) + 86_400) % 86_400
    let h24 = secsOfDay / 3600, m = (secsOfDay % 3600) / 60
    let h12 = h24 % 12 == 0 ? 12 : h24 % 12
    return "\(h12):\(m < 10 ? "0" : "")\(m) \(h24 < 12 ? "AM" : "PM")"
  }

  public static func date(_ ymd: String) -> String {
    let p = ymd.prefix(10).split(separator: "-").compactMap { Int($0) }
    guard p.count == 3, (1...12).contains(p[1]) else { return ymd }
    return "\(p[2]) \(months[p[1] - 1]) \(p[0])"
  }

  /// "UTC -05:00"
  public static func offset(_ minutes: Int) -> String {
    let a = abs(minutes)
    return "UTC \(minutes < 0 ? "-" : "+")\(String(format: "%02d", a / 60)):\(String(format: "%02d", a % 60))"
  }
}
