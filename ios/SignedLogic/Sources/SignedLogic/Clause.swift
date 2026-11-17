import Foundation

public enum ClauseKind: String, Codable, Sendable, CaseIterable {
  case written_order, signed_before_work, price_stated, time_stated, notice_within_days, other
}

public enum Met: String, Codable, Sendable { case yes, no, check }

public struct ClauseCard: Codable, Equatable, Sendable {
  public var kind: ClauseKind
  public var quote: String
  public var days: Int?

  public init(kind: ClauseKind, quote: String, days: Int? = nil) {
    self.kind = kind
    self.quote = quote
    self.days = days
  }
}

public struct ClauseResult: Equatable, Sendable {
  public var card: ClauseCard
  public var met: Met
  public var label: String
  public var shownAs: String
}

public struct ClauseOrderFacts: Sendable {
  public var status: String
  public var askedOn: String
  /// Local date of signing, YYYY-MM-DD.
  public var signedOn: String?

  public init(status: String, askedOn: String, signedOn: String? = nil) {
    self.status = status
    self.askedOn = askedOn
    self.signedOn = signedOn
  }
}

/// Contract clause kinds and their checks (spec 6.5). Never shows a pass count.
public enum Clause {
  static let labels: [ClauseKind: String] = [
    .written_order: "In writing", .price_stated: "States the price change", .time_stated: "States the time change",
    .signed_before_work: "Signed before the work starts", .notice_within_days: "Notice within {days} days",
    .other: "Check this yourself",
  ]
  private static let dateWords = Rx(#"\b(?:date|completion|complete by)\b"#, caseBlind: true)

  /// Whole calendar days from one local date to another; never elapsed hours divided by 24.
  public static func daysApart(_ from: String, _ to: String) throws -> Int {
    guard let a = Civil.dayNumber(from), let b = Civil.dayNumber(to) else { throw NumberError.unsafe("not a real date") }
    return b - a
  }

  public static func validAskedOn(_ askedOn: String, today: String) -> Bool {
    guard let a = Civil.dayNumber(askedOn), let t = Civil.dayNumber(today) else { return false }
    return a <= t
  }

  static func judge(_ card: ClauseCard, _ o: ClauseOrderFacts) -> (Met, String) {
    let signed = o.status == "signed"
    switch card.kind {
    case .written_order: return (.yes, "Written record saved")
    case .price_stated: return signed ? (.yes, "Price change recorded") : (.check, "Check the price")
    case .time_stated:
      return signed && !dateWords.test(card.quote) ? (.yes, "Days recorded") : (.check, "Check the completion date")
    case .signed_before_work: return (.check, "Check signatures and work start")
    case .notice_within_days: return (.check, "Check notice delivery and the start date")
    case .other: return (.check, "Check this requirement")
    }
  }

  public static func check(_ cards: [ClauseCard], order: ClauseOrderFacts, today: String) -> (results: [ClauseResult], noticeDaysApart: Int?) {
    let results = cards.map { c -> ClauseResult in
      let (met, shown) = judge(c, order)
      return ClauseResult(card: c, met: met, label: labels[c.kind]!.replacingOccurrences(of: "{days}", with: c.days.map(String.init) ?? ""), shownAs: shown)
    }
    let end = order.status == "signed" ? (order.signedOn ?? today) : today
    let hasNotice = cards.contains { $0.kind == .notice_within_days }
    let apart = hasNotice && validAskedOn(order.askedOn, today: end) ? try? daysApart(order.askedOn, end) : nil
    return (results, apart)
  }
}
