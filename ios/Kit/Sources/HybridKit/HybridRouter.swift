import Foundation
import FoundationModels
import Synchronization

/// Picks the device or the cloud for each call, steps down the cloud model list, retries once on a failed check,
/// and writes one ledger entry per call. The backend handles fallback within a combined route.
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

  func plan(_ feature: FeatureSpec, modelIndex: Int, pin: Pin?,
            deviceState: ModelGate.State? = nil) -> Result<Route, HybridError> {
    guard feature.allowedModes.contains(feature.mode) else {
      return .failure(HybridError(.modeForbidden, "\(feature.id) may not use \(feature.mode.rawValue)"))
    }
    let online = signal.isOnline
    let cloudOK = online && cloudSwitch.isCloudOn
    let noCloud = HybridError(online ? .cloudOff : .offline)
    let readiness = deviceState ?? gate.state
    let deviceReady = readiness == .ready
    let cloudName = modelIndex < feature.cloudModels.count ? feature.cloudModels[modelIndex] : nil
    let listSpent = HybridError(.rateLimited, "every cloud model in the list is out of quota")
    let noDevice: HybridError
    switch readiness {
    case .checkFailed(timedOut: true): noDevice = HybridError(.timeout, "the ready check did not answer")
    case .checkFailed(timedOut: false), .checking:
      noDevice = HybridError(.deviceCheckFailed, "the on device model could not be checked")
    default: noDevice = HybridError(.deviceMissing)
    }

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
    await execute(feature, prompt: prompt, files: files, tools: tools, verify: {
      Verification($0, check: checkWithSource($0, $1))
    }) { request in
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
    await execute(feature, prompt: prompt, files: files, tools: tools, verify: {
      value, _ in Verification(value, check: check(value))
    }) { request in
      try await self.backend.respond(request, generating: type)
    }
  }

  /// Parses a JSON answer, checks the full schema, then runs the feature's content check.
  /// Repair and the optional string reader apply only when the SDK reports an on device answer.
  public func runChecked(
    _ feature: FeatureSpec,
    prompt: String,
    schema: SchemaGuard,
    files: [FilePart] = [],
    tools: [any Tool] = [],
    retype: DeviceValueReader? = nil,
    check: @escaping @Sendable (JSONValue) -> CheckResult = { _ in .pass }
  ) async -> RunOutcome<JSONValue> {
    await execute(feature, prompt: prompt, files: files, tools: tools, verify: {
      verdict, _ in
      switch verdict {
      case let .accepted(value, leftOut): return Verification(value, check: check(value), leftOut: leftOut)
      case .rejected: return verdict
      }
    }) { request in
      try await self.checkedResponse(request, feature: feature, schema: schema, retype: retype)
    }
  }

  private enum Verification<Value> {
    case accepted(Value, leftOut: [LeftOut]? = nil)
    case rejected(reason: String, rule: String)

    init(_ value: Value, check: CheckResult, leftOut: [LeftOut]? = nil) {
      if let rejection = check.rejection {
        self = .rejected(reason: rejection.reason, rule: rejection.rule)
      } else {
        self = .accepted(value, leftOut: leftOut)
      }
    }
  }

  private func execute<V, Output>(
    _ feature: FeatureSpec,
    prompt: String,
    files: [FilePart],
    tools: [any Tool],
    verify: (V, AnswerSource) -> Verification<Output>,
    call: @escaping @Sendable (ModelRequest) async throws -> (V, RawAnswer)
  ) async -> RunOutcome<Output> {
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
        if error.kind != .guardrail, let rule = lastRule { return .failed(.badOutput, detail: rule) }
        return .failed(error.kind, detail: error.detail)

      case let .success((value, raw)):
        let source = AnswerSource.from(modelVersion: raw.modelVersion)
        let rejection: (reason: String, rule: String)
        switch verify(value, source) {
        case let .rejected(reason, rule):
          rejection = (reason, rule)
        case let .accepted(checked, leftOut):
          let bytes = source == .inCloud ? attemptPrompt.utf8.count + files.reduce(0) { $0 + $1.data.count } : 0
          await ledger.record(LedgerEntry(
            feature: feature.id, source: source, ok: true, rejectReason: lastReason,
            modelName: source == .inCloud ? raw.modelVersion : nil,
            milliseconds: ms, bytesUp: bytes, at: clock.now()
          ))
          return .answer(Answer(
            value: checked, source: source,
            modelName: source == .inCloud ? raw.modelVersion : nil,
            sourceReported: AnswerSource.isReported(modelVersion: raw.modelVersion),
            milliseconds: ms, toolCalls: (toolCounter?.value ?? 0) - toolsBefore, retried: retried, leftOut: leftOut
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

  private struct DeviceTail {
    var checkedHead: String?
    var accepted: (RawAnswer, Verification<JSONValue>)?
  }

  private func checkedResponse(_ request: ModelRequest, feature: FeatureSpec, schema: SchemaGuard,
                               retype: DeviceValueReader?) async throws -> (Verification<JSONValue>, RawAnswer) {
    let tail = Mutex(DeviceTail())
    let raw: RawAnswer
    if request.route.startsOnDevice {
      raw = try await backend.respond(request, acceptingDeviceSnapshot: { snapshot in
        guard let head = Self.stalledDeviceJSON(snapshot) else { return nil }
        return tail.withLock { tail in
          if tail.checkedHead == head { return tail.accepted?.0 }
          tail.checkedHead = head
          tail.accepted = Self.closeDeviceJSON(head, as: snapshot, feature: feature, schema: schema, retype: retype)
          return tail.accepted?.0
        }
      })
      if let accepted = tail.withLock({ $0.accepted }), accepted.0 == raw { return (accepted.1, raw) }
    } else {
      raw = try await backend.respond(request)
    }
    let salvage = feature.deviceSalvage && AnswerSource.from(modelVersion: raw.modelVersion) == .onDevice
    if let value = schema.parseAnswer(raw.text) {
      return (Self.verifyJSON(value, schema: schema, salvage: salvage, retype: retype), raw)
    }
    if let head = Self.stalledDeviceJSON(raw),
       let accepted = Self.closeDeviceJSON(head, as: raw, feature: feature, schema: schema, retype: retype) {
      return (accepted.1, accepted.0)
    }
    if salvage, let labels = feature.deviceLineLabels,
       let repaired = schema.salvageDeviceLines(raw.text, labels: labels, retype: retype) {
      return (Self.verifyRepair(repaired), raw)
    }
    return (.rejected(reason: "not_json", rule: "answer with JSON only"), raw)
  }

  private static func verifyJSON(_ value: JSONValue, schema: SchemaGuard, salvage: Bool,
                                 retype: DeviceValueReader?) -> Verification<JSONValue> {
    if salvage { return verifyRepair(schema.salvageDeviceAnswer(value, retype: retype)) }
    if let issue = schema.validate(value).first { return schemaRejection(issue) }
    return .accepted(value)
  }

  private static func verifyRepair(_ repair: Result<(value: JSONValue, leftOut: [LeftOut]), DeviceRepairFailure>)
    -> Verification<JSONValue> {
    switch repair {
    case let .success(accepted): return .accepted(accepted.value, leftOut: accepted.leftOut)
    case let .failure(error): return schemaRejection(error.issues.first)
    }
  }

  private static func schemaRejection(_ issue: SchemaIssue?) -> Verification<JSONValue> {
    let rule = issue.map { ($0.path.isEmpty ? "the answer" : $0.path) + " " + $0.message }
    return .rejected(reason: "schema", rule: rule ?? "answer in the required shape")
  }

  private static let deviceJSONBlankLimit = 200

  private static func stalledDeviceJSON(_ answer: RawAnswer) -> String? {
    guard AnswerSource.from(modelVersion: answer.modelVersion) == .onDevice else { return nil }
    let bytes = answer.text.utf8
    guard let last = bytes.lastIndex(where: { !SchemaGuard.isJSONWhitespace($0) }),
          bytes.distance(from: bytes.index(after: last), to: bytes.endIndex) >= deviceJSONBlankLimit else { return nil }
    return String(decoding: bytes[...last], as: UTF8.self)
  }

  private static func closeDeviceJSON(_ head: String, as raw: RawAnswer, feature: FeatureSpec, schema: SchemaGuard,
                                       retype: DeviceValueReader?) -> (RawAnswer, Verification<JSONValue>)? {
    guard let (closed, value) = SchemaGuard.readJSON(head, closingObjects: true) else { return nil }
    let verdict = verifyJSON(value, schema: schema, salvage: feature.deviceSalvage, retype: retype)
    guard case .accepted = verdict else { return nil }
    return (RawAnswer(text: closed, modelVersion: raw.modelVersion), verdict)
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
    var readiness: ModelGate.State?
    if feature.mode != .onlyInCloud, startPin != .cloud {
      deviceDeadline = .now + feature.deviceTimeout
      readiness = await gate.check(within: feature.deviceTimeout)
    }
    let deviceReady = (readiness ?? gate.state) == .ready

    while true {
      var route: Route
      switch plan(feature, modelIndex: index, pin: pin, deviceState: readiness) {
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
        let failure = FailureClassifier.routingError(error)
        if failure.kind == .guardrail { return .failure(failure) }
        var kind = FailureClassifier.tooBigForQuota(
          failure.kind, limit: FailureClassifier.inputTokenLimit(error),
          bytes: route.cloudModel != nil ? request.bytesUp : 0)
        let detail = failure.detail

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
          if feature.mode == .preferInCloud, feature.deviceAfterCloud, pin != .cloud, deviceReady {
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
          if deviceReady && feature.deviceAfterCloud {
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
