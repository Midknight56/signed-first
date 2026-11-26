import Foundation
import SignedLogic

typealias Unit = SignedLogic.Unit
typealias Material = SignedLogic.Material

// The record shapes of spec 4.3. Each one is checked with the kit schema guard against `shared/schemas` before it
// is written. An `id` is the record's key in the store and is never part of the JSON.

nonisolated protocol Record: Codable, Identifiable {
  var id: String { get set }
}

nonisolated struct BusinessRecord: Codable, Equatable {
  var schemaVersion = 1
  var businessName: String
  var currency: Currency
  var taxLabel: String
  var taxBp: Int
  var markupBp: Int
  var tradeRates: [String: Int]
  var usedReadyWorkspace: Bool?
  var createdAt: String
  var updatedAt: String

  var rates: Rates { Rates(currency: currency, taxLabel: taxLabel, taxBp: taxBp, markupBp: markupBp, tradeRates: tradeRates) }
}

nonisolated struct PriceBookRecord: Record, Equatable {
  var id = ""
  var schemaVersion = 1
  var kind: ItemKind
  var currency: Currency
  var name: String
  var aliases: [String]?
  var trade: Trade?
  var unit: Unit
  var minutesPerUnit: Int?
  var unitPriceCents: Int
  var clientCanSupply: Bool?
  var confirmed: Bool
  var order: Int
  var createdAt: String
  var updatedAt: String

  enum CodingKeys: String, CodingKey {
    case schemaVersion, kind, currency, name, aliases, trade, unit, minutesPerUnit, unitPriceCents, clientCanSupply
    case confirmed, order, createdAt, updatedAt
  }

  var item: PriceItem {
    PriceItem(id: id, kind: kind, name: name, aliases: aliases, trade: trade, unit: unit, minutesPerUnit: minutesPerUnit,
              unitPriceCents: unitPriceCents, currency: currency, clientCanSupply: clientCanSupply, confirmed: confirmed)
  }
}

nonisolated enum JobStatus: String, Codable { case open, closed, deleted }

nonisolated struct Rollup: Codable, Equatable {
  var signedCount: Int
  var signedTotalCents: Int
  var signedDays: Int
  var draftCount: Int
}

nonisolated enum SourceTag: String, Codable { case ON_DEVICE, IN_CLOUD, UNKNOWN, APP }

nonisolated struct JobSummaryRecord: Codable, Equatable {
  var text: String
  var source: SourceTag
  var model: String?
  var at: String
}

nonisolated struct JobRecord: Record, Equatable {
  var id = ""
  var schemaVersion = 1
  var jobKey: String
  var currency: Currency
  var name: String
  var clientName: String?
  var siteAddress: String?
  var clientContact: String?
  var contractCents: Int?
  var status: JobStatus = .open
  var draftRevision = 0
  var nextNumber = 1
  var rollup: Rollup?
  var summary: JobSummaryRecord?
  var createdAt: String
  var updatedAt: String

  enum CodingKeys: String, CodingKey {
    case schemaVersion, jobKey, currency, name, clientName, siteAddress, clientContact, contractCents, status
    case draftRevision, nextNumber, rollup, summary, createdAt, updatedAt
  }
}

nonisolated enum OrderStatus: String, Codable { case draft, signed, declined, void }
nonisolated enum DraftSource: String, Codable { case ON_DEVICE, IN_CLOUD, UNKNOWN, HAND, WAITING }
nonisolated enum IntroSource: String, Codable { case ON_DEVICE, APP, TYPED }

nonisolated struct NoteRecord: Codable, Equatable {
  var intro: String
  var introSource: IntroSource
  var model: String?
  var text: String
}

nonisolated enum ReaderStatus: String, Codable { case off, waiting, agrees, missed, seen, failed, unavailable }

nonisolated struct MissedRecord: Codable, Equatable {
  var item: String
  var quote: String
}

nonisolated struct SecondReaderRecord: Codable, Equatable {
  var status: ReaderStatus
  var forRevision: Int?
  var missed: [MissedRecord]?
  var dropped: Int?
  var model: String?
  var at: String?
}

nonisolated struct ClauseCheckItem: Codable, Equatable {
  var kind: ClauseKind
  var quote: String
  var days: Int?
  var met: Met
}

nonisolated struct SignatureRecord: Codable, Equatable {
  var signerName: String
  var method = "drawn"
  var strokes: [Stroke]
  var aspectMilli = 3000
  var signedAtDevice: String
  var signedZoneOffsetMinutes: Int
  var signal: String
  var platform = "ios"
  var strokesDigest: String
  var recordHash: String
}

nonisolated struct OrderRecord: Record, Equatable {
  var id = ""
  var jobId = ""
  var schemaVersion = 1
  var orderKey: String
  var number: Int
  var displayLabel: String
  var status: OrderStatus = .draft
  var ask: String
  var askScrubbed: String?
  var askedOn: String
  var draftSource: DraftSource?
  var draftModel: String?
  var droppedLines: [String]?
  /// Lines a content check left out, with the reason (spec 5.2 steps 6b and 6c).
  var leftOut: [Checks.LeftOut]?
  var draftRevision = 0
  var detailsApprovedRevision = -1
  var lines: [Line] = []
  var rates: Rates
  var totals: Totals
  var daysAdded = 0
  var note: NoteRecord?
  var secondReader: SecondReaderRecord?
  var clauseCheck: [ClauseCheckItem]?
  var signature: SignatureRecord?
  var evidenceVersion: Int?
  var signedCoreJson: String?
  var signedAtServer: String?
  var declinedAtDevice: String?
  var voidReason: String?
  var voidedAtDevice: String?
  var replacedBy: String?
  var revisionOf: String?
  var createdAt: String
  var updatedAt: String

  var hasBlankQuantity: Bool { lines.contains(where: \.hasBlankQuantity) }

  enum CodingKeys: String, CodingKey {
    case schemaVersion, orderKey, number, displayLabel, status, ask, askScrubbed, askedOn, draftSource, draftModel
    case droppedLines, leftOut, draftRevision, detailsApprovedRevision, lines, rates, totals, daysAdded, note, secondReader
    case clauseCheck, signature, evidenceVersion, signedCoreJson, signedAtServer, declinedAtDevice, voidReason
    case voidedAtDevice, replacedBy, revisionOf, createdAt, updatedAt
  }
}

nonisolated enum ClauseStatus: String, Codable { case none, waiting, read, failed }

nonisolated struct ClauseRecord: Codable, Equatable {
  var schemaVersion = 1
  var text: String
  var cards: [ClauseCard]
  var dropped: Int?
  var removed: Int?
  var draftRevision = 0
  var reviewedRevision = -1
  var status: ClauseStatus = .none
  var source: SourceTag?
  var model: String?
  var readAt: String?
  var updatedAt: String
}

nonisolated enum Theme: String, Codable { case A, B, C }

nonisolated struct Preferences: Codable, Equatable {
  var version = 1
  var tourDone = false
  var coachCount = 0
  var exampleCount = 0
  var useCloud = true
  var deviceId: String
  var theme: Theme = .A
  var cloudPolicyVersion = 1
  var standingConsent: [String] = []
  var adultConfirmed: Bool?
  var lastRemoteConfigFetch: String?
}

nonisolated enum JournalState: String, Codable { case local, pending, synced, conflict, failed }
nonisolated enum JournalKind: String, Codable { case sign, replace, void }

nonisolated struct JournalEntry: Record, Equatable {
  var id = ""
  var version = 1
  var uid: String
  var operationId: String
  var kind: JournalKind
  var target: String
  var documentJson: String
  var digest: String
  var state: JournalState
  var createdAt: String

  enum CodingKeys: String, CodingKey { case version, uid, operationId, kind, target, documentJson, digest, state, createdAt }
}

nonisolated enum Ids {
  private static let alphabet = Array("ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789")

  /// A random 20 character id (the Firestore auto id shape), made on the device so a record can be made with no signal.
  static func make() -> String { String((0..<20).map { _ in alphabet.randomElement()! }) }
}

nonisolated enum Dates {
  static func stamp(_ date: Date = Date()) -> String {
    let f = ISO8601DateFormatter()
    f.formatOptions = [.withInternetDateTime]
    return f.string(from: date)
  }

  /// Local time with its offset, for example 2026-11-17T14:14:09-05:00.
  static func deviceStamp(_ date: Date = Date(), zone: TimeZone = .current) -> (iso: String, offsetMinutes: Int) {
    let f = ISO8601DateFormatter()
    f.formatOptions = [.withInternetDateTime]
    f.timeZone = zone
    var iso = f.string(from: date)
    let offset = zone.secondsFromGMT(for: date) / 60
    if iso.hasSuffix("Z") {
      iso = String(iso.dropLast()) + "+00:00"
    }
    return (iso, offset)
  }

  /// YYYY-MM-DD in the device's zone.
  static func today(_ date: Date = Date(), zone: TimeZone = .current) -> String {
    var cal = Calendar(identifier: .gregorian)
    cal.timeZone = zone
    let c = cal.dateComponents([.year, .month, .day], from: date)
    return String(format: "%04d-%02d-%02d", c.year!, c.month!, c.day!)
  }
}
