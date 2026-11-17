import Foundation

public struct ScrubContext: Sendable {
  public var clientName: String?
  public var siteAddress: String?
  public var clientContact: String?
  public var businessName: String?

  public init(clientName: String? = nil, siteAddress: String? = nil, clientContact: String? = nil, businessName: String? = nil) {
    self.clientName = clientName
    self.siteAddress = siteAddress
    self.clientContact = clientContact
    self.businessName = businessName
  }
}

/// The scrub and the quote test (spec 6.4). The context never reaches the model interface.
public enum Scrub {
  private static let email = Rx(#"[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}"#)
  private static let phoneA = Rx(#"(?<![0-9.])(?:\+?[0-9]{1,3}[\s.-]?)?(?:\([0-9]{3}\)|[0-9]{3})[\s.-]?[0-9]{3}[\s.-]?[0-9]{4}(?![0-9])"#)
  private static let phoneB = Rx(#"\+[0-9]{8,15}"#)
  private static let address = Rx(
    #"\b[0-9]{1,5}\s+[A-Za-z][A-Za-z']*(?:\s+[A-Za-z][A-Za-z']*){0,2}\s+(?:street|st|avenue|ave|road|rd|drive|lane|ln|crescent|cres|boulevard|blvd)\b\.?"#,
    caseBlind: true)
  private static let title = #"(?:(?:Mr|Mrs|Ms|Miss|Dr)\.?\s+)?"#
  private static let edgeBefore = #"(?<![\p{L}\p{N}])"#
  private static let edgeAfter = #"(?![\p{L}\p{N}])"#
  private static let repeatedClient = Rx(#"the client(?:\s+the client)+"#, caseBlind: true)
  private static let spaces = Rx(#"\s+"#)

  static func replacePhrase(_ text: String, _ phrase: String?, _ to: String, title useTitle: Bool = false, whole: Bool = false) -> String {
    let p = Text.trim(phrase ?? "")
    if p.isEmpty { return text }
    let core = spaces.replace(Text.escapeRegExp(p), with: #"\s+"#)
    let body = whole ? "\(edgeBefore)\(core)\(edgeAfter)" : core
    return Rx("\(useTitle ? edgeBefore + title : "")\(body)", caseBlind: true).replace(text, with: to)
  }

  public static func scrub(_ text: String, _ ctx: ScrubContext) -> String {
    var out = email.replace(text, with: "[email]")
    out = phoneB.replace(phoneA.replace(out, with: "[phone]"), with: "[phone]")
    out = address.replace(out, with: "[address]")
    let site = Text.trim(ctx.siteAddress ?? "")
    if Text.count(site) >= 6 { out = replacePhrase(out, site, "[address]") }
    let contact = Text.trim(ctx.clientContact ?? "")
    if Text.count(contact) >= 6 { out = replacePhrase(out, contact, contact.contains("@") ? "[email]" : "[phone]") }
    let name = Text.trim(ctx.clientName ?? "")
    if !name.isEmpty {
      out = replacePhrase(out, name, "the client", title: true, whole: true)
      for word in name.split(whereSeparator: { $0.unicodeScalars.allSatisfy(Text.isSpace) }) where Text.count(String(word)) >= 3 {
        out = replacePhrase(out, String(word), "the client", title: true, whole: true)
      }
      out = repeatedClient.replace(out, with: "the client")
    }
    let business = Text.trim(ctx.businessName ?? "")
    if !business.isEmpty {
      out = replacePhrase(out, business, "the contractor")
      // Decision 17 Nov: the first two or more words of the business name count too ("Tall Thistle").
      let bw = business.split(whereSeparator: { $0.unicodeScalars.allSatisfy(Text.isSpace) }).map(String.init)
      var k = bw.count - 1
      while k >= 2 {
        out = replacePhrase(out, bw[0..<k].joined(separator: " "), "the contractor", whole: true)
        k -= 1
      }
    }
    return out
  }

  /// For matching only; stored and hashed text is never normalized.
  public static func normQuote(_ text: String) -> String {
    var s = text.precomposedStringWithCompatibilityMapping.lowercased()
    for c in "\u{2018}\u{2019}\u{201A}\u{201B}" { s = s.replacingOccurrences(of: String(c), with: "'") }
    for c in "\u{201C}\u{201D}\u{201E}\u{201F}" { s = s.replacingOccurrences(of: String(c), with: "\"") }
    return Text.trim(Text.collapseSpaces(s))
  }

  static func trimEdges(_ s: String) -> String {
    let edge = { (u: Unicode.Scalar) in ".,;:!?\"'".unicodeScalars.contains(u) || Text.isSpace(u) }
    var v = Substring(s).unicodeScalars
    while let f = v.first, edge(f) { v.removeFirst() }
    while let l = v.last, edge(l) { v.removeLast() }
    return String(v)
  }

  /// True when the quote, trimmed of edge punctuation, is in the haystack after `normQuote` on both.
  public static func quotePasses(_ haystack: String, _ quote: String) -> Bool {
    let q = normQuote(trimEdges(normQuote(quote)))
    return !q.isEmpty && Text.containsExact(normQuote(haystack), q)
  }
}
