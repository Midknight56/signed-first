import FirebaseAILogic
import FirebaseAppCheck
import FirebaseAuth
import Foundation
import FoundationModels
import HybridKit

/// The real model, through Firebase AI Logic 12.19.3. The only file that imports FirebaseAILogic.
/// `.device` uses Apple's on device model, `.cloud` a Gemini model, and `.deviceThenCloud` the SDK's `HybridModel`,
/// which falls back to the cloud on any device error. Each call gets a new session, so no history changes the
/// fallback (a session with history does not fall back).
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
    let response = try await session(request).respond(to: parts(request), options: try options(request, text: true))
    return RawAnswer(text: response.content, modelVersion: response.rawResponse.modelVersion)
  }

  public func respond<T: Generable>(_ request: ModelRequest, generating type: T.Type) async throws -> (T, RawAnswer) {
    let response = try await session(request).respond(to: parts(request), generating: type, options: try options(request, text: false))
    let raw = RawAnswer(text: response.content.generatedContent.jsonString, modelVersion: response.rawResponse.modelVersion)
    return (response.content, raw)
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
  }

  private func session(_ request: ModelRequest) -> GenerativeModelSession {
    let model: any LanguageModelProvider
    switch request.route {
    case .device: model = system
    case let .cloud(name): model = ai.geminiModel(name: name)
    case let .deviceThenCloud(name): model = HybridModel(primary: system, secondary: ai.geminiModel(name: name))
    }
    if request.tools.isEmpty {
      return ai.generativeModelSession(model: model, instructions: request.instructions)
    }
    return ai.generativeModelSession(model: model, tools: request.tools, instructions: request.instructions)
  }
}
