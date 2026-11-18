import Foundation
import Testing
@testable import SignedLogic

/// A small schema checker over the real shared schema files, for the keywords those three schemas use. The app's
/// own tests run the same answers through the kit's `SchemaGuard`.
struct FileSchema: AnswerSchema {
  func load(_ file: String) -> [String: Any] {
    let data = try! Data(contentsOf: sharedURL.appending(path: "schemas/\(file)"))
    return try! JSONSerialization.jsonObject(with: data) as! [String: Any]
  }

  func issues(_ value: Any, _ schema: [String: Any], _ path: String) -> [String] {
    var out: [String] = []
    if let type = schema["type"] as? String {
      switch (type, value) {
      case ("object", is [String: Any]), ("array", is [Any]), ("string", is String), ("boolean", is Bool): break
      case ("number", is NSNumber), ("integer", is NSNumber): break
      default: return ["\(path) is not \(type)"]
      }
    }
    if let options = schema["enum"] as? [String], !options.contains(value as? String ?? "") { out.append("\(path) is not an allowed value") }
    if let text = value as? String, let min = schema["minLength"] as? Int, text.count < min { out.append("\(path) shorter than \(min)") }
    if let n = value as? NSNumber, let min = schema["exclusiveMinimum"] as? Double, n.doubleValue <= min { out.append("\(path) must be above \(min)") }
    if let list = value as? [Any] {
      if let max = schema["maxItems"] as? Int, list.count > max { out.append("\(path) more than \(max) items") }
      if let item = schema["items"] as? [String: Any] {
        for (i, v) in list.enumerated() { out += issues(v, item, "\(path)[\(i)]") }
      }
    }
    if let obj = value as? [String: Any], let props = schema["properties"] as? [String: Any] {
      for name in (schema["required"] as? [String]) ?? [] where obj[name] == nil { out.append("\(path).\(name) is required") }
      for (k, v) in obj {
        if let sub = props[k] as? [String: Any] { out += issues(v, sub, "\(path).\(k)") } else if schema["additionalProperties"] as? Bool == false {
          out.append("\(path).\(k) is not allowed")
        }
      }
    }
    return out
  }

  func check(_ schema: String, _ value: Any) -> Bool { issues(value, load(schema), "").isEmpty }

  func firstIssue(_ schema: String, _ value: Any) -> String? {
    issues(value, load(schema), "").first.map { $0.trimmingCharacters(in: CharacterSet(charactersIn: ".")) }
  }
}

/// An answer that breaks its schema is refused whole: no rows are kept, and the rule text names the broken field.
struct RefuseWholeTests {
  let checks = Checks(schema: FileSchema(), rules: rules)

  let goodLine = #"{"work":"Add pot lights","source":"add two pot lights","trade":"electrical","qty":2,"unit":"each","credit":false,"materials":[]}"#
  let badLine = #"{"work":"Move the outlet","source":"move the outlet","trade":"electrical","qty":-1,"unit":"each","credit":false,"materials":[]}"#
  let ask = "add two pot lights in the hall and move the outlet by the door"

  func ctx() -> Checks.ScopeContext { Checks.ScopeContext(askScrubbed: ask, tradesWithRate: [.electrical], book: w1Book(), currency: .CAD) }

  @Test func scopeDraftWithOneBadRowFailsWhole() {
    let out = checks.scopeDraft(#"{"lines":[\#(goodLine),\#(badLine)]}"#, ctx())
    #expect(out.failed)
    #expect(out.lines.isEmpty)
    #expect(out.rule?.hasPrefix("keep to the limits: ") == true)
    #expect(out.rule?.contains("lines[1].qty") == true)
  }

  @Test func scopeDraftWithTooManyLinesFailsWhole() {
    let out = checks.scopeDraft(#"{"lines":[\#(Array(repeating: goodLine, count: 7).joined(separator: ","))]}"#, ctx())
    #expect(out.failed && out.lines.isEmpty)
    #expect(out.rule == "keep to the limits: lines more than 6 items")
  }

  @Test func scopeDraftStillIgnoresTheModelsHours() {
    let withHours = goodLine.replacingOccurrences(of: #""credit""#, with: #""hours":"many","days":"x","credit""#)
    let out = checks.scopeDraft(#"{"lines":[\#(withHours)]}"#, ctx())
    #expect(!out.failed && out.lines.count == 1)
  }

  @Test func scopeDraftWithAGoodAnswerStillDropsAnUngroundedQuote() {
    let ungrounded = goodLine.replacingOccurrences(of: "add two pot lights", with: "paint the roof")
    let out = checks.scopeDraft(#"{"lines":[\#(goodLine),\#(ungrounded)]}"#, ctx())
    #expect(!out.failed && out.lines.count == 1 && out.dropped == 1)
    // The dropped row is kept for the card's "1 line left out" sheet, never dropped silently.
    #expect(out.droppedLines == ["Add pot lights"])
  }

  func readerCtx() -> Checks.ReaderContext { Checks.ReaderContext(askScrubbed: ask, lines: [], book: w1Book(), currency: .CAD) }

  @Test func secondReaderWithOneBadRowFailsWhole() {
    let raw = #"{"missed":[{"item":"Outlet","quote":"move the outlet by the door"},{"item":"","quote":"add two pot lights"}]}"#
    let out = checks.secondReader(raw, readerCtx())
    #expect(out.failed)
    #expect(out.missed.isEmpty)
    #expect(out.rule?.hasPrefix("keep to the limits: ") == true && out.rule?.contains("missed[1].item") == true)
  }

  @Test func secondReaderWithAGoodAnswerStillDropsAnUngroundedQuote() {
    let raw = #"{"missed":[{"item":"Outlet","quote":"move the outlet by the door"},{"item":"Roof","quote":"paint the roof"}]}"#
    let out = checks.secondReader(raw, readerCtx())
    #expect(!out.failed && out.missed.count == 1 && out.dropped == 1)
  }

  let clause = "The contractor needs a written order. Notice within 7 days."

  @Test func clauseCardsWithOneBadRowFailsWhole() {
    let raw = #"{"cards":[{"kind":"written_order","quote":"needs a written order"},{"kind":"made_up","quote":"Notice within 7 days"}]}"#
    let out = checks.clauseCards(raw, clause: clause)
    #expect(out.failed)
    #expect(out.cards.isEmpty)
    #expect(out.rule?.hasPrefix("keep to the limits: ") == true && out.rule?.contains("cards[1].kind") == true)
  }

  @Test func clauseCardsWithAGoodAnswerStillDropsAnUngroundedQuote() {
    let raw = #"{"cards":[{"kind":"written_order","quote":"needs a written order"},{"kind":"price_stated","quote":"a price nobody wrote"}]}"#
    let out = checks.clauseCards(raw, clause: clause)
    #expect(!out.failed && out.cards.count == 1 && out.dropped == 1)
  }
}
