import Foundation
import SignedLogic

/// The repo's `shared/` folder, found from this file's place in the tree.
let sharedURL = URL(fileURLWithPath: #filePath)
  .deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()
  .deletingLastPathComponent().deletingLastPathComponent().appending(path: "shared")

let rules = try! Rules(shared: sharedURL)

func fixture(_ name: String) -> [String: Any] {
  let data = try! Data(contentsOf: sharedURL.appending(path: "fixtures/\(name)"))
  return try! JSONSerialization.jsonObject(with: data) as! [String: Any]
}

typealias Row = [String: Any]

func rows(_ file: String, _ key: String) -> [Row] { fixture(file)[key] as! [Row] }

func decode<T: Decodable>(_ any: Any, as type: T.Type = T.self) -> T {
  let data = try! JSONSerialization.data(withJSONObject: any, options: [.fragmentsAllowed])
  return try! JSONDecoder().decode(type, from: data)
}

/// The W1 price book, in CAD and confirmed, as the web tests read it.
func w1Book() -> [PriceItem] {
  let w1 = fixture("workspace.w1.json")
  return (w1["priceBook"] as! [Row]).map {
    var item: PriceItem = decode($0)
    item.currency = .CAD
    item.confirmed = true
    return item
  }
}

func ratesOf(_ r: Row, currency: Currency = .CAD) -> Rates {
  Rates(currency: currency, taxLabel: "Tax", taxBp: r["taxBp"] as! Int, markupBp: r["markupBp"] as! Int,
        tradeRates: r["tradeRates"] as! [String: Int])
}

/// A line from a fixture row, with the fields a row may leave out filled the way the web tests fill them.
func fullLine(_ row: Row) -> Line {
  var r = row
  r["id"] = r["id"] ?? "l1"
  r["work"] = r["work"] ?? "w"
  r["source"] = r["source"] ?? ""
  r["unit"] = r["unit"] ?? "each"
  r["needs"] = r["needs"] ?? []
  return decode(r)
}
