import CoreFoundation
import Foundation

/// What the checks need from a schema checker. The app gives the kit's `SchemaGuard` behind it; the logic package
/// stays free of the kit.
public protocol AnswerSchema: Sendable {
  /// True when the whole value passes the named schema file.
  func check(_ schema: String, _ value: Any) -> Bool
  /// Nil when the whole value passes the named schema file. Otherwise the first broken field and limit in plain
  /// words, such as "lines more than 8 items". An answer that breaks its schema is refused whole.
  func firstIssue(_ schema: String, _ value: Any) -> String?
}

/// Plain code checks on every model answer (spec 5.1 to 5.6). The model never sets a price.
public struct Checks: Sendable {
  public static let maxLinesKept = 6
  public static let maxDays = 60
  public static let codeSummaryIntro = "These are the signed changes on this job."
  public static let summaryMax = 900
  static let summaryTail = "See the ledger export for every change."

  let schema: any AnswerSchema
  let matcher: Matcher
  let hours: HourReader
  let numberWords: [String: Int]
  private let timeWords: Set<String>
  private let timeFiller: Set<String>
  private let clientWords: Set<String>
  private let supplyWords: Set<String>
  private let dayStatement: Rx
  private let noteConnectingWords: Set<String>
  private let noteSupplyWords: Set<String>
  private let noteInstallationWords: Set<String>
  private let scopeNegation: Rx?
  private let scopeExclusion: Rx?
  private let plainModelText: @Sendable (String) -> String

  public init(schema: any AnswerSchema, rules: Rules, plainModelText: @escaping @Sendable (String) -> String = { $0 }) {
    self.schema = schema
    matcher = Matcher(rules: rules)
    hours = HourReader(rules: rules)
    numberWords = rules.hours.numberWords
    timeWords = rules.timeWords
    timeFiller = rules.timeFiller
    clientWords = rules.clientWords
    supplyWords = rules.supplyWords
    noteConnectingWords = rules.noteConnectingWords
    noteSupplyWords = rules.noteSupplyWords
    noteInstallationWords = rules.noteInstallationWords
    scopeNegation = rules.scopeRepairs.map { Rx($0.negation, caseBlind: true) }
    scopeExclusion = rules.scopeRepairs.map { Rx($0.scopeExclusion, caseBlind: true) }
    self.plainModelText = plainModelText
    let words = rules.hours.numberWords.keys.sorted { $0.count > $1.count }.map(Text.escapeRegExp).joined(separator: "|")
    dayStatement = Rx("(?<![\\p{L}\\p{N}])(?:([0-9]{1,2})|(\(words)|a|an))\\s+(?:more\\s+|extra\\s+)?days?(?![\\p{L}\\p{N}])", caseBlind: true)
  }

  /// A model answer as plain JSON: the text trimmed, a code fence removed, then parsed. Nil when it is not JSON.
  public static func parse(_ raw: String) -> Any? {
    var t = Text.trim(raw)
    if t.hasPrefix("```") {
      t = Text.trim(String(t.dropFirst(3)))
      if t.lowercased().hasPrefix("json") { t = String(t.dropFirst(4)) }
    }
    if t.hasSuffix("```") { t = String(t.dropLast(3)) }
    return try? JSONSerialization.jsonObject(with: Data(Text.trim(t).utf8), options: [.fragmentsAllowed])
  }

  static func quoteOk(_ hay: String, _ q: String) -> Bool { Text.count(Scrub.normQuote(q)) >= 3 && Scrub.quotePasses(hay, q) }

  // MARK: A1

  public struct ScopeContext: Sendable {
    public var askScrubbed: String
    public var tradesWithRate: [Trade]
    public var book: [PriceItem]
    public var currency: Currency

    public init(askScrubbed: String, tradesWithRate: [Trade], book: [PriceItem], currency: Currency) {
      self.askScrubbed = askScrubbed
      self.tradesWithRate = tradesWithRate
      self.book = book
      self.currency = currency
    }
  }

  /// A line a content check left out, shown with its own words and the reason (spec 5.2 steps 6b and 6c).
  /// time: the work was only a time. repeat: its source is a material of line `line`. supplies: it only says the
  /// client supplies something.
  public struct LeftOut: Codable, Equatable, Sendable {
    public enum Why: String, Codable, Sendable { case time, `repeat`, supplies }
    public var work: String
    public var why: Why
    public var line: Int?

    public init(work: String, why: Why, line: Int? = nil) {
      self.work = work
      self.why = why
      self.line = line
    }
  }

  public struct ScopeResult: Equatable, Sendable {
    public var failed: Bool
    /// The rule the answer broke when `failed` is true because of its schema. The retry line names it.
    public var rule: String?
    public var lines: [Line]
    public var dropped: Int
    public var droppedLines: [String]
    public var leftOut: [LeftOut]
    public var daysAdded: Int
  }

  private static func tokens(_ s: String) -> [String] {
    s.lowercased().split(whereSeparator: { !($0.isASCII && ($0.isLetter || $0.isNumber)) }).map(String.init)
  }

  private static func isNumber(_ t: String) -> Bool { !t.isEmpty && t.allSatisfy { $0.isASCII && $0.isNumber } }

  private static func stem(_ t: String) -> [UInt16] {
    if t.utf16.count > 3, t.unicodeScalars.last == "s", t.unicodeScalars.dropLast().last != "s" {
      return Array(t.utf16.dropLast())
    }
    return Array(t.utf16)
  }

  /// True when the work words name only a time: at least one time word, and nothing else but numbers and filler.
  public func isTimeOnly(_ work: String) -> Bool {
    let toks = Self.tokens(work)
    if !toks.contains(where: { timeWords.contains($0) }) { return false }
    return toks.allSatisfy { timeWords.contains($0) || timeFiller.contains($0) || Self.isNumber($0) }
  }

  private static let timeLabourTotal = Rx(#"\s+(?:labou?r\s+total|total\s+labou?r)$"#, caseBlind: true)
  private static let scopeClause = Rx(#";|[.!?](?![0-9])|[\r\n]+"#)

  private func plainWork(_ raw: String) -> String {
    let work = Text.trim(plainModelText(raw))
    return work.isEmpty ? raw : work
  }

  private func timeOnlyWork(_ row: Any) -> String? {
    guard let raw = (row as? [String: Any])?["work"] as? String else { return nil }
    let work = plainWork(raw)
    return isTimeOnly(Self.timeLabourTotal.replace(work, with: "")) ? work : nil
  }

  private func dropsScopeNegation(work: String, source: String) -> Bool {
    guard let scopeNegation, let scopeExclusion else { return false }
    func negations(_ text: String) -> [String] {
      scopeNegation.values(in: text.lowercased()).map { $0 == "no" || $0 == "except" ? $0 : "not" }
    }
    let names = thingWords(work)
    let parts = Self.scopeClause.replace(source, with: "\u{0}").components(separatedBy: "\u{0}")
    let matches = parts.filter { names.isSubset(of: thingWords($0)) }
    let relevant = matches.isEmpty ? parts : parts.filter { matches.contains($0) || scopeExclusion.test($0) }
    var kept = negations(work)
    for word in negations(relevant.joined(separator: "\n")) {
      guard let index = kept.firstIndex(of: word) else { return true }
      kept.remove(at: index)
    }
    return false
  }

  /// True when the source says the client supplies something (a client word and a supply word).
  public func isSuppliesStatement(_ source: String) -> Bool {
    // Every part of the source (split at , ; .) must be one: a source that also names other work stays.
    let parts = source.split(whereSeparator: { ",;.".contains($0) }).map { Self.tokens(String($0)) }.filter { !$0.isEmpty }
    return !parts.isEmpty && parts.allSatisfy { t in t.contains { clientWords.contains($0) } && t.contains { supplyWords.contains($0) } }
  }

  /// The words of a source that name a thing: no stopwords, numbers, client words or supply words.
  private func thingWords(_ source: String) -> Set<[UInt16]> {
    Set(Self.tokens(source).filter { !timeFiller.contains($0) && !Self.isNumber($0) && !clientWords.contains($0) && !supplyWords.contains($0) }.map(Self.stem))
  }

  /// Sum of the distinct day statements in the ask, at most 60 (spec 5.2 step 9).
  public func daysInAsk(_ ask: String) -> Int {
    var total = 0
    for m in dayStatement.matches(ask) {
      let digits = Range(m.range(at: 1), in: ask).map { String(ask[$0]) }
      let word = Range(m.range(at: 2), in: ask).map { String(ask[$0]).lowercased() }
      total += digits.flatMap(Int.init) ?? (word.flatMap { numberWords[$0] } ?? 1)
    }
    return min(Self.maxDays, total)
  }

  /// The rule text for an answer that breaks its schema, or nil when the whole answer passes.
  private func schemaRule(_ file: String, _ object: [String: Any]) -> String? {
    schema.firstIssue(file, object).map { "keep to the limits: \($0)" }
  }

  private func buildMaterial(_ m: [String: Any], source: String, workQty: Int?, context: ScopeContext) -> Material? {
    let supplies = (m["clientSupplies"] as? Bool) ?? false
    guard let name = m["name"] as? String, let qty = (m["qty"] as? NSNumber)?.doubleValue,
          let unit = (m["unit"] as? String).flatMap(Unit.init),
          let qtyMilli = supplies && qty == 0 ? 0 : Num.parseQtyMilli(qty) else { return nil }
    let hit = matcher.match(name, items: context.book, query: MatchQuery(kind: .material, currency: context.currency, unit: unit)).item
    var out = Material(name: name, qtyMilli: qtyMilli, unit: unit, clientSupplies: supplies, itemId: hit?.id, priceFrom: .none)
    if supplies {
      out.priceFrom = .client
      out.qtyMilli = matcher.materialQuantity(in: context.askScrubbed, source: source, workQty: workQty,
                                             names: [name] + (hit?.aliases ?? []), modelQty: qtyMilli)
    } else if let hit {
      out.priceFrom = .book
      out.unitPriceCents = hit.unitPriceCents
    }
    return out
  }

  public func scopeDraft(_ raw: String, _ ctx: ScopeContext, allowsUncountedClientMaterials: Bool = false) -> ScopeResult {
    let fail = ScopeResult(failed: true, rule: nil, lines: [], dropped: 0, droppedLines: [], leftOut: [], daysAdded: 0)
    guard let obj = Self.parse(raw) as? [String: Any], let rawLines = obj["lines"] as? [Any] else { return fail }
    // The model's hours are never used as given (step 7), so a bad value there cannot cost the line.
    let workRows = rawLines.count <= Self.maxLinesKept ? rawLines.filter { timeOnlyWork($0) == nil } : rawLines
    let cleaned: [String: Any] = ["lines": workRows.map { l -> Any in
      guard var d = l as? [String: Any] else { return l }
      d.removeValue(forKey: "hours")
      d.removeValue(forKey: "days")
      if allowsUncountedClientMaterials, let materials = d["materials"] as? [[String: Any]] {
        // The native tool accepts zero. The shared model reply schema expects a positive count.
        // Use the original value for the count check after the schema passes.
        d["materials"] = materials.map { material in
          guard material["clientSupplies"] as? Bool == true,
                let qty = material["qty"] as? NSNumber, qty.doubleValue == 0,
                CFGetTypeID(qty) != CFBooleanGetTypeID() else { return material }
          var material = material
          material["qty"] = 1
          return material
        }
      }
      return d
    }]
    if let rule = schemaRule("scope-draft.schema.json", cleaned) {
      return ScopeResult(failed: true, rule: rule, lines: [], dropped: 0, droppedLines: [], leftOut: [], daysAdded: 0)
    }
    var dropped = 0
    var droppedLines: [String] = []
    var left: [(out: LeftOut, at: Int)] = []
    var at: [Int] = []
    var seen = Set<String>()
    var lines: [Line] = []

    for (index, any) in rawLines.enumerated() {
      guard let item = any as? [String: Any] else { continue }
      if let work = timeOnlyWork(item) {
        dropped += 1
        if let source = item["source"] as? String, Self.quoteOk(ctx.askScrubbed, source) {
          if !left.contains(where: { $0.out.work == work }) { left.append((LeftOut(work: work, why: .time), index)) }
        } else {
          droppedLines.append(work)
        }
        continue
      }
      guard let work = item["work"] as? String, let source = item["source"] as? String,
            let trade = (item["trade"] as? String).flatMap(Trade.init), let unit = (item["unit"] as? String).flatMap(Unit.init),
            let credit = item["credit"] as? Bool, let qty = (item["qty"] as? NSNumber)?.doubleValue else {
        dropped += 1
        continue
      }
      if !Self.quoteOk(ctx.askScrubbed, source) || dropsScopeNegation(work: plainWork(work), source: source) {
        dropped += 1
        droppedLines.append(work)
        continue
      }
      let key = "\(Scrub.normQuote(source))|\(Scrub.normQuote(work))"
      if !seen.insert(key).inserted { continue }
      if lines.count >= Self.maxLinesKept {
        dropped += 1
        continue
      }
      let rawMaterials = (item["materials"] as? [[String: Any]]) ?? []
      let workQty = Num.parseQtyMilli(qty)
      let materials = rawMaterials.map { buildMaterial($0, source: source, workQty: workQty, context: ctx) }
      guard let modelQty = workQty, !materials.contains(where: { $0 == nil }) else {
        dropped += 1
        droppedLines.append(work)
        continue
      }
      let qtyMilli = matcher.scopeQuantity(source: source, work: plainWork(work), modelQty: modelQty)
      var line = Line(id: "l\(lines.count + 1)", work: work, source: source, trade: trade, qtyMilli: qtyMilli, unit: unit,
                      credit: credit, bundledUnitCents: 0, materials: materials.compactMap { $0 }, needs: qtyMilli == 0 ? ["qty"] : [])
      if credit, !hours.hasCreditPhrase(source) {
        line.credit = false
        line.needs.append("credit")
      }
      let task = matcher.match(work, items: ctx.book, query: MatchQuery(kind: .task, currency: ctx.currency, trade: trade, unit: unit)).item
      if let task {
        line.taskItemId = task.id
        line.bundledUnitCents = task.unitPriceCents
      }
      switch hours.stated(source, qtyMilli: qtyMilli) {
      case .stated(let minutes):
        line.minutes = minutes
        line.minutesFrom = .stated
      case .none:
        if qtyMilli > 0, let per = task?.minutesPerUnit, let m = try? Num.roundHalfAway(try Num.mul(per, qtyMilli), 1000) {
          line.minutes = m
          line.minutesFrom = .book
        }
      case .ambiguous: break
      }
      lines.append(line)
      at.append(index)
    }
    // Step 6c: a line whose source names only a material another line already holds repeats that line; a line whose
    // source only says the client supplies something names no work. Both are left out and shown.
    var gone = Set<Int>()
    var repeatOf: [Int: Int] = [:]
    for (i, l) in lines.enumerated() {
      let words = thingWords(l.source)
      let holder = words.isEmpty ? nil : lines.indices.first { j in
        j != i && !gone.contains(j) && !lines[j].materials.isEmpty &&
          words.allSatisfy { w in lines[j].materials.contains { thingWords($0.name).contains(w) } }
      }
      if let holder {
        gone.insert(i)
        repeatOf[i] = holder
      } else if isSuppliesStatement(l.source) {
        gone.insert(i)
      }
    }
    var kept = lines.indices.filter { !gone.contains($0) }.map { lines[$0] }
    for i in gone.sorted() {
      dropped += 1
      if let holder = repeatOf[i] {
        let number = (kept.firstIndex { $0.id == lines[holder].id } ?? -1) + 1
        left.append((LeftOut(work: lines[i].work, why: .repeat, line: number), at[i]))
      } else {
        left.append((LeftOut(work: lines[i].work, why: .supplies), at[i]))
      }
    }
    for i in kept.indices { kept[i].id = "l\(i + 1)" }
    let leftOut = left.sorted { $0.at < $1.at }.map(\.out)
    return ScopeResult(failed: false, rule: nil, lines: kept, dropped: dropped, droppedLines: droppedLines, leftOut: leftOut, daysAdded: daysInAsk(ctx.askScrubbed))
  }

  // MARK: A3

  public struct ReaderContext: Sendable {
    public var askScrubbed: String
    public var lines: [(source: String, taskItemId: String?)]
    public var book: [PriceItem]
    public var currency: Currency

    public init(askScrubbed: String, lines: [(source: String, taskItemId: String?)], book: [PriceItem], currency: Currency) {
      self.askScrubbed = askScrubbed
      self.lines = lines
      self.book = book
      self.currency = currency
    }
  }

  public struct Missed: Equatable, Sendable {
    public var item: String
    public var quote: String
  }

  public struct ReaderResult: Equatable, Sendable {
    public enum Status: String, Sendable { case missed, agrees }
    public var failed: Bool
    public var status: Status
    public var missed: [Missed]
    public var dropped: Int
    public var rule: String? = nil
  }

  private static func bare(_ s: String) -> String { Scrub.trimEdges(Scrub.normQuote(s)) }

  public func secondReader(_ raw: String, _ ctx: ReaderContext) -> ReaderResult {
    guard let obj = Self.parse(raw) as? [String: Any], obj["missed"] is [Any] else {
      return ReaderResult(failed: true, status: .missed, missed: [], dropped: 0)
    }
    if let rule = schemaRule("second-reader.schema.json", obj) {
      return ReaderResult(failed: true, status: .missed, missed: [], dropped: 0, rule: rule)
    }
    var dropped = 0
    let sources = Set(ctx.lines.map { Self.bare($0.source) })
    let used = Set(ctx.lines.compactMap(\.taskItemId))
    var missed: [Missed] = []
    for case let m as [String: Any] in (obj["missed"] as? [Any]) ?? [] {
      guard let item = m["item"] as? String, let quote = m["quote"] as? String else { continue }
      if !Self.quoteOk(ctx.askScrubbed, quote) {
        dropped += 1
        continue
      }
      if sources.contains(Self.bare(quote)) { continue }
      if let named = matcher.match(item, items: ctx.book, query: MatchQuery(kind: .task, currency: ctx.currency, lookup: true)).item,
         used.contains(named.id) { continue }
      if missed.count < 5 { missed.append(Missed(item: item, quote: quote)) }
    }
    return ReaderResult(failed: false, status: !missed.isEmpty || dropped > 0 ? .missed : .agrees, missed: missed, dropped: dropped)
  }

  // MARK: A4

  public struct ClauseCardsResult: Equatable, Sendable {
    public var failed: Bool
    public var cards: [ClauseCard]
    public var dropped: Int
    public var rule: String? = nil
  }

  private func numberInQuote(_ quote: String, _ n: Int) -> Bool {
    if Rx("(?<![\\p{N}])\(n)(?![\\p{N}])").test(quote) { return true }
    guard let word = numberWords.first(where: { $0.value == n })?.key else { return false }
    return Rx("(?<![\\p{L}])\(Text.escapeRegExp(word))(?![\\p{L}])", caseBlind: true).test(quote)
  }

  public func clauseCards(_ raw: String, clause: String) -> ClauseCardsResult {
    guard let obj = Self.parse(raw) as? [String: Any], obj["cards"] is [Any] else {
      return ClauseCardsResult(failed: true, cards: [], dropped: 0)
    }
    if let rule = schemaRule("clause-cards.schema.json", obj) {
      return ClauseCardsResult(failed: true, cards: [], dropped: 0, rule: rule)
    }
    var dropped = 0
    var kinds = Set<ClauseKind>()
    var cards: [ClauseCard] = []
    for case let c as [String: Any] in (obj["cards"] as? [Any]) ?? [] {
      guard let kind = (c["kind"] as? String).flatMap(ClauseKind.init), let quote = c["quote"] as? String else {
        dropped += 1
        continue
      }
      let days = (c["days"] as? NSNumber)?.intValue
      let daysOk = kind == .notice_within_days ? (days.map { numberInQuote(quote, $0) } ?? false) : days == nil
      let dup = kind != .other && kinds.contains(kind)
      if !Self.quoteOk(clause, quote) || !daysOk || dup || cards.count >= 8 {
        dropped += 1
        continue
      }
      kinds.insert(kind)
      cards.append(ClauseCard(kind: kind, quote: quote, days: days))
    }
    return ClauseCardsResult(failed: false, cards: cards, dropped: dropped)
  }

  // MARK: A0

  public struct ClientFields: Equatable, Sendable {
    public var name = ""
    public var siteAddress = ""
    public var phone = ""
    public var email = ""

    public init(name: String = "", siteAddress: String = "", phone: String = "", email: String = "") {
      self.name = name
      self.siteAddress = siteAddress
      self.phone = phone
      self.email = email
    }
  }

  private static let phoneShape = Rx(#"^[0-9+() .-]{7,20}$"#)
  private static let emailShape = Rx(#"^[^@\s]+@[^@\s]+\.[^@\s]{2,}$"#)

  // JavaScript's \s includes the BOM and excludes the next-line control character.
  private static let addressWhitespace = #"\u0009-\u000D\u0020\u00A0\u1680\u2000-\u200A\u2028\u2029\u202F\u205F\u3000\uFEFF"#
  private static let emailInside = Rx(#"[^@\#(addressWhitespace),;<>()]+@[^@\#(addressWhitespace),;<>()]+\.[^@\#(addressWhitespace),;<>()]{2,}"#)
  // The digit groups leave ZIP+4 and street, unit, and road numbers in place.
  private static let phoneInside = Rx(#"(?<![\p{L}\p{N}])(?:(?:\+?[0-9]{1,3}[ .-]?)?(?:\([0-9]{3}\)|[0-9]{3})[ .-]?[0-9]{3}[ .-]?[0-9]{4}|\+[0-9][0-9 .-]{7,}[0-9]|[0-9]{3}[ .-][0-9]{4})(?![\p{L}\p{N}])"#)
  private static let contactLabel = Rx(#"(?<![\p{L}])(?:phone|tel|telephone|cell|mobile|email|e-mail)[\#(addressWhitespace)]*[:.]?[\#(addressWhitespace)]*(?=[,;|/]|\z)"#, caseBlind: true)
  private static let addressEdgeMarks = Rx(#"\A[-/:]+|[-/:]+\z"#)

  private static func addressOnly(_ address: String) -> String {
    let cut = phoneInside.replace(emailInside.replace(address, with: ""), with: "")
    guard cut != address else { return address }
    return contactLabel.replace(cut, with: "")
      .components(separatedBy: CharacterSet(charactersIn: ",;|"))
      .map { Text.trim(addressEdgeMarks.replace(Text.trim($0), with: "")) }
      .filter { !$0.isEmpty }
      .joined(separator: ", ")
  }

  public func clientFields(_ raw: String, line: String) -> (fields: ClientFields, dropped: Int, nothingFilled: Bool) {
    let empty = ClientFields()
    guard let obj = Self.parse(raw), schema.check("client-fields.schema.json", obj), let o = obj as? [String: Any] else {
      return (empty, 0, true)
    }
    let hay = Scrub.normQuote(line)
    var out = ClientFields()
    var dropped = 0
    for key in ["name", "siteAddress", "phone", "email"] {
      let v = Text.trim((o[key] as? String) ?? "")
      if v.isEmpty { continue }
      let found = Text.containsExact(hay, Scrub.normQuote(v))
      let shape = key == "phone" ? Self.phoneShape.test(v) : key == "email" ? Self.emailShape.test(v) : true
      let kept = key == "siteAddress" ? Self.addressOnly(v) : v
      if found && shape && !kept.isEmpty {
        switch key {
        case "name": out.name = kept
        case "siteAddress": out.siteAddress = kept
        case "phone": out.phone = kept
        default: out.email = kept
        }
      } else {
        dropped += 1
      }
    }
    return (out, dropped, out == empty)
  }

  // MARK: A2 and A5

  private static let introWord = Rx(#"[\p{L}\p{M}\p{N}]+"#)
  private static let extraIntroNumberWords: Set<String> = [
    "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen", "twenty", "dozen",
  ]
  private static let introPunctuation = Rx(#"[.!?]"#)
  private static let introEnd = Rx(#"[.!?]\z"#)

  public func intro(_ raw: String, works: [String]) -> (ok: Bool, text: String) {
    let trimmed = Text.trim(raw)
    let plain = Text.trim(plainModelText(trimmed))
    let text = plain.isEmpty ? trimmed : plain
    guard Signing.introOk(text), text.rangeOfCharacter(from: .decimalDigits) == nil,
          !Self.introPunctuation.test(Self.introEnd.replace(text, with: "")) else {
      return (false, text)
    }
    let words = Self.introWord.values(in: text.lowercased())
    guard !words.contains(where: { numberWords[$0] != nil || Self.extraIntroNumberWords.contains($0) }) else {
      return (false, text)
    }
    let work = Set(works.flatMap { Self.introWord.values(in: $0.lowercased()) }.map(Self.stem))
    let installation = noteInstallationWords.contains { work.contains(Array($0.utf16)) }
    // A material named as the work object can stay.
    let ok = words.contains { !noteConnectingWords.contains($0) } && words.allSatisfy { word in
      !noteSupplyWords.contains(word) &&
        (noteConnectingWords.contains(word) || work.contains(Self.stem(word)) || (installation && noteInstallationWords.contains(word)))
    }
    return (ok, text)
  }

  private static let summaryBad = Rx(#"[0-9$£€<>*#_`\r\n]|\[(phone|email|address)\]"#)

  public func summaryIntro(_ raw: String) -> (ok: Bool, text: String) {
    let text = Text.trim(raw)
    let n = Text.count(text)
    let ok = n >= 1 && n <= 400 && Signing.introOk(String(text.unicodeScalars.prefix(240))) && !Self.summaryBad.test(text)
    return (ok, text)
  }

  public struct SummaryOrder: Sendable {
    public var label: String
    public var works: String
    public var totalCents: Int
    public var days: Int

    public init(label: String, works: String, totalCents: Int, days: Int) {
      self.label = label
      self.works = works
      self.totalCents = totalCents
      self.days = days
    }
  }

  public static func jobSummary(intro: String, orders: [SummaryOrder], currency: Currency) -> String {
    let total = orders.reduce(0) { $0 + $1.totalCents }
    let days = orders.reduce(0) { $0 + $1.days }
    let n = orders.count
    let verb = n == 1 ? "signed change" : "signed changes"
    let money = total < 0
      ? "\(n == 1 ? "reduces" : "reduce") the price by \(Fmt.money(-total, currency))"
      : "\(n == 1 ? "adds" : "add") \(Fmt.money(total, currency)) to the price"
    var out = "\(Text.trim(intro)) \(n) \(verb) \(money) and \(Fmt.daysPhrase(days)) to the job."
    for (i, o) in orders.enumerated() {
      let row = " \(o.label): \(o.works), \(Fmt.delta(o.totalCents, currency))."
      let last = i == orders.count - 1
      let room = summaryMax - (last ? 0 : Text.count(summaryTail) + 1)
      if Text.count(out + row) > room { return "\(out) \(summaryTail)" }
      out += row
    }
    return out
  }
}
