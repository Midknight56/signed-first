import FirebaseAILogic
import FirebaseAppCheck
import FirebaseAuth
import Foundation
import FoundationModels
import HybridKit

/// The real model, through Firebase AI Logic 12.19.3. The only file that imports FirebaseAILogic.
/// Each call gets a fresh session. On a combined route, the backend handles fallback so it can return a refusal
/// before sending the prompt to the cloud.
public final class FirebaseBackend: ModelBackend {
  private let ai: FirebaseAI
  private let system: FirebaseAI.SystemLanguageModel

  public init(ai: FirebaseAI = FirebaseAI.firebaseAI(backend: .googleAI())) {
    self.ai = ai
    system = FirebaseAI.SystemLanguageModel.default
  }

  /// The system read runs off the main thread, so a slow answer never holds the screen; the gate bounds it.
  public func deviceAvailability() async -> DeviceAvailability {
    let system = system
    return await Task.detached { Self.map(system.availability) }.value
  }

  private static func map(_ availability: FirebaseAI.SystemLanguageModel.Availability) -> DeviceAvailability {
    switch availability {
    case .available: return .available
    case let .unavailable(reason):
      switch reason {
      case .deviceNotEligible: return .deviceNotEligible
      case .appleIntelligenceNotEnabled: return .appleIntelligenceNotEnabled
      case .modelNotReady: return .modelNotReady
      default: return .unknown(String(describing: reason))
      }
    }
  }

  public func respond(_ request: ModelRequest) async throws -> RawAnswer {
    try await withDeviceFallback(request) { request in
      let response = try await session(request).respond(to: parts(request), options: try options(request, text: true))
      return RawAnswer(text: response.content, modelVersion: response.rawResponse.modelVersion)
    }
  }

  public func respond(_ request: ModelRequest, acceptingDeviceSnapshot: @escaping @Sendable (RawAnswer) -> RawAnswer?) async throws
    -> RawAnswer {
    guard request.route.startsOnDevice, request.files.isEmpty else { return try await respond(request) }
    var receivedSnapshot = false
    return try await withDeviceFallback(request, canFallBack: { !receivedSnapshot }) { request in
      let stream = session(request).streamResponse(to: request.prompt, options: try options(request, text: true))
      for try await snapshot in stream {
        receivedSnapshot = true
        let raw = RawAnswer(text: snapshot.content, modelVersion: snapshot.rawResponse.modelVersion)
        if request.route.startsOnDevice, let accepted = acceptingDeviceSnapshot(raw) { return accepted }
      }
      let response = try await stream.collect()
      return RawAnswer(text: response.content, modelVersion: response.rawResponse.modelVersion)
    }
  }

  public func respond<T: Generable>(_ request: ModelRequest, generating type: T.Type) async throws -> (T, RawAnswer) {
    try await withDeviceFallback(request) { request in
      let response = try await session(request).respond(to: parts(request), generating: type, options: try options(request, text: false))
      let raw = RawAnswer(text: response.content.generatedContent.jsonString, modelVersion: response.rawResponse.modelVersion)
      return (response.content, raw)
    }
  }

  private func withDeviceFallback<T>(
    _ request: ModelRequest,
    canFallBack: () -> Bool = { true },
    respond: (ModelRequest) async throws -> T
  ) async throws -> T {
    guard case let .deviceThenCloud(name) = request.route else { return try await respond(request) }
    var request = request
    request.route = .device
    do {
      return try await respond(request)
    } catch {
      guard !Task.isCancelled, !(error is CancellationError), canFallBack(),
            FailureClassifier.classify(error) != .guardrail else { throw error }
      request.route = .cloud(name)
      return try await respond(request)
    }
  }

  public func refreshCredentials() async {
    _ = try? await AppCheck.appCheck().token(forcingRefresh: true)
    _ = try? await Auth.auth().currentUser?.getIDTokenResult(forcingRefresh: true)
  }

  /// The files as inline data, then the prompt text (Android's `KitPrompt.toContent` order).
  private func parts(_ request: ModelRequest) -> [any PartsRepresentable] {
    request.files.map { InlineDataPart(data: $0.data, mimeType: $0.mimeType) } + [request.prompt]
  }

  /// The cloud config for a JSON feature read as text: JSON in the answer schema's shape (Android FirebaseEngine.cloudConfig).
  public static func cloudConfig(_ request: ModelRequest) throws -> GenerationConfig? {
    guard let schema = request.answerSchema else { return nil }
    return GenerationConfig(responseMIMEType: "application/json", responseSchema: try AnswerSchema.schema(from: schema))
  }

  /// The device answer cap and, for a text answer, the cloud answer shape. A typed call (`text: false`) sends no
  /// schema of ours: the SDK sends the `@Generable` one. A route with neither keeps the models' own limits.
  private func options(_ request: ModelRequest, text: Bool) throws -> any GenerationOptionsRepresentable {
    let gemini = text ? try Self.cloudConfig(request) : nil
    let device = request.deviceAnswerTokens.map { FirebaseAI.GenerationOptions(maximumResponseTokens: $0) }
    switch request.route {
    case .device: return device ?? ResponseGenerationOptions.default
    case .deviceThenCloud:
      if gemini == nil, device == nil { return ResponseGenerationOptions.default }
      return ResponseGenerationOptions.hybrid(gemini: gemini ?? GenerationConfig(), foundationModels: device ?? FirebaseAI.GenerationOptions())
    case .cloud: return gemini.map { ResponseGenerationOptions.gemini($0) } ?? ResponseGenerationOptions.default
    }
    return ResponseGenerationOptions.default
  }

  private func session(_ request: ModelRequest) -> GenerativeModelSession {
    let model: any LanguageModelProvider
    switch request.route {
    case .device: model = system
    case let .cloud(name): model = ai.geminiModel(name: name)
    case .deviceThenCloud: preconditionFailure("Resolve the fallback route before creating a session")
    }
    if request.tools.isEmpty {
      return ai.generativeModelSession(model: model, instructions: request.instructions)
    }
    return ai.generativeModelSession(model: model, tools: request.tools, instructions: request.instructions)
  }
}
