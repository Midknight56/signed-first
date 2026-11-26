import Foundation
import FoundationModels

/// Which model or pair of models one call goes to.
public enum Route: Sendable, Equatable {
  /// Apple's on device model only.
  case device
  /// One cloud model only.
  case cloud(String)
  /// The device first, with this cloud model available as a fallback.
  case deviceThenCloud(String)

  public var startsOnDevice: Bool {
    switch self {
    case .device, .deviceThenCloud: true
    case .cloud: false
    }
  }

  public var cloudModel: String? {
    switch self {
    case .device: nil
    case let .cloud(name), let .deviceThenCloud(name): name
    }
  }
}

/// The state of Apple's on device model, as `SystemLanguageModel.availability` reports it.
public enum DeviceAvailability: Sendable, Equatable {
  case available
  case deviceNotEligible
  case appleIntelligenceNotEnabled
  case modelNotReady
  /// The readiness check could not determine the model's status.
  case checkFailed
  case unknown(String)
}

/// One image or file part of a call, as the web kit's `Attachment` and Android's `KitPrompt.image` and `pdf`. The bytes
/// go to the cloud model as inline data; Apple's on device model takes text only, so a call with files runs in the cloud.
public struct FilePart: Sendable, Equatable {
  /// `image/jpeg`, `image/png` or `application/pdf`.
  public var mimeType: String
  public var data: Data
  /// Optional label shown in the preview, for example "Page 3".
  public var label: String?

  public init(mimeType: String, data: Data, label: String? = nil) {
    self.mimeType = mimeType
    self.data = data
    self.label = label
  }
}

/// One request to a backend. The prompt is the whole text: instruction, a blank line, then the input.
public struct ModelRequest: Sendable {
  public var prompt: String
  public var instructions: String?
  public var tools: [any Tool]
  public var route: Route
  /// The answer cap for the device part of the route (`FeatureSpec.deviceAnswerTokens`).
  public var deviceAnswerTokens: Int?
  /// Image and PDF parts, sent before the prompt text.
  public var files: [FilePart]
  /// The answer's JSON Schema for a JSON feature read as text (`FeatureSpec.answerSchema`).
  public var answerSchema: JSONValue?

  public init(prompt: String, instructions: String? = nil, tools: [any Tool] = [], route: Route, deviceAnswerTokens: Int? = nil,
              files: [FilePart] = [], answerSchema: JSONValue? = nil) {
    self.prompt = prompt
    self.instructions = instructions
    self.tools = tools
    self.route = route
    self.deviceAnswerTokens = deviceAnswerTokens
    self.files = files
    self.answerSchema = answerSchema
  }

  /// The bytes this request sends up: the prompt text and every file.
  public var bytesUp: Int { prompt.utf8.count + files.reduce(0) { $0 + $1.data.count } }
}

/// A text answer and the `modelVersion` the SDK reported for it.
public struct RawAnswer: Sendable, Equatable {
  public var text: String
  public var modelVersion: String?

  public init(text: String, modelVersion: String?) {
    self.text = text
    self.modelVersion = modelVersion
  }
}

/// The one seam between the kit and Firebase. The app uses `FirebaseBackend`; tests use `FakeBackend`.
public extension ModelBackend {
  var knownAvailability: DeviceAvailability? { nil }

  func respond(_ request: ModelRequest, acceptingDeviceSnapshot: @escaping @Sendable (RawAnswer) -> RawAnswer?) async throws
    -> RawAnswer {
    try await respond(request)
  }
}

public protocol ModelBackend: Sendable {
  /// The on device model's state now. The gate bounds this read with its time limit.
  func deviceAvailability() async -> DeviceAvailability
  /// A state known without waiting, shown before the first check finishes. Nil when only a check can tell.
  var knownAvailability: DeviceAvailability? { get }
  func respond(_ request: ModelRequest) async throws -> RawAnswer
  /// Offers cumulative text snapshots for early acceptance on a device route. Return the accepted snapshot and
  /// end the stream when the callback returns one. Backends without streaming can return their completed answer.
  func respond(_ request: ModelRequest, acceptingDeviceSnapshot: @escaping @Sendable (RawAnswer) -> RawAnswer?) async throws
    -> RawAnswer
  func respond<T: Generable>(_ request: ModelRequest, generating type: T.Type) async throws -> (T, RawAnswer)
  /// Refreshes the App Check token and the sign in. Called once after a 401 or 403.
  func refreshCredentials() async
}

/// Counts tool calls. The app's tools call `increment()`; the router reads the count around each call.
public final class ToolCallCounter: @unchecked Sendable {
  private let lock = NSLock()
  private var count = 0

  public init() {}

  public func increment() {
    lock.lock()
    count += 1
    lock.unlock()
  }

  public var value: Int {
    lock.lock()
    defer { lock.unlock() }
    return count
  }
}
