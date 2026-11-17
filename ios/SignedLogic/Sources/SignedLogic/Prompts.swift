import Foundation

public enum PromptFeature: String, Sendable, CaseIterable {
  case client_line, scope_draft, scope_draft_tools, client_summary, second_reader, clause_cards, job_summary
}

/// What a prompt may hold. There is no field for a client, a job, a signature or a price book.
public struct PromptFacts: Sendable {
  public var ask: String?
  public var trades: [String]
  public var works: [String]
  public var lineRows: [(work: String, source: String)]
  public var clause: String?
  /// A0 only: the pasted line. It is never sent off the device.
  public var line: String?

  public init(ask: String? = nil, trades: [String] = [], works: [String] = [], lineRows: [(work: String, source: String)] = [],
              clause: String? = nil, line: String? = nil) {
    self.ask = ask
    self.trades = trades
    self.works = works
    self.lineRows = lineRows
    self.clause = clause
    self.line = line
  }
}

public struct BuiltPrompt: Sendable {
  public var feature: PromptFeature
  public var instructions: String
  public var input: String
  public var text: String { instructions + input }
}

/// The only code that makes text for a model (spec 6.4).
public struct Prompts: Sendable {
  public static let jobSummaryMaxOrders = 20
  public static let jobSummaryWorksChars = 120
  private let templates: [PromptFeature: String]
  private static let userFields = Rx(#"\{\{(ASK|WORKS|CLAUSE|LINE)\}\}"#)
  private static let anyField = Rx(#"\{\{([A-Z_]+)\}\}"#)

  public init(shared: URL) throws {
    var t: [PromptFeature: String] = [:]
    for f in PromptFeature.allCases {
      t[f] = try String(contentsOf: shared.appending(path: "prompts/\(f.rawValue).txt"), encoding: .utf8)
    }
    templates = t
  }

  /// Splits a template where the user's own words start (the label line before the first user field).
  static func split(_ template: String) -> (instructions: String, input: String) {
    let lines = template.components(separatedBy: "\n")
    guard var at = lines.firstIndex(where: userFields.test) else { return (template, "") }
    if at > 0, Text.trim(lines[at - 1]).hasSuffix(":") { at -= 1 }
    return (lines[..<at].joined(separator: "\n") + "\n", lines[at...].joined(separator: "\n"))
  }

  static func fill(_ s: String, _ values: [String: String]) -> String {
    var out = ""
    var last = s.startIndex
    for m in anyField.matches(s) {
      let whole = Range(m.range, in: s)!
      let key = String(s[Range(m.range(at: 1), in: s)!])
      out += s[last..<whole.lowerBound]
      out += values[key] ?? "{{\(key)}}"
      last = whole.upperBound
    }
    return out + s[last...]
  }

  public func build(_ feature: PromptFeature, _ f: PromptFacts) -> BuiltPrompt {
    let trades = f.trades.joined(separator: ", ")
    if feature == .scope_draft_tools {
      let instructions = templates[feature]!
      let input = "Here is the contractor's note. Call price_line once for each piece of work in it.\nTrades: \(trades)\nNote:\n\"\"\"\(f.ask ?? "")\"\"\"\n"
      return BuiltPrompt(feature: feature, instructions: instructions, input: input)
    }
    let works: [String]
    switch feature {
    case .job_summary:
      works = f.works.prefix(Self.jobSummaryMaxOrders).map { "- " + String($0.unicodeScalars.prefix(Self.jobSummaryWorksChars)) }
    case .second_reader: works = f.lineRows.map { "- \($0.work) (from: \"\($0.source)\")" }
    default: works = f.works.map { "- \($0)" }
    }
    let values = ["TRADE_IDS": trades, "ASK": f.ask ?? "", "WORKS": works.joined(separator: "\n"), "CLAUSE": f.clause ?? "", "LINE": f.line ?? ""]
    let parts = Self.split(templates[feature]!)
    return BuiltPrompt(feature: feature, instructions: Self.fill(parts.instructions, values), input: Self.fill(parts.input, values))
  }

  /// The app's planning estimate of tokens (spec 5.0); not a bound.
  public static func estimateTokens(_ text: String) -> Int { Int((Double(text.utf16.count) / 3).rounded(.up)) }
}

public enum EnvelopeFeature: String, Codable, Sendable { case scope_draft, second_reader, clause_cards, job_summary }

/// The exact request a person agrees to before any call that may reach the cloud (spec 16 C2).
public struct RequestEnvelope: Codable, Equatable, Sendable {
  public var version = 1
  public var feature: EnvelopeFeature
  public var instructions: String
  public var input: String
  public var outputSchemaId: String
  public var models: [String]
  public var targetRevision: Int
  public var consentVersion = 1

  /// UTF-8 bytes of the words that go up.
  public var bytes: Int { (instructions + input).utf8.count }
}

public extension Prompts {
  enum EnvelopeError: Error { case neverGoesToTheCloud }

  func envelope(_ p: BuiltPrompt, models: [String], targetRevision: Int) throws -> RequestEnvelope {
    guard let feature = EnvelopeFeature(rawValue: p.feature.rawValue) else { throw EnvelopeError.neverGoesToTheCloud }
    let schema: [EnvelopeFeature: String] = [
      .scope_draft: "scope-draft.schema.json", .second_reader: "second-reader.schema.json",
      .clause_cards: "clause-cards.schema.json", .job_summary: "plain-text",
    ]
    return RequestEnvelope(feature: feature, instructions: p.instructions, input: p.input, outputSchemaId: schema[feature]!,
                           models: models, targetRevision: targetRevision)
  }
}
