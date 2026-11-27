import Foundation
import SignedLogic

/// The words of `shared/strings/en.json`, the same file the web and Android read. A missing key shows the key, so a
/// typo is plain to see and the key check catches it.
enum Words {
  static let table: [String: String] = {
    let local = [
      "block.qty": "Enter a quantity on line {n}.",
      "ledger.featureEmpty": "No calls for this feature yet.",
      "models.checkFailed": "Could not check for new settings. Try again.",
      "wgu.editUnavailable": "This request changed while you were editing. Close this sheet to see its current status.",
    ]
    guard let url = Bundle.main.url(forResource: "shared", withExtension: nil)?.appending(path: "strings/en.json"),
          let data = try? Data(contentsOf: url),
          let object = try? JSONSerialization.jsonObject(with: data) as? [String: String] else { return local }
    return local.merging(object) { _, shared in shared }
  }()
}

/// `T("home.title")` or `T("card.dropped", ["n": 2])`. Count forms like `{n|line|lines}` first, then each `{name}`.
func T(_ key: String, _ args: [String: Any] = [:]) -> String {
  fillWords(Words.table[key] ?? key, args.mapValues { "\($0)" })
}
