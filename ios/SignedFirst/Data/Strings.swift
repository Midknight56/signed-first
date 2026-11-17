import Foundation

/// The words of `shared/strings/en.json`, the same file the web and Android read. A missing key shows the key, so a
/// typo is plain to see and the key check catches it.
enum Words {
  static let table: [String: String] = {
    guard let url = Bundle.main.url(forResource: "shared", withExtension: nil)?.appending(path: "strings/en.json"),
          let data = try? Data(contentsOf: url),
          let object = try? JSONSerialization.jsonObject(with: data) as? [String: String] else { return [:] }
    return object
  }()
}

/// `T("home.title")` or `T("card.dropped", ["n": 2])`. Each `{name}` is replaced.
func T(_ key: String, _ args: [String: Any] = [:]) -> String {
  var out = Words.table[key] ?? key
  for (name, value) in args { out = out.replacingOccurrences(of: "{\(name)}", with: "\(value)") }
  return out
}
