import Foundation

/// The four inference modes, named as the Firebase SDKs name them.
public enum InferenceMode: String, Codable, Sendable, CaseIterable {
  case preferOnDevice = "PREFER_ON_DEVICE"
  case onlyOnDevice = "ONLY_ON_DEVICE"
  case preferInCloud = "PREFER_IN_CLOUD"
  case onlyInCloud = "ONLY_IN_CLOUD"
}

/// Who produced an answer. `byApp` is the plain code path used when a model answer cannot be used.
/// The raw values are the web kit's `Source` words.
public enum AnswerSource: String, Codable, Sendable, CaseIterable {
  case onDevice = "device"
  case inCloud = "cloud"
  case byApp = "app"

  /// The `modelVersion` value Firebase reports when Apple's on device model answered.
  public static let appleModelVersion = "apple-foundation-models-system-language-model"

  /// Reads the side from `rawResponse.modelVersion`, the only value the SDK gives for it on iPhone.
  public static func from(modelVersion: String?) -> AnswerSource {
    modelVersion == appleModelVersion ? .onDevice : .inCloud
  }

  /// False when the SDK gave no `modelVersion`: the answer then counts as cloud (bytes sent, never a device success)
  /// and the app shows an unknown source (spec C R40).
  public static func isReported(modelVersion: String?) -> Bool {
    modelVersion?.isEmpty == false
  }
}

/// Why a call did not give a usable answer. The raw values are the web kit's `FailureKind` words, plus two that only
/// Apple's model gives (`context_too_long`, `guardrail`).
public enum FailureKind: String, Codable, Sendable, CaseIterable {
  /// HTTP 429, a quota is used up.
  case rateLimited = "rate_limited"
  /// HTTP 500 or 503.
  case serverBusy = "server_busy"
  case offline
  /// HTTP 401 or 403 that names App Check.
  case appCheck = "app_check"
  /// HTTP 401 with no App Check words.
  case unauthenticated
  /// Other HTTP 403.
  case forbidden
  /// HTTP 413.
  case tooLarge = "too_big"
  /// Other HTTP 400 class answers.
  case badRequest = "bad_request"
  case deviceMissing = "device_missing"
  case deviceCheckFailed = "device_check_failed"
  case deviceBusy = "device_busy"
  case deviceQuota = "device_quota"
  /// The app is not in front.
  case background
  /// The prompt is longer than Apple's model can read. iPhone only.
  case contextTooLong = "context_too_long"
  /// The model or its safety filter refused the content: Apple's model, or a cloud SAFETY stop or blocked prompt.
  /// Never asked again.
  case guardrail
  case badOutput = "bad_output"
  case timeout
  /// The cloud switch is off.
  case cloudOff = "cloud_off"
  /// The person said "Not now" on the What goes up sheet.
  case declined
  /// The feature may never run in the asked mode (a device only feature).
  case modeForbidden = "forbidden_mode"
  case other

  /// True for failures that came from the cloud side and say nothing about the device model.
  public var isCloudSide: Bool {
    switch self {
    case .rateLimited, .serverBusy, .offline, .cloudOff, .appCheck, .unauthenticated, .forbidden, .tooLarge, .badRequest: true
    default: false
    }
  }
}

/// One feature of an app: its mode, the modes it may never use, and its ordered cloud model list.
public struct FeatureSpec: Sendable, Equatable {
  public var id: String
  public var mode: InferenceMode
  public var allowedModes: Set<InferenceMode>
  /// Ordered cloud model names, already filtered by the allow list. Index 0 is tried first.
  public var cloudModels: [String]
  public var instructions: String?
  /// The whole on device read: the ready check, the session and the answer share this one limit.
  public var deviceTimeout: Duration
  public var cloudTimeout: Duration
  /// The most tokens an answer may use when a try starts on the device. The device window is 4096 tokens for the
  /// prompt, the instructions, the schema and the answer together, so a runaway answer fails fast instead of
  /// filling it. nil means no cap. The cloud never gets this cap.
  public var deviceAnswerTokens: Int?
  /// For `.preferInCloud`: when the cloud cannot answer (no signal, cloud off, every model spent), ask the device model.
  /// false leaves the device step to the app (the web kit's deviceAfterCloud).
  public var deviceAfterCloud: Bool
  /// The answer's JSON Schema (the shared schema file, flat, no $ref) for a JSON answer read as text. The cloud then
  /// answers in this shape. A typed call needs none.
  public var answerSchema: JSONValue?
  /// Lets checked JSON reads repair answers reported as on device.
  public var deviceSalvage: Bool
  /// Also accepts flat text lines when JSON parsing fails. An empty map uses the schema's field names.
  public var deviceLineLabels: [String: [String]]?

  public init(
    id: String,
    mode: InferenceMode,
    allowedModes: Set<InferenceMode>? = nil,
    cloudModels: [String] = [],
    instructions: String? = nil,
    deviceTimeout: Duration = .seconds(90),
    cloudTimeout: Duration = .seconds(45),
    deviceAnswerTokens: Int? = nil,
    deviceAfterCloud: Bool = true,
    answerSchema: JSONValue? = nil,
    deviceSalvage: Bool = false,
    deviceLineLabels: [String: [String]]? = nil
  ) {
    self.id = id
    self.mode = mode
    self.allowedModes = allowedModes ?? [mode]
    self.cloudModels = cloudModels
    self.instructions = instructions
    self.deviceTimeout = deviceTimeout
    self.cloudTimeout = cloudTimeout
    self.deviceAnswerTokens = deviceAnswerTokens
    self.deviceAfterCloud = deviceAfterCloud
    self.answerSchema = answerSchema
    self.deviceSalvage = deviceSalvage
    self.deviceLineLabels = deviceLineLabels
  }
}

/// The result of a plain code check run on a model answer.
public enum CheckResult: Sendable, Equatable {
  case pass
  /// `rule` is the plain sentence put back to the model on the one retry. The ledger stores the rule as the reason.
  case fail(rule: String)
  /// As `fail`, with the ledger's reason code apart from the rule (as web's check returns { reason, rule }): the
  /// ledger stores `reason` (for example "schema"), the retry line quotes `rule`.
  case reject(reason: String, rule: String)

  /// The reason the ledger stores and the rule the retry quotes; nil for `pass`.
  public var rejection: (reason: String, rule: String)? {
    switch self {
    case .pass: return nil
    case let .fail(rule): return (rule, rule)
    case let .reject(reason, rule): return (reason, rule)
    }
  }
}

/// A usable answer and where it came from.
public struct Answer<Value> {
  public var value: Value
  public var source: AnswerSource
  /// The cloud model's name when the cloud answered, nil on device.
  public var modelName: String?
  /// False when the SDK gave no source; `source` is then `.inCloud` (spec C R40).
  public var sourceReported: Bool = true
  public var milliseconds: Int
  public var toolCalls: Int
  /// True when the first answer failed its check and a second call was made.
  public var retried: Bool
  /// The omitted values in a checked device answer when repair is enabled, possibly empty.
  public var leftOut: [LeftOut]? = nil
}

/// The JSON Pointer of an omitted value and its original contents before repair.
public struct LeftOut: Sendable, Equatable {
  public let path: String
  public let raw: JSONValue

  public init(path: String, raw: JSONValue) {
    self.path = path
    self.raw = raw
  }
}

/// Reads a string as the same value in string or finite number form. Nil keeps the original text.
public typealias DeviceValueReader = @Sendable (_ path: String, _ text: String) -> JSONValue?

/// What `HybridRouter.run` returns. A failure never carries a model answer.
public enum RunOutcome<Value> {
  case answer(Answer<Value>)
  case failed(FailureKind, detail: String)

  public var answer: Answer<Value>? {
    if case let .answer(a) = self { return a }
    return nil
  }

  public var failure: FailureKind? {
    if case let .failed(kind, _) = self { return kind }
    return nil
  }
}
