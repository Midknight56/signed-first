#if DEBUG
// Test code only: a release build compiles this module empty, so the scripted model never ships.
import Foundation
import FoundationModels
import HybridKit

/// A scripted model for tests. Each call takes the next step from the script and records the request.
public final class FakeBackend: ModelBackend, @unchecked Sendable {
  public indirect enum Step: Sendable {
    /// Answer with this text (or JSON for a typed call) from the given side.
    case answer(String, source: AnswerSource, model: String? = nil)
    /// Throw this kind of failure.
    case fail(FailureKind)
    /// Throw an SDK error unchanged, including its type and NSError metadata.
    case error(any Error)
    /// Throw a server error the way the Firebase SDK does (an NSError with the HTTP status as its code).
    case http(Int, String = "")
    /// Call each tool once with these arguments (JSON), then answer.
    case callTools(String, then: String, source: AnswerSource)
    /// Wait this long in real time, then play the step (for timeouts).
    case slow(Duration, Step)
    /// Run a side effect (for example lose the signal), then play the step.
    case act(@Sendable () -> Void, Step)
  }

  /// A phase that never answers and ignores cancellation, as a stuck platform call does.
  public enum Stall: Sendable { case availability, session, answer, credentials }

  private let lock = NSLock()
  private var script: [Step]
  private var availability: DeviceAvailability
  private let refresh: @Sendable () async -> Void
  public private(set) var requests: [ModelRequest] = []
  public private(set) var refreshCount = 0
  private var stalled: Set<Stall> = []
  /// Held so a stalled call is never dropped unanswered (it stays stuck, as on a phone).
  private var stuck: [CheckedContinuation<Void, Never>] = []

  /// Makes a phase stall from now on (`on: false` lets the next call answer again).
  public func stall(_ phase: Stall, on: Bool = true) {
    lock.withLock { if on { stalled.insert(phase) } else { stalled.remove(phase) } }
  }

  private func hangIf(_ phase: Stall) async {
    guard lock.withLock({ stalled.contains(phase) }) else { return }
    await withCheckedContinuation { (c: CheckedContinuation<Void, Never>) in lock.withLock { stuck.append(c) } }
  }

  public init(
    _ script: [Step] = [], availability: DeviceAvailability = .available,
    refresh: @escaping @Sendable () async -> Void = {}
  ) {
    self.script = script
    self.availability = availability
    self.refresh = refresh
  }

  public func setAvailability(_ value: DeviceAvailability) {
    lock.lock()
    availability = value
    lock.unlock()
  }

  public func push(_ steps: Step...) {
    lock.lock()
    script.append(contentsOf: steps)
    lock.unlock()
  }

  public var knownAvailability: DeviceAvailability? { lock.withLock { availability } }

  public func deviceAvailability() async -> DeviceAvailability {
    await hangIf(.availability)
    return lock.withLock { availability }
  }

  public func refreshCredentials() async {
    lock.withLock { refreshCount += 1 }
    await hangIf(.credentials)
    await refresh()
  }

  private func next(_ request: ModelRequest) -> Step {
    lock.lock()
    defer { lock.unlock() }
    requests.append(request)
    guard !script.isEmpty else { return .fail(.other) }
    return script.removeFirst()
  }

  public func respond(_ request: ModelRequest) async throws -> RawAnswer {
    await hangIf(.session)
    let step = next(request)
    await hangIf(.answer)
    return try await play(step, request)
  }

  public func respond<T: Generable>(_ request: ModelRequest, generating type: T.Type) async throws -> (T, RawAnswer) {
    await hangIf(.session)
    let step = next(request)
    await hangIf(.answer)
    let raw = try await play(step, request)
    do {
      return (try T(GeneratedContent(json: raw.text)), raw)
    } catch {
      throw HybridError(.badOutput, "fake answer is not \(T.self): \(raw.text)")
    }
  }

  private func play(_ step: Step, _ request: ModelRequest) async throws -> RawAnswer {
    switch step {
    case let .answer(text, source, model):
      return RawAnswer(text: text, modelVersion: Self.version(source, model, request.route))
    case let .fail(kind):
      throw HybridError(kind, "planted")
    case let .error(error):
      throw error
    case let .http(status, message):
      throw NSError(domain: FailureClassifier.backendErrorDomain, code: status, userInfo: [
        NSLocalizedDescriptionKey: message.isEmpty ? "planted HTTP \(status)" : message,
      ])
    case let .callTools(arguments, text, source):
      for tool in request.tools {
        _ = try await Self.call(tool, json: arguments)
      }
      return RawAnswer(text: text, modelVersion: Self.version(source, nil, request.route))
    case let .slow(duration, step):
      try await Task.sleep(for: duration)
      return try await play(step, request)
    case let .act(effect, step):
      effect()
      return try await play(step, request)
    }
  }

  static func version(_ source: AnswerSource, _ model: String?, _ route: Route) -> String? {
    switch source {
    case .onDevice: AnswerSource.appleModelVersion
    case .inCloud: model ?? route.cloudModel ?? "fake-cloud-model"
    case .byApp: nil
    }
  }

  static func call<T: Tool>(_ tool: T, json: String) async throws -> T.Output {
    try await tool.call(arguments: T.Arguments(GeneratedContent(json: json)))
  }
}

/// A clock that only moves when told. `sleep` moves it at once and records the wait.
public final class FakeClock: HybridKit.Clock, @unchecked Sendable {
  private let lock = NSLock()
  private var current: Date
  public private(set) var sleeps: [Duration] = []

  public init(_ start: Date = Date(timeIntervalSince1970: 1_795_000_000)) {
    current = start
  }

  public func now() -> Date {
    lock.lock()
    defer { lock.unlock() }
    return current
  }

  public func advance(_ seconds: TimeInterval) {
    lock.lock()
    current = current.addingTimeInterval(seconds)
    lock.unlock()
  }

  public func sleep(for duration: Duration) async throws {
    let (s, attos) = duration.components
    lock.withLock {
      sleeps.append(duration)
      current = current.addingTimeInterval(Double(s) + Double(attos) / 1e18)
    }
  }
}

/// Signal and cloud switch that a test can flip.
public final class FakeSignal: SignalSource, CloudSwitch, @unchecked Sendable {
  private let lock = NSLock()
  private var online: Bool
  private var cloudOn: Bool

  public init(online: Bool = true, cloudOn: Bool = true) {
    self.online = online
    self.cloudOn = cloudOn
  }

  public var isOnline: Bool {
    lock.lock()
    defer { lock.unlock() }
    return online
  }

  public var isCloudOn: Bool {
    lock.lock()
    defer { lock.unlock() }
    return cloudOn
  }

  public func set(online: Bool? = nil, cloudOn: Bool? = nil) {
    lock.lock()
    if let online { self.online = online }
    if let cloudOn { self.cloudOn = cloudOn }
    lock.unlock()
  }
}
#endif
