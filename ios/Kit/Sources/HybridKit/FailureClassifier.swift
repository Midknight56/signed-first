import Foundation
import FoundationModels

/// An error the kit itself throws, already sorted.
public struct HybridError: Error, Sendable, Equatable, CustomNSError {
  public var kind: FailureKind
  public var detail: String

  public init(_ kind: FailureKind, _ detail: String = "") {
    self.kind = kind
    self.detail = detail
  }

  // An app's test bundle links its own copy of HybridKit (through HybridKitTesting), so a HybridError planted there
  // is a different Swift type and `as? HybridError` misses it. Both copies bridge to NSError with this domain and the
  // kind in the user info, and the classifier reads that, so the kind arrives the same from either copy.
  public static var errorDomain: String { "HybridKit.HybridError" }
  public static let kindKey = "HybridKitKind"
  public var errorCode: Int { FailureKind.allCases.firstIndex(of: kind) ?? 0 }
  public var errorUserInfo: [String: Any] { [Self.kindKey: kind.rawValue, NSLocalizedDescriptionKey: detail] }
}

/// Sorts any error from the SDK, the network or Apple's model into one `FailureKind`.
public enum FailureClassifier {
  /// Firebase AI Logic's server errors bridge to NSError with this domain and the HTTP status as the code
  /// (`BackendError.errorDomain` and `errorCode` in firebase-ios-sdk 12.19.3).
  public static let backendErrorDomain = "com.google.firebase.firebaseai.BackendError"

  public static func classify(_ error: any Error) -> FailureKind {
    classifyCause(error).kind
  }

  static func routingError(_ error: any Error) -> HybridError {
    let (kind, cause) = classifyCause(error)
    if kind == .guardrail {
      let ns = cause as NSError
      if let detail = appleGuardrailDescription(ns) ?? ns.userInfo[NSLocalizedDescriptionKey] as? String
        ?? (cause as? any LocalizedError)?.errorDescription {
        return HybridError(kind, detail)
      }
    }
    return HybridError(kind, String(describing: error))
  }

  private typealias Classification = (kind: FailureKind, cause: any Error)

  private static func classifyCause(_ error: any Error) -> Classification {
    if let hybrid = error as? HybridError { return (hybrid.kind, error) }
    let ns = error as NSError
    if ns.domain == HybridError.errorDomain, let raw = ns.userInfo[HybridError.kindKey] as? String,
       let kind = FailureKind(rawValue: raw) {
      return (kind, error)
    }
    if error is CancellationError { return (.timeout, error) }
    if let kind = classifyStopped(error) { return (kind, error) }
    if let kind = classifyDevice(error, bridged: ns) { return (kind, error) }
    if let url = error as? URLError { return (classifyURL(url), error) }

    if ns.domain == backendErrorDomain {
      return (classifyHTTP(ns.code, message: "\(ns.localizedDescription) \(ns.userInfo)"), error)
    }
    if ns.domain == NSURLErrorDomain { return (classifyURL(URLError(URLError.Code(rawValue: ns.code))), error) }

    let multiple = ns.userInfo[NSMultipleUnderlyingErrorsKey] as? [any Error] ?? []
    let inner = underlying(of: error) ?? ns.userInfo[NSUnderlyingErrorKey] as? any Error
    let innerResult = inner.map(classifyCause)
    if let innerResult, innerResult.kind == .guardrail { return innerResult }
    if let refusal = multiple.lazy.map(classifyCause).first(where: { $0.kind == .guardrail }) { return refusal }

    // Apple uses generic device error domains for asset failures. A wrapper in one of those domains can also
    // carry a refusal, so look for a guardrail cause before falling back to the availability error.
    if ns.domain.hasPrefix("FoundationModels") || ns.domain.hasPrefix("ModelManagerServices")
      || ns.domain == "com.apple.UnifiedAssetFramework" {
      return (.deviceMissing, error)
    }

    // Firebase can wrap the original error in internalError(underlying:).
    if let innerResult { return innerResult }
    if let first = multiple.first { return classifyCause(first) }
    return (.other, error)
  }

  /// The same table as the web kit's `classifyError`. A 401 or 403 is App Check only when the message names it
  /// (the proof run: 401 "Firebase App Check token is invalid.").
  static let retryIn = try! NSRegularExpression(pattern: #"retry in (?:(\d+)h)?(?:(\d+)m(?!s))?(?:([\d.]+)s)?"#, options: .caseInsensitive)

  static let tokenQuotaInBody = try! NSRegularExpression(
    pattern: #""quotaId"\s*:\s*"[^"]*InputTokensPer[^"]*"[^\]]*?"quotaValue"\s*:\s*"(\d+)""#)
  static let tokenQuotaInMessage = try! NSRegularExpression(pattern: #"metric:\s*\S*input_token_count,\s*limit:\s*(\d+)"#)

  /// The input tokens per minute quota a 429 names: the raw body's `quotaId` and `quotaValue`, or the message's metric
  /// ("generate_content_free_tier_input_token_count, limit: 250000"). Nil for any other error.
  public static func inputTokenLimit(_ error: any Error) -> Int? {
    let ns = error as NSError
    let text = "\(ns.localizedDescription) \(ns.userInfo) \(error)"
    let range = NSRange(text.startIndex..., in: text)
    for pattern in [tokenQuotaInBody, tokenQuotaInMessage] {
      if let m = pattern.firstMatch(in: text, range: range), let r = Range(m.range(at: 1), in: text),
         let value = Int(text[r]), value > 0 {
        return value
      }
    }
    return nil
  }

  /// Spec C R15. On the free tier a single prompt over the input tokens per minute quota (250,000) gets a 429, never
  /// the context window 400 (receipt in INTERFACE.md). Retrying cannot help when this payload alone could pass the
  /// limit, so it is `.tooLarge` (fail at once, manual path). bytes / 3 >= limit is generous: real text runs about 6
  /// bytes a token. A smaller payload on the same quota stays `.rateLimited`: several calls added up inside the minute.
  public static func tooBigForQuota(_ kind: FailureKind, limit: Int?, bytes: Int) -> FailureKind {
    guard kind == .rateLimited, let limit, Double(bytes) / 3 >= Double(limit) else { return kind }
    return .tooLarge
  }

  /// The wait a 429 asks for, read from its words ("Please retry in 11h24m11.89s.") when the error carries no
  /// RetryInfo. Nil when it names none.
  public static func retryAfter(_ error: any Error) -> TimeInterval? {
    let ns = error as NSError
    let text = "\(ns.localizedDescription) \(ns.userInfo) \(error)"
    guard let m = retryIn.firstMatch(in: text, range: NSRange(text.startIndex..., in: text)) else { return nil }
    func part(_ i: Int) -> Double? {
      guard let r = Range(m.range(at: i), in: text) else { return nil }
      return Double(text[r])
    }
    let h = part(1), mins = part(2), secs = part(3)
    if h == nil && mins == nil && secs == nil { return nil }
    return ((h ?? 0) * 60 + (mins ?? 0)) * 60 + (secs ?? 0)
  }

  public static func classifyHTTP(_ status: Int, message: String = "") -> FailureKind {
    let namesAppCheck = message.range(of: "app check", options: .caseInsensitive) != nil
      || message.range(of: "appcheck", options: .caseInsensitive) != nil
    switch status {
    case 429: return .rateLimited
    case 500, 503: return .serverBusy
    case 401 where namesAppCheck, 403 where namesAppCheck: return .appCheck
    case 401: return .unauthenticated
    case 403: return .forbidden
    case 413: return .tooLarge
    case 400..<500: return .badRequest
    default: return .other
    }
  }

  static func classifyURL(_ error: URLError) -> FailureKind {
    switch error.code {
    case .timedOut: .timeout
    case .notConnectedToInternet, .networkConnectionLost, .cannotFindHost, .cannotConnectToHost,
         .dataNotAllowed, .internationalRoamingOff, .dnsLookupFailed:
      .offline
    default: .other
    }
  }

  private static func classifyDevice(_ error: any Error, bridged: NSError) -> FailureKind? {
    if let generation = error as? LanguageModelSession.GenerationError {
      switch generation {
      case .exceededContextWindowSize: return .contextTooLong
      case .assetsUnavailable: return .deviceMissing
      case .guardrailViolation, .refusal: return .guardrail
      case .rateLimited: return .deviceQuota
      case .concurrentRequests: return .deviceBusy
      case .decodingFailure, .unsupportedGuide: return .badOutput
      // Unsupported input is a refusal: manual work, no repeat (spec C 3815), as the Android and web kits.
      case .unsupportedLanguageOrLocale: return .guardrail
      @unknown default: return .other
      }
    }
    #if compiler(>=6.4)
    if #available(iOS 27, macOS 27, visionOS 27, *), let modelError = error as? LanguageModelError {
      switch modelError {
      case .guardrailViolation, .refusal, .unsupportedLanguageOrLocale: return .guardrail
      default: break
      }
    }
    #endif
    if let codes = appleGuardrailCodes[bridged.domain], codes.contains(bridged.code) { return .guardrail }
    if appleGuardrailDescription(bridged) != nil { return .guardrail }
    return nil
  }

  // Derive the NSError identifiers from the SDK cases because the code can depend on the runtime.
  private static let appleGuardrailCodes: [String: Set<Int>] = {
    typealias GenerationError = LanguageModelSession.GenerationError
    let context = GenerationError.Context(debugDescription: "")
    var errors: [any Error] = [
      GenerationError.guardrailViolation(context),
      GenerationError.refusal(.init(transcriptEntries: []), context),
      GenerationError.unsupportedLanguageOrLocale(context),
    ]
    #if compiler(>=6.4)
    if #available(iOS 27, macOS 27, visionOS 27, *) {
      errors += [
        LanguageModelError.guardrailViolation(.init(debugDescription: "")),
        LanguageModelError.refusal(.init(explanation: "", debugDescription: "")),
      ]
    }
    #endif
    var codes: [String: Set<Int>] = [:]
    for error in errors {
      let ns = error as NSError
      codes[ns.domain, default: []].insert(ns.code)
    }
    return codes
  }()

  private static func appleGuardrailDescription(_ error: NSError) -> String? {
    guard error.domain.hasPrefix("FoundationModels.") else { return nil }
    for detail in [error.localizedDescription, error.localizedFailureReason].compactMap({ $0 }) {
      if detail.trimmingCharacters(in: .whitespacesAndNewlines)
        .caseInsensitiveCompare("May contain unsafe content") == .orderedSame { return detail }
    }
    return nil
  }

  /// Finish reasons that mean the content was refused (firebase-ios-sdk 12.19.3 `FinishReason` raw values). Spec C
  /// 3815, and A and B: a safety refusal opens manual work with no repeat.
  public static let refusalReasons: Set<String> = [
    "SAFETY", "PROHIBITED_CONTENT", "BLOCKLIST", "SPII", "RECITATION", "LANGUAGE",
    "IMAGE_SAFETY", "IMAGE_PROHIBITED_CONTENT", "IMAGE_RECITATION",
  ]

  /// Firebase AI Logic's `GenerateContentError.promptBlocked(response:)` is a refusal, and
  /// `.responseStoppedEarly(reason:response:)` is one when its reason's `rawValue` is a refusal reason; any other stop
  /// (MAX_TOKENS and the rest) is a bad answer. Read by the case and field names, without naming the SDK's types.
  static func classifyStopped(_ error: any Error) -> FailureKind? {
    for child in Mirror(reflecting: error).children {
      switch child.label {
      case "promptBlocked":
        return .guardrail
      case "responseStoppedEarly":
        let reason = Mirror(reflecting: child.value).children.first { $0.label == "reason" }?.value
        let raw = reason.flatMap { r in Mirror(reflecting: r).children.first { $0.label == "rawValue" }?.value as? String }
        return raw.map { refusalReasons.contains($0) } == true ? .guardrail : .badOutput
      default:
        continue
      }
    }
    return nil
  }

  /// Reads `underlying` or `underlyingError` from an SDK error enum without naming its type.
  static func underlying(of error: any Error) -> (any Error)? {
    for child in Mirror(reflecting: error).children {
      if let inner = child.value as? any Error { return inner }
      for grandchild in Mirror(reflecting: child.value).children {
        if let inner = grandchild.value as? any Error { return inner }
      }
    }
    return nil
  }
}
