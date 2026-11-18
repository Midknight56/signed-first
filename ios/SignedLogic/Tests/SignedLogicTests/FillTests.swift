import Foundation
import SignedLogic
import Testing

struct FillTests {
  @Test func countFormTakesOneOnlyForExactlyOne() {
    #expect(fillWords("{n} {n|draft|drafts}", ["n": "0"]) == "0 drafts")
    #expect(fillWords("{n} {n|draft|drafts}", ["n": "1"]) == "1 draft")
    #expect(fillWords("{n} {n|draft|drafts}", ["n": "2"]) == "2 drafts")
  }

  @Test func plainNamesAndMissingValues() {
    #expect(fillWords("{delta}, {days}", ["delta": "+$5.00", "days": "+1 day"]) == "+$5.00, +1 day")
    #expect(fillWords("{n} {n|line|lines}", [:]) == "{n} {n|line|lines}")
    #expect(fillWords("costs $1 {x}", ["x": "$2"]) == "costs $1 $2")
  }

  @Test func theSharedFileFillsWithNoBracesLeft() throws {
    let data = try Data(contentsOf: sharedURL.appending(path: "strings/en.json"))
    let table = try JSONSerialization.jsonObject(with: data) as! [String: String]
    let counted = table.filter { $0.value.contains("|") }
    #expect(counted.count >= 10)
    for (key, value) in counted {
      let names = Set(value.matches(of: /\{(\w+)/).map { String($0.1) })
      let vars = Dictionary(uniqueKeysWithValues: names.map { ($0, "2") })
      let out = fillWords(value, vars)
      #expect(!out.contains("{") && !out.contains("|"), "\(key): \(out)")
    }
    #expect(fillWords(table["card.dropped"]!, ["n": "1"]) == "1 line left out. It was not in your words.")
  }
}
