import Foundation

/// The model gate's state: what the on device model can do now, and why not when it cannot.
/// The app shows its own words; `defaultSentence` holds the plain fallback words for a phone that cannot run the model.
public struct ModelGate: Sendable {
  public enum Reason: String, Sendable, CaseIterable {
    case deviceNotEligible = "device_not_eligible"
    case appleIntelligenceOff = "apple_intelligence_off"
    case modelDownloading = "model_downloading"
    case unknown
  }

  public enum State: Sendable, Equatable {
    case ready
    case missing(Reason)
  }

  private let read: @Sendable () -> DeviceAvailability

  public init(read: @escaping @Sendable () -> DeviceAvailability) {
    self.read = read
  }

  public init(backend: any ModelBackend) {
    self.read = { backend.deviceAvailability() }
  }

  public var state: State { Self.state(for: read()) }

  public var isReady: Bool { state == .ready }

  public static func state(for availability: DeviceAvailability) -> State {
    switch availability {
    case .available: .ready
    case .deviceNotEligible: .missing(.deviceNotEligible)
    case .appleIntelligenceNotEnabled: .missing(.appleIntelligenceOff)
    case .modelNotReady: .missing(.modelDownloading)
    case .unknown: .missing(.unknown)
    }
  }

  /// True only when the person can fix it in Settings. An app cannot turn Apple Intelligence on itself.
  public static func canOpenSettings(_ state: State) -> Bool {
    state == .missing(.appleIntelligenceOff)
  }

  public static func defaultSentence(_ state: State) -> String {
    switch state {
    case .ready: "Ready. Works with no signal."
    case .missing(.deviceNotEligible): "This iPhone cannot run Apple Intelligence."
    case .missing(.appleIntelligenceOff): "Apple Intelligence is off. Turn it on in Settings."
    case .missing(.modelDownloading): "The model is still downloading. The iPhone does this by itself."
    case .missing(.unknown): "No on device model on this iPhone right now."
    }
  }
}
