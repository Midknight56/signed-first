import Foundation

/// The model gate's state: what the on device model can do now, and why not when it cannot.
/// The app shows its own words; `defaultSentence` holds the plain fallback words for a phone that cannot run the model.
public final class ModelGate: @unchecked Sendable {
  public enum Reason: String, Sendable, CaseIterable {
    case deviceNotEligible = "device_not_eligible"
    case appleIntelligenceOff = "apple_intelligence_off"
    case modelDownloading = "model_downloading"
    case unknown
  }

  public enum State: Sendable, Equatable {
    case checking
    case ready
    case missing(Reason)
    case checkFailed(timedOut: Bool)
  }

  /// The longest a ready check may take. Past it the model counts as not ready and the next check reads again.
  public static let checkLimit: Duration = .seconds(5)

  private let read: @Sendable () async throws -> DeviceAvailability
  private let lock = NSLock()
  private var cached: State

  /// `initial` is the state shown before the first check finishes (nil: not known yet).
  public init(read: @escaping @Sendable () async throws -> DeviceAvailability, initial: DeviceAvailability? = nil) {
    self.read = read
    cached = initial.map(Self.state(for:)) ?? .checking
  }

  public convenience init(backend: any ModelBackend) {
    self.init(read: { await backend.deviceAvailability() }, initial: backend.knownAvailability)
  }

  /// The last checked state, for a screen that needs a value now.
  public var state: State { lock.withLock { cached } }

  public var isReady: Bool { state == .ready }

  /// True when the last check did not answer in time (the router reports it as a timeout).
  public var lastCheckTimedOut: Bool { state == .checkFailed(timedOut: true) }

  /// Reads the model's state again, for at most `within` (never more than `checkLimit`). A check that does not answer
  /// in time counts as not ready; its late answer is dropped.
  @discardableResult
  public func check(within: Duration = ModelGate.checkLimit) async -> State {
    let availability = await Deadline.race(min(within, Self.checkLimit)) {
      (try? await self.read()) ?? .checkFailed
    }
    let next = availability.map(Self.state(for:)) ?? .checkFailed(timedOut: true)
    lock.withLock { cached = next }
    return next
  }

  public static func state(for availability: DeviceAvailability) -> State {
    switch availability {
    case .available: .ready
    case .deviceNotEligible: .missing(.deviceNotEligible)
    case .appleIntelligenceNotEnabled: .missing(.appleIntelligenceOff)
    case .modelNotReady: .missing(.modelDownloading)
    case .checkFailed: .checkFailed(timedOut: false)
    case .unknown: .missing(.unknown)
    }
  }

  /// True only when the person can fix it in Settings. An app cannot turn Apple Intelligence on itself.
  public static func canOpenSettings(_ state: State) -> Bool {
    state == .missing(.appleIntelligenceOff)
  }

  public static func defaultSentence(_ state: State) -> String {
    switch state {
    case .checking: "Checking the on device model."
    case .ready: "Ready. Works with no signal."
    case .checkFailed: "Could not check the on device model. Try again."
    case .missing(.deviceNotEligible): "This iPhone cannot run Apple Intelligence."
    case .missing(.appleIntelligenceOff): "Apple Intelligence is off. Turn it on in Settings."
    case .missing(.modelDownloading): "The model is still downloading. The iPhone does this by itself."
    case .missing(.unknown): "No on device model on this iPhone right now."
    }
  }
}
