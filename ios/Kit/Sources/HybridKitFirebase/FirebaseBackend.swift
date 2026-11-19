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

  public func deviceAvailability() -> DeviceAvailability {
    switch system.availability {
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
    let response = try await session(request).respond(to: parts(request), options: options(request))
    return RawAnswer(text: response.content, modelVersion: response.rawResponse.modelVersion)
  }

  public func respond<T: Generable>(_ request: ModelRequest, generating type: T.Type) async throws -> (T, RawAnswer) {
    let response = try await session(request).respond(to: parts(request), generating: type, options: options(request))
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

  /// The device answer cap. A cloud route keeps the model's own limits.
  private func options(_ request: ModelRequest) -> any GenerationOptionsRepresentable {
    guard let cap = request.deviceAnswerTokens else { return ResponseGenerationOptions.default }
    let device = FirebaseAI.GenerationOptions(maximumResponseTokens: cap)
    switch request.route {
    case .device: return device
    case .deviceThenCloud: return ResponseGenerationOptions.hybrid(gemini: GenerationConfig(), foundationModels: device)
    case .cloud: return ResponseGenerationOptions.default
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
