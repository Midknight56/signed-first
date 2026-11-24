import Foundation
import HybridKit
import HybridKitTesting
import Testing

// The kit's step down tests (hybrid-kit 4a01e7d, QueueTests and RouterTests), copied with their helpers renamed so
// they do not meet this app's own test helpers: a busy or slow cloud model hands the next try to the next model.

private func stepSeconds(_ d: Duration) -> Double { Double(d.components.seconds) }

private final class StepIds: @unchecked Sendable {
  private let lock = NSLock()
  private var n = 0
  func next() -> String { lock.withLock { n += 1; return "job-\(n)" } }
}

private struct StepQueueRig {
  let store = MemoryJobStore()
  let clock = FakeClock(Date(timeIntervalSince1970: 1_795_000_000))
  let signal = FakeSignal()
  let queue: CloudQueue

  /// The kit preset for a direct read (true) or for a long list (false). Built without argument labels, as the apps do.
  init(signedFirstPreset: Bool, models: [String] = ["m-a", "m-b"]) {
    let ids = StepIds()
    let make = CloudQueue.init
    let s = store, c = clock, g = signal
    queue = signedFirstPreset
      ? make(s, .signedFirst, c, g, g, "phone-1", { _ in models }, { _ in true }, { 1 }, { ids.next() }, {}, nil)
      : make(s, .lossList, c, g, g, "phone-1", { _ in models }, { _ in true }, { 1 }, { ids.next() }, {}, nil)
  }

  func job(_ id: String = "job-1") async -> CloudJob { await store.all().first { $0.id == id }! }
}

/// Plays a script of results: nil is success, a status is an HTTP error.
private final class StepScriptedHandler: @unchecked Sendable {
  private let lock = NSLock()
  private var script: [Int?]
  init(_ script: [Int?]) { self.script = script }

  func handle(_ job: CloudJob, _ model: String) async throws -> String {
    let step: Int?? = lock.withLock { () -> Int?? in script.isEmpty ? .some(nil) : script.removeFirst() }
    if let status = step ?? nil { throw NSError(domain: FailureClassifier.backendErrorDomain, code: status) }
    return "done by \(model)"
  }
}

/// Throws a timeout on each model in this list, then succeeds.
private final class StepSlowHandler: @unchecked Sendable {
  private let lock = NSLock()
  private var slow: Int
  private(set) var models: [String] = []
  init(slow: Int) { self.slow = slow }
  func handle(_ job: CloudJob, _ model: String) async throws -> String {
    let late: Bool = lock.withLock { models.append(model); if slow > 0 { slow -= 1; return true }; return false }
    if late { throw HybridError(.timeout) }
    return "done by \(model)"
  }
}

private struct StepRouterRig {
  let backend: FakeBackend
  let signal = FakeSignal(online: true, cloudOn: true)
  let router: HybridRouter

  init(_ script: [FakeBackend.Step]) {
    backend = FakeBackend(script, availability: .available)
    router = HybridRouter(backend: backend, signal: signal, cloudSwitch: signal, ledger: Ledger(), clock: FakeClock(),
                          toolCounter: ToolCallCounter())
  }

  var routes: [Route] { backend.requests.map(\.route) }
}

private func stepFeature() -> FeatureSpec {
  var spec = FeatureSpec(id: "sort", mode: .onlyInCloud, allowedModes: nil, cloudModels: ["m-a", "m-b"], instructions: "Sort the list.")
  spec.cloudTimeout = .milliseconds(50)
  return spec
}

@Suite struct KitStepDownTests {
  @Test func busyRetriesInsideOneTryThenBacksOffOnTheNextModel() async throws {
    let rig = StepQueueRig(signedFirstPreset: true)
    let handler = StepScriptedHandler([503, 503, 503, nil])
    await rig.queue.register(kind: "read", handler: handler.handle)
    try await rig.queue.enqueue(kind: "read", feature: "f", payload: "x")
    try await rig.queue.runDue()
    #expect(await rig.job().status == .done)
    #expect(rig.clock.sleeps.map(stepSeconds) == [2, 4, 8])

    let busy = StepQueueRig(signedFirstPreset: true)
    let always = StepScriptedHandler([503, 503, 503, 503])
    await busy.queue.register(kind: "read", handler: always.handle)
    try await busy.queue.enqueue(kind: "read", feature: "f", payload: "x")
    try await busy.queue.runDue()
    let job = await busy.job()
    #expect(job.status == .waiting)
    #expect(job.attempts == 1)
    #expect(job.modelIndex == 1)
    #expect(job.lastError == .serverBusy)
  }

  @Test func aTimeoutMovesTheNextTryToTheNextModelAndWraps() async throws {
    let rig = StepQueueRig(signedFirstPreset: false)
    let handler = StepSlowHandler(slow: 2)
    await rig.queue.register(kind: "read", handler: handler.handle)
    try await rig.queue.enqueue(kind: "read", feature: "f", payload: "x")
    for _ in 0..<3 {
      try await rig.queue.runNow(id: "job-1")
    }
    #expect(handler.models == ["m-a", "m-b", "m-a"])
    #expect(await rig.job().status == .done)
  }

  @Test func timeoutIsAFailure() async {
    let rig = StepRouterRig([.slow(.seconds(5), .answer("late", source: .inCloud)), .slow(.seconds(5), .answer("late", source: .inCloud))])
    #expect(await rig.router.run(stepFeature(), prompt: "x").failure == .timeout)
    #expect(rig.routes == [.cloud("m-a"), .cloud("m-b")])
  }

  @Test func aSlowCloudModelStepsDownTheModelList() async {
    let rig = StepRouterRig([.slow(.seconds(5), .answer("late", source: .inCloud)), .answer("ok", source: .inCloud)])
    let outcome = await rig.router.run(stepFeature(), prompt: "x")
    #expect(rig.routes == [.cloud("m-a"), .cloud("m-b")])
    #expect(outcome.answer?.modelName == "m-b")
  }
}
