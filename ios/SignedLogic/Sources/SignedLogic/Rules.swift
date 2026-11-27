import Foundation

public struct HoursWords: Sendable {
  public let hourWords: [String]
  public let minuteWords: [String]
  public let perUnit: [String]
  public let numberWords: [String: Int]
  public let half: [String]
  public let creditPhrases: [String]
}

struct ScopeRepairs: Decodable, Sendable {
  let scopeCountStops: Set<String>
  let scopeCountNonItems: Set<String>
  let scopeCountDateWords: Set<String>
  let negation: String
  let scopeExclusion: String
}

/// The fixed tables of spec 4.1, read from the repo's `shared/rules/`. The same files drive the web and Android.
public struct Rules: Sendable {
  public let stopwords: Set<String>
  public let hours: HoursWords
  public let trades: [(id: String, label: String)]
  public let unitLabels: [String: String]
  public let allowList: [String]
  public let cloudModelList: [String]
  public let secondReaderModel: String
  public let cloudRegions: Set<String>
  /// Time words and filler words of `time-only.json`: a line made only of these is a time, not work (spec 5.2 step 6b).
  public let timeWords: Set<String>
  public let timeFiller: Set<String>
  let scopeRepairs: ScopeRepairs?
  let readRepairs: ReadRepairs
  /// Client words and supply words of `supplies-only.json` (spec 5.2 step 6c).
  public let clientWords: Set<String>
  public let supplyWords: Set<String>
  let noteConnectingWords: Set<String>
  let noteSupplyWords: Set<String>
  let noteInstallationWords: Set<String>

  public init(shared: URL) throws {
    func load(_ path: String) throws -> Any {
      try JSONSerialization.jsonObject(with: Data(contentsOf: shared.appending(path: "rules/\(path)")))
    }
    let repairFile = shared.appending(path: "rules/read-repairs.json")
    let repairs = FileManager.default.fileExists(atPath: repairFile.path) ? try Data(contentsOf: repairFile) : nil
    scopeRepairs = try repairs.map { try JSONDecoder().decode(ScopeRepairs.self, from: $0) }
    readRepairs = try ReadRepairs(repairs.map { try JSONSerialization.jsonObject(with: $0) as? [String: Any] ?? [:] } ?? [:])
    stopwords = Set(try load("stopwords.json") as! [String])
    let h = try load("hours-words.json") as! [String: Any]
    hours = HoursWords(
      hourWords: h["hourWords"] as! [String], minuteWords: h["minuteWords"] as! [String],
      perUnit: h["perUnit"] as! [String], numberWords: h["numberWords"] as! [String: Int],
      half: h["half"] as! [String], creditPhrases: h["creditPhrases"] as! [String])
    trades = (try load("trades.json") as! [[String: String]]).map { ($0["id"]!, $0["label"]!) }
    unitLabels = Dictionary(uniqueKeysWithValues: (try load("units.json") as! [[String: String]]).map { ($0["id"]!, $0["label"]!) })
    allowList = try load("allow-list.json") as! [String]
    let d = try load("model-defaults.json") as! [String: Any]
    cloudModelList = d["cloud_model_list"] as! [String]
    secondReaderModel = d["second_reader_model"] as! String
    let regions = try load("cloud-regions.json") as! [String: Any]
    cloudRegions = Set((regions["codes"] as! [String]).map { $0.lowercased() })
    let time = try load("time-only.json") as! [String: Any]
    timeWords = Set(time["timeWords"] as! [String])
    timeFiller = Set((time["fillerWords"] as! [String]) + Array(hours.numberWords.keys) + Array(stopwords))
    let supplies = try load("supplies-only.json") as! [String: Any]
    clientWords = Set(supplies["clientWords"] as! [String])
    supplyWords = Set(supplies["supplyWords"] as! [String])
    let note = try load("client-note-words.json") as! [String: [String]]
    noteConnectingWords = Set(note["connectingWords"]!)
    noteSupplyWords = Set(note["supplyWords"]!)
    noteInstallationWords = Set(note["installationWords"]!)
  }

  public func tradeLabel(_ id: String) -> String { trades.first { $0.id == id }?.label ?? id }
}
