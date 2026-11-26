import Foundation
import FoundationModels

/// Picks the device or the cloud for each call, steps down the cloud model list, retries once on a failed check,
/// and writes one ledger entry per call. The SDK's own `HybridModel` does the device to cloud fallback inside a call.
public final class HybridRouter: Sendable {
  public let backend: any ModelBackend
  public let gate: ModelGate
  public let signal: any SignalSource
  public let cloudSwitch: any CloudSwitch
  public let ledger: Ledger
  public let clock: any Clock
  private let credentialClock: any Clock
  public let toolCounter: ToolCallCounter?
  /// Called once before each step to the next cloud model after a 429 (feature id, from model, to model), as Android
  /// `RunListener.onStepDown`. Apps say "Trying another cloud model." while it steps.
  public let onStepDown: (@Sendable (String, String, String) async -> Void)?
  /// Receives the feature id when a credential refresh is still pending after eight seconds.
  /// The current run waits for the refresh, then retries automatically.
  public let onCredentialWait: (@Sendable (String) async -> Void)?

  /// The line put at the top of the prompt for the one retry after a failed check. It goes
  /// first so the input stays last, as in the web kit.
  public static func retryLine(_ rule: String) -> String {
    "Your last answer broke this rule: \(rule). Follow every rule."
  }

  /// Waits before each retry of an HTTP 503 (contest FAQ: retry 503 with exponential backoff).
  public static let serverBusyWaits: [Duration] = [.seconds(2), .seconds(4), .seconds(8)]
  private static let credentialWait: Duration = .seconds(8)

  public init(
    backend: any ModelBackend,
    gate: ModelGate? = nil,
    signal: any SignalSource,
    cloudSwitch: any CloudSwitch,
    ledger: Ledger = Ledger(),
    clock: any Clock = SystemClock(),
    toolCounter: ToolCallCounter? = nil,
    onStepDown: (@Sendable (String, String, String) async -> Void)? = nil,
    credentialClock: any Clock = SystemClock(),
    onCredentialWait: (@Sendable (String) async -> Void)? = nil
  ) {
    self.backend = backend
    self.gate = gate ?? ModelGate(backend: backend)
    self.signal = signal
    self.cloudSwitch = cloudSwitch
    self.ledger = ledger
    self.clock = clock
    self.credentialClock = credentialClock
    self.toolCounter = toolCounter
    self.onStepDown = onStepDown
    self.onCredentialWait = onCredentialWait
  }

  enum Pin: Equatable { case device, cloud }

  /// Device failures that may try the cloud. Not `.guardrail`: a refusal opens manual work and is never sent on to
  /// get past it (spec C 3815, and A and B).
  static let deviceFailures: Set<FailureKind> = [.contextTooLong, .deviceMissing, .deviceBusy, .deviceQuota]

  // MARK: Planning

  /// The route the first attempt of a call would take now, or the reason no route exists.
  public func plan(_ feature: FeatureSpec, modelIndex: Int = 0) -> Result<Route, HybridError> {
    plan(feature, modelIndex: modelIndex, pin: nil)
  }

  /// True when the next call of this feature would send its text to the cloud first. Used to show the
  /// "what goes up" sheet before the call. A model that is still downloading counts as cloud.
  public func willUseCloud(_ feature: FeatureSpec) -> Bool {
    guard case let .success(route) = plan(feature) else { return false }
    return !route.startsOnDevice
  }

  func plan(_ feature: FeatureSpec, modelIndex: Int, pin: Pin?) -> Result<Route, HybridError> {
    guard feature.allowedModes.contains(feature.mode) else {
      return .failure(HybridError(.modeForbidden, "\(feature.id) may not use \(feature.mode.rawValue)"))
    }
    let online = signal.isOnline
    let cloudOK = online && cloudSwitch.isCloudOn
    let noCloud = HybridError(online ? .cloudOff : .offline)
    let deviceReady = gate.isReady
    let cloudName = modelIndex < feature.cloudModels.count ? feature.cloudModels[modelIndex] : nil
    let listSpent = HybridError(.rateLimited, "every cloud model in the list is out of quota")
    let noDevice = HybridError(.deviceMissing)

    func cloudRoute() -> Result<Route, HybridError> {
      guard cloudOK else { return .failure(noCloud) }
      guard let name = cloudName else { return .failure(listSpent) }
      return .success(.cloud(name))
    }

    switch pin {
    case .device: return deviceReady ? .success(.device) : .failure(noDevice)
    case .cloud: return cloudRoute()
    case nil: break
    }

    switch feature.mode {
    case .onlyOnDevice:
      return deviceReady ? .success(.device) : .failure(noDevice)
    case .onlyInCloud:
      return cloudRoute()
    case .preferOnDevice:
      if deviceReady {
        if cloudOK, let name = cloudName { return .success(.deviceThenCloud(name)) }
        return .success(.device)
      }
      if cloudOK, let name = cloudName { return .success(.cloud(name)) }
      return .failure(cloudOK ? listSpent : noDevice)
    case .preferInCloud:
      if cloudOK, let name = cloudName { return .success(.cloud(name)) }
      if deviceReady && feature.deviceAfterCloud { return .success(.device) }
      return .failure(cloudOK ? listSpent : noCloud)
    }
  }

  // MARK: Running

  /// A text call. `check` is the plain code check; a failing answer is never returned.
  public func run(
    _ feature: FeatureSpec,
    prompt: String,
    files: [FilePart] = [],
    tools: [any Tool] = [],
    check: @escaping @Sendable (String) -> CheckResult = { _ in .pass }
  ) async -> RunOutcome<String> {
    await run(feature, prompt: prompt, files: files, tools: tools, checkWithSource: { text, _ in check(text) })
  }

  /// A text call whose check also uses the source reported for this answer.
  public func run(
    _ feature: FeatureSpec,
    prompt: String,
    files: [FilePart] = [],
    tools: [any Tool] = [],
    checkWithSource: @escaping @Sendable (String, AnswerSource) -> CheckResult
  ) async -> RunOutcome<String> {
    await execute(feature, prompt: prompt, files: files, tools: tools, check: checkWithSource) { request in
      let raw = try await self.backend.respond(request)
      return (raw.text, raw)
    }
  }

  /// A guided generation call: the answer is a `@Generable` value.
  public func run<T: Generable>(
    _ feature: FeatureSpec,
    prompt: String,
    files: [FilePart] = [],
    generating type: T.Type,
    tools: [any Tool] = [],
    check: @escaping @Sendable (T) -> CheckResult = { _ in .pass }
  ) async -> RunOutcome<T> {
    await execute(feature, prompt: prompt, files: files, tools: tools, check: { value, _ in check(value) }) { request in
      try await self.backend.respond(request, generating: type)
    }
  }

  private func execute<V>(
    _ feature: FeatureSpec,
    prompt: String,
    files: [FilePart],
    tools: [any Tool],
    check: (V, AnswerSource) -> CheckResult,
    call: @escaping @Sendable (ModelRequest) async throws -> (V, RawAnswer)
  ) async -> RunOutcome<V> {
    let started = clock.now()
    let toolsBefore = toolCounter?.value ?? 0
    var attemptPrompt = prompt
    var pin: Pin?
    var retried = false
    var triedCloudAfterDevice = false
    var lastRule: String?
    var lastReason: String?

    while true {
      let result = await attempt(feature, prompt: attemptPrompt, files: files, tools: tools, pin: pin, call: call)
      let ms = Int(clock.now().timeIntervalSince(started) * 1000)
      switch result {
      case let .failure(error):
        await ledger.record(LedgerEntry(
          feature: feature.id, source: nil, ok: false, rejectReason: lastReason, failure: error.kind,
          milliseconds: ms, at: clock.now()
        ))
        // A retry that cannot run still leaves only the answer that broke a rule, which is never shown.
        if let rule = lastRule { return .failed(.badOutput, detail: rule) }
        return .failed(error.kind, detail: error.detail)

      case let .success((value, raw)):
        let source = AnswerSource.from(modelVersion: raw.modelVersion)
        let verdict = check(value, source)
        guard let rejection = verdict.rejection else {
          let bytes = source == .inCloud ? attemptPrompt.utf8.count + files.reduce(0) { $0 + $1.data.count } : 0
          await ledger.record(LedgerEntry(
            feature: feature.id, source: source, ok: true, rejectReason: lastReason,
            modelName: source == .inCloud ? raw.modelVersion : nil,
            milliseconds: ms, bytesUp: bytes, at: clock.now()
          ))
          return .answer(Answer(
            value: value, source: source,
            modelName: source == .inCloud ? raw.modelVersion : nil,
            sourceReported: AnswerSource.isReported(modelVersion: raw.modelVersion),
            milliseconds: ms, toolCalls: (toolCounter?.value ?? 0) - toolsBefore, retried: retried
          ))
        }
        let (reason, rule) = rejection
        lastRule = rule
        lastReason = reason
        if !retried {
          // Ask the same side once more with the broken rule named.
          retried = true
          pin = source == .onDevice ? .device : .cloud
          attemptPrompt = Self.retryLine(rule) + "\n\n" + prompt
          continue
        }
        if feature.mode == .preferOnDevice, source == .onDevice, !triedCloudAfterDevice,
           signal.isOnline, cloudSwitch.isCloudOn, !feature.cloudModels.isEmpty {
          triedCloudAfterDevice = true
          pin = .cloud
          attemptPrompt = prompt
          continue
        }
        await ledger.record(LedgerEntry(
          feature: feature.id, source: nil, ok: false, rejectReason: reason, failure: .badOutput,
          milliseconds: ms, at: clock.now()
        ))
        return .failed(.badOutput, detail: rule)
      }
    }
  }

  /// One attempt, with the model list step down, the 503 waits and the one credential refresh inside it.
  private func attempt<V>(
    _ feature: FeatureSpec,
    prompt: String,
    files: [FilePart],
    tools: [any Tool],
    pin startPin: Pin?,
    call: @escaping @Sendable (ModelRequest) async throws -> (V, RawAnswer)
  ) async -> Result<(V, RawAnswer), HybridError> {
    var index = 0
    var pin = startPin
    var refreshed = false
    var busyTries = 0
    // One limit over the whole on device read: the ready check (at most its own 5 s), the session and the answer.
    var deviceDeadline: ContinuousClock.Instant?
    if feature.mode != .onlyInCloud, startPin != .cloud {
      deviceDeadline = .now + feature.deviceTimeout
      await gate.check(within: feature.deviceTimeout)
      if gate.lastCheckTimedOut, feature.mode == .onlyOnDevice || startPin == .device {
        return .failure(HybridError(.timeout, "the ready check did not answer"))
      }
    }

    while true {
      var route: Route
      switch plan(feature, modelIndex: index, pin: pin) {
      case let .success(r): route = r
      case let .failure(e): return .failure(e)
      }
      // Apple's on device model takes text only (the SDK throws unsupportedPromptContent), so files go to the cloud.
      if !files.isEmpty, route.startsOnDevice {
        guard let name = route.cloudModel else { return .failure(HybridError(.deviceMissing, "the device model takes text only")) }
        route = .cloud(name)
      }
      let request = ModelRequest(
        prompt: prompt, instructions: feature.instructions, tools: tools, route: route,
        deviceAnswerTokens: route.startsOnDevice ? feature.deviceAnswerTokens : nil, files: files, answerSchema: feature.answerSchema)
      let limit = route.startsOnDevice
        ? max(.zero, deviceDeadline.map { ContinuousClock.now.duration(to: $0) } ?? feature.deviceTimeout)
        : feature.cloudTimeout
      do {
        return .success(try await Self.withTimeout(limit) { try await call(request) })
      } catch {
        var kind = FailureClassifier.tooBigForQuota(
          FailureClassifier.classify(error), limit: FailureClassifier.inputTokenLimit(error),
          bytes: route.cloudModel != nil ? request.bytesUp : 0)
        let detail = String(describing: error)

        if kind == .serverBusy {
          if busyTries < Self.serverBusyWaits.count {
            try? await clock.sleep(for: Self.serverBusyWaits[busyTries])
            busyTries += 1
            continue
          }
          kind = .rateLimited
        }

        switch kind {
        case .rateLimited where route.cloudModel != nil:
          index += 1
          busyTries = 0
          if index < feature.cloudModels.count {
            if let from = route.cloudModel { await onStepDown?(feature.id, from, feature.cloudModels[index]) }
            continue
          }
          if feature.mode == .preferInCloud, feature.deviceAfterCloud, pin != .cloud, gate.isReady {
            pin = .device
            continue
          }
          return .failure(HybridError(.rateLimited, detail))

        case .timeout where route.cloudModel != nil && !route.startsOnDevice:
          // A slow cloud model is skipped like a busy one: the next model in the config's order answers in the same
          // call. Before, the call failed here, and every new call began at this model again. A slow device call
          // stays a timeout.
          index += 1
          busyTries = 0
          if index < feature.cloudModels.count {
            if let from = route.cloudModel { await onStepDown?(feature.id, from, feature.cloudModels[index]) }
            continue
          }
          return .failure(HybridError(.timeout, detail))

        case .appCheck, .unauthenticated, .forbidden:
          guard route.cloudModel != nil, !refreshed else { return .failure(HybridError(kind, detail)) }
          refreshed = true
          // The deadline cancels its waiter. This separate task keeps the credential refresh alive.
          let refresh = Task { await backend.refreshCredentials() }
          let completed: Void? = await Deadline.race(Self.credentialWait, sleep: credentialClock.sleep) { await refresh.value }
          if completed == nil {
            await onCredentialWait?(feature.id)
            await refresh.value
          }
          continue

        case let k where Self.deviceFailures.contains(k)
          && route == .device && feature.mode == .preferOnDevice && pin != .device:
          // The device could not answer and no cloud model was in the route (it was offline or off at plan
          // time). Try the cloud if it is there now.
          if signal.isOnline, cloudSwitch.isCloudOn, index < feature.cloudModels.count {
            pin = .cloud
            continue
          }
          return .failure(HybridError(kind, detail))

        case .offline where feature.mode == .preferInCloud && pin != .cloud && route.cloudModel != nil:
          if gate.isReady && feature.deviceAfterCloud {
            pin = .device
            continue
          }
          return .failure(HybridError(kind, detail))

        default:
          return .failure(HybridError(kind, detail))
        }
      }
    }
  }

  /// Runs `work` and throws a timeout at `limit`, in real time on purpose. It returns at the limit even when the work
  /// ignores cancellation; a late result is dropped.
  static func withTimeout<R>(
    _ limit: Duration, _ work: @escaping @Sendable () async throws -> R
  ) async throws -> R {
    try await Deadline.run(limit, work)
  }
}

/// Carries a value out of a child task. The value is used by one task at a time.
struct UncheckedBox<T>: @unchecked Sendable {
  let value: T
}
