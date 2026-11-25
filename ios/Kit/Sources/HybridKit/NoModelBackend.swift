import Foundation
import FoundationModels

/// The backend of a build that has no Firebase config file: no model at all. It says so, and every call fails, so
/// a screen can only show the no model state, never a made up answer. The scripted `FakeBackend` is for tests and
/// debug screen runs only.
public struct NoModelBackend: ModelBackend {
  public static let reason = "no_config"

  public init() {}

  public func deviceAvailability() async -> DeviceAvailability { .unknown(Self.reason) }

  public var knownAvailability: DeviceAvailability? { .unknown(Self.reason) }

  public func respond(_ request: ModelRequest) async throws -> RawAnswer {
    throw HybridError(.deviceMissing, Self.reason)
  }

  public func respond<T: Generable>(_ request: ModelRequest, generating type: T.Type) async throws -> (T, RawAnswer) {
    throw HybridError(.deviceMissing, Self.reason)
  }

  public func refreshCredentials() async {}
}
