import Foundation

/// The shared phone read rules. The defaults carry keys that can be absent in older bundles.
struct ReadRepairs: Sendable {
  enum Pattern: String, CaseIterable {
    case explicitCredit
    case negatedCredit
    case creditClauseBreak
    case creditLabel
    case creditCancellation
    case creditMoney
    case notice
    case writtenOrder
    case required
    case price
    case time
    case filing
    case signature
    case beforeWork
    case signatureExemption
    case missingClause
    case obligation
    case clauseException
    case clauseOptional
    case clauseDiscussion
    case placeholder
    case contactDenial
    case billingAddressLabel
    case jobSiteLabel
    case introExcluded
    case bareAmount
    case summaryStatus
    case summaryFinal
    case summaryAgreement
  }

  private let patterns: [Pattern: Rx]
  let creditUnits: [String: String]
  let creditTradeWords: [String: Rx]
  let actionSpelling: [String: String]

  init(_ values: [String: Any]) {
    patterns = Dictionary(uniqueKeysWithValues: Pattern.allCases.map { key in
      (key, Rx(Self.icu(values[key.rawValue] as? String ?? Self.defaults[key]!), caseBlind: true))
    })
    creditUnits = values["creditUnits"] as? [String: String] ?? Self.defaultCreditUnits
    creditTradeWords = (values["creditTradeWords"] as? [String: String] ?? Self.defaultCreditTradeWords)
      .mapValues { Rx(Self.icu($0), caseBlind: true) }
    actionSpelling = values["actionSpelling"] as? [String: String] ?? ["rplce": "replace", "rplc": "replace", "c0ver": "cover"]
  }

  subscript(_ key: Pattern) -> Rx { patterns[key]! }

  private static func icu(_ pattern: String) -> String {
    pattern.replacingOccurrences(of: #"[\d,.]"#, with: "[0-9,.]")
      .replacingOccurrences(of: #"\d"#, with: "[0-9]")
  }

  private static let defaults: [Pattern: String] = [
    .explicitCredit: #"(?:\(\s*credit\s*\)|\bcredit\s*(?::|\bfor\b)|\b(?:give|apply|issue|allow|deduct|take|as)\s+(?:a\s+|the\s+)?credit\b(?!\s+card\b))"#,
    .negatedCredit: #"\b(?:no|not|without)\s+(?:a\s+)?credit\b|\b(?:do not|don['’]t|never)\s+(?:give|apply|issue|allow|deduct|take)\s+(?:a\s+|the\s+)?credit\b"#,
    .creditClauseBreak: #"[;\r\n]+|[.!?](?!\d)|(?:,\s*|\s+(?:and|then|but|plus)\s+)(?=(?:credit|fit|refit|install|replace|move|add|give|apply|issue|allow|deduct|do not|don['\u2019]t)\b)"#,
    .creditLabel: #"^credit\s*(?::|\bfor\b)"#,
    .creditCancellation: #"^\s*(?:do not|don['\u2019]t)\s+(?:fit|refit|install|replace|move|add)\b"#,
    .creditMoney: #"[$\u00A3\u20AC]|\b(?:cad|usd|gbp|aud|nzd|eur|dollars?|euros?|pounds?)\b"#,
    .notice: #"\b(?:notice|notif(?:y|ies|ication)|tells?|informs?)\b"#,
    .writtenOrder: #"\b(?:in writing|written (?:change|variation|order))\b"#,
    .required: #"\b(?:must|shall|is required to|will)\s+(?:be\s+)?(?:show(?:n)?|state[d]?|list(?:ed)?|record(?:ed)?|include[d]?|give[n]?|in\s+the|set out)\b"#,
    .price: #"\b(?:(?:cost|price) impact|(?:change|difference) in (?:the )?(?:contract )?(?:price|cost)|(?:price|cost) (?:change|difference)|(?:revised|amended) (?:price|cost)|(?:shown|stated|listed) as an amount)\b"#,
    .time: #"\b(?:(?:time|schedule) impact|(?:effect|impact) on (?:the )?(?:completion|schedule)|completion date|(?:change|difference) in (?:the )?(?:contract )?(?:time|schedule)|(?:time|schedule) (?:change|difference))\b"#,
    .filing: #"\b(?:then be|must be|shall be|is to be)\s+(?:lodged|filed|submitted)\b"#,
    .signature: #"\b(?:sign(?:s|ed|ing)?|signatures?)\b"#,
    .beforeWork: #"\b(?:before|prior to|until|in advance)\b"#,
    .signatureExemption: #"\b(?:no signatures? (?:is |are )?(?:needed|required)|signatures? (?:isn['\u2019]t|(?:is |are )?not) (?:needed|required)|need not sign|no need to sign|without (?:a |any )?signatures?)\b"#,
    .missingClause: #"^(?:missing\s+[^,;.!?]+|[^,;.!?]+\s+(?:(?:is|are|was|were)\s+)?missing)$"#,
    .obligation: #"\b(?:must|shall|should|required|needs? to)\b"#,
    .clauseException: #"\b(?:except(?:ion|ing)?|unless|other than|excluding|with the exception of|does not apply)\b"#,
    .clauseOptional: #"(?<!\d\s)\bmay\s+(?!(?:not|never|must|shall)\b)\p{L}+|\b(?:(?:can|could|might)\s+be\s+(?:left|omitted|skipped)|optional|at (?:the |their )?discretion)\b"#,
    .clauseDiscussion: #"\b(?:discuss(?:ed|ion)|suggest(?:ed|ion)|(?:asked|requested)\s+(?:\p{L}+\s+){0,4}to\s+(?:think|consider|discuss|look into)|(?:will|can|could|might)\s+(?:think|consider|discuss|look into))\b"#,
    .placeholder: #"^[\s'"(\[]*(?:(?:(?:client|customer|owner|occupant|tenant|contact)(?:\s+name)?|name|(?:site\s+)?address|site|phone|e-?mail|work|scope|details)(?:\s*[:=.-]\s*|\s+))?(?:t\.?b\.?[dc]|n\s*[./-]?\s*a|unknown|undecided|unspecified|none|nil|null|pending|awaiting confirmation|to be (?:confirmed|decided|determined|provided)|not (?:yet )?(?:applicable|available|known|set|provided)|(?:details\s+)?to follow|no (?:named work|name|site|contact|address|phone|e-?mail|work|details)(?:\s+(?:given|provided|supplied|yet))?)(?:\s+(?:only|yet|given|provided|person))?[\s'".()\[\]-]*$"#,
    .contactDenial: #"(?:(?:do\s+not|don['\u2019]t|never)\s+(?:call|phone|text|ring|dial|contact|e-?mail|write|use|send)|no\s+(?:calls?|texts?|e-?mails?)|(?:no|ni)\s+(?:llam(?:ar|e[ns]?)|marc(?:ar|a)|marqu[e\u00e9][ns]?|contact(?:ar|e[ns]?)|escrib(?:ir|a[ns]?)|us(?:ar|e[ns]?)|env(?:iar|[i\u00ed]e[ns]?)))"#,
    .billingAddressLabel: #"\b(?:bill(?:ing)?\s+(?:address|to)|billing|bill(?=\s*[:#-]?\s*\d)|invoice(?:\s+address)?|facturaci\u00f3n)\b"#,
    .jobSiteLabel: #"^(?:job(?:\s+site|\s+address)?|work\s+site|site(?:\s+address)?|sitio(?:\s+de\s+obra)?|obra)\b\s*[:=.-]?\s*"#,
    .introExcluded: #"\b(?:do\s+not|don['\u2019]t)\b|\bno\s+(?!(?:later|more)\s+than\b)"#,
    .bareAmount: #"^(?:the )?(?:(?:total|amount|price|cost)\s*:?\s*)?(?:[$£€]\s*)?\d[\d,.]*(?:\s+(?:cad|usd|gbp|eur))?$"#,
    .summaryStatus: #"\b(?:invoices?|billing|bills?|already|work (?:is |was )?(?:done|complete[d]?)|completed work)\b|\b(?:has|have|had)\s+been\s+(?!(?:agreed|approved|signed|recorded|documented|incorporated|accepted|authori[sz]ed)\b)|\b(?:is|are|was|were|we|the contractor|the crew)\s+(?:now\s+)?(?:complete[d]?|done|finished|installed|removed|repaired|replaced|painted|fixed|built|fitted|moved|rehung|patched|sealed)\b"#,
    .summaryFinal: #"\bfinal(?:s|ly|ity|i[sz](?:e[ds]?|ing|ations?|ers?))?\b"#,
    .summaryAgreement: #"\b(?:agree(?:[ds]|ing|ments?)?|approv(?:e[ds]?|ing|als?)|accept(?:s|ed|ing|ances?|able)?|authori[sz](?:e[ds]?|ing|ations?))\b"#,
  ]

  private static let defaultCreditUnits = [
    "m": "m",
    "metre": "m",
    "metres": "m",
    "meter": "m",
    "meters": "m",
    "m2": "m2",
    "m²": "m2",
    "sqm": "m2",
    "hour": "hour",
    "hours": "hour",
    "hr": "hour",
    "hrs": "hour",
    "lot": "lot",
    "lots": "lot",
  ]

  private static let defaultCreditTradeWords = [
    "plumbing": #"\b(?:grab bars?|towel rails?|sinks?|toilets?|faucets?|taps?|water pipes?)\b"#,
    "electrical": #"\b(?:outlets?|sockets?|light switches?|pot lights?|wiring)\b"#,
    "hvac": #"\b(?:vents?|ducts?|thermostats?)\b"#,
  ]
}
