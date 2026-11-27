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
  private let repairs: ReadRepairs
  private let deniedContactBefore: Rx
  private let deniedContactAfter: Rx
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
    repairs = rules.readRepairs
    let denial = rules.readRepairs[.contactDenial].re.pattern
    deniedContactBefore = Rx(#"\b(?:\#(denial)\b(?:\s+(?:to|at|a|al|el|la|this|the|old|number|phone|e-?mail|address|inbox|tel|contact|n\u00famero|correo))*|no)\s*[:=(]?\s*$"#, caseBlind: true)
    deniedContactAfter = Rx(#"^[\s,:(-]*(?:\#(denial)|invalid)\b(?:\s+(?:this|the|number|phone|e-?mail|address|inbox))*[\s).]*(?=,|$)"#, caseBlind: true)
    self.plainModelText = plainModelText
    let words = rules.hours.numberWords.keys.sorted { $0.count > $1.count }.map(Text.escapeRegExp).joined(separator: "|")
    dayStatement = Rx("(?<![\\p{L}\\p{N}])(?:([0-9]{1,2})|(\(words)|a|an))\\s+(?:more\\s+|extra\\s+)?days?(?![\\p{L}\\p{N}])", caseBlind: true)
  }

  /// A model answer as plain JSON: the text trimmed, a code fence removed, then parsed. Nil when it is not JSON.
  private static let answerFence = Rx(#"```[A-Za-z]*[ \t]*\r?\n?([\s\S]*?)(?:```|$)"#)

  public static func parse(_ raw: String) -> Any? {
    let text = Text.trim(raw)
    let body = answerFence.matches(text).first.map { (text as NSString).substring(with: $0.range(at: 1)) } ?? text
    return try? JSONSerialization.jsonObject(with: Data(Text.trim(body).utf8), options: [.fragmentsAllowed])
  }

  private static func parse(_ raw: String, list: String) -> [String: Any]? {
    let parsed = parse(raw)
    if let rows = parsed as? [Any] { return [list: rows] }
    return parsed as? [String: Any]
  }

  static func quoteOk(_ hay: String, _ q: String) -> Bool { Text.count(Scrub.normQuote(q)) >= 3 && Scrub.quotePasses(hay, q) }

  // MARK: A1

  private static let labourFollowUp = Rx(#"^[0-9]{1,4}\s*min(?:ute)?s?\s+(?:of\s+)?labou?r\s+for\s+(?:that|this|it)$"#, caseBlind: true)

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
  private static let scheduleClause = Rx(#";|[,.!?](?![0-9])|[\r\n]+"#)

  private func plainWork(_ raw: String) -> String {
    let work = Text.trim(plainModelText(raw))
    return work.isEmpty ? raw : work
  }

  private func timeOnlyWork(_ row: Any, schedule: [String]) -> String? {
    guard let fields = row as? [String: Any], let raw = fields["work"] as? String else { return nil }
    let work = plainWork(raw)
    if isTimeOnly(Self.timeLabourTotal.replace(work, with: "")) { return work }
    // A row quoting only added days has no work to price, even when its label invents a trade.
    if let source = fields["source"] as? String, dayStatement.test(source),
       schedule.contains(where: { Self.quoteOk($0, source) }) { return source }
    return nil
  }

  private func dropsNegation(_ text: String, source: String) -> Bool {
    guard let scopeNegation else { return false }
    func negations(_ text: String) -> [String] {
      scopeNegation.values(in: text.lowercased()).map { $0 == "no" || $0 == "except" ? $0 : "not" }
    }
    var kept = negations(text)
    for word in negations(source) {
      guard let index = kept.firstIndex(of: word) else { return true }
      kept.remove(at: index)
    }
    return false
  }

  private func dropsScopeNegation(work: String, source: String, creditedWork: String?) -> Bool {
    let names = thingWords(work)
    let parts = (creditedWork == nil ? Self.scopeClause : repairs[.creditClauseBreak]).split(source)
    let matches = parts.filter { names.isSubset(of: thingWords($0)) }
    let relevant = matches.isEmpty ? parts : parts.filter { matches.contains($0) || scopeExclusion?.test($0) == true }
    let kept = relevant.filter { part in
      creditedWork.map { Scrub.normQuote($0) != Scrub.normQuote(part) } ?? true
    }
    return dropsNegation(work, source: kept.joined(separator: "\n"))
  }

  private struct CreditPart {
    let work: String
    let wording: String
  }

  private func scopeCredits(_ parts: [String]) -> [Int: CreditPart] {
    var credits: [Int: CreditPart] = [:]
    for (index, part) in parts.enumerated() {
      guard let match = repairs[.explicitCredit].matches(part).first, !repairs[.negatedCredit].test(part) else { continue }
      let tail = Text.trim((part as NSString).substring(from: NSMaxRange(match.range)))
      let reference = Matcher.quantityTokens(Self.creditReferenceSuffix.replace(Self.creditReferencePrefix.replace(tail, with: ""), with: ""))
      let (qty, end) = matcher.count(at: 0, in: reference)
      let pronoun = reference.count == 1 && ["it", "that", "them"].contains(reference[0])
      let refersBack = match.range.location == 0 && (pronoun || (end == reference.count && qty != nil))
      let at = refersBack && index > 0 ? index - 1 : index
      credits[at] = CreditPart(work: parts[at], wording: part)
    }
    return credits
  }

  private static let creditReferencePrefix = Rx(#"^for\s+"#, caseBlind: true)
  private static let creditReferenceSuffix = Rx(#" of them$"#, caseBlind: true)
  private static let creditWord = Rx(#"\bcredit\b"#, caseBlind: true)
  private static let creditZero = Rx(#"^(?:zero|0(?:\.0+)?)$"#)

  private func matchingCredit(work: String, source: String, parts: [String], credits: [Int: CreditPart]) -> (index: Int?, unclear: Bool) {
    guard !credits.isEmpty else { return (nil, false) }
    let names = thingWords(Self.creditWord.replace(work, with: ""))
    let matches = parts.map { thingWords($0).intersection(names).count }
    let best = matches.max() ?? 0
    let plausible = best > 0 && credits.keys.contains { matches[$0] == best }
    let quoted = parts.indices.filter { matches[$0] == best && Scrub.quotePasses(source, parts[$0]) }
    if quoted.count == 1 {
      let at = quoted[0]
      if credits[at] == nil { return (nil, false) }
      if best == names.count { return (at, false) }
    }
    return (nil, plausible)
  }

  private struct CreditAmount: Hashable {
    let count: Int
    let unit: String
  }

  private func creditAmounts(_ text: String) -> Set<CreditAmount> {
    let terms = Matcher.quantityTokens(text)
    var amounts: Set<CreditAmount> = []
    var at = 0
    while at < terms.count {
      let (count, end) = matcher.count(at: at, in: terms)
      let value = count ?? (Self.creditZero.test(terms[at]) ? 0 : nil)
      at = end
      guard let value else { continue }
      let next = terms.indices.contains(end) ? terms[end] : ""
      let after = terms.indices.contains(end + 1) ? terms[end + 1] : ""
      let unit = next == "square" && repairs.creditUnits[after] == "m" ? "m2" : repairs.creditUnits[next] ?? "each"
      amounts.insert(CreditAmount(count: value, unit: unit))
    }
    return amounts
  }

  private func creditAmountMatches(_ credit: CreditPart, qty: Int, unit: Unit) -> Bool {
    guard !repairs[.creditMoney].test(credit.wording), !repairs[.creditMoney].test(credit.work) else { return false }
    let stated = creditAmounts(credit.wording)
    let amounts = stated.isEmpty && credit.work != credit.wording ? creditAmounts(credit.work) : stated
    return amounts.isEmpty || amounts == [CreditAmount(count: qty, unit: unit.rawValue)]
  }

  private func creditTradeMatches(_ credit: CreditPart, trade: Trade, context: ScopeContext) -> Bool {
    let terms = Set(Self.tokens(credit.work))
    let trades = Trade.allCases.filter { terms.contains($0.rawValue) }
    if !trades.isEmpty { return trades == [trade] }
    if let booked = matcher.match(credit.work, items: context.book,
                                  query: MatchQuery(kind: .task, currency: context.currency, lookup: true)).item?.trade {
      return booked == trade
    }
    let hints = repairs.creditTradeWords.filter { $0.value.test(credit.work) }.keys
    return hints.isEmpty || (hints.count == 1 && hints.contains(trade.rawValue))
  }

  private static let materialActions: Set<String> = ["seal", "sellar", "paint", "fix", "install", "fit", "replace", "remove",
                                                      "reparar", "pintar", "instalar"]
  private static let nounFollowers: Set<String> = ["and", "or", "for", "is", "are", "was", "were", "will", "has", "have",
                                                    "with", "y", "o", "para"]
  private static let materialClause = Rx(#"[,;/!?\r\n]|(?<![0-9])\.|\.(?![0-9])"#)
  private static let unknownCount = Rx(#"^[ \t]*(?:[:=][ \t]*)?[\[(]?[ \t]*(?:(?:count|qty|quantity)\b[ \t]*[:=]?[ \t]*)?(?:(?:is|are)[ \t]+)?(?:tbc\b|tbd\b|to[ \t]+be[ \t]+confirmed\b|unknown\b|\?)(?=[ \t]*(?:$|[\r\n\]),.;!?/]|(?:and|or)\b))"#, caseBlind: true)
  private static let unknownCountBefore = Rx(#"\b(?:count|qty|quantity)[ \t]*(?:(?:is[ \t]+)|[:=][ \t]*)?(?:tbc\b|tbd\b|to[ \t]+be[ \t]+confirmed\b|unknown\b|\?)[ \t]+(?:(?:for|of)[ \t]+)?$"#, caseBlind: true)

  private static func materialIsAction(_ name: String, ask: String) -> Bool {
    let word = Text.trim(name).lowercased()
    guard materialActions.contains(word) else { return false }
    let mentions = materialClause.split(ask).map(Matcher.quantityTokens).filter { $0.contains(word) }
    return !mentions.isEmpty && mentions.allSatisfy {
      $0.first == word && $0.count > 1 && !nounFollowers.contains($0[1]) && !$0.dropFirst().contains(word)
    }
  }

  private static func materialCountUnknown(_ name: String, ask: String) -> Bool {
    let names = Matcher.quantityTokens(name).map(Matcher.singular)
    guard !names.isEmpty else { return false }
    let text = ask as NSString
    let matches = Matcher.quantityToken.matches(ask)
    let words = matches.map { text.substring(with: $0.range).lowercased() }
    return matches.indices.contains { at in
      guard Matcher.names(names, at: at, in: words) else { return false }
      let tail = text.substring(from: NSMaxRange(matches[at + names.count - 1].range))
      return (!tail.hasPrefix("?") && unknownCount.test(tail))
        || unknownCountBefore.test(text.substring(to: matches[at].range.location))
    }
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
    guard let rawName = m["name"] as? String, let qty = (m["qty"] as? NSNumber)?.doubleValue,
          let unit = (m["unit"] as? String).flatMap(Unit.init),
          let qtyMilli = supplies && qty == 0 ? 0 : Num.parseQtyMilli(qty) else { return nil }
    let name = plainWork(rawName)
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
    guard let obj = Self.parse(raw, list: "lines"), let rawLines = obj["lines"] as? [Any] else { return fail }
    // The model's hours are never used as given (step 7), so a bad value there cannot cost the line.
    let schedule = Self.scheduleClause.split(ctx.askScrubbed).filter { dayStatement.test($0) && isTimeOnly($0) }
    let workRows = rawLines.count <= Self.maxLinesKept ? rawLines.filter { timeOnlyWork($0, schedule: schedule) == nil } : rawLines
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
    let parts = repairs[.creditClauseBreak].split(ctx.askScrubbed).map(Text.trim).filter { !$0.isEmpty }
    let credits = scopeCredits(parts)
    var namedCredits: Set<Int> = []
    var usedCredits: Set<Int> = []

    for (index, any) in rawLines.enumerated() {
      guard let item = any as? [String: Any] else { continue }
      if let work = timeOnlyWork(item, schedule: schedule) {
        dropped += 1
        if let source = item["source"] as? String, Self.quoteOk(ctx.askScrubbed, source) {
          if !left.contains(where: { $0.out.work == work }) { left.append((LeftOut(work: work, why: .time), index)) }
        } else {
          droppedLines.append(work)
        }
        continue
      }
      guard let rawWork = item["work"] as? String, let source = item["source"] as? String,
            let trade = (item["trade"] as? String).flatMap(Trade.init), let unit = (item["unit"] as? String).flatMap(Unit.init),
            let credit = item["credit"] as? Bool, let qty = (item["qty"] as? NSNumber)?.doubleValue else {
        dropped += 1
        continue
      }
      let work = plainWork(rawWork)
      let (creditIndex, unclearCredit) = matchingCredit(work: work, source: source, parts: parts, credits: credits)
      if let creditIndex { namedCredits.insert(creditIndex) }
      let creditPart = creditIndex.flatMap { credits[$0] }
      let creditedWork = creditPart.flatMap { part in
        credit && repairs[.creditLabel].test(work) && repairs[.creditCancellation].test(part.work) ? part.work : nil
      }
      if !Self.quoteOk(ctx.askScrubbed, source) || dropsScopeNegation(work: work, source: source, creditedWork: creditedWork) {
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
      guard let modelQty = workQty, !materials.contains(where: { $0 == nil }), !unclearCredit,
            creditPart.map({ part in
              credit && creditIndex.map { !usedCredits.contains($0) } == true && creditAmountMatches(part, qty: modelQty, unit: unit)
                && creditTradeMatches(part, trade: trade, context: ctx)
            }) ?? (credits.isEmpty || !credit) else {
        dropped += 1
        droppedLines.append(work)
        continue
      }
      var qtyMilli = creditPart == nil ? matcher.scopeQuantity(source: source, work: work, modelQty: modelQty) : modelQty
      var labourSource = source
      var stated = hours.stated(labourSource, qtyMilli: qtyMilli)
      if unit == .hour, stated == .none {
        let quoteIndices = parts.indices.filter { Scrub.quotePasses(parts[$0], source) }
        if quoteIndices.count == 1, let quoteIndex = quoteIndices.first {
          labourSource = parts[quoteIndex]
          stated = hours.stated(labourSource, qtyMilli: qtyMilli)
          let nextIndex = quoteIndex + 1
          if stated == .none, parts.indices.contains(nextIndex),
             Scrub.quotePasses(source, labourSource), Self.labourFollowUp.test(parts[nextIndex]) {
            labourSource = parts[nextIndex]
            stated = hours.stated(labourSource, qtyMilli: qtyMilli)
          }
        }
      }
      if unit == .hour, case .stated(let minutes) = stated,
         (try? Num.roundHalfAway(Num.mul(qtyMilli, 60), 1000)) != minutes {
        qtyMilli = 0
        stated = hours.stated(labourSource, qtyMilli: qtyMilli)
      }
      let lineCredit = creditPart != nil || (credit && !repairs[.negatedCredit].test(source) && hours.hasCreditPhrase(source))
      var line = Line(id: "l\(lines.count + 1)", work: work, source: source, trade: trade, qtyMilli: qtyMilli, unit: unit,
                      credit: lineCredit, bundledUnitCents: 0, materials: materials.compactMap { $0 },
                      needs: qtyMilli == 0 ? ["qty"] : [])
      if credit && !lineCredit { line.needs.append("credit") }
      let task = matcher.match(work, items: ctx.book, query: MatchQuery(kind: .task, currency: ctx.currency, trade: trade, unit: unit)).item
      if let task {
        line.taskItemId = task.id
        line.bundledUnitCents = task.unitPriceCents
      }
      switch stated {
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
      if let creditIndex { usedCredits.insert(creditIndex) }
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
    for index in parts.indices where !namedCredits.contains(index) {
      guard let credit = credits[index], !droppedLines.contains(credit.work) else { continue }
      droppedLines.append(credit.work)
      dropped += 1
    }
    for i in kept.indices {
      kept[i].id = "l\(i + 1)"
      kept[i].materials = kept[i].materials.filter { material in
        if Self.materialIsAction(material.name, ask: ctx.askScrubbed) { return false }
        guard Self.materialCountUnknown(material.name, ask: ctx.askScrubbed) else { return true }
        if !droppedLines.contains(material.name) { droppedLines.append(material.name) }
        return false
      }
    }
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
    guard let obj = Self.parse(raw, list: "missed"), obj["missed"] is [Any] else {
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

  private static let clauseUnitBreak = Rx(#"[;!?]|\.(?![0-9])|\b(?:but|whereas)\b"#, caseBlind: true)
  private static let clauseContent = Rx(#"[\p{L}\p{N}]"#)
  private static let clauseEnd = Rx(#"[;.!?]$"#)
  private static let clauseKeyEnd = Rx(#"[.,;:!?]+$"#)
  private static let clauseWords = Rx(#"[\p{L}\p{M}\p{N}]+(?:['\u2019-][\p{L}\p{M}\p{N}]+)*"#)
  private static let bareClauseStatus = Rx(
    #"^(?:(?:status|approval)\s*:\s*|(?:the )?(?:change(?: order)?|variation|request|order|work) (?:(?:is|was|has been) )?)?"# +
    #"(?:not |already |now |still )?(?:approved|accepted|rejected|declined|pending|signed|unsigned|cancelled|canceled|completed|done|in progress|on hold|awaiting approval|no decision)$"#,
    caseBlind: true
  )
  private static let spaces = Rx(#"\s+"#)
  private static let noticePeriod = Rx(#"\b(?:within|no later than|not later than|at most|no more than)\s+([0-9]{1,3}|[a-z]+(?:[ -][a-z]+){0,3}?)\s+(?:calendar\s+)?days?\b"#, caseBlind: true)
  private static let noticeContextBreak = Rx(#"[!?,;]|\.(?![0-9])|\b(?:and|then)\s+(?=(?:start|begin|finish|complete|perform|proceed|carry out)\b)"#, caseBlind: true)
  private static let noticeExemption = Rx(#"\b(?:no notice|need not|not required to|must not)\b"#, caseBlind: true)

  private static func clauseQuote(_ clause: String, _ quote: String) -> NSRange? {
    guard quoteOk(clause, quote) else { return nil }
    for text in [Text.trim(quote), Scrub.trimEdges(Text.trim(quote))] where text.utf16.count >= 3 {
      let literal = spaces.split(text).map(NSRegularExpression.escapedPattern).joined(separator: #"\s+"#)
      let pattern = Rx(#"(?<![\p{L}\p{M}\p{N}])\#(literal)(?![\p{L}\p{M}\p{N}])"#, caseBlind: true)
      if let match = pattern.matches(clause).first, quoteOk(clause, (clause as NSString).substring(with: match.range)) {
        return match.range
      }
    }
    return nil
  }

  private func noticeDays(_ quote: String, before: String) -> Int? {
    let periods = Self.noticePeriod.matches(quote)
    guard periods.count == 1, let period = periods.first else { return nil }
    let text = quote as NSString
    let context = Self.noticeContextBreak.split(before + text.substring(to: period.range.location)).last ?? ""
    guard repairs[.notice].test(context), !Self.noticeExemption.test(context) else { return nil }
    let words = Matcher.quantityTokens(text.substring(with: period.range(at: 1)))
    let (qty, end) = matcher.count(at: 0, in: words)
    guard let qty, end == words.count, qty % 1000 == 0, (1...120).contains(qty / 1000) else { return nil }
    return qty / 1000
  }

  private func clauseKinds(_ kind: ClauseKind, quote: String, key: String) -> [ClauseKind] {
    guard !repairs[.bareAmount].test(key),
          !repairs[.missingClause].test(key) || repairs[.obligation].test(key) else { return [] }
    var proposed: [ClauseKind] = []
    let price = repairs[.price].test(quote)
    let time = repairs[.time].test(quote)
    if repairs[.required].test(quote) {
      if price { proposed.append(.price_stated) }
      if time { proposed.append(.time_stated) }
    }
    if repairs[.filing].test(quote) { proposed.append(.other) }
    let wrongWriting = kind == .written_order && !repairs[.writtenOrder].test(quote)
      && (repairs[.notice].test(quote) || !proposed.isEmpty)
    let wrongImpact = (kind == .price_stated && proposed.contains(.time_stated) && !price)
      || (kind == .time_stated && proposed.contains(.price_stated) && !time)
    let wrongSignature = kind == .signed_before_work &&
      (!repairs[.signature].test(quote) || !repairs[.beforeWork].test(quote) || repairs[.signatureExemption].test(quote))
    if !wrongWriting && !wrongImpact && !wrongSignature && !(kind == .other && !proposed.isEmpty) {
      proposed.append(kind)
    }
    return proposed
  }

  public func clauseCards(_ raw: String, clause: String) -> ClauseCardsResult {
    guard let obj = Self.parse(raw, list: "cards"), obj["cards"] is [Any] else {
      return ClauseCardsResult(failed: true, cards: [], dropped: 0)
    }
    if let rule = schemaRule("clause-cards.schema.json", obj) {
      return ClauseCardsResult(failed: true, cards: [], dropped: 0, rule: rule)
    }
    var dropped = 0
    var kinds: Set<String> = []
    var cards: [ClauseCard] = []
    let text = clause as NSString
    for case let c as [String: Any] in (obj["cards"] as? [Any]) ?? [] {
      guard let kind = (c["kind"] as? String).flatMap(ClauseKind.init), let rawQuote = c["quote"] as? String,
            let found = Self.clauseQuote(clause, rawQuote), kind == .notice_within_days || c["days"] == nil else {
        dropped += 1
        continue
      }
      let quote = text.substring(with: found)
      let before = text.substring(to: found.location)
      let prefix = Self.clauseUnitBreak.split(before).last ?? ""
      let suffix = Self.clauseEnd.test(quote) ? "" : Self.clauseUnitBreak.split(text.substring(from: NSMaxRange(found)))[0]
      let unit = prefix + quote + suffix
      if (repairs[.clauseException].test(unit) && Self.clauseContent.test(prefix + suffix))
        || repairs[.clauseOptional].test(unit)
        || (repairs[.clauseDiscussion].test(unit) && !repairs[.obligation].test(unit)) {
        dropped += 1
        continue
      }
      let key = Self.clauseKeyEnd.replace(Scrub.normQuote(quote), with: "")
      guard Self.clauseWords.matches(key).count >= 2, !Self.bareClauseStatus.test(key) else {
        dropped += 1
        continue
      }
      let proposed: [ClauseCard]
      let days = noticeDays(quote, before: before)
      if kind == .notice_within_days {
        let given = (c["days"] as? NSNumber)?.intValue
        proposed = days != nil && (given == nil || given == days) ? [ClauseCard(kind: kind, quote: quote, days: days)] : []
      } else if let days, kind == .written_order, !repairs[.writtenOrder].test(quote) {
        proposed = [ClauseCard(kind: .notice_within_days, quote: quote, days: days)]
      } else {
        proposed = clauseKinds(kind, quote: quote, key: key).map { ClauseCard(kind: $0, quote: quote) }
      }
      let count = cards.count
      for card in proposed where cards.count < 8 {
        let unique = card.kind == .other ? "other:\(key)" : card.kind.rawValue
        if kinds.insert(unique).inserted { cards.append(card) }
      }
      if count == cards.count { dropped += 1 }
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

  private static let contactBreak = Rx(#"[;|!?\r\n]|\s+/\s+"#)
  private static let addressBreak = Rx(#"[;|!\r\n]|\s+/\s+|,(?=\s*(?:bill(?:ing)?|invoice|job|work site|site address)\b)"#, caseBlind: true)
  private static let accessNote = Rx(#"\b(?:(?:back|front|rear|side)\s+(?:door|entrance)|(?:ring|use)\s+the\s+(?:bell|door)|just\s+knock)\b"#, caseBlind: true)
  private static let bracketedAddressPart = Rx(#"(?:[,;][\#(addressWhitespace)]*|[\#(addressWhitespace)]*)(?:\([^()]*\)|\[[^\[\]]*\])"#)
  private static let delimitedAddressPart = Rx(#"[,;][^,;]*"#)
  private static let clientKeys = ["name", "siteAddress", "phone", "email"]

  private static func withoutAccessNote(_ address: String) -> String {
    let unbracketed = NSMutableString(string: address)
    for part in bracketedAddressPart.matches(address).reversed()
    where accessNote.test(unbracketed.substring(with: part.range)) {
      unbracketed.deleteCharacters(in: part.range)
    }
    let note = delimitedAddressPart.matches(unbracketed as String).first {
      accessNote.test(unbracketed.substring(with: $0.range))
    }
    return Text.trim(unbracketed.substring(to: note?.range.location ?? unbracketed.length))
  }

  private func checkedSite(_ address: String, line: String) -> String {
    guard repairs[.billingAddressLabel].test(line) else { return Self.addressOnly(address) }
    let label = repairs[.jobSiteLabel]
    let sites = Self.addressBreak.split(line).map(Text.trim).filter {
      label.test($0) && !repairs[.billingAddressLabel].test($0)
    }
    guard sites.count == 1 else { return "" }
    let site = Self.withoutAccessNote(label.replace(sites[0], with: ""))
    let proposed = Self.addressBreak.split(address).contains {
      Scrub.normQuote(label.replace(Text.trim($0), with: "")) == Scrub.normQuote(site)
    }
    return proposed ? Self.addressOnly(site) : ""
  }

  private func deniedContact(_ contact: String, in line: String) -> Bool {
    let value = Scrub.normQuote(contact)
    return Self.contactBreak.split(line).contains { part in
      let pieces = Scrub.normQuote(part).components(separatedBy: value)
      return zip(pieces, pieces.dropFirst()).contains { before, after in
        deniedContactBefore.test(before) || deniedContactAfter.test(after)
      }
    }
  }

  private static func validClientField(_ key: String, _ value: String) -> Bool {
    switch key {
    case "name":
      return value.unicodeScalars.contains(where: Text.isLetter) && !value.contains("@") && !phoneInside.test(value)
    case "siteAddress":
      return value.unicodeScalars.contains(where: Text.isLetter) && value.unicodeScalars.contains(where: Text.isNumber)
        && !value.contains("@") && !accessNote.test(value)
    case "phone":
      return phoneShape.test(value) && value.utf8.filter { (48...57).contains($0) }.count >= 7
    default:
      return emailShape.test(value)
    }
  }

  private static func labeledClientFields(_ raw: String) -> (fields: [String: String], conflicts: Set<String>)? {
    let keys = Dictionary(uniqueKeysWithValues: clientKeys.map { ($0.lowercased(), $0) })
    var values: [String: Set<String>] = [:]
    for line in raw.split(whereSeparator: \.isNewline) {
      guard let colon = line.firstIndex(of: ":") else { continue }
      let label = line[..<colon].filter { $0 != " " && $0 != "\t" }.lowercased()
      guard let key = keys[label] else { continue }
      values[key, default: []].insert(Text.trim(String(line[line.index(after: colon)...])))
    }
    guard !values.isEmpty else { return nil }
    let conflicts = Set(values.filter { $0.value.count > 1 }.keys)
    let fields = Dictionary(uniqueKeysWithValues: clientKeys.map { key in
      (key, conflicts.contains(key) ? "" : values[key]?.first ?? "")
    })
    return (fields, conflicts)
  }

  public struct ClientResult: Sendable {
    public var fields: ClientFields
    public var leftOut: [String]
    public var failed: Bool
    public var dropped: Int { leftOut.count }
    public var nothingFilled: Bool { fields == ClientFields() }
  }

  public func clientFields(_ raw: String, line: String) -> ClientResult {
    let parsed = Self.parse(raw)
    let labeled = parsed == nil ? Self.labeledClientFields(raw) : nil
    guard let candidate = parsed ?? labeled?.fields, schema.check("client-fields.schema.json", candidate),
          let object = candidate as? [String: String] else {
      return ClientResult(fields: ClientFields(), leftOut: [], failed: true)
    }
    let hay = Scrub.normQuote(line)
    var out = ClientFields()
    var leftOut: [String] = []
    for key in Self.clientKeys {
      if labeled?.conflicts.contains(key) == true { leftOut.append(key); continue }
      let value = Text.trim(object[key] ?? "")
      if value.isEmpty { continue }
      let stated = key == "siteAddress" ? Self.withoutAccessNote(value) : value
      let found = Text.containsExact(hay, Scrub.normQuote(value))
        || (stated != value && Text.containsExact(hay, Scrub.normQuote(stated)))
      let kept = key == "siteAddress" ? checkedSite(stated, line: line) : value
      guard found,
            !repairs[.placeholder].test(Scrub.normQuote(kept)), Self.validClientField(key, kept),
            (key != "phone" && key != "email") || !deniedContact(kept, in: line) else {
        leftOut.append(key)
        continue
      }
      switch key {
      case "name": out.name = kept
      case "siteAddress": out.siteAddress = kept
      case "phone": out.phone = kept
      default: out.email = kept
      }
    }
    return ClientResult(fields: out, leftOut: leftOut, failed: false)
  }

  // MARK: A2 and A5

  private static let introWord = Rx(#"[\p{L}\p{M}\p{N}]+"#)
  private static let introWorkBreak = Rx(#"\s+/\s+|\r?\n"#)
  private static let introStart = Rx(#"^we\s+will\s+"#, caseBlind: true)
  private static let introItemBreak = Rx(#"[,;]|\b(?:and|or|then)\b"#, caseBlind: true)
  private static let introPunctuation = Rx(#"[.!?]"#)
  private static let introEnd = Rx(#"[.!?]$"#)
  private static let introIncomplete = Rx(#"(?:,|\b(?:and|or))$"#, caseBlind: true)

  private static func joinIntroWorks(_ text: String, parts: [[String]]) -> String {
    guard parts.count >= 2, parts.allSatisfy({ !$0.isEmpty }) else { return text }
    let source = text as NSString
    let terms = introWord.matches(text)
    let words = terms.map { source.substring(with: $0.range).lowercased() }
    guard words.starts(with: ["we", "will"]) else { return text }
    var at = 2
    var joins: [Int] = []
    for (index, part) in parts.enumerated() {
      if index > 0, words.indices.contains(at) {
        if words[at] == "and" { at += 1 }
        else { joins.append(terms[at].range.location) }
      }
      guard at + part.count <= words.count, words[at..<(at + part.count)].elementsEqual(part) else { return text }
      at += part.count
    }
    guard at == words.count else { return text }
    let joined = NSMutableString(string: text)
    for index in joins.reversed() { joined.insert("and ", at: index) }
    return joined as String
  }

  private func repeatsIntroWork(_ text: String) -> Bool {
    var seen: Set<[[UInt16]]> = []
    for part in Self.introItemBreak.split(Self.introStart.replace(text, with: "")) {
      let words = Self.introWord.values(in: part.lowercased()).filter { !["a", "an", "the"].contains($0) }.map {
        noteInstallationWords.contains($0) ? Array("install".utf16) : Self.stem($0)
      }
      guard !words.isEmpty else { continue }
      if !seen.insert(words).inserted { return true }
      if words.count < 4 { continue }
      for size in 2...(words.count / 2) {
        for at in 0...(words.count - size * 2) where words[at..<(at + size)] == words[(at + size)..<(at + size * 2)] {
          return true
        }
      }
    }
    return false
  }

  private static func actionPosition(_ words: [String], _ index: Int) -> Bool {
    index == 0 || ["and", "then"].contains(words[index - 1])
  }

  public func intro(_ raw: String, works: [String]) -> (ok: Bool, text: String) {
    let parts = works.flatMap(Self.introWorkBreak.split).map { Self.introWord.values(in: $0.lowercased()) }
    let text = Self.joinIntroWorks(plainModelText(Text.trim(raw)), parts: parts)
    let sentence = Text.trim(Self.introEnd.replace(text, with: ""))
    let proposed = Self.introStart.replace(sentence, with: "")
    guard Signing.introOk(text), !Self.introPunctuation.test(sentence), !Self.introIncomplete.test(sentence),
          !(Self.introStart.test(sentence) && repairs[.introExcluded].test(proposed)),
          !Self.introItemBreak.split(proposed).contains(where: { repairs[.placeholder].test(Scrub.normQuote($0)) }),
          !dropsNegation(text, source: works.joined(separator: "\n")), !repeatsIntroWork(sentence) else {
      return (false, text)
    }
    let words = Self.introWord.values(in: text.lowercased())
    let work = Set(parts.flatMap { $0.map(Self.stem) })
    let installation = noteInstallationWords.contains { work.contains(Array($0.utf16)) }
    var actionFixes: Set<String> = []
    for part in parts {
      for index in part.indices.dropLast() where Self.actionPosition(part, index) {
        if let fix = repairs.actionSpelling[part[index]] { actionFixes.insert("\(fix) \(part[index + 1])") }
      }
    }
    let ok = words.contains { !noteConnectingWords.contains($0) } && words.enumerated().allSatisfy { index, word in
      guard !noteSupplyWords.contains(word) else { return false }
      if noteConnectingWords.contains(word) || work.contains(Self.stem(word))
        || (installation && noteInstallationWords.contains(word)) { return true }
      let action = (index == 2 && words.starts(with: ["we", "will"])) || Self.actionPosition(words, index)
      return action && index + 1 < words.count && actionFixes.contains("\(word) \(words[index + 1])")
    }
    return (ok, text)
  }

  private static let summaryBad = Rx(#"[0-9$£€<>*#_`\r\n]|\[(phone|email|address)\]"#)
  private static let requesterRole = #"(homeowner|contractor|customer|client|owner)s?\b"#
  private static let summaryRequester = Rx(
    #"\b(?:requested\s+by|asked\s+by|at\s+(?:the\s+)?request\s+of|per)\s+(?:(?:the|a|an|our|their|this)\s+)?\#(requesterRole)"# +
    #"|\b\#(requesterRole)(?:\s+(?:(?:has|had)\s+)?(?:request(?:ed|s)?|ask(?:ed|s))\b|['\u2019]s\s+request\b)"#,
    caseBlind: true
  )
  private static let summarySentence = Rx(#"[\s\S]+?(?:[.!?]+["'\u2019\u201D)\]]*(?=\s|$)|$)"#)
  private static let uncertainRequest = Rx(#"\b(?:no|not|never|if|whether)\s+(?:(?:the|a|an|our|their|this)\s+)?$"#, caseBlind: true)

  private static func summaryRequesters(in text: String) -> [(role: String, start: Int)] {
    let source = text as NSString
    return summaryRequester.matches(text).map { match in
      let firstRole = match.range(at: 1)
      let role = firstRole.location == NSNotFound ? match.range(at: 2) : firstRole
      return (source.substring(with: role).lowercased(), match.range.location)
    }
  }

  public func summaryIntro(_ raw: String, allSigned: Bool = false, signedWorks: [String] = []) -> (ok: Bool, text: String) {
    let text = Text.trim(raw)
    let n = Text.count(text)
    let ok = n >= 1 && n <= 400 && Signing.introOk(String(text.unicodeScalars.prefix(240))) && !Self.summaryBad.test(text)
    guard ok, !repairs[.summaryStatus].test(text), !repairs[.summaryFinal].test(text),
          allSigned || !repairs[.summaryAgreement].test(text) else { return (false, text) }
    let supportedRoles = Set(signedWorks.flatMap { work in
      let source = work as NSString
      return Self.summaryRequesters(in: work)
        .filter { !Self.uncertainRequest.test(source.substring(to: $0.start)) }
        .map(\.role)
    })
    let kept = Text.trim(Self.summarySentence.values(in: text).filter { sentence in
      Self.summaryRequesters(in: sentence).allSatisfy { supportedRoles.contains($0.role) }
    }.joined())
    return (!kept.isEmpty, kept)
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
