import Foundation

public struct HoursWords: Sendable {
  public let hourWords: [String]
  public let minuteWords: [String]
  public let perUnit: [String]
  public let numberWords: [String: Int]
  public let half: [String]
  public let creditPhrases: [String]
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

  public init(shared: URL) throws {
    func load(_ path: String) throws -> Any {
      try JSONSerialization.jsonObject(with: Data(contentsOf: shared.appending(path: "rules/\(path)")))
    }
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
  }

  public func tradeLabel(_ id: String) -> String { trades.first { $0.id == id }?.label ?? id }
}
