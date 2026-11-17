import Foundation

/// The signed core of spec 6.8: a plain copy of every value the client saw and the PDF prints. Its canonical text
/// is hashed. Nothing here is read from the live records after Sign opens.
public struct SignedCore: Codable, Equatable, Sendable {
  public static let approvalText = "I approve the work, supplies, price change and days shown here."

  public var version = 2
  public var jobKey: String
  public var orderKey: String
  public var revisionKey: String
  public var displayLabel: String
  public var businessName: String
  public var jobName: String
  public var clientName: String
  public var siteAddress: String
  public var currency: Currency
  public var askedOn: String
  public var approvalText = SignedCore.approvalText
  public var workNotStartedDeclared = true
  public var lines: [Line]
  public var rates: Rates
  public var totals: Totals
  public var daysAdded: Int
  public var noteText: String
  public var signerName: String
  public var signedAtDevice: String
  public var signedZoneOffsetMinutes: Int
  public var strokesDigest: String

  public init(jobKey: String, orderKey: String, revisionKey: String, displayLabel: String, businessName: String, jobName: String,
              clientName: String, siteAddress: String, currency: Currency, askedOn: String, lines: [Line], rates: Rates,
              totals: Totals, daysAdded: Int, noteText: String, signerName: String, signedAtDevice: String,
              signedZoneOffsetMinutes: Int, strokesDigest: String) {
    self.jobKey = jobKey
    self.orderKey = orderKey
    self.revisionKey = revisionKey
    self.displayLabel = displayLabel
    self.businessName = businessName
    self.jobName = jobName
    self.clientName = clientName
    self.siteAddress = siteAddress
    self.currency = currency
    self.askedOn = askedOn
    self.lines = lines
    self.rates = rates
    self.totals = totals
    self.daysAdded = daysAdded
    self.noteText = noteText
    self.signerName = signerName
    self.signedAtDevice = signedAtDevice
    self.signedZoneOffsetMinutes = signedZoneOffsetMinutes
    self.strokesDigest = strokesDigest
  }

  /// Only the trades the lines use go into the signed copy of the rates.
  public static func ratesUsed(_ rates: Rates, by lines: [Line]) -> Rates {
    let used = Set(lines.map(\.trade.rawValue))
    var out = rates
    out.tradeRates = rates.tradeRates.filter { used.contains($0.key) }
    return out
  }

  public func canonical() throws -> String { try Canonical.canonicalJson(try Canonical.plain(self)) }

  public func hash() throws -> String { Canonical.sha256Hex(try canonical()) }

  /// The strokes as canonical text, hashed (spec 6.8 step 1).
  public static func strokesDigest(_ strokes: [Stroke]) throws -> String {
    Canonical.sha256Hex(try Canonical.canonicalJson(try Canonical.plain(strokes)))
  }

  /// What a saved order claims, to be checked against its signed core.
  public struct Claim: Sendable {
    public var signedCoreJson: String
    public var recordHash: String
    public var strokes: [Stroke]
    public var displayLabel: String
    public var signerName: String
    public var lines: [Line]
    public var totals: Totals

    public init(signedCoreJson: String, recordHash: String, strokes: [Stroke], displayLabel: String, signerName: String,
                lines: [Line], totals: Totals) {
      self.signedCoreJson = signedCoreJson
      self.recordHash = recordHash
      self.strokes = strokes
      self.displayLabel = displayLabel
      self.signerName = signerName
      self.lines = lines
      self.totals = totals
    }
  }

  /// Verify (spec 6.8): the stored text is canonical, equals what is rebuilt from it byte for byte, the strokes and
  /// the hash match, and the duplicated fields agree with the core. An integrity check, not proof of who signed.
  public static func verify(_ c: Claim) -> Bool {
    guard (try? Canonical.parseCanonical(c.signedCoreJson)) != nil,
          let core = try? JSONDecoder().decode(SignedCore.self, from: Data(c.signedCoreJson.utf8)),
          let rebuilt = try? core.canonical(), rebuilt == c.signedCoreJson,
          let digest = try? strokesDigest(c.strokes), digest == core.strokesDigest,
          Canonical.sha256Hex(c.signedCoreJson) == c.recordHash else { return false }
    return core.displayLabel == c.displayLabel && core.signerName == c.signerName && core.lines == c.lines && core.totals == c.totals
  }
}
